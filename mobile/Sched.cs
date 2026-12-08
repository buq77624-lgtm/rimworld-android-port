using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using HarmonyLib;
using RimWorld;
using UnityEngine;
using Verse;
using Waylith.Jobs;

namespace PortMobile
{
	/// <summary>
	/// Where the game's threads run. A phone's cores differ (this one: two small ones, five large, one fastest), the
	/// simulation is one thread that is busy all the time at high game speed, and the engine, written for a PC, hands its
	/// parallel jobs to seven workers that the phone may put anywhere, the small cores included.
	///
	/// Settings (Set, by name; perfcmd.txt while measuring):
	///     pin=1        the main thread runs on the fastest core only (checked every frame: the phone's game service
	///                  puts it back on "the large cores" every few seconds)
	///     clear=1      with pin: every other thread of the game is kept off the fastest core
	///     workers=...  the engine's job workers: sys (as the phone has them), big (large cores, not the fastest),
	///                  nosmall (large and fastest), all
	///     render=...   the render thread: sys, big, nosmall, or one core's number
	///     hint=N       Android's performance hint session for the main and the render thread, a frame to take N ms
	///     hintflags=F  with hint: the session made as Android 16 makes it (1 the graphics pipeline, 2 tied to the game's
	///                  window, 4 timed by the system from that window); 0 the Android 13 way
	///     rate=N       the frame rate told to the compositor (and through it to whoever listens)
	///     batches=N    a parallel job's share per thread is cut into N pieces (0: the game's own rule), so that the work
	///                  goes to whichever thread is free instead of waiting for the slowest core's whole share. With 57
	///                  colonists at triple speed: 41 -> 44 frames a second, the main thread busy 87% -> 94% of the time
	/// </summary>
	internal static class Sched
	{
		[DllImport("libc", SetLastError = true)] private static extern int sched_setaffinity(int pid, IntPtr size, ref ulong mask);
		[DllImport("libc", SetLastError = true)] private static extern int sched_getaffinity(int pid, IntPtr size, ref ulong mask);
		[DllImport("libc")] private static extern int gettid();
		[DllImport("glfw")] private static extern int glfwAndroidPerfHint(int mainTid, int renderTid, long targetNanos);
		[DllImport("glfw")] private static extern int glfwAndroidPerfHintConfig(int mainTid, int renderTid, long targetNanos, int flags);
		[DllImport("glfw")] private static extern void glfwAndroidPerfReport(long actualNanos);
		[DllImport("glfw")] private static extern int glfwAndroidSetFrameRate(float framesPerSecond);

		public static int MainThreadId;

		// What is on without being asked for: the batches (mobile.txt: jobBatches=0 for the game's own rule). The rest
		// made no difference when measured on the phone this was written on, whose game service already keeps the main
		// and the render thread on the large cores and the fastest one; they stay for measuring on other phones.
		private static int pin, clear, batches = Settings.Get("jobBatches", 8);
		private static string workers = "sys", render = "sys";
		private static bool dirty;
		private static bool hintAuto;
		private static int hintMs, hintFlags, hintFlagsOpen;
		private static long hintOpenNanos;
		private static bool throttlePatched;
		private static long workStartTs;
		private static double smoothedWorkNanos;
		private static float rate;
		private static double lastFrameAt;
		private static ulong fastest, primaryFastest, secondaryFastest, large, small, all;
		private static bool primaryRefused, allBigCore, affinityBackoff;
		private static int[] workerTids = new int[0];
		private static int renderTid;
		private static double nextSweep;
		private static int changes, refusals;
		private static int lastRunFrame = -1;
		private static readonly Stopwatch clock = Stopwatch.StartNew();

