using System;
using System.Globalization;
using System.IO;
using System.Reflection;
using HarmonyLib;
using Waylith.Graphics;
using Waylith.Rendering;

namespace PortMobile
{
	/// <summary>
	/// Ensures Waylith's VRAM budget override (game/vram.txt -> WAYLITH_VRAM_BUDGET_MB) takes real effect
	/// across both TextureResidency's proactive LRU watermarks and GpuMemoryReport / performance HUD.
	///
	/// On Android GPUs without VK_EXT_memory_budget (e.g. Adreno), VMA's vmaGetHeapBudgets fallback returns
	/// ~80% of the raw physical Vulkan heap (e.g. 6553 MB on an 8 GB heap) even when GraphicsDevice passes
	/// PHeapSizeLimit = 4096 MB. Without clamping TryReadHeap's budget against DeviceLocalHeapBytes /
	/// VramLimitBytes, TextureResidency's proactive eviction watermark sits ABOVE the hard VMA limit.
	/// When vram.txt=0 (unlimited), VramLimitBytes is 0 and this class leaves the native heap untouched.
	/// </summary>
	internal static class VramBudget
	{
		private static FieldInfo reportDeviceField;
		private static PropertyInfo vramLimitProp;
		private static PropertyInfo residencyHeapProp;
		private static bool tryReadHeapPatched;
		private static bool tryGetSummaryPatched;
		private static long clampCount;

		internal static long EngineCapBytes
		{
			get
			{
				try
				{
					object dev = reportDeviceField != null ? reportDeviceField.GetValue(null) : null;
					if (dev != null && vramLimitProp != null)
					{
						return (long)vramLimitProp.GetValue(dev);
					}
				}
				catch (Exception)
				{
				}
				return 0L;
			}
		}

		internal static long ResidencyHeapBytes
		{
			get
			{
				try
				{
					if (residencyHeapProp != null)
					{
						return (long)residencyHeapProp.GetValue(null);
					}
				}
				catch (Exception)
				{
				}
				return 0L;
			}
		}

		internal static long EffectiveCapBytes
		{
			get
			{
				long engineCap = EngineCapBytes;
				if (engineCap <= 0L)
				{
					return 0L;
				}
				long heap = ResidencyHeapBytes;
				return (heap > 0L && heap < engineCap) ? heap : engineCap;
			}
		}

		public static void Start(Harmony harmony)
		{
			try
			{
				const BindingFlags any = BindingFlags.Static | BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
				reportDeviceField = typeof(GpuMemoryReport).GetField("_graphicsDevice", any);
				vramLimitProp = typeof(GraphicsDevice).GetProperty("VramLimitBytes", any);
				residencyHeapProp = typeof(TextureResidency).GetProperty("DeviceLocalHeapBytes", any);

				MethodInfo tryReadHeap = typeof(TextureResidency).GetMethod("TryReadHeap", any);
				if (tryReadHeap != null)
				{
					harmony.Patch(tryReadHeap, postfix: new HarmonyMethod(typeof(VramBudget), nameof(AfterTryReadHeap)));
					tryReadHeapPatched = true;
				}

				MethodInfo tryGetSummary = typeof(GpuMemoryReport).GetMethod("TryGetSummary", any);
				if (tryGetSummary != null)
				{
					harmony.Patch(tryGetSummary, postfix: new HarmonyMethod(typeof(VramBudget), nameof(AfterTryGetSummary)));
					tryGetSummaryPatched = true;
				}

				Console.WriteLine("[mobile] vram budget: " + AuditSummary());
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] vram budget hook failed: " + e.Message);
			}
		}

		public static void AfterTryReadHeap(ref bool __result, ref long __2)
		{
			if (!__result || __2 <= 0L)
			{
				return;
			}
			long cap = EffectiveCapBytes;
			if (cap > 0L && __2 > cap)
			{
				__2 = cap;
				clampCount++;
			}
		}

		public static void AfterTryGetSummary(ref bool __result, ref GpuMemorySummary __0)
		{
			if (!__result)
			{
				return;
			}
			long cap = EffectiveCapBytes;
			if (cap > 0L && __0.DeviceLocalBudgetBytes > cap)
			{
				__0 = __0 with { DeviceLocalBudgetBytes = cap };
			}
		}

		internal static bool TrySampleLive(out long usedMb, out long budgetMb, out long capMb)
		{
			usedMb = 0L;
			budgetMb = 0L;
			capMb = EffectiveCapBytes >> 20;
			try
			{
				if (GpuMemoryReport.TryGetSummary(out GpuMemorySummary summary))
				{
					long usedBytes = summary.DeviceLocalDriverUsageBytes > 0L
						? summary.DeviceLocalDriverUsageBytes
						: summary.DeviceLocalVmaAllocationBytes;
					usedMb = usedBytes >> 20;
					budgetMb = summary.DeviceLocalBudgetBytes >> 20;
					return true;
				}
			}
			catch (Exception)
			{
			}
			return false;
		}

		internal static string AuditSummary()
		{
			string vramPath = Path.Combine(AppContext.BaseDirectory, "vram.txt");
			string vramEnv = Environment.GetEnvironmentVariable("WAYLITH_VRAM_BUDGET_MB");
			string cfgPart;
			if (!string.IsNullOrWhiteSpace(vramEnv))
			{
				cfgPart = vramEnv + " MB" + (File.Exists(vramPath) ? " (vram.txt)" : " (自动≤4096MB)");
			}
			else if (File.Exists(vramPath))
			{
				cfgPart = "不限 (vram.txt=0 · 高风险)";
			}
			else
			{
				cfgPart = "未设限制";
			}

			long capMb = EffectiveCapBytes >> 20;
			long heapMb = ResidencyHeapBytes >> 20;
			string enginePart = capMb > 0L
				? ("引擎实锁=" + capMb + "MB")
				: "引擎实锁=不限";
			if (heapMb > 0L)
			{
				enginePart += " · 贴图堆=" + (heapMb / 1024.0).ToString("F2", CultureInfo.InvariantCulture) + "GiB";
			}
			if (TrySampleLive(out long usedMb, out long budgetMb, out _))
			{
				enginePart += " · 实时GPU=" + usedMb + "/" + budgetMb + "MB";
			}
			if (tryReadHeapPatched)
			{
				enginePart += capMb > 0L
					? (" · 水位纠偏=已激活(" + clampCount + ")")
					: " · 水位纠偏=放行(不限)";
			}
			return cfgPart + " | " + enginePart + (tryGetSummaryPatched ? "" : " [summary未挂接]");
		}
	}
}
