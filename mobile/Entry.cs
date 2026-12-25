using System;
using HarmonyLib;

namespace PortMobile
{
	/// <summary>
	/// The phone side of the game: loaded by PortHooks when the entry UI initializes (every def is loaded by then),
	/// patches the game with Harmony (the 1.7 build from the Harmony mod, 0Harmony.dll in the game folder).
	/// </summary>
	public static class Entry
	{
		private static int frames;
		private static bool started;

		public static void Start()
		{
			// The hook that calls this sits in UIRoot_Entry.Init, and that runs again every time the game comes back to the main
			// menu. The patches are put in once: put in again, every one of them would run twice from then on.
			if (started)
			{
				MemTrim.AfterReturnToMenu();
				UnreadableMods.Tell();
				// Steam Workshop moved to Launcher (:workshop service).
				return;
			}
			started = true;
			Console.WriteLine("[mobile] starting; Harmony " + typeof(Harmony).Assembly.GetName().Version + ", runtime " + Environment.Version);
			var harmony = new Harmony("port17.mobile");
			// Before any of the port's patches: they are watched like every later one (see InlineGuard).
			InlineGuard.Start(harmony);
			harmony.Patch(AccessTools.Method(typeof(Verse.UIRoot), "UIRootOnGUI"), postfix: new HarmonyMethod(typeof(Entry), nameof(AfterUIRootOnGUI)));
			Console.WriteLine("[mobile] patched UIRoot.UIRootOnGUI");
			// How long entering a game and loading a save take, for the log.
			LoadTiming.Start(harmony);
			// First of the rest: what goes wrong while the others start is in the record too.
			Recorder.Start(harmony);
			try
			{
				string missing = PortHooks.EngineTypes.Verify();
				Console.WriteLine("[mobile] engine types: " + (missing == null ? "all found" : "NOT FOUND: " + missing));
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] engine types not checked: " + e.Message);
			}
			Touch.Start();
			Sticks.InstallOverlay(harmony);
			ModImport.Start(harmony);
			ModSort.Start(harmony);
			BundleDiag.Start();
			HarmonyDiag.Start();
			SpawnDiag.Start(harmony);
			Sched.Start(harmony);
			FrameRate.Start(harmony);
			Perf.Start(harmony);
			WorldLabels.Start(harmony);
			if (!Compat.On)
			{
				ResearchTree.Start(harmony);
			}
			Squad.Start(harmony);
			DoubleTap.Start(harmony);
			MobilePerformance.Start();
			Counters.Start(harmony);
			MemTrim.Start(harmony);
			BakeDepth.Start(harmony);
			Temporaries.Start(harmony);
			if (!Compat.On)
			{
				Cutout.Start(harmony);
			}
			else
			{
				Console.WriteLine("[mobile] " + Compat.Describe());
			}
			VramBudget.Start(harmony);
			ColdTextures.Start(harmony);
			KeptSetUse.Start(harmony);
			AtlasSeams.Start(harmony);
			PlainIcons.Start(harmony);
			BindKeys.Start(harmony);
			if (!Compat.On)
			{
				MintMenus.Start(harmony);
				FactionList.Start(harmony);
			}
			WinterShadow.Start(harmony);
			MultiplayerFiles.Start(harmony);
			VideoUrls.Start(harmony);
			OpenUrl.Start(harmony);
			// UpdateNotice disabled in-game; Steam Workshop now runs in Launcher (:workshop service).
			Screenshots.Start(harmony);
			AndroidVideo.Start(harmony);
			SaveImport.Start(harmony);
			HugsLogFile.Start(harmony);
			ResolutionChoice.Start(harmony);
			// The atlases are baked by now (once, a second at most; then by cache key).
			AtlasCheck.Start(harmony);
			// Last: the mods' replacements that hold their own copy of a method patched above.
			InlineGuard.EndOfStart();
			UnreadableMods.Tell();
			VersionNotice.Tell();
			Settings.Changed += OnSettingsChangedAudit;
		}

		private static void OnSettingsChangedAudit()
		{
			WriteEngineAudit("hot-reload");
		}

		private static bool menuTimed;
		private static double menuAt;
		private static bool playingLogged;