		public static void Start(Harmony harmony)
		{
			try
			{
				pin = Settings.Get("schedPin", 0);
				clear = Settings.Get("schedClear", 0);
				workers = NormalizeWorkers(Settings.Get("schedWorkers", "sys"));
				render = Settings.Get("schedRender", "sys");
				hintMs = Settings.Get("schedHintMs", 0);
				hintAuto = Settings.Get("schedHintAuto", hintMs == 16 ? 1 : 0) != 0;
				hintFlags = Settings.Get("schedHintFlags", 0);
				dirty = pin != 0 || clear != 0 || workers != "sys" || render != "sys" || hintAuto || hintMs > 0;

				ReadCores();
				harmony.Patch(AccessTools.Method(typeof(UnityData), nameof(UnityData.GetIdealBatchCount)), postfix: new HarmonyMethod(typeof(Sched), nameof(AfterIdealBatchCount)));
				harmony.Patch(AccessTools.Method(typeof(Root), nameof(Root.Update)), postfix: new HarmonyMethod(typeof(Sched), nameof(AfterRootUpdate)));
				Settings.Changed += ReloadFromSettings;
				MethodInfo throttle = AccessTools.Method(typeof(Waylith.EngineApplication), "ThrottleToTargetFrameRate");
				if (throttle != null)
				{
					harmony.Patch(throttle,
						prefix: new HarmonyMethod(typeof(Sched), nameof(BeforeThrottle)) { priority = Priority.First },
						finalizer: new HarmonyMethod(typeof(Sched), nameof(AfterThrottle)) { priority = Priority.Last });
					throttlePatched = true;
				}
				Console.WriteLine("[mobile] sched: cores primary " + Mask(primaryFastest) + (secondaryFastest != 0 ? ", secondary " + Mask(secondaryFastest) : "") + ", large " + Mask(large) + ", small " + Mask(small) + (allBigCore ? " (all-big-core)" : "") + "; " + WaylithJobRuntime.WorkerCount + " job workers (pin=" + pin + ", clear=" + clear + ", workers=" + workers + ", hint=" + (hintAuto ? "auto" : hintMs.ToString()) + ", throttle=" + throttlePatched + ")");
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sched not installed: " + e);
			}
		}

		private static void ReloadFromSettings()
		{
			int nextPin = Settings.Get("schedPin", 0);
			int nextClear = Settings.Get("schedClear", 0);
			string nextWorkers = NormalizeWorkers(Settings.Get("schedWorkers", "sys"));
			string nextRender = Settings.Get("schedRender", "sys");
			int nextHintMs = Settings.Get("schedHintMs", 0);
			bool nextHintAuto = Settings.Get("schedHintAuto", nextHintMs == 16 ? 1 : 0) != 0;
			int nextHintFlags = Settings.Get("schedHintFlags", 0);
			int nextBatches = Settings.Get("jobBatches", 8);
			if (nextPin != pin || nextClear != clear || nextWorkers != workers || nextRender != render
				|| nextHintMs != hintMs || nextHintAuto != hintAuto || nextHintFlags != hintFlags || nextBatches != batches)
			{
				if (nextPin != pin)
				{
					affinityBackoff = false;
				}
				pin = nextPin;
				clear = nextClear;
				workers = nextWorkers;
				render = nextRender;
				hintMs = nextHintMs;
				hintAuto = nextHintAuto;
				hintFlags = nextHintFlags;
				batches = nextBatches;
				dirty = true;
				Console.WriteLine("[mobile] sched reloaded from mobile.txt (pin=" + pin + ", clear=" + clear + ", workers=" + workers + ", render=" + render + ", hint=" + (hintAuto ? "auto" : hintMs.ToString()) + ")");
			}
		}

		/// <summary>Activates persisted CPU affinity / ADPF tuning even when perftest.txt is not present.</summary>
		public static void AfterRootUpdate()
		{
			if (pin == 0 && clear == 0 && workers == "sys" && render == "sys" && !hintAuto && hintMs <= 0 && hintOpenNanos <= 0 && !dirty)
			{
				return;
			}
			if (MainThreadId == 0)
			{
				try
				{
					MainThreadId = gettid();
				}
				catch (Exception)
				{
					return;
				}
			}
			OnFrame();
		}

