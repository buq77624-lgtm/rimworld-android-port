using System;
using System.Collections.Generic;
using System.Globalization;
using System.Reflection;
using System.Reflection.Emit;
using HarmonyLib;
using RimWorld;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// Independent scaling for RimWorld's vanilla HUD regions without removing or replacing any vanilla buttons:
	///   - Bottom-right GlobalControls (TimeControls + PlaySettings, optionally unlinked from Date/Weather/Letters/Alerts)
	///     plus an optional dark gradient backing plate so enlarged translucent icons remain legible over bright terrain.
	///   - Bottom main button bar height (maintaining unstretched crisp text via transpiler when possible, matrix fallback otherwise).
	///   - Top-left ResourceReadout.
	///   - Bottom-left MainTabWindow_Inspect + its InspectPaneUtility tabs (plus synced selection gizmos in GizmoFit).
	///   - Top-right LearningReadout ("教学助手").
	/// All values persist in mobile.txt and can be adjusted live in-game from Dialog_HudAndKeys.
	/// </summary>
	internal static class HudScale
	{
		internal const float VanillaBarHeight = 35f;

		private static bool started;
		private static bool barTranspiled;
		private static float lastInspectWidth = 432f;
		private static float lastInspectHeight = 165f;
		private static int inspectSeenFrame = -1;

		// Persisted HUD scales (defaults match the approved preset).
		private static bool rightHudLink = Settings.Get("rightHudLink", true);
		private static float rightHudScale = ReadFloat("rightHudScale", 1.85f, 1.00f, 2.40f);
		private static float rightHudInfoScale = ReadFloat("rightHudInfoScale", 1.85f, 1.00f, 2.20f);
		private static bool rightHudBacking = Settings.Get("rightHudBacking", true);
		private static float mainBarScale = ReadFloat("mainBarScale", 1.40f, 1.00f, 1.80f);
		private static float resourceScale = ReadFloat("resourceScale", 1.67f, 1.00f, 1.80f);
		private static float resourceHeightFrac = ReadFloat("resourceHeightFrac", 0.65f, 0.30f, 0.92f);
		private static float resourceWidthScale = ReadFloat("resourceWidthScale", 1.00f, 1.00f, 3.50f);
		private static float bottomLeftScale = ReadFloat("bottomLeftScale", 1.20f, 0.75f, 1.50f);
		private static float learningHelperScale = ReadFloat("learningHelperScale", 1.00f, 0.80f, 1.40f);

		private static bool inRightColumn;
		private static Matrix4x4 rightBaseMatrix;
		private static int inInspectExtraDepth;
		private static bool inInspectTabsMatrix;
		private static Matrix4x4 inspectTabsBaseMatrix;
		private static float lastRightTopY = -1f;
		private static Texture2D backingTex;

		private static readonly FieldInfo resScrollField = AccessTools.Field(typeof(ResourceReadout), "scrollPosition");
		private static readonly FieldInfo resLastHeightField = AccessTools.Field(typeof(ResourceReadout), "lastDrawnHeight");

		public struct MatrixState
		{
			public bool active;
			public Matrix4x4 matrix;
		}

		public struct RightState
		{
			public bool scaled;
			public bool savedInColumn;
			public Matrix4x4 savedBaseMatrix;
			public Matrix4x4 savedMatrix;
		}

		public struct WindowState
		{
			public bool inspectScaled;
			public bool barShifted;
			public Matrix4x4 matrix;
		}

		public static bool Active => started && !Compat.On;
		public static bool RightHudLink => rightHudLink;
		public static float RightHudScale => rightHudScale;
		public static float RightHudInfoScale => rightHudInfoScale;
		public static float EffectiveRightInfoScale => rightHudLink ? rightHudScale : rightHudInfoScale;
		public static float MaxRightScale => Mathf.Max(rightHudScale, EffectiveRightInfoScale);
		public static bool RightHudBacking => rightHudBacking;
		public static float MainBarScale => mainBarScale;
		public static float ResourceScale => resourceScale;
		public static float ResourceHeightFrac => resourceHeightFrac;
		public static float ResourceWidthScale => resourceWidthScale;
		public static float BottomLeftScale => bottomLeftScale;
		public static float LearningHelperScale => learningHelperScale;

		/// <summary>Height of the bottom main menu bar in logical UI units (35 when unscaled).</summary>
		public static float BottomBarHeight => Active ? Mathf.Round(VanillaBarHeight * mainBarScale) : VanillaBarHeight;

		public static float BottomBarDrawHeight => BottomBarHeight + 1f;

		public static int BottomBarHeightInt => Mathf.RoundToInt(BottomBarHeight);

		public static float BottomBarExtra => BottomBarHeight - VanillaBarHeight;

		public static float ResourceCategorizedWidth => Mathf.Min(124f * resourceWidthScale, (UI.screenWidth * 0.55f) / Mathf.Max(0.5f, resourceScale));

		public static float ResourceSimpleWidth => Mathf.Min(110f * resourceWidthScale, (UI.screenWidth * 0.55f) / Mathf.Max(0.5f, resourceScale));

		public static float ResourceBottomSubtract
		{
			get
			{
				float scale = Mathf.Max(0.5f, resourceScale);
				float maxScreenH = Mathf.Max(90f, UI.screenHeight - BottomBarHeight - 6f);
				// When the bottom-left inspect pane is open, keep the top-left resource list above its tab strip so high-scale
				// resource lists never overlap the inspect pane or its tabs.
				if (inspectSeenFrame >= 0 && Time.frameCount - inspectSeenFrame <= 2)
				{
					float inspectFootprint = (lastInspectHeight + 34f) * bottomLeftScale + 6f;
					float aboveInspect = UI.screenHeight - BottomBarHeight - inspectFootprint;
					if (aboveInspect >= 90f && aboveInspect < maxScreenH)
					{
						maxScreenH = aboveInspect;
					}
				}
				float targetScreenH = Mathf.Clamp(UI.screenHeight * resourceHeightFrac, 80f, maxScreenH);
				float localH = Mathf.Max(60f, (targetScreenH - 7f * scale) / scale);
				return (UI.screenHeight - 7f) - localH;
			}
		}

		/// <summary>Right-hand reserve needed by scaled PlaySettings/TimeControls so selection gizmos wrap cleanly.</summary>
		public static float RightColumnReserve => Active ? Mathf.Max(200f * rightHudScale, 160f * EffectiveRightInfoScale) + 6f : 147f;

		public static bool ScalesInspectPane => Active && (Mathf.Abs(bottomLeftScale - 1f) > 0.001f || BottomBarExtra > 0.5f);

		/// <summary>Maps an unscaled Y coordinate in MainTabWindow_Inspect/DoTabs space to its actual on-screen UI Y.</summary>
		internal static float MapInspectYToScreen(float unscaledY)
		{
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			return dstY - (srcY - unscaledY) * bottomLeftScale;
		}

		/// <summary>Extra horizontal room claimed by a scaled MainTabWindow_Inspect (> 100%) on this frame.</summary>
		public static float InspectExtraWidth
		{
			get
			{
				if (!Active || bottomLeftScale <= 1.001f)
				{
					return 0f;
				}
				return lastInspectWidth * (bottomLeftScale - 1f);
			}
		}

		private static void ReloadFromSettings()
		{
			rightHudLink = Settings.Get("rightHudLink", true);
			rightHudBacking = Settings.Get("rightHudBacking", true);
		}

		public static void Start(Harmony harmony)
		{
			if (started)
			{
				return;
			}
			started = true;
			Settings.Changed += ReloadFromSettings;
			try
			{
				MethodInfo doButtons = AccessTools.Method(typeof(MainButtonsRoot), "DoButtons");
				if (doButtons != null)
				{
					harmony.Patch(doButtons,
						prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeMainButtons)),
						finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)),
						transpiler: new HarmonyMethod(typeof(HudScale), nameof(TranspileMainButtons)));
				}

				harmony.Patch(AccessTools.Method(typeof(Window), nameof(Window.WindowOnGUI)),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeWindow)) { priority = Priority.High },
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterWindow)) { priority = Priority.Low });

				MethodInfo getWindowAt = AccessTools.Method(typeof(WindowStack), nameof(WindowStack.GetWindowAt), new[] { typeof(Vector2) });
				if (getWindowAt != null)
				{
					harmony.Patch(getWindowAt, postfix: new HarmonyMethod(typeof(HudScale), nameof(AfterGetWindowAt)));
				}

				harmony.Patch(AccessTools.Method(typeof(MainTabWindow_Inspect), nameof(MainTabWindow_Inspect.ExtraOnGUI)),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeInspectExtra)),
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterInspectExtra)));
				harmony.Patch(AccessTools.Method(typeof(InspectPaneUtility), "DoTabs"),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeInspectTabs)) { priority = Priority.Low },
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterInspectTabs)) { priority = Priority.High });
				MethodInfo tabRectGetter = AccessTools.PropertyGetter(typeof(InspectTabBase), "TabRect");
				if (tabRectGetter != null)
				{
					harmony.Patch(tabRectGetter, postfix: new HarmonyMethod(typeof(HudScale), nameof(AfterTabRect)));
				}
				MethodInfo doTabGui = AccessTools.Method(typeof(InspectTabBase), nameof(InspectTabBase.DoTabGUI));
				if (doTabGui != null)
				{
					harmony.Patch(doTabGui,
						prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeDoTabGUI)),
						finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)));
				}

				harmony.Patch(AccessTools.Method(typeof(MouseoverReadout), nameof(MouseoverReadout.MouseoverReadoutOnGUI)),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeMouseoverReadout)) { priority = Priority.Low },
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)) { priority = Priority.High });

				var rightPre = new HarmonyMethod(typeof(HudScale), nameof(BeforeRightColumn)) { priority = Priority.Low };
				var rightFin = new HarmonyMethod(typeof(HudScale), nameof(AfterRightColumn)) { priority = Priority.High };
				harmony.Patch(AccessTools.Method(typeof(GlobalControls), nameof(GlobalControls.GlobalControlsOnGUI)), prefix: rightPre, finalizer: rightFin);
				harmony.Patch(AccessTools.Method(typeof(RimWorld.Planet.WorldGlobalControls), nameof(RimWorld.Planet.WorldGlobalControls.WorldGlobalControlsOnGUI)), prefix: rightPre, finalizer: rightFin);

				harmony.Patch(AccessTools.Method(typeof(AlertsReadout), nameof(AlertsReadout.AlertsReadoutOnGUI)),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeAlerts)) { priority = Priority.Low },
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)) { priority = Priority.High });

				harmony.Patch(AccessTools.Method(typeof(GlobalControlsUtility), nameof(GlobalControlsUtility.DoTimespeedControls)),
					postfix: new HarmonyMethod(typeof(HudScale), nameof(AfterTimespeedControls)) { priority = Priority.Last });

				harmony.Patch(AccessTools.Method(typeof(ResourceReadout), nameof(ResourceReadout.ResourceReadoutOnGUI)),
					prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeResourceReadout)) { priority = Priority.Low },
					finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)) { priority = Priority.High },
					transpiler: new HarmonyMethod(typeof(HudScale), nameof(TranspileResourceReadout)));

				MethodInfo doSimple = AccessTools.Method(typeof(ResourceReadout), "DoReadoutSimple", new[] { typeof(Rect), typeof(float) });
				if (doSimple != null)
				{
					harmony.Patch(doSimple, prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeDoReadoutSimple)));
				}

				Type learningType = AccessTools.TypeByName("RimWorld.LearningReadout") ?? AccessTools.TypeByName("Verse.LearningReadout");
				MethodInfo learningMethod = learningType != null ? AccessTools.Method(learningType, "LearningReadoutOnGUI") : null;
				if (learningMethod != null)
				{
					harmony.Patch(learningMethod,
						prefix: new HarmonyMethod(typeof(HudScale), nameof(BeforeLearningReadout)) { priority = Priority.Low },
						finalizer: new HarmonyMethod(typeof(HudScale), nameof(AfterSimpleMatrix)) { priority = Priority.High });
				}

				Console.WriteLine("[mobile] hud scale ready: br=" + P(rightHudScale) + "/" + P(EffectiveRightInfoScale) + ", bar=" + P(mainBarScale) + (barTranspiled ? " (crisp)" : " (matrix)") + ", res=" + P(resourceScale) + " (w=" + P(resourceWidthScale) + ",h=" + P(resourceHeightFrac) + "), bl=" + P(bottomLeftScale) + ", tr=" + P(learningHelperScale));
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] hud scale not fully installed: " + e);
			}
		}

		private static string P(float s) => Mathf.RoundToInt(s * 100f) + "%";

		private static float ReadFloat(string key, float fallback, float min, float max)
		{
			string text = Settings.Get(key, null);
			return text != null && float.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out float value)
				? Mathf.Clamp(value, min, max)
				: fallback;
		}

		private static void SaveFloat(string key, float value)
		{
			Settings.Set(key, value.ToString("F2", CultureInfo.InvariantCulture));
		}

		// ---- Live settings setters ----

		public static void SetRightHudLink(bool value)
		{
			rightHudLink = value;
			Settings.Set("rightHudLink", value ? "1" : "0");
		}

		public static void SetRightHudScale(float value)
		{
			rightHudScale = Mathf.Clamp(value, 1.00f, 2.40f);
			SaveFloat("rightHudScale", rightHudScale);
			if (rightHudLink)
			{
				rightHudInfoScale = Mathf.Clamp(rightHudScale, 1.00f, 2.20f);
				SaveFloat("rightHudInfoScale", rightHudInfoScale);
			}
		}

		public static void SetRightHudInfoScale(float value)
		{
			rightHudInfoScale = Mathf.Clamp(value, 1.00f, 2.20f);
			SaveFloat("rightHudInfoScale", rightHudInfoScale);
		}

		public static void SetRightHudBacking(bool value)
		{
			rightHudBacking = value;
			Settings.Set("rightHudBacking", value ? "1" : "0");
		}

		public static void SetMainBarScale(float value)
		{
			mainBarScale = Mathf.Clamp(value, 1.00f, 1.80f);
			SaveFloat("mainBarScale", mainBarScale);
		}

		public static void SetResourceScale(float value)
		{
			resourceScale = Mathf.Clamp(value, 1.00f, 1.80f);
			SaveFloat("resourceScale", resourceScale);
		}

		public static void SetResourceHeightFrac(float value)
		{
			resourceHeightFrac = Mathf.Clamp(value, 0.30f, 0.92f);
			SaveFloat("resourceHeightFrac", resourceHeightFrac);
		}

		public static void SetResourceWidthScale(float value)
		{
			resourceWidthScale = Mathf.Clamp(value, 1.00f, 3.50f);
			SaveFloat("resourceWidthScale", resourceWidthScale);
		}

		public static void SetBottomLeftScale(float value)
		{
			bottomLeftScale = Mathf.Clamp(value, 0.75f, 1.50f);
			SaveFloat("bottomLeftScale", bottomLeftScale);
		}

		public static void SetLearningHelperScale(float value)
		{
			learningHelperScale = Mathf.Clamp(value, 0.80f, 1.40f);
			SaveFloat("learningHelperScale", learningHelperScale);
		}

		public static void ApplyRecommendedPreset()
		{
			SetRightHudLink(true);
			SetRightHudScale(1.85f);
			SetRightHudInfoScale(1.85f);
			SetRightHudBacking(true);
			SetMainBarScale(1.40f);
			SetResourceScale(1.67f);
			SetResourceHeightFrac(0.68f);
			SetResourceWidthScale(1.00f);
			SetBottomLeftScale(1.20f);
			SetLearningHelperScale(1.00f);
		}

		public static void ApplyComfortPreset()
		{
			SetRightHudLink(false);
			SetRightHudScale(1.65f);
			SetRightHudInfoScale(1.35f);
			SetRightHudBacking(true);
			SetMainBarScale(1.35f);
			SetResourceScale(1.20f);
			SetResourceHeightFrac(0.65f);
			SetResourceWidthScale(1.00f);
			SetBottomLeftScale(1.00f);
			SetLearningHelperScale(1.00f);
		}

		public static void ResetVanilla()
		{
			SetRightHudLink(true);
			SetRightHudScale(1.00f);
			SetRightHudInfoScale(1.00f);
			SetRightHudBacking(false);
			SetMainBarScale(1.00f);
			SetResourceScale(1.00f);
			SetResourceHeightFrac(0.65f);
			SetResourceWidthScale(1.00f);
			SetBottomLeftScale(1.00f);
			SetLearningHelperScale(1.00f);
		}

		internal struct HudZoneRect
		{
			public string Id;
			public string LabelCn;
			public string LabelEn;
			public float Scale;
			public Rect Rect;
			public Color Color;
		}

		/// <summary>Computes approximate live UI-unit bounding rects for all 6 vanilla HUD regions (for visual guides and overlap checks).</summary>
		internal static void GetVisualZoneRects(List<HudZoneRect> zones)
		{
			zones.Clear();
			float w = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
			float h = UI.screenHeight > 0 ? UI.screenHeight : 576f;
			float barH = BottomBarHeight;
			float brCtrlW = 200f * rightHudScale;
			float brCtrlH = 122f * rightHudScale;
			float infoS = EffectiveRightInfoScale;
			float brInfoW = 200f * infoS;
			float rawInfoH = lastRightTopY > 0f ? Mathf.Clamp((h - VanillaBarHeight - lastRightTopY) - 122f, 90f, 240f) : 145f;
			float brInfoH = rawInfoH * infoS;
			float insW = Mathf.Max(280f, lastInspectWidth) * bottomLeftScale;
			float insH = 165f * bottomLeftScale;
			float resW = Mathf.Min((Prefs.ResourceReadoutCategorized ? 124f : 110f) * resourceWidthScale * resourceScale, w * 0.55f);
			float resH = Mathf.Clamp(h * resourceHeightFrac, 80f, Mathf.Max(80f, h - barH - 4f));

			zones.Add(new HudZoneRect
			{
				Id = "bar",
				LabelCn = "底栏",
				LabelEn = "Bar",
				Scale = mainBarScale,
				Rect = new Rect(0f, h - barH, w, barH),
				Color = new Color(0.96f, 0.68f, 0.18f, 1f)
			});
			zones.Add(new HudZoneRect
			{
				Id = "brCtrl",
				LabelCn = "右下按钮",
				LabelEn = "BR Ctrl",
				Scale = rightHudScale,
				Rect = new Rect(w - brCtrlW, h - barH - brCtrlH, brCtrlW, brCtrlH),
				Color = new Color(1f, 0.80f, 0.22f, 1f)
			});
			zones.Add(new HudZoneRect
			{
				Id = "brInfo",
				LabelCn = "右下信息",
				LabelEn = "BR Info",
				Scale = infoS,
				Rect = new Rect(w - brInfoW, Mathf.Max(0f, h - barH - brCtrlH - brInfoH), brInfoW, brInfoH),
				Color = new Color(0.98f, 0.56f, 0.24f, 1f)
			});
			zones.Add(new HudZoneRect
			{
				Id = "res",
				LabelCn = "左上资源",
				LabelEn = "Res",
				Scale = resourceScale,
				Rect = new Rect(0f, 0f, resW, resH),
				Color = new Color(0.25f, 0.76f, 0.98f, 1f)
			});
			zones.Add(new HudZoneRect
			{
				Id = "bl",
				LabelCn = "左下信息",
				LabelEn = "BL Info",
				Scale = bottomLeftScale,
				Rect = new Rect(0f, Mathf.Max(0f, h - barH - insH), insW, insH),
				Color = new Color(0.24f, 0.84f, 0.56f, 1f)
			});
			zones.Add(new HudZoneRect
			{
				Id = "tr",
				LabelCn = "右上教学",
				LabelEn = "TR Help",
				Scale = learningHelperScale,
				Rect = new Rect(w - 220f * learningHelperScale, 0f, 220f * learningHelperScale, 110f * learningHelperScale),
				Color = new Color(0.68f, 0.54f, 0.98f, 1f)
			});
		}

		// ---- Matrix helpers ----

		internal static Matrix4x4 AnchorMatrix(float srcX, float srcY, float dstX, float dstY, float scale)
		{
			return AnchorMatrix(srcX, srcY, dstX, dstY, scale, scale);
		}

		internal static Matrix4x4 AnchorMatrix(float srcX, float srcY, float dstX, float dstY, float sx, float sy)
		{
			return Matrix4x4.TRS(new Vector3(dstX - sx * srcX, dstY - sy * srcY, 0f), Quaternion.identity, new Vector3(sx, sy, 1f));
		}

		// ---- Bottom main bar ----

		public static IEnumerable<CodeInstruction> TranspileMainButtons(IEnumerable<CodeInstruction> instructions)
		{
			var original = new List<CodeInstruction>(instructions);
			var list = new List<CodeInstruction>(original.Count);
			for (int i = 0; i < original.Count; i++)
			{
				list.Add(new CodeInstruction(original[i]));
			}
			int yHits = 0, hHits = 0;
			FieldInfo screenHeight = AccessTools.Field(typeof(UI), nameof(UI.screenHeight));
			MethodInfo barDrawHeight = AccessTools.PropertyGetter(typeof(HudScale), nameof(BottomBarDrawHeight));
			MethodInfo barHeightInt = AccessTools.PropertyGetter(typeof(HudScale), nameof(BottomBarHeightInt));

			for (int i = 0; i < list.Count; i++)
			{
				CodeInstruction ins = list[i];
				bool nearScreenHeight = i > 0 && (
					(list[i - 1].opcode == OpCodes.Ldsfld && Equals(list[i - 1].operand, screenHeight)) ||
					(i > 1 && list[i - 2].opcode == OpCodes.Ldsfld && Equals(list[i - 2].operand, screenHeight) && list[i - 1].opcode == OpCodes.Conv_R4));
				bool isSubNext = i + 1 < list.Count && list[i + 1].opcode == OpCodes.Sub;

				if (ins.opcode == OpCodes.Ldc_R4 && ins.operand is float fv && (Mathf.Abs(fv - 36f) < 0.01f || Mathf.Abs(fv - VanillaBarHeight) < 0.01f))
				{
					ins.opcode = OpCodes.Call;
					ins.operand = barDrawHeight;
					hHits++;
				}
				else if (nearScreenHeight && isSubNext && ((ins.opcode == OpCodes.Ldc_I4_S && ins.operand is sbyte sb && sb == 35) || (ins.opcode == OpCodes.Ldc_I4 && ins.operand is int iv && iv == 35)))
				{
					ins.opcode = OpCodes.Call;
					ins.operand = barHeightInt;
					yHits++;
				}
			}

			barTranspiled = yHits >= 1 && hHits >= 1;
			if (!barTranspiled)
			{
				Console.WriteLine("[mobile] hud scale: MainButtonsRoot.DoButtons pattern changed (y=" + yHits + ",h=" + hHits + "); using matrix fallback");
				return original;
			}
			return list;
		}

		public static void BeforeMainButtons(out MatrixState __state)
		{
			__state = default(MatrixState);
			if (!barTranspiled && mainBarScale > 1.001f)
			{
				__state.active = true;
				__state.matrix = GUI.matrix;
				GUI.matrix = __state.matrix * AnchorMatrix(0f, UI.screenHeight, 0f, UI.screenHeight, 1f, mainBarScale);
			}
		}

		public static void AfterSimpleMatrix(MatrixState __state)
		{
			if (__state.active)
			{
				GUI.matrix = __state.matrix;
			}
		}

		// ---- Bottom-right GlobalControls + Alerts ----

		public static void BeforeRightColumn(out RightState __state)
		{
			bool needScale = Mathf.Abs(rightHudScale - 1f) > 0.001f || Mathf.Abs(EffectiveRightInfoScale - 1f) > 0.001f || BottomBarExtra > 0.5f;
			__state = new RightState
			{
				scaled = needScale,
				savedInColumn = inRightColumn,
				savedBaseMatrix = rightBaseMatrix,
				savedMatrix = GUI.matrix
			};
			if (!needScale)
			{
				return;
			}
			inRightColumn = true;
			rightBaseMatrix = __state.savedMatrix;
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			GUI.matrix = rightBaseMatrix * AnchorMatrix(UI.screenWidth, srcY, UI.screenWidth, dstY, rightHudScale);
			DrawRightBackingPlate(srcY);
		}

		public static void AfterRightColumn(RightState __state)
		{
			if (!__state.scaled)
			{
				return;
			}
			GUI.matrix = __state.savedMatrix;
			inRightColumn = __state.savedInColumn;
			rightBaseMatrix = __state.savedBaseMatrix;
			try
			{
				if (Find.LetterStack != null)
				{
					lastRightTopY = Mathf.Clamp(Find.LetterStack.LastTopY, UI.screenHeight * 0.15f, UI.screenHeight - VanillaBarHeight - 90f);
				}
			}
			catch (Exception)
			{
			}
		}

		/// <summary>When rightHudLink=false, switch from control scale (PlaySettings + TimeControls) to info scale seamlessly.</summary>
		public static void AfterTimespeedControls(ref float curBaseY)
		{
			if (!inRightColumn || rightHudLink)
			{
				return;
			}
			float infoScale = EffectiveRightInfoScale;
			if (Mathf.Abs(infoScale - rightHudScale) <= 0.001f)
			{
				return;
			}
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			float ctrlHeight = srcY - curBaseY;
			curBaseY = srcY - ctrlHeight * (rightHudScale / infoScale);
			GUI.matrix = rightBaseMatrix * AnchorMatrix(UI.screenWidth, srcY, UI.screenWidth, dstY, infoScale);
		}

		public static void BeforeAlerts(out MatrixState __state)
		{
			__state = default(MatrixState);
			float s = EffectiveRightInfoScale;
			if (Mathf.Abs(s - 1f) <= 0.001f && BottomBarExtra <= 0.5f)
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			GUI.matrix = __state.matrix * AnchorMatrix(UI.screenWidth, srcY, UI.screenWidth, dstY, s);
		}

		private static void DrawRightBackingPlate(float srcBottomY)
		{
			if (!rightHudBacking || Event.current == null || Event.current.type != EventType.Repaint || (rightHudScale <= 1.001f && EffectiveRightInfoScale <= 1.001f))
			{
				return;
			}
			EnsureBackingTexture();
			float topInCtrl;
			if (lastRightTopY > 0f)
			{
				float infoRatio = EffectiveRightInfoScale / Mathf.Max(0.01f, rightHudScale);
				topInCtrl = srcBottomY - (srcBottomY - lastRightTopY) * infoRatio - 12f;
			}
			else
			{
				topInCtrl = srcBottomY - 190f;
			}
			topInCtrl = Mathf.Clamp(topInCtrl, 0f, srcBottomY - 150f);
			var rect = new Rect(UI.screenWidth - 208f, topInCtrl, 208f, srcBottomY - topInCtrl);
			Color old = GUI.color;
			GUI.color = Color.white;
			GUI.DrawTexture(rect, backingTex);
			GUI.color = old;
		}

		private static void EnsureBackingTexture()
		{
			if (backingTex != null)
			{
				return;
			}
			const int w = 32;
			backingTex = new Texture2D(w, 1, TextureFormat.RGBA32, false);
			var pixels = new Color32[w];
			for (int x = 0; x < w; x++)
			{
				float t = (float)x / (w - 1);
				float u = Mathf.Clamp01((float)Math.Pow(t, 0.72));
				float a = 0.52f * (u * u * (3f - 2f * u));
				pixels[x] = new Color32(10, 14, 20, (byte)Mathf.RoundToInt(a * 255f));
			}
			backingTex.SetPixels32(pixels);
			backingTex.Apply();
		}

		// ---- Top-left Resources, Bottom-left MouseoverReadout & Top-right Learning Helper ----

		public static void BeforeResourceReadout(out MatrixState __state)
		{
			__state = default(MatrixState);
			if (resourceScale <= 1.001f)
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			GUI.matrix = __state.matrix * AnchorMatrix(0f, 0f, 0f, 0f, resourceScale);
		}

		public static IEnumerable<CodeInstruction> TranspileResourceReadout(IEnumerable<CodeInstruction> instructions)
		{
			var original = new List<CodeInstruction>(instructions);
			var list = new List<CodeInstruction>(original.Count);
			for (int i = 0; i < original.Count; i++)
			{
				list.Add(new CodeInstruction(original[i]));
			}
			MethodInfo catW = AccessTools.PropertyGetter(typeof(HudScale), nameof(ResourceCategorizedWidth));
			MethodInfo smpW = AccessTools.PropertyGetter(typeof(HudScale), nameof(ResourceSimpleWidth));
			MethodInfo subH = AccessTools.PropertyGetter(typeof(HudScale), nameof(ResourceBottomSubtract));
			int h124 = 0, h110 = 0, h200 = 0;

			for (int i = 0; i < list.Count; i++)
			{
				CodeInstruction ins = list[i];
				if (ins.opcode == OpCodes.Ldc_R4 && ins.operand is float fv)
				{
					if (Mathf.Abs(fv - 124f) < 0.01f)
					{
						ins.opcode = OpCodes.Call;
						ins.operand = catW;
						h124++;
					}
					else if (Mathf.Abs(fv - 110f) < 0.01f)
					{
						ins.opcode = OpCodes.Call;
						ins.operand = smpW;
						h110++;
					}
					else if (Mathf.Abs(fv - 200f) < 0.01f)
					{
						ins.opcode = OpCodes.Call;
						ins.operand = subH;
						h200++;
					}
				}
			}
			if (h124 < 1 || h110 < 1 || h200 < 1)
			{
				Console.WriteLine("[mobile] hud scale: ResourceReadoutOnGUI pattern changed (124=" + h124 + ",110=" + h110 + ",200=" + h200 + "); using vanilla bounds");
				return original;
			}
			return list;
		}

		public static bool BeforeDoReadoutSimple(ResourceReadout __instance, Rect rect, float outRectHeight)
		{
			int cols = Mathf.Clamp(Mathf.FloorToInt(resourceWidthScale + 0.15f), 1, 4);
			if (!Active || cols <= 1 || resScrollField == null || resLastHeightField == null || Find.CurrentMap == null)
			{
				return true;
			}
			Vector2 scroll = (Vector2)resScrollField.GetValue(__instance);
			float colW = rect.width / cols;
			int idx = 0;
			Widgets.BeginGroup(rect);
			Text.Anchor = TextAnchor.MiddleLeft;
			try
			{
				foreach (KeyValuePair<ThingDef, int> entry in Find.CurrentMap.resourceCounter.AllCountedAmounts)
				{
					if (entry.Value > 0 || entry.Key.resourceReadoutAlwaysShow)
					{
						int col = idx % cols;
						int row = idx / cols;
						float rowY = row * 24f;
						if (rowY + 24f >= scroll.y && rowY <= scroll.y + outRectHeight)
						{
							var cell = new Rect(col * colW, rowY, colW, 24f);
							Widgets.BeginGroup(cell);
							try
							{
								__instance.DrawResourceSimple(new Rect(0f, 0f, colW, 24f), entry.Key);
							}
							finally
							{
								Widgets.EndGroup();
							}
						}
						idx++;
					}
				}
				int rows = (idx + cols - 1) / cols;
				resLastHeightField.SetValue(__instance, rows * 24f);
			}
			finally
			{
				Text.Anchor = TextAnchor.UpperLeft;
				Widgets.EndGroup();
			}
			return false;
		}

		public static void BeforeMouseoverReadout(out MatrixState __state)
		{
			__state = default(MatrixState);
			if (!Active || (Mathf.Abs(bottomLeftScale - 1f) <= 0.001f && BottomBarExtra <= 0.5f))
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			GUI.matrix = __state.matrix * AnchorMatrix(0f, srcY, 0f, dstY, bottomLeftScale);
		}

		public static void BeforeLearningReadout(out MatrixState __state)
		{
			__state = default(MatrixState);
			if (Mathf.Abs(learningHelperScale - 1f) <= 0.001f)
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			GUI.matrix = __state.matrix * AnchorMatrix(UI.screenWidth, 0f, UI.screenWidth, 0f, learningHelperScale);
		}

		// ---- Bottom-left Inspect Pane, Tabs, and Bottom-Anchored MainTabWindows ----

		public static void BeforeWindow(Window __instance, out WindowState __state)
		{
			__state = default(WindowState);
			if (!Active)
			{
				return;
			}
			if (__instance is MainTabWindow_Inspect inspect)
			{
				Rect r = inspect.windowRect;
				lastInspectWidth = r.width > 10f ? r.width : lastInspectWidth;
				lastInspectHeight = r.height > 10f ? r.height : lastInspectHeight;
				inspectSeenFrame = Time.frameCount;
				if (ScalesInspectPane)
				{
					__state.inspectScaled = true;
					__state.matrix = GUI.matrix;
					float srcY = UI.screenHeight - VanillaBarHeight;
					float dstY = UI.screenHeight - BottomBarHeight;
					GUI.matrix = __state.matrix * AnchorMatrix(r.x, srcY, r.x, dstY, bottomLeftScale);
				}
				return;
			}
			if (BottomBarExtra > 0.5f && __instance is MainTabWindow && Mathf.Abs(__instance.windowRect.yMax - (UI.screenHeight - VanillaBarHeight)) <= 2f)
			{
				__state.barShifted = true;
				Rect shifted = __instance.windowRect;
				shifted.y -= BottomBarExtra;
				__instance.windowRect = shifted;
			}
		}

		public static void AfterWindow(Window __instance, WindowState __state)
		{
			if (__state.inspectScaled)
			{
				GUI.matrix = __state.matrix;
			}
			if (__state.barShifted)
			{
				Rect r = __instance.windowRect;
				r.y += BottomBarExtra;
				__instance.windowRect = r;
			}
		}

		public static void BeforeInspectExtra()
		{
			inInspectExtraDepth++;
		}

		public static void AfterInspectExtra()
		{
			if (inInspectExtraDepth > 0)
			{
				inInspectExtraDepth--;
			}
		}

		public static void BeforeInspectTabs(out MatrixState __state)
		{
			__state = default(MatrixState);
			if (inInspectExtraDepth <= 0 || !ScalesInspectPane)
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			inInspectTabsMatrix = true;
			inspectTabsBaseMatrix = __state.matrix;
			float srcY = UI.screenHeight - VanillaBarHeight;
			float dstY = UI.screenHeight - BottomBarHeight;
			GUI.matrix = __state.matrix * AnchorMatrix(0f, srcY, 0f, dstY, bottomLeftScale);
		}

		public static void AfterInspectTabs(MatrixState __state)
		{
			if (__state.active)
			{
				inInspectTabsMatrix = false;
				GUI.matrix = __state.matrix;
			}
		}

		public static void BeforeDoTabGUI(InspectTabBase __instance, out MatrixState __state)
		{
			__state = default(MatrixState);
			if (!inInspectTabsMatrix || !(__instance is ITab))
			{
				return;
			}
			__state.active = true;
			__state.matrix = GUI.matrix;
			GUI.matrix = inspectTabsBaseMatrix;
		}

		public static void AfterTabRect(InspectTabBase __instance, ref Rect __result)
		{
			if (!ScalesInspectPane || !(__instance is ITab))
			{
				return;
			}
			float scaledTabsTopY = MapInspectYToScreen(__result.yMax);
			__result.y = scaledTabsTopY - __result.height;
		}

		/// <summary>Transforms a window's drop-shadow rect in WindowFit.BeforeShadow to match its scaled/lifted appearance.</summary>
		public static bool TransformShadowRect(Window window, ref Rect rect)
		{
			if (!Active || window == null)
			{
				return false;
			}
			if (window is MainTabWindow_Inspect && ScalesInspectPane)
			{
				float srcY = UI.screenHeight - VanillaBarHeight;
				float dstY = UI.screenHeight - BottomBarHeight;
				float s = bottomLeftScale;
				rect = new Rect(rect.x, dstY - (srcY - rect.y) * s, rect.width * s, rect.height * s);
				return true;
			}
			if (BottomBarExtra > 0.5f && window is MainTabWindow && !(window is MainTabWindow_Inspect) && Mathf.Abs(rect.yMax - (UI.screenHeight - VanillaBarHeight)) <= 2f)
			{
				rect.y -= BottomBarExtra;
				return false;
			}
			return false;
		}

		/// <summary>Keep Touch.WindowAt aware of the enlarged MainTabWindow_Inspect and bar-lifted MainTabWindow hit areas.</summary>
		public static void AfterGetWindowAt(Vector2 pos, ref Window __result)
		{
			if (__result != null || !Active || Find.WindowStack == null)
			{
				return;
			}
			if (ScalesInspectPane && Time.frameCount - inspectSeenFrame <= 3)
			{
				var inspect = Find.WindowStack.WindowOfType<MainTabWindow_Inspect>();
				if (inspect != null && inspect.IsOpen)
				{
					Rect r = inspect.windowRect;
					float dstY = UI.screenHeight - BottomBarHeight;
					float srcY = UI.screenHeight - VanillaBarHeight;
					var scaled = new Rect(r.x, dstY - (srcY - r.y) * bottomLeftScale, r.width * bottomLeftScale, r.height * bottomLeftScale);
					if (scaled.Contains(pos))
					{
						__result = inspect;
						return;
					}
				}
			}
			if (BottomBarExtra > 0.5f)
			{
				var windows = Find.WindowStack.Windows;
				for (int i = windows.Count - 1; i >= 0; i--)
				{
					Window w = windows[i];
					if (w is MainTabWindow && !(w is MainTabWindow_Inspect) && w.IsOpen && Mathf.Abs(w.windowRect.yMax - (UI.screenHeight - VanillaBarHeight)) <= 2f)
					{
						Rect shifted = w.windowRect;
						shifted.y -= BottomBarExtra;
						if (shifted.Contains(pos))
						{
							__result = w;
							return;
						}
					}
				}
			}
		}
	}
}