		/// <summary>
		/// Seconds since the startup hook ran. (The kernel's start time of the process is no use: Android hands an app a
		/// process it forked minutes earlier.)
		/// </summary>
		internal static double SecondsSinceProcessStart()
		{
			return PortHooks.PortPlatform.StartedAtTick > 0 ? (Environment.TickCount64 - PortHooks.PortPlatform.StartedAtTick) / 1000.0 : -1;
		}

		/// <summary>
		/// What the runtime itself can say about the time until now: how long the compiler ran (on every thread together)
		/// and for how many methods, how long the collector held the program, and the processor time of the whole process
		/// (more than the wall time where threads worked side by side).
		/// </summary>
		private static string WhereTheStartWent()
		{
			try
			{
				var inv = System.Globalization.CultureInfo.InvariantCulture;
				// /proc/self/stat: after the name in parentheses, the 12th and 13th fields are the user and system time in 1/100 s.
				string stat = System.IO.File.ReadAllText("/proc/self/stat");
				string[] fields = stat.Substring(stat.LastIndexOf(')') + 2).Split(' ');
				TimeSpan cpu = TimeSpan.FromSeconds((long.Parse(fields[11]) + long.Parse(fields[12])) / 100.0);
				return "compiling " + System.Runtime.JitInfo.GetCompilationTime().TotalSeconds.ToString("F1", inv) + " s (" + System.Runtime.JitInfo.GetCompilationTime(true).TotalSeconds.ToString("F1", inv) + " s of it on this thread) for " + System.Runtime.JitInfo.GetCompiledMethodCount() + " methods (" + (System.Runtime.JitInfo.GetCompiledILBytes() / 1048576.0).ToString("F1", inv) + " MB of IL)"
					+ ", collector pauses " + GC.GetTotalPauseDuration().TotalSeconds.ToString("F1", inv) + " s in " + GC.CollectionCount(0) + "/" + GC.CollectionCount(1) + "/" + GC.CollectionCount(2) + " collections of " + (GC.GetTotalAllocatedBytes() / 1073741824.0).ToString("F1", inv) + " GB allocated"
					+ ", processor time " + cpu.TotalSeconds.ToString("F1", inv) + " s, " + AppDomain.CurrentDomain.GetAssemblies().Length + " assemblies";
			}
			catch (Exception e)
			{
				return e.GetType().Name;
			}
		}