		private static void ReadCores()
		{
			int count = Math.Min(64, Math.Max(1, Environment.ProcessorCount));
			var capacity = new int[count];
			int max = 0, min = int.MaxValue;
			bool usedFreqFallback = false;
			int capOk = 0;
			for (int i = 0; i < count; i++)
			{
				try
				{
					int v = int.Parse(File.ReadAllText("/sys/devices/system/cpu/cpu" + i + "/cpu_capacity").Trim());
					if (v > 0)
					{
						capacity[i] = v;
						capOk++;
					}
				}
				catch (Exception)
				{
				}
				if (capacity[i] <= 0) capacity[i] = 1024;
				max = Math.Max(max, capacity[i]);
				min = Math.Min(min, capacity[i]);
			}
			// Some MediaTek / Dimensity kernels deny cpu_capacity or report uniform values across clusters:
			// fall back to cpufreq/cpuinfo_max_freq (kHz) so heterogeneous & all-big-core tiers classify accurately.
			if (capOk < count || max == min)
			{
				var freqs = new int[count];
				int fMax = 0, fMin = int.MaxValue, fOk = 0;
				for (int i = 0; i < count; i++)
				{
					try
					{
						int f = int.Parse(File.ReadAllText("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq").Trim());
						if (f > 0)
						{
							freqs[i] = f;
							fOk++;
							fMax = Math.Max(fMax, f);
							fMin = Math.Min(fMin, f);
						}
					}
					catch (Exception)
					{
					}
				}
				if (fOk == count && fMax > fMin)
				{
					capacity = freqs;
					max = fMax;
					min = fMin;
					usedFreqFallback = true;
				}
			}
			// All-big-core SoCs (e.g. Dimensity 9300/9400/8400: 1+3+4 Cortex-X/A720/A725 with no little cores):
			// do not misclassify 2.0+ GHz big cores as "small" and starve job workers onto 3 cores.
			allBigCore = max > min && (usedFreqFallback
				? (min >= 2000000 && (long)min * 100L >= (long)max * 55L)
				: (min >= 600 && (long)min * 100L >= (long)max * 55L));
			for (int i = 0; i < count; i++)
			{
				ulong bit = 1UL << i;
				all |= bit;
				if (capacity[i] == max) fastest |= bit;
				else if (!allBigCore && capacity[i] == min) small |= bit;
				else large |= bit;
			}
			if (large == 0)
			{
				// Two kinds of cores only: the slower kind is "large" for the purposes here.
				large = small;
				small = 0;
			}
			int highestFast = -1;
			for (int i = 0; i < count; i++)
			{
				if ((fastest & (1UL << i)) != 0)
				{
					highestFast = i;
				}
			}
			primaryFastest = highestFast >= 0 ? (1UL << highestFast) : fastest;
			secondaryFastest = fastest & ~primaryFastest;
		}

		public static void Set(string name, string value)
		{
			switch (name)
			{
				case "pin": pin = int.Parse(value); break;
				case "clear": clear = int.Parse(value); break;
				case "batches": batches = int.Parse(value); break;
				case "workers": workers = value; break;
				case "render": render = value; break;
				case "hint":
					if (string.Equals(value, "auto", StringComparison.OrdinalIgnoreCase))
					{
						hintAuto = true;
						hintMs = -1;
					}
					else
					{
						hintAuto = false;
						hintMs = int.Parse(value);
					}
					break;
				case "hintflags": hintFlags = int.Parse(value); break;
				case "rate":
					rate = float.Parse(value, CultureInfo.InvariantCulture);
					try { glfwAndroidSetFrameRate(rate); } catch (Exception e) { Console.WriteLine("[mobile] sched: frame rate not told: " + e.Message); }
					break;
				default: Console.WriteLine("[mobile] sched: unknown setting " + name); return;
			}
			dirty = true;
		}

		public static string Describe()
		{
			ulong mainMask = 0;
			sched_getaffinity(MainThreadId != 0 ? MainThreadId : 0, (IntPtr)8, ref mainMask);
			string hintStr = hintAuto ? ("auto(" + (hintOpenNanos / 1e6).ToString("F1", CultureInfo.InvariantCulture) + "ms)") : hintMs.ToString();
			return "pin=" + pin + " clear=" + clear + " workers=" + workers + " render=" + render + " batches=" + batches + " hint=" + hintStr + " hintflags=" + hintFlags + " rate=" + rate + " (main on " + Mask(mainMask) + ", " + changes + " set, " + refusals + " refused)";
		}

		/// <summary>Postfix of UnityData.GetIdealBatchCount.</summary>
		public static void AfterIdealBatchCount(ref int __result)
		{
			if (batches > 0)
			{
				__result = Math.Max(1, __result / batches);
			}
		}

