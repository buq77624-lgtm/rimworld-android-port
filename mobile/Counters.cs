using System;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Emit;
using HarmonyLib;
using RimWorld;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// Two independent in-game telemetry options (Options -> Interface, under real-time clock, and Launcher Advanced Settings):
	///   1. "showCounters=" (default off): Restores RimWorld's bottom-right TPS & FPS readout ("显示 TPS 和 FPS"),
	///      controlling DebugViewSettings.showTpsCounter / showFpsCounter and replacing them with half-second actual measurements.
	///   2. "showMemOverlay=" (default on): Top-center compact translucent floating pill showing ONLY memory usage
	///      (RSS + GPU VRAM usage/cap), visible on main menu, world map, and colony map without blocking touches.
	/// </summary>
	internal static class Counters
	{
		private static bool on = Settings.Get("showCounters", false);
		private static bool memOverlay = Settings.Get("showMemOverlay", true);
		private static bool rowInserted;
		private static int lastFrame = -1, framesAtStart, ticksAtStart;
		private static float sampleStart = -1f, lastMemAt = -10f, tps, fps;
		private static bool measured;
		private static string memoryText, tpsText, fpsText;
		private static Color memoryColor, tpsColor;
		private static bool memoryChinese, tpsChinese;
		private static float displayedTarget, memoryWidth, memoryScale;
		private static string measuredText;
		private static void InvalidateRates() { tpsText = fpsText = null; }
		private static long rssMb, vramUsedMb, vramBudgetMb, vramCapMb;
		private static int sysMemPct = -1;
		private static bool vramValid;
		private static Texture2D pixelTex;

		public static bool IsOn => on;
		public static bool IsMemOverlayOn => memOverlay;

		public static void Start(Harmony harmony)
		{
			try
			{
				harmony.Patch(AccessTools.Method(typeof(GlobalControlsUtility), nameof(GlobalControlsUtility.DrawTpsCounter)), prefix: new HarmonyMethod(typeof(Counters), nameof(DrawTps)));
				harmony.Patch(AccessTools.Method(typeof(GlobalControlsUtility), nameof(GlobalControlsUtility.DrawFpsCounter)), prefix: new HarmonyMethod(typeof(Counters), nameof(DrawFps)));
				MethodInfo uiOptions = AccessTools.Method(typeof(Dialog_Options), "DoUIOptions");
				harmony.Patch(uiOptions, prefix: new HarmonyMethod(typeof(Counters), nameof(BeforeUIOptions)), transpiler: new HarmonyMethod(typeof(Counters), nameof(RowAfterClock)), postfix: new HarmonyMethod(typeof(Counters), nameof(RowAtEnd)), finalizer: new HarmonyMethod(typeof(Counters), nameof(AfterUIOptions)));
				if (on)
				{
					Show(true);
				}
				Settings.Changed += ReloadFromSettings;
				Console.WriteLine("[mobile] counters: option ready (tps/fps=" + (on ? "on" : "off") + ", memOverlay=" + (memOverlay ? "on" : "off") + ")");
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] counters: not patched: " + e);
			}
		}

		private static void Show(bool show)
		{
			DebugViewSettings.showTpsCounter = show;
			DebugViewSettings.showFpsCounter = show;
			sampleStart = -1f;
			measured = false;
			InvalidateRates();
		}

		/// <summary>Transpiler of Dialog_Options.DoUIOptions: the rows go right after the real-time clock's (after Prefs.ShowRealtimeClock is set).</summary>
		public static IEnumerable<CodeInstruction> RowAfterClock(IEnumerable<CodeInstruction> instructions)
		{
			MethodInfo setClock = AccessTools.PropertySetter(typeof(Prefs), nameof(Prefs.ShowRealtimeClock));
			bool inserted = false;
			foreach (CodeInstruction instruction in instructions)
			{
				yield return instruction;
				if (!inserted && instruction.operand is MethodInfo m && m == setClock)
				{
					inserted = true;
					yield return new CodeInstruction(OpCodes.Ldarg_1);
					yield return new CodeInstruction(OpCodes.Call, AccessTools.Method(typeof(Counters), nameof(OptionRow)));
				}
			}
			rowInserted = inserted;
			if (!inserted)
			{
				Console.WriteLine("[mobile] counters: the clock's row was not found, the option goes at the end of the page");
			}
		}

		private static bool rowsDrawn, failureLogged;

		public static void BeforeUIOptions()
		{
			rowsDrawn = false;
		}

		public static Exception AfterUIOptions(Exception __exception, Listing_Standard listing)
		{
			if (__exception == null)
			{
				return null;
			}
			if (!failureLogged)
			{
				failureLogged = true;
				Log.Error("The interface page of the options threw part way (a mod's patch of Dialog_Options.DoUIOptions); the rest of the page is left out, the port's options are shown after what was drawn: " + __exception);
			}
			if (!rowsDrawn && listing != null)
			{
				GUI.color = Color.white;
				Text.Anchor = TextAnchor.UpperLeft;
				OptionRow(listing);
			}
			return null;
		}

		public static void RowAtEnd(Listing_Standard listing)
		{
			if (!rowInserted)
			{
				OptionRow(listing);
			}
		}

		private static void ReloadFromSettings()
		{
			bool nextOn = Settings.Get("showCounters", false);
			if (nextOn != on)
			{
				on = nextOn;
				Show(on);
			}
			bool nextMem = Settings.Get("showMemOverlay", true);
			if (nextMem != memOverlay)
			{
				memOverlay = nextMem;
				if (memOverlay)
				{
					lastMemAt = -10f;
				}
			}
		}

		public static void OptionRow(Listing_Standard listing)
		{
			rowsDrawn = true;
			try
			{
				Settings.PollExternalChanges(true);
				bool check = on;
				listing.CheckboxLabeled(Texts.Chinese ? "显示 TPS 和 FPS" : "Show TPS and FPS", ref check, Texts.Chinese
					? "在右下角的时间信息里（实时时钟下方）显示：TPS（实际每秒 tick 数 / 当前速度的目标，括号里是平均每 tick 耗时）和 FPS（实际每秒帧数，括号里是平均每帧耗时）。TPS 明显低于目标时显示为黄色。"
					: "Shows in the time readout at the bottom right (under the real-time clock): TPS (the ticks a second that actually run / the target of the speed; in brackets the mean time per tick) and FPS (the frames a second; in brackets the mean time per frame). A TPS clearly below its target is yellow.", 30f, 0.6f);
				if (check != on)
				{
					on = check;
					Settings.Set("showCounters", on ? "1" : "0");
					Show(on);
				}

				bool memCheck = memOverlay;
				listing.CheckboxLabeled(Texts.Chinese ? "显示内存占用悬浮窗 (RSS / VRAM)" : "Show memory overlay (RSS / VRAM)", ref memCheck, Texts.Chinese
					? "在屏幕顶部居中显示紧凑的半透明内存悬浮窗（不挡触控），仅显示实时进程内存（RSS）与 GPU 显存占用/上限（VRAM），方便监控多模组内存压力。"
					: "Shows a compact translucent floating pill at the top center (non-blocking) displaying live process RAM (RSS) and GPU VRAM usage/cap only.", 30f, 0.6f);
				if (memCheck != memOverlay)
				{
					memOverlay = memCheck;
					Settings.Set("showMemOverlay", memOverlay ? "1" : "0");
					if (memOverlay)
					{
						lastMemAt = -10f;
					}
				}

				bool optimize = MobilePerformance.Enabled;
				listing.CheckboxLabeled(Texts.Chinese ? "手机触控优化" : "Mobile control optimization", ref optimize,
					Texts.Chinese ? "复用按键绘制回调，减少空闲视角摇杆计算。异常时可关闭。" :
					"Reuse key drawing callbacks and skip idle camera stick work.", 30f, 0.6f);
				if (optimize != MobilePerformance.Enabled) MobilePerformance.Set(optimize);

				// Touch, or the game's mouse and keyboard handling.
				InputMode.OptionRow(listing);
				// The key wheel's switch, in the same place, and the mouse buttons' after it.
				KeyWheel.OptionRow(listing);
				MouseButtons.OptionRow(listing);
				// Dedicated HUD scale & virtual key layout studio.
				if (listing.ButtonTextLabeledPct(Texts.Chinese ? "布局与界面调控中心" : "Layout & HUD Studio", Texts.Chinese ? "打开调控界面..." : "Open Studio...", 0.6f, TextAnchor.MiddleLeft))
				{
					HudEditor.Open(0, closeOptions: true);
				}
				Compat.OptionRow(listing);
				if (!Compat.On)
				{
					// Whether the interface keeps clear of the camera's hole.
					Cutout.OptionRow(listing);
					// The size of the selection's commands.
					GizmoFit.OptionRows(listing);
				}
				// Steam Workshop moved to Launcher (:workshop service).
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] counters: option not drawn: " + e.Message);
			}
		}

		private static Texture2D PixelTex
		{
			get
			{
				if (pixelTex == null)
				{
					pixelTex = new Texture2D(1, 1, TextureFormat.RGBA32, false);
					pixelTex.hideFlags = HideFlags.HideAndDontSave;
					pixelTex.SetPixel(0, 0, Color.white);
					pixelTex.Apply();
				}
				return pixelTex;
			}
		}

		/// <summary>Once a frame: ticks and frames counted over half a second (for bottom-right TPS/FPS).</summary>
		private static void Measure()
		{
			int frame = Time.frameCount;
			if (frame == lastFrame)
			{
				return;
			}
			lastFrame = frame;
			TickManager tickManager = Find.TickManager;
			if (tickManager == null)
			{
				return;
			}
			float now = Time.realtimeSinceStartup;
			int ticks = tickManager.TicksGame;
			if (sampleStart < 0f || now - sampleStart > 3f || ticks < ticksAtStart)
			{
				sampleStart = now;
				ticksAtStart = ticks;
				framesAtStart = frame;
				measured = false;
				InvalidateRates();
				return;
			}
			float span = now - sampleStart;
			if (span >= 0.5f)
			{
				tps = (ticks - ticksAtStart) / span;
				fps = (frame - framesAtStart) / span;
				measured = true;
				InvalidateRates();
				sampleStart = now;
				ticksAtStart = ticks;
				framesAtStart = frame;
			}
		}

		private static void SampleMemoryIfDue()
		{
			float now = Time.realtimeSinceStartup;
			if (now < lastMemAt || now - lastMemAt >= 1f || memoryChinese != Texts.Chinese)
			{
				lastMemAt = now;
				memoryText = null;
				memoryChinese = Texts.Chinese;
				rssMb = Math.Max(0L, MemTrim.StatusKb("VmRSS:")) >> 10;
				sysMemPct = MemTrim.SystemMemUsedPercent();
				vramValid = VramBudget.TrySampleLive(out vramUsedMb, out vramBudgetMb, out vramCapMb);
				bool zh = memoryChinese;
				int vramPct = (vramValid && vramCapMb > 0 && vramUsedMb > 0)
					? (int)Math.Max(0L, Math.Min(999L, (vramUsedMb * 100L + vramCapMb / 2L) / vramCapMb))
					: -1;

				string ramPart = null;
				if (rssMb > 0)
				{
					ramPart = (zh ? "内存 " : "RAM ")
						+ (sysMemPct >= 0 ? (sysMemPct + "% (" + FormatGb(rssMb) + ")") : (rssMb + "M"));
				}
				string vramPart = null;
				if (vramValid && vramUsedMb > 0)
				{
					vramPart = (zh ? "显存 " : "VRAM ")
						+ (vramCapMb > 0
							? (vramPct + "% (" + FormatGb(vramUsedMb) + "/" + FormatGb(vramCapMb) + ")")
							: (FormatGb(vramUsedMb) + "/" + (zh ? "不限" : "Unl")));
				}

				if (ramPart != null && vramPart != null) memoryText = ramPart + "  |  " + vramPart;
				else if (ramPart != null) memoryText = ramPart;
				else if (vramPart != null) memoryText = vramPart;
				else return;

				memoryColor = Color.white;
				if ((vramPct >= 92) || (sysMemPct >= 92) || (vramValid && vramCapMb <= 0 && vramUsedMb >= 5600))
				{
					memoryColor = new Color(1f, 0.45f, 0.42f);
				}
				else if ((vramPct >= 80) || (sysMemPct >= 82) || (vramValid && vramCapMb <= 0 && vramUsedMb >= 4800))
				{
					memoryColor = new Color(1f, 0.85f, 0.4f);
				}
			}
		}

		private static string FormatGb(long mb)
		{
			return (mb / 1024f).ToString("0.0", System.Globalization.CultureInfo.InvariantCulture) + "G";
		}

		/// <summary>Top-center memory & VRAM load percentage pill drawn on Repaint only (never intercepts touches).</summary>
		public static void OnGui()
		{
			if (!memOverlay || Event.current == null || Event.current.type != EventType.Repaint)
			{
				return;
			}
			try
			{
				SampleMemoryIfDue();
				string text = memoryText;
				if (text == null) return;
				Color textColor = memoryColor;

				GameFont oldFont = Text.Font;
				TextAnchor oldAnchor = Text.Anchor;
				Color oldColor = GUI.color;
				Matrix4x4 oldMatrix = GUI.matrix;
				try
				{
					// Respect RimWorld's UI scale (Prefs.UIScale) so the pill stays crisp and readable on high-DPI phones & tablets.
					float uiScale = Prefs.UIScale > 0.25f ? Prefs.UIScale : 1f;
					GUI.matrix = Matrix4x4.TRS(Vector3.zero, Quaternion.identity, new Vector3(uiScale, uiScale, 1f));
					Text.Font = GameFont.Small;
					float padX = 26f;
					if (measuredText != text || memoryScale != uiScale)
					{
						memoryWidth = Text.CalcSize(text).x;
						memoryScale = uiScale;
						measuredText = text;
					}
					float w = Mathf.Clamp(memoryWidth + padX, 160f, Mathf.Max(200f, UI.screenWidth - 32f));
					float h = 28f;
					float x;
					float y = 4f;
					if (Prefs.DevMode)
					{
						// DevMode toolbar occupies top-center (y=4..28); park pill at top-right (or drop below on ultra-narrow widths)
						x = Mathf.Round(UI.screenWidth - w - 12f);
						float devRightEdge = UI.screenWidth * 0.5f + 155f;
						if (x < devRightEdge)
						{
							x = Mathf.Round((UI.screenWidth - w) * 0.5f);
							y = 34f;
						}
					}
					else
					{
						x = Mathf.Round((UI.screenWidth - w) * 0.5f);
					}
					var bgRect = Cutout.ClearOf(new Rect(x, y, w, h));
					x = bgRect.x;
					y = bgRect.y;
					Texture2D px = PixelTex;
					GUI.color = new Color(0.05f, 0.07f, 0.11f, 0.84f);
					GUI.DrawTexture(bgRect, px);
					GUI.color = new Color(1f, 1f, 1f, 0.24f);
					GUI.DrawTexture(new Rect(x, y, w, 1f), px);
					GUI.DrawTexture(new Rect(x, y + h - 1f, w, 1f), px);
					GUI.DrawTexture(new Rect(x, y, 1f, h), px);
					GUI.DrawTexture(new Rect(x + w - 1f, y, 1f, h), px);
					GUI.color = textColor;
					Text.Anchor = TextAnchor.MiddleCenter;
					Widgets.Label(bgRect, text);
				}
				finally
				{
					GUI.matrix = oldMatrix;
					GUI.color = oldColor;
					Text.Anchor = oldAnchor;
					Text.Font = oldFont;
				}
			}
			catch (Exception)
			{
			}
		}

		/// <summary>Prefix of GlobalControlsUtility.DrawTpsCounter.</summary>
		public static bool DrawTps(float leftX, float width, ref float curBaseY)
		{
			if (!on || Find.TickManager == null)
			{
				return true;
			}
			Measure();
			TickManager tickManager = Find.TickManager;
			float target = 60f * tickManager.TickRateMultiplier;
			// Reformat at the measurement boundary, or immediately on pause/speed/language changes.
			if (tpsText == null || displayedTarget != target || tpsChinese != Texts.Chinese)
			{
				displayedTarget = target;
				tpsChinese = Texts.Chinese;
				tpsColor = Color.white;
				if (target <= 0f)
				{
					tpsText = "TPS: " + (tpsChinese ? "暂停" : "paused");
				}
				else
				{
					tpsText = "TPS: " + (measured ? Mathf.Min(tps, target).ToString("F0") : "-") + " / " + target.ToString("F0") + " (" + tickManager.MeanTickTime.ToString("F1") + "ms)";
					if (measured && tps < target * 0.9f)
					{
						tpsColor = new Color(1f, 0.85f, 0.4f);
					}
				}
			}
			Line(leftX, width, ref curBaseY, tpsText, tpsColor);
			return false;
		}

		/// <summary>Prefix of GlobalControlsUtility.DrawFpsCounter.</summary>
		public static bool DrawFps(float leftX, float width, ref float curBaseY)
		{
			if (!on || Find.TickManager == null)
			{
				return true;
			}
			Measure();
			if (fpsText == null)
			{
				float frameTime = Root.AverageFrameTime;
				float shown = measured ? fps : (frameTime > 0f ? 1000f / frameTime : 0f);
				fpsText = "FPS: " + shown.ToString("F0") + " (" + frameTime.ToString("F1") + "ms)";
			}
			Line(leftX, width, ref curBaseY, fpsText, Color.white);
			return false;
		}

		private static void Line(float leftX, float width, ref float curBaseY, string text, Color color)
		{
			Rect rect = new Rect(leftX, curBaseY - 26f, width - 7f, 26f);
			Text.Anchor = TextAnchor.MiddleRight;
			GUI.color = color;
			Widgets.Label(rect, text);
			GUI.color = Color.white;
			Text.Anchor = TextAnchor.UpperLeft;
			curBaseY -= 26f;
		}
	}
}