		/// <summary>
		/// mobile.txt avTest=1: List.Add on an object reference that points nowhere, inside a try, the way a 1.6 mod's patch
		/// did it (Shella Backgrounds, in the options window: "Fatal error. System.AccessViolationException ... List`1.Add").
		/// The log says whether the runtime let the catch have it (host.c: legacyCorruptedStateExceptionsPolicy) or the
		/// process ends here.
		/// </summary>
		private static void AccessViolationTest()
		{
			if (Settings.Get("avTest", 0) != 1)
			{
				return;
			}
			try
			{
				IntPtr nowhere = new IntPtr(0x5A5A5A5A0000);
				System.Collections.Generic.List<object> list = System.Runtime.CompilerServices.Unsafe.As<IntPtr, System.Collections.Generic.List<object>>(ref nowhere);
				list.Add(null);
				Console.WriteLine("[mobile] access violation test: no fault");
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] access violation test: caught " + e.GetType().FullName);
			}
		}

		/// <summary>
		/// mobile.txt noReturnTest=1: the crash of a tester's HONOR (2026-11-03, a SIGTRAP in compiled code, twice). A method
		/// compiled with optimisation calls one whose code only throws; the JIT takes that one for a call that never returns
		/// and puts a breakpoint after it. A Harmony prefix then makes it return, and the breakpoint ends the process. For
		/// the crash report: the runs after such a crash list the compiled methods (host.c), and the report of the next
		/// one names the method (here Entry.CallsFail).
		/// </summary>
		private static void NoReturnTest()
		{
			if (Settings.Get("noReturnTest", 0) != 1)
			{
				return;
			}
			Console.WriteLine("[mobile] no-return test: " + CallsFail("", new[] { 1, 2 }, 1));
			new Harmony("port17.test.noreturn").Patch(AccessTools.Method(typeof(Entry), nameof(Fail)), prefix: new HarmonyMethod(typeof(Entry), nameof(SkipFail)));
			Console.WriteLine("[mobile] no-return test: Fail returns now; the next call ends the process at the breakpoint after it");
			Console.Out.Flush();
			Console.WriteLine("[mobile] no-return test: " + CallsFail("x", new[] { 1, 2 }, 1) + ", no breakpoint (the JIT did not take Fail for a call that never returns)");
		}

		private static void Fail(string why)
		{
			throw new InvalidOperationException(why);
		}

		[System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining | System.Runtime.CompilerServices.MethodImplOptions.AggressiveOptimization)]
		private static int CallsFail(string why, int[] values, int index)
		{
			if (why.Length > 0)
			{
				Fail(why);
			}
			return values[index];
		}

		private static bool SkipFail()
		{
			return false;
		}

		/// <summary>
		/// mobile.txt stackTest=1: on a thread started without a size, as LongEventHandler starts the loading thread, a
		/// recursion 4 MB deep (1 KB a frame); the log says how deep it went. Bionic's 1 MB ended the process here before
		/// host.c gave such threads 16 MB (DOTNET_Thread_DefaultStackSize). stackTest=2 recurses until the stack runs out,
		/// for the crash report (exit.txt "its stack", stderr-1.txt's "Stack overflow" lines in summary.txt).
		/// </summary>
		private static void StackTest()
		{
			int mode = Settings.Get("stackTest", 0);
			if (mode != 1 && mode != 2)
			{
				return;
			}
			int depth = 0;
			var thread = new System.Threading.Thread(() => depth = Recurse(mode == 1 ? 4096 : int.MaxValue));
			thread.Start();
			thread.Join();
			Console.WriteLine("[mobile] stack test: a new thread went " + depth + " KB deep");
		}

		private static unsafe int Recurse(int left)
		{
			byte* frame = stackalloc byte[1000];
			frame[0] = (byte)left;
			return left <= 1 ? frame[0] & 1 : 1 + Recurse(left - 1) + (frame[999] & 0);
		}

		/// <summary>
		/// mobile.txt corelibTest=1: the WaylithClr switches the phone's CoreLib has as Ludeon's (patch/Patch.cs
		/// AddLudeonSwitches) and MonoMod's instruction cache flush, each against what the PC gives. One line each in the
		/// log, "ok" or what came instead.
		/// </summary>
		private static void CoreLibTest()
		{
			if (Settings.Get("corelibTest", 0) != 1)
			{
				return;
			}
			var inv = System.Globalization.CultureInfo.InvariantCulture;
			void Line(string what, Func<string> got, string want)
			{
				string result;
				try
				{
					result = got();
				}
				catch (Exception e)
				{
					result = e.GetType().Name + ": " + e.Message;
				}
				Console.WriteLine("[mobile] corelib test: " + what + " -> " + result + (result == want ? " ok" : " (the PC: " + want + ")"));
			}
			float f = (float)Math.PI;
			double d = 0.1;
			d += 0.2;
			Line("((float)Math.PI).ToString()", () => f.ToString(inv), "3.141593");
			Line("Math.PI.ToString()", () => Math.PI.ToString(inv), "3.14159265358979");
			Line("(0.1 + 0.2).ToString()", () => d.ToString(inv), "0.3");
			Line("(0.1 + 0.2).ToString(\"G\")", () => d.ToString("G", inv), "0.3");
			Line("interpolated 0.1 + 0.2", () => FormattableString.Invariant($"{d}"), "0.3");
			Line("(0.1 + 0.2).ToString(\"R\")", () => d.ToString("R", inv), "0.30000000000000004");
			Line("DynamicMethod public static hidebysig", () =>
			{
				var method = new System.Reflection.Emit.DynamicMethod("probe", System.Reflection.MethodAttributes.Public | System.Reflection.MethodAttributes.Static | System.Reflection.MethodAttributes.HideBySig, System.Reflection.CallingConventions.Standard, typeof(int), Type.EmptyTypes, typeof(Entry), true);
				System.Reflection.Emit.ILGenerator il = method.GetILGenerator();
				il.Emit(System.Reflection.Emit.OpCodes.Ldc_I4, 42);
				il.Emit(System.Reflection.Emit.OpCodes.Ret);
				return ((Func<int>)method.CreateDelegate(typeof(Func<int>)))().ToString(inv);
			}, "42");
			Line("DynamicMethod.DeclaringType", () => new System.Reflection.Emit.DynamicMethod("owner", typeof(void), Type.EmptyTypes, typeof(Entry)).DeclaringType?.FullName ?? "null", typeof(Entry).FullName);
			Line("Assembly.Load(bytes), then the type by name", () =>
			{
				var builder = new System.Reflection.Emit.PersistedAssemblyBuilder(new System.Reflection.AssemblyName("WaylithIsolatedProbe"), typeof(object).Assembly);
				builder.DefineDynamicModule("WaylithIsolatedProbe").DefineType("WaylithIsolatedProbe.Probe", System.Reflection.TypeAttributes.Public | System.Reflection.TypeAttributes.Class).CreateType();
				var bytes = new System.IO.MemoryStream();
				builder.Save(bytes);
				System.Reflection.Assembly loaded = System.Reflection.Assembly.Load(bytes.ToArray());
				Type found = Type.GetType("WaylithIsolatedProbe.Probe, WaylithIsolatedProbe");
				return found == null ? "not found" : found.Assembly == loaded ? "found" : "another assembly";
			}, "found");
			// LaxPrivateFieldNames: Mono's names of the framework's private fields (Humanoid Alien Races' XmlElement.name).
			const System.Reflection.BindingFlags instance = System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Instance;
			Line("XmlElement.GetField(\"name\")", () => typeof(System.Xml.XmlElement).GetField("name", instance)?.Name ?? "null", "_name");
			Line("DynamicMethod.GetField(\"m_returnType\")", () => typeof(System.Reflection.Emit.DynamicMethod).GetField("m_returnType", instance)?.Name ?? "null", "_returnType");
			Line("SignatureHelper.GetField(\"_module\")", () => typeof(System.Reflection.Emit.SignatureHelper).GetField("_module", instance)?.Name ?? "null", "null");
			// AllowInitOnlyStaticWrites: static readonly fields of the framework written back with their own values, where
			// CoreLib checks (a write after a read) and where libcoreclr.so does (a field's first write; a struct's).
			Line("DBNull.Value written back after a read", () =>
			{
				System.Reflection.FieldInfo field = typeof(DBNull).GetField("Value");
				field.SetValue(null, field.GetValue(null));
				return "written";
			}, "written");
			Line("Missing.Value written back", () =>
			{
				object value = System.Reflection.Missing.Value;
				typeof(System.Reflection.Missing).GetField("Value").SetValue(null, value);
				return "written";
			}, "written");
			Line("TimeSpan.Zero written back", () =>
			{
				typeof(TimeSpan).GetField("Zero").SetValue(null, TimeSpan.Zero);
				return "written";
			}, "written");
			// MonoMod flushes the instruction cache after it writes code, as on Windows: the game folder's 0Harmony.dll calls
			// mm_clear_cache of the APK's libmonomodc.so (patch/Patch.cs FlushAfterPatchData). PatchData goes on without a
			// word when either half is older, so this line is where that shows.
			Line("MonoMod's instruction cache flush (mm_clear_cache)", () =>
			{
				System.Reflection.MethodInfo clearCache = typeof(Harmony).Assembly.GetType("MonoMod.Core.Interop.Unix")?.GetMethod("ClearCache");
				if (clearCache == null)
				{
					return "not in 0Harmony.dll";
				}
				// Over compiled code, as PatchData does after a detour's jump.
				IntPtr code = new Action(CoreLibTest).Method.MethodHandle.GetFunctionPointer();
				clearCache.Invoke(null, System.Reflection.BindingFlags.DoNotWrapExceptions, null, new object[] { code, (UIntPtr)16 }, null);
				return "flushed";
			}, "flushed");
		}

		/// <summary>
		/// mobile.txt parityTest=1, with the test mod "port17.paritytest" active (its assemblies built against an older
		/// library and an optional one that is not there): what the PC's runtime does for each, measured there (moved
		/// field, missing optional assembly, newer library reference).
		/// </summary>
		private static void ParityTest()
		{
			if (Settings.Get("parityTest", 0) != 1)
			{
				return;
			}
			foreach (System.Reflection.Assembly assembly in AppDomain.CurrentDomain.GetAssemblies())
			{
				string name = assembly.GetName().Name;
				Type tests = name == "Port17ParityMod" ? assembly.GetType("ParityMod.Tests") : name == "Port17ParityHigh" ? assembly.GetType("ParityHigh.Tests") : null;
				if (tests == null)
				{
					continue;
				}
				foreach (System.Reflection.MethodInfo method in tests.GetMethods(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static))
				{
					string result;
					try
					{
						result = (string)method.Invoke(null, null);
					}
					catch (System.Reflection.TargetInvocationException e)
					{
						result = "escaped: " + e.InnerException.GetType().Name + ": " + e.InnerException.Message;
					}
					Console.WriteLine("[mobile] parity test: " + method.Name + ": " + result);
				}
			}
			bool listed = false;
			foreach (System.Reflection.Assembly assembly in AppDomain.CurrentDomain.GetAssemblies())
			{
				listed |= assembly.GetName().Name == "Port17ParityOptional";
			}
			Console.WriteLine("[mobile] parity test: the missing assembly " + (listed ? "IS listed by GetAssemblies" : "is not listed by GetAssemblies"));
		}

		private static bool clipboardProbeSeen;

		[System.Runtime.InteropServices.DllImport("user32.dll")] private static extern bool OpenClipboard(IntPtr owner);
		[System.Runtime.InteropServices.DllImport("user32.dll")] private static extern bool CloseClipboard();
		[System.Runtime.InteropServices.DllImport("user32.dll")] private static extern IntPtr SetClipboardData(uint format, IntPtr memory);

		/// <summary>
		/// mobile.txt clipboardTest=1: at the main menu the game copies a test text (paste it in another app to see it got
		/// to the phone's clipboard); afterwards, text "port17probe" copied in another app is noticed once (OnFrame). What
		/// else is on the phone's clipboard is never written down.
		/// </summary>
		private static void ClipboardTest(bool menu)
		{
			if (Settings.Get("clipboardTest", 0) != 1 || clipboardProbeSeen)
			{
				return;
			}
			if (menu)
			{
				// Character Editor's way (hooks/WindowsLibraries.cs, host/stubs/user32.c).
				string viaWindows = "Port17 user32 测试 ✓";
				try
				{
					OpenClipboard(IntPtr.Zero);
					SetClipboardData(13, System.Runtime.InteropServices.Marshal.StringToHGlobalUni(viaWindows));
					CloseClipboard();
					Console.WriteLine("[mobile] clipboard test: user32 SetClipboardData " + (UnityEngine.GUIUtility.systemCopyBuffer == viaWindows ? "ok" : "did not arrive"));
				}
				catch (Exception e)
				{
					Console.WriteLine("[mobile] clipboard test: user32 " + e.GetType().Name + ": " + e.Message);
				}
				UnityEngine.GUIUtility.systemCopyBuffer = "Port17 剪贴板测试 ✓ 🚀";
				Console.WriteLine("[mobile] clipboard test: copied the test text; now copy \"port17probe\" in another app and come back");
				return;
			}
			if (frames % 120 == 0 && UnityEngine.GUIUtility.systemCopyBuffer == "port17probe")
			{
				clipboardProbeSeen = true;
				Console.WriteLine("[mobile] clipboard test: the text copied in another app arrived");
			}
		}

		public static void AfterUIRootOnGUI()
		{
			PortHooks.Watch.Beat();
			// The mouse buttons first: the wheel lays its keys round them.
			MouseButtons.OnGui();
			KeyWheel.OnGui();
			HudEditor.OnGui();
			TypingBar.OnGui();
			Counters.OnGui();
			if (!menuTimed && Verse.Current.ProgramState == Verse.ProgramState.Entry && !Verse.LongEventHandler.AnyEventNowOrWaiting)
			{
				// Once: how long the start took, for comparing builds and settings.
				menuTimed = true;
				menuAt = SecondsSinceProcessStart();
				Console.WriteLine("[mobile] main menu " + SecondsSinceProcessStart().ToString("F1", System.Globalization.CultureInfo.InvariantCulture) + " s after the runtime started");
				ConflictTag.SelfTest();
				PortHooks.Watch.MainMenu();
				Console.WriteLine("[mobile] of that: " + WhereTheStartWent());
				Temporaries.Test();
				AccessViolationTest();
				StackTest();
				NoReturnTest();
				CoreLibTest();
				AndroidVideo.Test();
				ParityTest();
				KtxTest.Run();
				PortHooks.MissingAssemblies.Test();
				ContentCheck.Run();
				ClipboardTest(true);
				// mobile.txt stallTest=1: the main thread busy for 15 s, for the watch's stall lines (logs/watch.txt).
				if (Settings.Get("stallTest", 0) == 1)
				{
					var busy = System.Diagnostics.Stopwatch.StartNew();
					while (busy.ElapsedMilliseconds < 15000)
					{
					}
					Console.WriteLine("[mobile] stall test: the main thread was busy for 15 s");
				}
				MemTrim.AtMainMenu();
				PortHooks.JitProfile.AtMainMenu();
				PortHooks.InlineWatch.Report("main menu", Harmony.GetAllPatchedMethods());
				if (AtlasCheck.HasTextureIssues)
				{
					Console.WriteLine("[mobile] texture health: " + AtlasCheck.TextureHealthSummary());
				}
				WriteEngineAudit("main-menu");
			}
			frames++;
			if (menuTimed && !clipboardProbeSeen && frames % 120 == 0)
			{
				ClipboardTest(false);
			}
			if (!playingLogged && Verse.Current.ProgramState == Verse.ProgramState.Playing && !Verse.LongEventHandler.AnyEventNowOrWaiting)
			{
				playingLogged = true;
				double now = SecondsSinceProcessStart();
				Console.WriteLine("[mobile] in a game " + now.ToString("F1", System.Globalization.CultureInfo.InvariantCulture) + " s after the runtime started"
					+ (menuAt > 0 ? ", " + (now - menuAt).ToString("F1", System.Globalization.CultureInfo.InvariantCulture) + " s after the main menu" : ""));
			}
			MemTrim.OnFrame();
			ColdTextures.OnFrame();
			Settings.Flush(false);
			if (frames == 1 || frames == 600)
			{
				Console.WriteLine("[mobile] UIRootOnGUI postfix ran (" + frames + ")");
			}
		}

		private static string EnvVal(string name, string fallbackNote)
		{
			string v = Environment.GetEnvironmentVariable(name);
			return string.IsNullOrEmpty(v) ? ("(未显式覆盖 -> " + fallbackNote + ")") : v;
		}

		private static void WriteEngineAudit(string trigger)
		{
			try
			{
				string logsDir = System.IO.Path.GetFullPath(System.IO.Path.Combine(AppContext.BaseDirectory, "..", "logs"));
				System.IO.Directory.CreateDirectory(logsDir);
				string outFile = System.IO.Path.Combine(logsDir, "engine_audit.txt");

				string gpuName = "?";
				uint vendorId = 0;
				try
				{
					gpuName = Waylith.Graphics.GpuInfo.DeviceName ?? "?";
					vendorId = (uint)Waylith.Graphics.GpuInfo.VendorId;
				}
				catch (Exception)
				{
				}

				string astcNote;
				if (PortHooks.Astc.On)
				{
					astcNote = "ON (ASTC 4x4 硬件压缩已激活; quality=" + Settings.Get("astcQuality", "10")
						+ ", threads=" + Settings.Get("astcThreads", "auto")
						+ ", cacheMB=" + Settings.Get("astcCacheMB", "auto") + ")";
				}
				else if (Settings.Get("astc", "1") == "0")
				{
					astcNote = "OFF (mobile.txt 设置 astc=0)";
				}
				else if (vendorId == 0x5143 || gpuName.IndexOf("Adreno", StringComparison.OrdinalIgnoreCase) >= 0)
				{
					astcNote = "Adreno GPU 原生支持 BC 纹理，无需 ASTC 转码 (astcQuality/astcThreads 不适用)";
				}
				else
				{
					astcNote = "OFF (当前 GPU 不支持或驱动限制，保留 RGBA)";
				}

				string mcjPath = System.IO.Path.GetFullPath(System.IO.Path.Combine(AppContext.BaseDirectory, "..", "jit", "startup.mcj"));
				string mcjState = Settings.Get("multicoreJit", "0") == "1"
					? ("ON (" + (System.IO.File.Exists(mcjPath) ? ((new System.IO.FileInfo(mcjPath).Length >> 10) + " KB") : "首次记录中") + ")")
					: "OFF";

				string vramNote = VramBudget.AuditSummary();

				long rssMb = MemTrim.StatusKb("VmRSS:") >> 10;
				var sb = new System.Text.StringBuilder();
				sb.AppendLine("=== Port17 引擎参数生效自检报告 ===");
				sb.AppendLine("采样时间: " + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " | 触发: " + trigger + " | PID: " + Environment.ProcessId + " | 实时 RSS: " + rssMb + " MB");
				sb.AppendLine();
				sb.AppendLine("[1] CoreCLR 运行时与 JIT (启动期锁定)");
				sb.AppendLine("  DOTNET_TieredPGO           = " + EnvVal("DOTNET_TieredPGO", "CoreCLR 默认开启 (1)"));
				sb.AppendLine("  DOTNET_TC_QuickJitForLoops = " + EnvVal("DOTNET_TC_QuickJitForLoops", "CoreCLR 默认开启 (1)"));
				sb.AppendLine("  DOTNET_GCConserveMemory    = " + EnvVal("DOTNET_GCConserveMemory", "host.c 自动(天玑≤10G设7/≤18G设5, 骁龙≤8G设7/其余0)"));
				sb.AppendLine("  DOTNET_GCgen0size          = " + EnvVal("DOTNET_GCgen0size", "0x2000000 (32M)"));
				sb.AppendLine("  DOTNET_EnableWriteXorExec  = " + EnvVal("DOTNET_EnableWriteXorExecute", "1 (默认 W^X; 天玑/39位内核可设0)"));
				sb.AppendLine("  DOTNET_PerfMapEnabled      = " + EnvVal("DOTNET_PerfMapEnabled", "0 (关闭)"));
				sb.AppendLine("  multicoreJit (startup.mcj) = " + mcjState);
				sb.AppendLine("  inlineWatch (Harmony监测)  = " + (Settings.Get("inlineWatch", "0") == "1" ? "ON (已写启动日志)" : "OFF"));
				sb.AppendLine();
				sb.AppendLine("[2] GPU 与贴图引擎");
				bool isArmMali = vendorId == 0x13B5 || gpuName.IndexOf("Mali", StringComparison.OrdinalIgnoreCase) >= 0 || gpuName.IndexOf("Immortalis", StringComparison.OrdinalIgnoreCase) >= 0;
				string uiChipMode = isArmMali ? "dimensity" : "snapdragon";
				bool uiGuardUnlocked = false;
				bool uiHasUnifiedUnlock = false;
				try
				{
					System.IO.DirectoryInfo parentDir = System.IO.Directory.GetParent(AppContext.BaseDirectory.TrimEnd('/', '\\'));
					if (parentDir != null)
					{
						string uiCfgPath = System.IO.Path.Combine(parentDir.FullName, "port17_ui.txt");
						if (System.IO.File.Exists(uiCfgPath))
						{
							foreach (string rawLine in System.IO.File.ReadAllLines(uiCfgPath))
							{
								string t = rawLine.Trim();
								if (t == "chip_mode=dimensity" || t == "chip_mode=snapdragon")
								{
									uiChipMode = t.Substring("chip_mode=".Length);
								}
								else if (t.StartsWith("chip_guard_unlocked=", StringComparison.Ordinal))
								{
									uiHasUnifiedUnlock = true;
									uiGuardUnlocked = t.EndsWith("=1", StringComparison.Ordinal);
								}
								else if (!uiHasUnifiedUnlock && t.StartsWith("dimensity_guard_unlocked=", StringComparison.Ordinal))
								{
									uiGuardUnlocked = t.EndsWith("=1", StringComparison.Ordinal);
								}
							}
						}
					}
				}
				catch (Exception)
				{
				}
				string chipModeAudit = (uiChipMode == "dimensity" ? "天玑模式" : "骁龙模式") + " (" + (uiGuardUnlocked ? "已解锁" : "防误触已开") + ")";
				sb.AppendLine("  GPU 设备                   = " + gpuName + " (0x" + vendorId.ToString("X4") + ")" + (isArmMali ? " [ARM Mali / 天玑护航已激活]" : ""));
				sb.AppendLine("  芯片模式 (port17_ui.txt)   = " + chipModeAudit);
				sb.AppendLine("  Vulkan 选项 (vulkan.txt)   = " + EnvVal("PORT17_VULKAN", isArmMali ? "默认(Mali自动: pipelinecache=0, barriers=1)" : "默认(pipelinecache=1, barriers=0)"));
				sb.AppendLine("  VRAM 显存预算上限          = " + vramNote);
				sb.AppendLine("  ASTC 硬件贴图编码          = " + astcNote);
				sb.AppendLine("  plainIcons 列表简化图标    = " + PlainIcons.AuditSummary());
				sb.AppendLine("  atlasSeams 接缝防渗色      = " + (AtlasSeams.Enabled ? "ON" : "OFF"));
				sb.AppendLine("  winterShadow 雪地阴影      = " + (WinterShadow.Enabled ? "ON" : "OFF"));
				sb.AppendLine("  AtlasCheck 图集保护与校验  = " + AtlasCheck.AuditSummary());
				sb.AppendLine("  贴图异常监测 (叉叉/遮罩)   = " + AtlasCheck.TextureHealthSummary());
				sb.AppendLine();
				sb.AppendLine("[3] 帧率、CPU 亲和与内存裁剪 (热更新生效)");
				sb.AppendLine("  FrameRate (目标帧率/策略)  = " + FrameRate.Describe());
				sb.AppendLine("  Sched (CPU亲和与ADPF状态)  = " + Sched.Describe());
				sb.AppendLine("  mobilePerformance 手机触控优化 = " + (MobilePerformance.Enabled ? "ON" : "OFF"));
				sb.AppendLine("  showCounters 右下角TPS/FPS = " + (Counters.IsOn ? "ON (实时时钟下方)" : "OFF"));
				sb.AppendLine("  showMemOverlay 内存悬浮窗  = " + (Counters.IsMemOverlayOn ? "ON (顶部居中 RSS/VRAM · DevMode自动避让)" : "OFF"));
				sb.AppendLine("  trimAfterLoad 内存裁剪     = " + MemTrim.AuditSummary());
				sb.AppendLine("  coldTextureMinutes 冷卸载  = " + ColdTextures.AuditSummary());
				sb.AppendLine("  keepTemporaries 临时池上限 = " + (Temporaries.KeepLimit > 0 ? Temporaries.KeepLimit.ToString() : "0 (不限)"));
				sb.AppendLine("  keepAlive 后台前台保活     = " + (Settings.Get("keepAlive", true) ? "ON" : "OFF"));
				sb.AppendLine("  workshopUpdates 工坊更新   = " + (Settings.Get("workshopUpdates", true) ? "ON (由启动器 :workshop 每日检查)" : "OFF"));
				sb.AppendLine();
				sb.AppendLine("[4] 触控、输入与 HUD 布局");
				sb.AppendLine("  compatMode 兼容模式        = " + (Compat.On ? "ON (启动锁定)" : "OFF"));
				sb.AppendLine("  avoidCutout 挖孔避让       = " + (Compat.On ? "随兼容模式停用" : (Cutout.Enabled ? "ON" : "OFF")));
				sb.AppendLine("  GizmoFit 指令栏尺寸        = " + GizmoFit.AuditSummary());
				sb.AppendLine("  inputMode 输入设备模式     = " + InputMode.AuditSummary());
				sb.AppendLine("  tapAssist 容错热区         = " + (TapAssist.Enabled ? "ON" : "OFF") + " (Ready=" + TapAssist.Ready + ")");
				sb.AppendLine("  tapSteady 防手抖           = " + (Touch.SteadyEnabled ? "ON" : "OFF"));
				sb.AppendLine("  listTouch 列表惯性滑动     = " + (Interface.ListTouch ? "ON" : "OFF"));
				sb.AppendLine("  searchFocusOnTap 软键盘    = " + (Interface.SearchOnlyFromTap ? "ON (仅点搜索栏)" : "OFF"));
				sb.AppendLine("  worldConfirm 大地图确认    = " + (WorldConfirm.Enabled ? "ON" : "OFF"));
				sb.AppendLine("  HudScale 独立缩放          = " + (HudScale.Active ? ("ON (rightLink=" + HudScale.RightHudLink + ", backing=" + HudScale.RightHudBacking + ")") : "OFF (compatMode)"));
				sb.AppendLine("  KeyWheel 虚拟按键栏        = " + (KeyWheel.Enabled ? ("ON (mode=" + KeyWheel.Mode + ")") : "OFF"));
				sb.AppendLine("  MouseButtons 虚拟鼠标键    = " + (MouseButtons.Enabled ? "ON" : "OFF"));
				sb.AppendLine("  squadTaps 编组点触         = " + (Squad.Enabled ? "ON" : "OFF"));
				System.IO.File.WriteAllText(outFile, sb.ToString(), new System.Text.UTF8Encoding(false));
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] engine audit write failed: " + e.Message);
			}
		}
	}
}