		/// <summary>Once a frame, on the main thread.</summary>
		public static void OnFrame()
		{
			if (MainThreadId == 0)
			{
				return;
			}
			int fc = Time.frameCount;
			if (fc == lastRunFrame)
			{
				return;
			}
			lastRunFrame = fc;
			if (pin != 0 && !affinityBackoff && fastest != 0 && fastest != all)
			{
				ulong targetMask = (!primaryRefused && primaryFastest != 0) ? primaryFastest : fastest;
				if (!Want(MainThreadId, targetMask, out bool refused) && refused && targetMask != fastest)
				{
					primaryRefused = true;
					Want(MainThreadId, fastest, out _);
				}
				if (refusals >= 8 && changes == 0)
				{
					affinityBackoff = true;
					Console.WriteLine("[mobile] sched: affinity repeatedly refused by system scheduler; backing off per-frame pin");
				}
			}
			double now = clock.Elapsed.TotalSeconds;
			EnsureHintSession(now);
			if (dirty || now >= nextSweep)
			{
				nextSweep = now + 2.0;
				bool settingsChanged = dirty;
				dirty = false;
				Sweep(settingsChanged);
			}
		}

		private static long DesiredHintTargetNanos()
		{
			if (hintAuto)
			{
				int fps = FrameRate.EffectiveLimit;
				// 85% of the frame interval as active CPU work budget (120Hz -> 7.08ms, 90Hz -> 9.44ms, 60Hz -> 14.17ms).
				return (long)(850_000_000.0 / fps);
			}
			return hintMs > 0 ? hintMs * 1_000_000L : 0L;
		}

		private static void EnsureHintSession(double now)
		{
			try
			{
				long desiredNanos = DesiredHintTargetNanos();
				if (desiredNanos != hintOpenNanos || (desiredNanos > 0 && hintFlags != hintFlagsOpen))
				{
					if (renderTid == 0)
					{
						renderTid = Perf.FindThread("RenderThread");
					}
					long prevOpen = hintOpenNanos;
					bool open = hintFlags > 0 && desiredNanos > 0
						? glfwAndroidPerfHintConfig(MainThreadId, renderTid, desiredNanos, hintFlags) != 0
						: glfwAndroidPerfHint(MainThreadId, renderTid, desiredNanos) != 0;
					hintOpenNanos = open ? desiredNanos : 0L;
					hintFlagsOpen = open ? hintFlags : 0;
					if (hintOpenNanos <= 0L)
					{
						smoothedWorkNanos = 0.0;
						if (desiredNanos > 0L)
						{
							hintAuto = false;
							hintMs = 0;
						}
					}
					else if (prevOpen <= 0L)
					{
						smoothedWorkNanos = 0.0;
					}
				}
				else if (!throttlePatched && hintOpenNanos > 0L && lastFrameAt > 0 && (hintFlagsOpen & 4) == 0)
				{
					ReportSmoothedWork((long)((now - lastFrameAt) * 1e9));
				}
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sched: performance hint failed: " + e.Message);
				hintAuto = false;
				hintMs = 0;
				hintOpenNanos = 0L;
				smoothedWorkNanos = 0.0;
			}
			lastFrameAt = now;
		}

		private static void BeforeThrottle()
		{
			if (hintOpenNanos <= 0L || (hintFlagsOpen & 4) != 0 || workStartTs <= 0L)
			{
				return;
			}
			long elapsedTicks = Stopwatch.GetTimestamp() - workStartTs;
			long rawNanos = (long)((double)elapsedTicks * 1_000_000_000.0 / Stopwatch.Frequency);
			if (rawNanos > 500_000_000L)
			{
				smoothedWorkNanos = 0.0;
				return;
			}
			ReportSmoothedWork(rawNanos);
		}

		private static void AfterThrottle()
		{
			workStartTs = Stopwatch.GetTimestamp();
		}

		private static void ReportSmoothedWork(long rawNanos)
		{
			long sample = Math.Max(200_000L, Math.Min(rawNanos, 100_000_000L));
			if (smoothedWorkNanos <= 0.0)
			{
				smoothedWorkNanos = sample;
			}
			else if (sample > smoothedWorkNanos)
			{
				smoothedWorkNanos = smoothedWorkNanos * 0.35 + sample * 0.65;
			}
			else
			{
				smoothedWorkNanos = smoothedWorkNanos * 0.92 + sample * 0.08;
			}
			try
			{
				glfwAndroidPerfReport((long)smoothedWorkNanos);
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sched: performance hint report failed: " + e.Message);
				hintAuto = false;
				hintMs = 0;
				hintOpenNanos = 0L;
				smoothedWorkNanos = 0.0;
			}
		}

		private static bool Want(int tid, ulong mask) => Want(tid, mask, out _);

		private static bool Want(int tid, ulong mask, out bool refused)
		{
			refused = false;
			ulong current = 0;
			if (sched_getaffinity(tid, (IntPtr)8, ref current) != 0 || current == mask)
			{
				return false;
			}
			if (sched_setaffinity(tid, (IntPtr)8, ref mask) == 0)
			{
				changes++;
				return true;
			}
			refusals++;
			refused = true;
			return false;
		}

		private static string NormalizeWorkers(string value)
		{
			switch (value)
			{
				case "sys":
				case "all":
				case "big":
				case "nosmall":
				case "fastest":
					return value;
				default:
					return "sys";
			}
		}

		private static ulong Named(string name, ulong whenSys)
		{
			switch (name)
			{
				case "sys": return whenSys;
				case "all": return all;
				case "big": return large;
				case "nosmall": return large | fastest;
				case "fastest": return fastest;
				default:
					return int.TryParse(name, out int core) && core >= 0 && core < 64 && (all != 0 ? (all & (1UL << core)) != 0 : core < Environment.ProcessorCount) ? 1UL << core : whenSys;
			}
		}

		private static void Sweep(bool settingsChanged)
		{
			try
			{
				if (workerTids.Length == 0 && (workers != "sys" || settingsChanged))
				{
					FindWorkers();
				}
				if (renderTid == 0)
				{
					renderTid = Perf.FindThread("RenderThread");
				}
				var isWorker = new HashSet<int>(workerTids);
				foreach (string dir in Directory.GetDirectories("/proc/self/task"))
				{
					if (!int.TryParse(Path.GetFileName(dir), out int tid) || tid == MainThreadId)
					{
						continue;
					}
					ulong wanted = 0;
					if (isWorker.Contains(tid))
					{
						wanted = Named(workers, 0);
						// Back to "sys": what was narrowed here is widened again; the phone's own choice comes back by itself.
						if (wanted == 0 && settingsChanged) wanted = all;
					}
					else if (tid == renderTid)
					{
						wanted = Named(render, 0);
						if (wanted == 0)
						{
							if (pin != 0 && clear != 0 && secondaryFastest != 0 && !primaryRefused)
							{
								wanted = secondaryFastest;
							}
							else if (settingsChanged)
							{
								wanted = all;
							}
						}
					}
					bool keepOff = pin != 0 && clear != 0 && fastest != all;
					if (wanted != 0)
					{
						bool allowSiblingPrime = tid == renderTid && wanted == secondaryFastest;
						if (keepOff && !allowSiblingPrime && (wanted & ~fastest) != 0) wanted &= ~fastest;
						Want(tid, wanted);
					}
					else if (keepOff)
					{
						ulong current = 0;
						if (sched_getaffinity(tid, (IntPtr)8, ref current) == 0 && (current & fastest) != 0 && (current & ~fastest) != 0)
						{
							Want(tid, current & ~fastest);
						}
					}
					else if (settingsChanged && fastest != 0 && fastest != all)
					{
						ulong current = 0;
						if (sched_getaffinity(tid, (IntPtr)8, ref current) == 0 && current == (all & ~fastest))
						{
							Want(tid, all);
						}
					}
				}
				if (pin == 0 && settingsChanged)
				{
					Want(MainThreadId, all);
				}
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sched: sweep failed: " + e.Message);
			}
		}

		/// <summary>The engine's job workers by thread id: a parallel job of many short pieces, each noting who ran it.</summary>
		private static void FindWorkers()
		{
			var seen = new HashSet<int>();
			try
			{
				for (int round = 0; round < 3; round++)
				{
					WaylithJobRuntime.For(0, 256, delegate(int i)
					{
						int tid = gettid();
						lock (seen)
						{
							seen.Add(tid);
						}
						Thread.SpinWait(4000);
					}, 1);
				}
				seen.Remove(MainThreadId);
				workerTids = new int[seen.Count];
				seen.CopyTo(workerTids);
				Console.WriteLine("[mobile] sched: " + workerTids.Length + " job worker threads found");
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sched: job workers not found: " + e.Message);
			}
		}

		private static string Mask(ulong mask)
		{
			if (mask == 0)
			{
				return "-";
			}
			var parts = new List<string>();
			for (int i = 0; i < 64; i++)
			{
				if ((mask & (1UL << i)) == 0)
				{
					continue;
				}
				int end = i;
				while (end + 1 < 64 && (mask & (1UL << (end + 1))) != 0)
				{
					end++;
				}
				parts.Add(end > i ? i + "-" + end : i.ToString());
				i = end;
			}
			return string.Join(",", parts);
		}

		// ---- Options -> Video ----

		private static int isMaliCached = -1;

		private static bool IsArmMaliDevice()
		{
			if (isMaliCached >= 0) return isMaliCached == 1;
			try
			{
				if (SystemInfo.graphicsDeviceVendorID == 0x13B5) { isMaliCached = 1; return true; }
				string gpu = SystemInfo.graphicsDeviceName ?? "";
				if (gpu.IndexOf("Mali", StringComparison.OrdinalIgnoreCase) >= 0
					|| gpu.IndexOf("Immortalis", StringComparison.OrdinalIgnoreCase) >= 0)
				{
					isMaliCached = 1;
					return true;
				}
				if (File.Exists("/vendor/lib64/egl/libGLES_mali.so")
					|| File.Exists("/system/vendor/lib64/egl/libGLES_mali.so")
					|| File.Exists("/vendor/lib64/hw/vulkan.mali.so")
					|| File.Exists("/vendor/lib64/hw/vulkan.mtk.so"))
				{
					isMaliCached = 1;
					return true;
				}
				if (Directory.Exists("/vendor/lib64/hw"))
				{
					foreach (string sub in Directory.GetDirectories("/vendor/lib64/hw"))
					{
						if (File.Exists(Path.Combine(sub, "vulkan.mali.so"))
							|| File.Exists(Path.Combine(sub, "vulkan.mtk.so")))
						{
							isMaliCached = 1;
							return true;
						}
					}
				}
			}
			catch { }
			isMaliCached = 0;
			return false;
		}

		private static bool IsDimensityGuardLocked()
		{
			string chipMode = IsArmMaliDevice() ? "dimensity" : "snapdragon";
			bool unlocked = false;
			bool hasUnifiedUnlock = false;
			try
			{
				DirectoryInfo parent = Directory.GetParent(AppContext.BaseDirectory.TrimEnd('/', '\\'));
				if (parent != null)
				{
					string uiCfg = Path.Combine(parent.FullName, "port17_ui.txt");
					if (File.Exists(uiCfg))
					{
						foreach (string line in File.ReadAllLines(uiCfg))
						{
							string t = line.Trim();
							if (t == "chip_mode=dimensity" || t == "chip_mode=snapdragon")
							{
								chipMode = t.Substring("chip_mode=".Length);
							}
							else if (t.StartsWith("chip_guard_unlocked=", StringComparison.Ordinal))
							{
								hasUnifiedUnlock = true;
								unlocked = t.EndsWith("=1", StringComparison.Ordinal);
							}
							else if (!hasUnifiedUnlock && t.StartsWith("dimensity_guard_unlocked=", StringComparison.Ordinal))
							{
								unlocked = t.EndsWith("=1", StringComparison.Ordinal);
							}
						}
					}
				}
			}
			catch { }
			return chipMode == "dimensity" && !unlocked;
		}

		private static int CurrentPreset()
		{
			if (pin != 0 && (hintAuto || hintMs > 0)) return 2;
			if (pin != 0) return 1;
			return 0;
		}

		private static string PresetName(int preset, bool cn)
		{
			switch (preset)
			{
				case 1: return cn ? "大核专享 (钉超大核)" : "Pin Fastest Core";
				case 2: return cn ? "大核专享 + ADPF 性能提示" : "Pin Fastest + ADPF";
				default: return cn ? "默认 (系统调度)" : "Default (System)";
			}
		}

		private static void ApplyPreset(int preset)
		{
			switch (preset)
			{
				case 1:
					pin = 1; clear = 1; workers = "big"; render = "sys"; hintAuto = false; hintMs = 0; hintFlags = 0;
					break;
				case 2:
					pin = 1; clear = 1; workers = "big"; render = "sys"; hintAuto = true; hintMs = -1; hintFlags = 0;
					break;
				default:
					pin = 0; clear = 0; workers = "sys"; render = "sys"; hintAuto = false; hintMs = 0; hintFlags = 0;
					break;
			}
			Settings.Set("schedPin", pin.ToString());
			Settings.Set("schedClear", clear.ToString());
			Settings.Set("schedWorkers", workers);
			Settings.Set("schedRender", render);
			Settings.Set("schedHintAuto", hintAuto ? "1" : "0");
			Settings.Set("schedHintMs", hintMs.ToString());
			Settings.Set("schedHintFlags", hintFlags.ToString());
			dirty = true;
		}

		public static void OptionRow(Listing_Standard listing)
		{
			bool cn = Texts.Chinese;
			bool guardLocked = IsDimensityGuardLocked();
			int current = guardLocked ? 0 : CurrentPreset();
			string tip = cn
				? "针对大小核手机/平板：默认交由系统调度，温控与续航最均衡；「大核专享」仅将模拟主线程钉在单颗超大核，其余线程隔离（无 ADPF 时系统调频器可能升频不及时或与温控/游戏助手对抗）；「大核专享 + ADPF」会自动按你设定的帧率上限（30/60/90/120+）动态匹配帧耗时目标，仅汇报纯 CPU 活跃工作时间并平滑过滤，同时在双超大核设备上将渲染线程错开到副超大核，大幅平抑频率上下拉锯。\n\n【绑大核的代价】\n1. 功耗和发热显著上升，续航缩短；\n2. 没有散热背夹时，长时高倍速游玩（尤其后期大基地）更快撞上温控墙被强行降频，降频后帧率反而不如「默认」稳；\n3. 少量机型系统自带的游戏调度服务仍可能强制接管线程亲和性。"
				: "Default lets Android balance thermals and battery. Pin Fastest Core keeps the simulation main thread on a single prime core without frame-duration hints (so DVFS/thermals may fight it); +ADPF automatically scales its target budget to your FPS limit, reports smoothed active CPU work duration (excluding frame-wait sleep), and places RenderThread on the sibling prime core on dual-prime chips.\n\nCosts of pinning big cores:\n1. Higher battery drain and heat.\n2. Without external cooling, long sessions hit thermal throttling earlier (which can drop performance below Default).\n3. Vendor game-mode services may still override thread affinity.";
			string btnLabel = guardLocked
				? (cn ? "默认 (天玑模式锁定)" : "Default (Dimensity Mode)")
				: PresetName(current, cn);
			if (listing.ButtonTextLabeledPct(cn ? "CPU 调度策略" : "CPU Scheduling", btnLabel, 0.6f, TextAnchor.MiddleLeft, null, tip))
			{
				if (guardLocked)
				{
					Messages.Message(cn
						? "天玑模式已锁定系统调度（避免与天玑全大核/FPSGO 冲突）；如需微调请在启动器「引擎调优 → 芯片模式」切换或解锁。"
						: "Dimensity mode keeps CPU scheduling at System Default. Switch mode or unlock in Launcher -> Engine Tuning if needed.",
						MessageTypeDefOf.RejectInput, false);
				}
				else
				{
					var choices = new List<FloatMenuOption>();
					for (int p = 0; p <= 2; p++)
					{
						int chosen = p;
						choices.Add(new FloatMenuOption(PresetName(chosen, cn), () => ApplyPreset(chosen)));
					}
					Find.WindowStack.Add(new FloatMenu(choices));
				}
			}
			GameFont oldFont = Text.Font;
			Color oldCol = GUI.color;
			Text.Font = GameFont.Tiny;
			GUI.color = new Color(0.75f, 0.78f, 0.82f);
			listing.Label(cn
				? "说明：默认由系统调度，续航与温控最稳；建议需要高帧/后期多 Mod 时优先选「大核专享 + ADPF」（比仅绑大核更稳且温控更低）。开启绑大核的代价是功耗与发热上升、无散热背夹时更易撞温控墙降频，且部分系统游戏助手可能覆盖绑定。"
				: "Note: Default balances battery & thermals. Prefer Pin Fastest + ADPF over Pin-only for heavy saves (better DVFS responsiveness & lower thermals). Pinning costs extra power/heat, risks earlier throttling without cooling, and may be overridden by vendor game services.");
			GUI.color = oldCol;
			Text.Font = oldFont;
		}
	}
}
