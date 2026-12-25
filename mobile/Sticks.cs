using System;
using System.Collections.Generic;
using System.Globalization;
using HarmonyLib;
using RimWorld;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// RimDroid-style floating controls drawn over the game: a view stick (the camera), a mouse stick that drives the
	/// shared pointer, and two round buttons that click at the pointer. Like the project this follows
	/// (udarmolota/RimDroid, app/src/main/java/com/rimdroid/input), every element is a translucent disc with a ring
	/// outline, placed by its centre as a fraction of the screen and sized in dp times a scale; the sticks have a knob
	/// that follows the finger and comes back on release. The difference is where the input goes: there it is an
	/// Android overlay that feeds an X server, here it is the port's own mouse path (Touch.PadCursor / PadButton), so
	/// the game sees a real mouse.
	///
	///   view stick    the knob's deflection past a dead zone pans the camera (map or world), analog.
	///   mouse stick   relative: the pointer moves by the finger's delta times the sensitivity; a quick tap is a left
	///                 click at the pointer. The pointer is the game's own cursor, drawn here with RimWorld's own
	///                 UI/Cursors/CursorCustom so that it looks like the original mouse.
	///   left / right  held while the finger is down: a click at the pointer.
	///
	/// The elements take their fingers in Touch.Apply, before the touch layer's own gestures, so a finger on a stick
	/// never pans the map or presses a button there; every other finger keeps working as before.
	/// 在引擎真正画完窗口后绘制；叠层本身不注册窗口，也不参与鼠标命中。
	/// 控件被游戏窗口覆盖时仍可见，但会变淡并让出触摸。
	/// While the studio (界面与按键调控中心) is on its sticks page the elements are only moved: a finger that lands on
	/// one drags it, and its place is written to mobile.txt when the finger lifts.
	/// </summary>
	internal static class Sticks
	{
		private const int Down = 1, Move = 2, Up = 3, Cancel = 4, EditorAction = 5;
		private const int View = 0, Mouse = 1, ClickL = 2, ClickR = 3, Count = 4;
		private const int Left = 0, Right = 1, Buttons = 3;

		// RimDroid's sizes (dp): the ring is 47 across the radius and a round button is 92 across. Its mouse stick has a
		// knob that nearly fills the ring (40); here the knob is a part of the ring instead (KnobRatio, half by default),
		// which is what a stick looks like, and it is the player's to set.
		private const float RingDp = 47f, ButtonDp = 46f;
		private const float MinKnob = 0.25f, MaxKnob = 0.9f;
		private const float DeadZone = 0.30f;
		private const float TapMoveDp = 12f, TapSeconds = 0.25f, ClickHold = 0.05f;
		private const float MinScale = 0.4f, MaxScale = 2.0f;
		private const float MinOpacity = 0.05f, MaxOpacity = 1f;
		// At full deflection the camera crosses this many screen heights a second (times the speed setting).
		private const float ViewScreensPerSecond = 0.9f;

		private static readonly string[] OnKeys = { "stickView", "stickMouse", "stickClickL", "stickClickR" };
		private static readonly string[] XKeys = { "stickViewX", "stickMouseX", "stickClickLX", "stickClickRX" };
		private static readonly string[] YKeys = { "stickViewY", "stickMouseY", "stickClickLY", "stickClickRY" };
		private static readonly string[] ScaleKeys = { "stickViewScale", "stickMouseScale", "stickClickLScale", "stickClickRScale" };
		private static readonly Vector2[] DefaultCentre =
		{
			new Vector2(0.111f, 0.743f),
			new Vector2(0.864f, 0.741f),
			new Vector2(0.215f, 0.671f),
			new Vector2(0.740f, 0.671f)
		};
		private static readonly float[] DefaultScale = { 1f, 1f, 0.7f, 0.7f };

		private static readonly bool[] on = new bool[Count];
		private static readonly Vector2[] centre = new Vector2[Count];
		private static readonly float[] scale = new float[Count];
		// Where each element is shown this frame (window pixels): its place, moved off the camera's hole like every
		// other control of the port. The finger is taken where it is shown.
		private static readonly Vector2[] shown = new Vector2[Count];
		// Window rectangles and stick circles are compared in UI units. Cache the latter with geometry so a repaint
		// does not divide each enabled stick's centre and radius again for every open window.
		private static readonly Vector2[] coverageCentre = new Vector2[Count];
		private static readonly float[] coverageRadius = new float[Count];
		private static readonly bool[] covered = new bool[Count];
		private static readonly HashSet<int> canceledFingers = new HashSet<int>();
		private static bool overlayInstalled, overlayLogged, editMode;
		private static Game activeGame;
		private static float opacity = 0.25f, mouseSensitivity = 2f, viewSpeed = 1f, pointerSize = 1f;
		// The knob as a part of the ring's radius (0.5: half of it), and whether the mouse stick speeds up with the finger.
		private static float knobRatio = 0.5f;
		private static bool accelerate = true;
		private static bool skipDraw;
		private static bool vanillaMouse = true;

		// The finger on each element (-1: none), the knob's offset from the centre (pixels), and what a tap needs to know.
		private static readonly int[] owner = { -1, -1, -1, -1 };
		private static readonly Vector2[] knob = new Vector2[Count];
		private static readonly Vector2[] lastPos = new Vector2[Count];
		private static readonly double[] downAt = new double[Count];
		private static readonly float[] travelled = new float[Count];
		// A click that is still held so that the game sees it: the button and when it is let go.
		private static readonly bool[] releasePending = new bool[Buttons];
		private static readonly double[] releaseAt = new double[Buttons];

		// The shared pointer (window pixels, y down): where the game's mouse is, and where the mouse stick is taking it
		// (the pointer eases after it, so that a finger's steps come out as one movement).
		private static Vector2 pointer, pointerTarget;
		private static bool pointerReady;
		private static Texture2D cursorTexture;

		// Moving an element in the studio: by its middle, or by its rim (the selected one only: that resizes it).
		private static int dragElement = -1, dragId = -1;
		private static bool dragResize;
		private static Vector2 dragGrab, dragCentre;
		private static float dragStartDistance, dragStartScale;

		private static float dp = 1f, screenW = 1f, screenH = 1f;
		private static bool geometryDirty = true;
		private static int geometryCutoutRevision = -1;
		private static float geometryUiScale, geometryDensity, geometryUiWidth, geometryUiHeight;
		private static bool CanOperate => overlayInstalled && Current.ProgramState == ProgramState.Playing &&
			Current.Game != null && Find.UIRoot != null && !LongEventHandler.AnyEventNowOrWaiting &&
			!(Find.UIRoot.screenshotMode?.Active ?? false);

		private static double Now => Time.realtimeSinceStartupAsDouble;

		static Sticks()
		{
			Settings.Changed += ReloadFromSettings;
			ReloadFromSettings();
		}

		internal static void Start()
		{
			ReloadFromSettings();
			Touch.CursorPlaced += OnCursorPlaced;
			Console.WriteLine("[mobile] sticks: view " + (on[View] ? "on" : "off") + ", mouse " + (on[Mouse] ? "on" : "off")
				+ ", left " + (on[ClickL] ? "on" : "off") + ", right " + (on[ClickR] ? "on" : "off"));
		}

		internal static void InstallOverlay(Harmony harmony)
		{
			try
			{
				var target = AccessTools.Method(typeof(GUI), nameof(GUI.ProcessPendingWindows), Type.EmptyTypes);
				if (target == null)
				{
					throw new MissingMethodException(typeof(GUI).FullName, nameof(GUI.ProcessPendingWindows));
				}
				harmony.Patch(target, postfix: new HarmonyMethod(typeof(Sticks), nameof(AfterWindows)) { priority = Priority.Last });
				overlayInstalled = true;
				ApplyMouseMode();
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] sticks: overlay unavailable: " + e.Message);
				ApplyMouseMode();
			}
		}

		// ---- what the studio sees ----

		/// <summary>摇杆编辑页仅移动控件，不操作游戏。</summary>
		internal static bool EditMode
		{
			get => editMode;
			set
			{
				if (editMode != value)
				{
					CancelInput();
					editMode = value;
				}
			}
		}

		/// <summary>The element the studio's sticks page is working on (its sliders, and its frame on the canvas).</summary>
		internal static int Selected { get; set; } = Mouse;

		internal static bool AnyOn => on[View] || on[Mouse] || on[ClickL] || on[ClickR];

		internal static bool IsOn(int element) => on[element];

		internal static Vector2 Centre(int element) => centre[element];

		internal static float Scale(int element) => scale[element];

		internal static float Opacity => opacity;

		internal static float MouseSensitivity => mouseSensitivity;

		internal static float ViewSpeed => viewSpeed;

		internal static float PointerSize => pointerSize;

		internal static float KnobRatio => knobRatio;

		internal static bool Accelerate => accelerate;

		internal static bool VanillaMouse => vanillaMouse;

		/// <summary>How many elements there are (the studio's page loops over them).</summary>
		internal const int Elements = Count;

		/// <summary>Where an element is shown, in the game's units (the studio's guides and overlap check).</summary>
		internal static Rect UiRect(int element)
		{
			ComputeGeometry();
			float unit = Mathf.Max(0.01f, Prefs.UIScale);
			float r = Radius(element) / unit;
			Vector2 c = CentrePx(element) / unit;
			return new Rect(c.x - r, c.y - r, r * 2f, r * 2f);
		}

		internal static string Name(int element)
		{
			switch (element)
			{
				case View: return Texts.Chinese ? "视角摇杆" : "View stick";
				case Mouse: return Texts.Chinese ? "鼠标摇杆" : "Mouse stick";
				case ClickL: return Texts.Chinese ? "鼠标左键" : "Left click";
				default: return Texts.Chinese ? "鼠标右键" : "Right click";
			}
		}

		internal static void SetOn(int element, bool value)
		{
			if (on[element] == value)
			{
				return;
			}
			on[element] = value;
			Settings.Set(OnKeys[element], value ? "1" : "0");
			if (!value)
			{
				Release(element, true);
				if (element == Mouse || element >= ClickL)
				{
					releasePending[element == ClickR ? Right : Left] = false;
					SyncButtons();
				}
			}
			ApplyMouseMode();
		}

		internal static void SetCentre(int element, Vector2 value)
		{
			Vector2 clamped = ClampCentre(element, value);
			if (clamped == centre[element])
			{
				return;
			}
			centre[element] = clamped;
			geometryDirty = true;
			Settings.Set(XKeys[element], clamped.x.ToString("F3", CultureInfo.InvariantCulture));
			Settings.Set(YKeys[element], clamped.y.ToString("F3", CultureInfo.InvariantCulture));
		}

		internal static void SetScale(int element, float value)
		{
			float clamped = Mathf.Clamp(value, MinScale, MaxScale);
			if (Mathf.Abs(clamped - scale[element]) < 0.0005f)
			{
				return;
			}
			scale[element] = clamped;
			Settings.Set(ScaleKeys[element], clamped.ToString("F2", CultureInfo.InvariantCulture));
			geometryDirty = true;
		}

		internal static void SetOpacity(float value)
		{
			float clamped = Mathf.Clamp(value, MinOpacity, MaxOpacity);
			if (Mathf.Abs(clamped - opacity) < 0.0005f)
			{
				return;
			}
			opacity = clamped;
			Settings.Set("stickOpacity", clamped.ToString("F2", CultureInfo.InvariantCulture));
		}

		internal static void SetMouseSensitivity(float value)
		{
			float clamped = Mathf.Clamp(value, 0.25f, 8f);
			if (Mathf.Abs(clamped - mouseSensitivity) < 0.0005f)
			{
				return;
			}
			mouseSensitivity = clamped;
			Settings.Set("stickMouseSensitivity", clamped.ToString("F2", CultureInfo.InvariantCulture));
		}

		internal static void SetViewSpeed(float value)
		{
			float clamped = Mathf.Clamp(value, 0.2f, 3f);
			if (Mathf.Abs(clamped - viewSpeed) < 0.0005f)
			{
				return;
			}
			viewSpeed = clamped;
			Settings.Set("stickViewSpeed", clamped.ToString("F2", CultureInfo.InvariantCulture));
		}

		internal static void SetPointerSize(float value)
		{
			float clamped = Mathf.Clamp(value, 0.5f, 2f);
			if (Mathf.Abs(clamped - pointerSize) < 0.0005f)
			{
				return;
			}
			pointerSize = clamped;
			Settings.Set("stickPointerSize", clamped.ToString("F2", CultureInfo.InvariantCulture));
		}

		internal static void SetKnobRatio(float value)
		{
			float clamped = Mathf.Clamp(value, MinKnob, MaxKnob);
			if (Mathf.Abs(clamped - knobRatio) < 0.0005f)
			{
				return;
			}
			knobRatio = clamped;
			Settings.Set("stickKnob", clamped.ToString("F2", CultureInfo.InvariantCulture));
			geometryDirty = true;
		}

		internal static void SetAccelerate(bool value)
		{
			if (accelerate == value)
			{
				return;
			}
			accelerate = value;
			Settings.Set("stickMouseAccel", value ? "1" : "0");
		}

		internal static void SetVanillaMouse(bool value)
		{
			if (vanillaMouse == value)
			{
				return;
			}
			vanillaMouse = value;
			Settings.Set("stickVanillaMouse", value ? "1" : "0");
			ApplyMouseMode();
		}

		/// <summary>Every element back where RimDroid puts it, at its size; the switches are left as they are.</summary>
		internal static void ResetPlaces()
		{
			for (int i = 0; i < Count; i++)
			{
				SetCentre(i, DefaultCentre[i]);
				SetScale(i, DefaultScale[i]);
			}
		}

		internal struct Snapshot
		{
			public bool[] On;
			public Vector2[] Centre;
			public float[] Scale;
			public float Opacity;
			public float MouseSensitivity;
			public float ViewSpeed;
			public float PointerSize;
			public float KnobRatio;
			public bool Accelerate;
			public bool VanillaMouse;
		}

		internal static Snapshot Capture()
		{
			return new Snapshot
			{
				On = (bool[])on.Clone(),
				Centre = (Vector2[])centre.Clone(),
				Scale = (float[])scale.Clone(),
				Opacity = opacity,
				MouseSensitivity = mouseSensitivity,
				ViewSpeed = viewSpeed,
				PointerSize = pointerSize,
				KnobRatio = knobRatio,
				Accelerate = accelerate,
				VanillaMouse = vanillaMouse
			};
		}

		internal static void Restore(Snapshot snapshot)
		{
			if (snapshot.On == null)
			{
				return;
			}
			for (int i = 0; i < Count; i++)
			{
				SetOn(i, snapshot.On[i]);
				SetCentre(i, snapshot.Centre[i]);
				SetScale(i, snapshot.Scale[i]);
			}
			SetOpacity(snapshot.Opacity);
			SetMouseSensitivity(snapshot.MouseSensitivity);
			SetViewSpeed(snapshot.ViewSpeed);
			SetPointerSize(snapshot.PointerSize);
			SetKnobRatio(snapshot.KnobRatio);
			SetAccelerate(snapshot.Accelerate);
			SetVanillaMouse(snapshot.VanillaMouse);
		}

		// ---- settings ----

		private static void ReloadFromSettings()
		{
			for (int i = 0; i < Count; i++)
			{
				on[i] = Settings.Get(OnKeys[i], false);
				centre[i] = ClampCentre(i, new Vector2(
					Number(Settings.Get(XKeys[i], null), DefaultCentre[i].x),
					Number(Settings.Get(YKeys[i], null), DefaultCentre[i].y)));
				scale[i] = Mathf.Clamp(Number(Settings.Get(ScaleKeys[i], null), DefaultScale[i]), MinScale, MaxScale);
			}
			opacity = Mathf.Clamp(Number(Settings.Get("stickOpacity", null), 0.25f), MinOpacity, MaxOpacity);
			mouseSensitivity = Mathf.Clamp(Number(Settings.Get("stickMouseSensitivity", null), 2f), 0.25f, 8f);
			viewSpeed = Mathf.Clamp(Number(Settings.Get("stickViewSpeed", null), 1f), 0.2f, 3f);
			pointerSize = Mathf.Clamp(Number(Settings.Get("stickPointerSize", null), 1f), 0.5f, 2f);
			knobRatio = Mathf.Clamp(Number(Settings.Get("stickKnob", null), 0.5f), MinKnob, MaxKnob);
			accelerate = Settings.Get("stickMouseAccel", true);
				 skipDraw = Settings.Get("stickSkipDraw", false);
			vanillaMouse = Settings.Get("stickVanillaMouse", true);
			geometryDirty = true;
			ApplyMouseMode();
		}

		private static float Number(string text, float fallback)
		{
			return !string.IsNullOrEmpty(text) && float.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out float value)
				? value
				: fallback;
		}

		/// <summary>
		/// The pointer is a mouse: while it is there the game's own mouse handling is on (tooltips under the pointer,
		/// no confirm buttons for a placement), and it goes again when the pointer is put away. Nothing is written to
		/// the settings: the player's own choice of 操作方式 stays what it is.
		/// </summary>
		private static void ApplyMouseMode()
		{
			InputMode.SetVirtualMouse(overlayInstalled && vanillaMouse && (on[Mouse] || on[ClickL] || on[ClickR]));
		}

		// ---- geometry (window pixels, y down) ----

		private static void ComputeGeometry()
		{
			int w = Mathf.Max(1, Screen.width), h = Mathf.Max(1, Screen.height);
			float unit = Mathf.Max(0.01f, Prefs.UIScale), density = Mathf.Max(1f, Touch.Density);
			float uiWidth = UI.screenWidth, uiHeight = UI.screenHeight;
			int cutoutRevision = Cutout.GeometryRevision;
			if (!geometryDirty && screenW == w && screenH == h && geometryUiScale == unit &&
				geometryDensity == density && geometryUiWidth == uiWidth && geometryUiHeight == uiHeight && geometryCutoutRevision == cutoutRevision)
			{
				return;
			}
			geometryDirty = true;
			geometryUiScale = unit;
			geometryDensity = dp = density;
			geometryUiWidth = uiWidth;
			geometryUiHeight = uiHeight;
			geometryCutoutRevision = cutoutRevision;
			screenW = w;
			screenH = h;
			for (int i = 0; i < Count; i++)
			{
				float r = Radius(i) / unit;
				Vector2 c = ClampCentre(i, centre[i]);
				c = new Vector2(c.x * screenW, c.y * screenH) / unit;
				var rect = new Rect(c.x - r, c.y - r, r * 2f, r * 2f);
				// 避让只移动显示圆心，不缩放控件，也不改已保存的位置。
				shown[i] = Cutout.ClearOfFixed(rect).center * unit;
				coverageCentre[i] = shown[i] / unit;
				coverageRadius[i] = Radius(i) / unit;
			}
			geometryDirty = false;
		}

		private static void RefreshCoverage()
		{
			Array.Clear(covered, 0, Count);
			if (EditMode || !AnyOn || Find.WindowStack == null)
			{
				return;
			}
			IList<Window> windows = Find.WindowStack.Windows;
			if (windows == null || windows.Count == 0)
			{
				return;
			}
			int remaining = 0;
			for (int i = 0; i < Count; i++)
			{
				if (on[i]) remaining++;
			}
			for (int i = 0; i < windows.Count; i++)
			{
				Window window = windows[i];
				if (window == null || window is ImmediateWindow || !window.IsOpen)
				{
					continue;
				}
				Rect at = WindowFit.Drawn(window);
				if (at.width < 1f || at.height < 1f) continue;
				for (int j = 0; j < Count; j++)
				{
					if (on[j] && !covered[j] && OverlapsDisc(at, coverageCentre[j], coverageRadius[j]))
					{
						covered[j] = true;
						if (--remaining == 0) return;
					}
				}
			}
		}

		// 窗口只碰到外接方框的空角时，圆盘仍可操作。
		private static bool OverlapsDisc(Rect rect, Vector2 centre, float radius)
		{
			float dx = centre.x - Mathf.Clamp(centre.x, rect.xMin, rect.xMax);
			float dy = centre.y - Mathf.Clamp(centre.y, rect.yMin, rect.yMax);
			return dx * dx + dy * dy < radius * radius;
		}

		private static float Radius(int element)
		{
			return (element >= ClickL ? ButtonDp : RingDp) * scale[element] * dp;
		}

		private static float KnobRadius(int element)
		{
			return Radius(element) * knobRatio;
		}

		/// <summary>The ring of a stick at scale 1 (window pixels): what a rim drag in the studio measures against.</summary>
		private static float BaseRadius(int element)
		{
			return (element >= ClickL ? ButtonDp : RingDp) * dp;
		}

		private static Vector2 CentrePx(int element)
		{
			return shown[element];
		}

		private static Vector2 ClampCentre(int element, Vector2 value)
		{
			// Keep the whole disc on the screen, with the same margins RimDroid's editor clamps to.
			float r = (element >= ClickL ? ButtonDp : RingDp) * scale[element] * Mathf.Max(1f, Touch.Density);
			float mx = Mathf.Min(0.45f, r / Mathf.Max(1f, Screen.width)), my = Mathf.Min(0.45f, r / Mathf.Max(1f, Screen.height));
			return new Vector2(Mathf.Clamp(value.x, mx, 1f - mx), Mathf.Clamp(value.y, my, 1f - my));
		}

		// ---- fingers ----

		/// <summary>From Touch.Apply, before its own gestures: true when the event was one of ours.</summary>
		internal static bool Handle(int type, int id, Vector2 pos)
		{
			if (type == EditorAction)
			{
				return false;
			}
			if (type != Down && canceledFingers.Contains(id))
			{
				if (type == Up || type == Cancel) canceledFingers.Remove(id);
				return true;
			}
			if (type == Down)
			{
				canceledFingers.Remove(id);
				if ((!AnyOn && !EditMode) || !CanOperate)
				{
					return false;
				}
				// The studio's own bars and drawer stay usable when an element lies under them.
				if (HudEditor.IsOpen && HudEditor.CoversUiPoint(pos / Mathf.Max(0.01f, Prefs.UIScale)))
				{
					return false;
				}
				if (dragId == id)
				{
					CancelDrag(false);
				}
				int stale = OwnerOf(id);
				if (stale >= 0)
				{
					Release(stale, false);
				}
				ComputeGeometry();
				// Ignore previous coverage for the broad hit test; only a disc hit needs fresh window positions.
				int hit = ElementAt(pos, false);
				if (hit >= 0 && !EditMode)
				{
					RefreshCoverage();
					hit = ElementAt(pos);
				}
				if (hit < 0)
				{
					return false;
				}
				if (owner[hit] >= 0 || dragId >= 0)
				{
					canceledFingers.Add(id);
					return true;
				}
				InputMode.FingerTouched();
				if (EditMode)
				{
					dragElement = hit;
					dragId = id;
					// The picked element is resized by its rim (the outer quarter of its radius) and moved by its middle.
					dragCentre = CentrePx(hit);
					dragStartScale = scale[hit];
					dragStartDistance = (pos - dragCentre).magnitude;
					dragResize = hit == Selected && dragStartDistance > Radius(hit) * 0.72f;
					dragGrab = new Vector2(centre[hit].x * screenW, centre[hit].y * screenH) - pos;
					return true;
				}
				Begin(hit, id, pos);
				return true;
			}
			if (dragId == id)
			{
				if (type == Move)
				{
					if (dragResize)
					{
						float change = (pos - dragCentre).magnitude - dragStartDistance;
						scale[dragElement] = Mathf.Clamp(dragStartScale + change / Mathf.Max(1f, BaseRadius(dragElement)), MinScale, MaxScale);
					}
					else
					{
						Vector2 target = pos + dragGrab;
						centre[dragElement] = ClampCentre(dragElement, new Vector2(target.x / screenW, target.y / screenH));
					}
					geometryDirty = true;
				}
				else
				{
					if (type == Up)
					{
						SavePlace(dragElement);
						if (dragResize)
						{
							Settings.Set(ScaleKeys[dragElement], scale[dragElement].ToString("F2", CultureInfo.InvariantCulture));
						}
					}
					CancelDrag(false);
				}
				return true;
			}
			int mine = OwnerOf(id);
			if (mine < 0)
			{
				return false;
			}
			if (type == Move)
			{
				FingerMoved(mine, pos);
			}
			else
			{
				End(mine, type == Up);
			}
			return true;
		}

		private static void SavePlace(int element)
		{
			Settings.Set(XKeys[element], centre[element].x.ToString("F3", CultureInfo.InvariantCulture));
			Settings.Set(YKeys[element], centre[element].y.ToString("F3", CultureInfo.InvariantCulture));
		}

		private static int OwnerOf(int id)
		{
			for (int i = 0; i < Count; i++)
			{
				if (owner[i] == id)
				{
					return i;
				}
			}
			return -1;
		}

		/// <summary>The element under a point: the buttons first (they lie over the sticks), then the sticks.</summary>
		private static int ElementAt(Vector2 pos, bool checkCoverage = true)
		{
			for (int i = Count - 1; i >= 0; i--)
			{
				if ((!on[i] && !EditMode) || (checkCoverage && covered[i]))
				{
					continue;
				}
				if ((pos - CentrePx(i)).sqrMagnitude <= Radius(i) * Radius(i))
				{
					return i;
				}
			}
			return -1;
		}

		private static void Begin(int element, int id, Vector2 pos)
		{
			owner[element] = id;
			lastPos[element] = pos;
			downAt[element] = Now;
			travelled[element] = 0f;
			if (element == Mouse)
			{
				EnsurePointer();
			}
			if (element <= Mouse)
			{
				UpdateKnob(element, pos);
			}
			else
			{
				knob[element] = Vector2.zero;
				PrepareClick();
				SyncButtons();
			}
		}

		private static void FingerMoved(int element, Vector2 pos)
		{
			Vector2 delta = pos - lastPos[element];
			lastPos[element] = pos;
			travelled[element] += Mathf.Abs(delta.x) + Mathf.Abs(delta.y);
			if (element == Mouse)
			{
				EnsurePointer();
				// A finger moves in steps and a mouse does not: a quick finger goes further (as the port's old pad did),
				// and the pointer eases after where the stick puts it (Update), so the movement comes out as one.
				float factor = accelerate ? Mathf.Clamp(0.55f + delta.magnitude / Mathf.Max(4f, dp * 7f), 0.55f, 2.2f) : 1f;
				pointerTarget = ClampPointer(pointerTarget + delta * mouseSensitivity * factor);
			}
			if (element <= Mouse)
			{
				UpdateKnob(element, pos);
			}
		}

		private static void End(int element, bool lifted)
		{
			owner[element] = -1;
			knob[element] = Vector2.zero;
			if (element == View)
			{
				return;
			}
			if (element == Mouse)
			{
				// A quick tap on the stick is a left click where the pointer is (RimDroid: 12 dp and 250 ms).
				if (lifted && travelled[element] < TapMoveDp * dp && Now - downAt[element] < TapSeconds)
				{
					PrepareClick();
					HoldUntil(Left, Now + ClickHold);
					SyncButtons();
				}
				return;
			}
			int button = element == ClickL ? Left : Right;
			if (lifted && Now - downAt[element] < ClickHold)
			{
				HoldUntil(button, downAt[element] + ClickHold);
			}
			SyncButtons();
		}

		private static void Release(int element, bool consumeRemainder)
		{
			int id = owner[element];
			if (id < 0)
			{
				return;
			}
			if (consumeRemainder) canceledFingers.Add(id);
			owner[element] = -1;
			knob[element] = Vector2.zero;
			SyncButtons();
		}

		private static void CancelDrag(bool consumeRemainder)
		{
			if (consumeRemainder && dragId >= 0) canceledFingers.Add(dragId);
			dragElement = -1;
			dragId = -1;
			dragResize = false;
		}

		private static void CancelInput()
		{
			CancelDrag(true);
			Array.Clear(releasePending, 0, Buttons);
			for (int i = 0; i < Count; i++) Release(i, true);
			SyncButtons();
			pointerTarget = pointer;
		}

		private static void SyncButtons()
		{
			Touch.PadButton(Left, owner[ClickL] >= 0 || releasePending[Left]);
			Touch.PadButton(Right, owner[ClickR] >= 0 || releasePending[Right]);
		}

		private static void HoldUntil(int button, double at)
		{
			if (!releasePending[button] || at > releaseAt[button]) releaseAt[button] = at;
			releasePending[button] = true;
		}

		private static void UpdateKnob(int element, Vector2 pos)
		{
			Vector2 offset = pos - CentrePx(element);
			float max = Mathf.Max(0f, Radius(element) - KnobRadius(element));
			if (offset.sqrMagnitude > max * max && offset.sqrMagnitude > 0.0001f)
			{
				offset *= max / offset.magnitude;
			}
			knob[element] = offset;
		}

		private static float Dead(float value)
		{
			float magnitude = Mathf.Abs(value);
			return magnitude <= DeadZone ? 0f : Mathf.Sign(value) * (magnitude - DeadZone) / (1f - DeadZone);
		}

		private static bool injecting;

		/// <summary>Puts the engine's mouse where the pointer is (the touch layer's own cursor moves are told apart from this one).</summary>
		private static void Inject(Vector2 pixels)
		{
			injecting = true;
			try
			{
				Touch.PadCursor(pixels);
			}
			finally
			{
				injecting = false;
			}
		}

		private static void EnsurePointer()
		{
			if (pointerReady)
			{
				return;
			}
			pointer = pointerTarget = new Vector2(screenW * 0.5f, screenH * 0.5f);
			pointerReady = true;
			Inject(pointer);
		}

		private static void PrepareClick()
		{
			EnsurePointer();
			// 同一批触摸里先收到的移动必须先于按键进入引擎。
			if (!pointer.Equals(pointerTarget)) Inject(ClampPointer(pointerTarget));
		}

		private static Vector2 ClampPointer(Vector2 value)
		{
			return new Vector2(Mathf.Clamp(value.x, 0f, Mathf.Max(0f, screenW - 1f)), Mathf.Clamp(value.y, 0f, Mathf.Max(0f, screenH - 1f)));
		}

		/// <summary>The touch layer moved the engine's mouse (a finger on the map or on a window): the shared pointer goes with it, at once.</summary>
		private static void OnCursorPlaced(Vector2 pixels)
		{
			pointer = pixels;
			if (!injecting)
			{
				pointerTarget = pixels;
			}
			pointerReady = true;
		}

		/// <summary>From Touch, every frame, before the engine dispatches this frame's input: the camera and the clicks that are still held.</summary>
		internal static void Update()
		{
			if (!CanOperate || activeGame != Current.Game)
			{
				CancelInput();
				activeGame = CanOperate ? Current.Game : null;
				pointerReady = false;
				if (activeGame == null) return;
			}
			if (!AnyOn && !EditMode && !releasePending[Left] && !releasePending[Right] &&
				owner[View] < 0 && owner[Mouse] < 0 && owner[ClickL] < 0 && owner[ClickR] < 0) return;
			// Touch and repaint compute geometry separately. Keep pending input releases intact.
			if (MobilePerformance.Enabled && !EditMode && !on[Mouse] && !on[ClickL] && !on[ClickR]
				&& owner[View] < 0 && owner[Mouse] < 0 && owner[ClickL] < 0 && owner[ClickR] < 0
				&& !releasePending[Left] && !releasePending[Right]) return;
			ComputeGeometry();
			// 保持原释放顺序；只有仍启用且持有触点的控件才需要本次更新的遮挡信息。
			bool coverageRefreshed = false;
			for (int i = 0; i < Count; i++)
			{
				if (owner[i] < 0) continue;
				if (!on[i])
				{
					Release(i, true);
					continue;
				}
				if (EditMode) continue;
				if (!coverageRefreshed)
				{
					RefreshCoverage();
					coverageRefreshed = true;
				}
				if (covered[i]) Release(i, true);
			}
			if (!on[Mouse] && !on[ClickL]) releasePending[Left] = false;
			if (!on[ClickR]) releasePending[Right] = false;
			SyncButtons();
			bool hasPointer = on[Mouse] || on[ClickL] || on[ClickR];
			if (hasPointer && !EditMode)
			{
				EnsurePointer();
				pointerTarget = ClampPointer(pointerTarget);
				Vector2 gap = pointerTarget - pointer;
				if (!gap.Equals(Vector2.zero))
				{
					Vector2 next = accelerate && gap.sqrMagnitude > 0.04f
						? ClampPointer(pointer + gap * (1f - Mathf.Exp(-Time.unscaledDeltaTime * 28f)))
						: pointerTarget;
					if (!next.Equals(pointer))
					{
						Inject(next);
					}
					else
					{
						pointerTarget = pointer;
					}
				}
			}
			if (owner[View] >= 0)
			{
				float max = Radius(View) - KnobRadius(View);
				if (max > 0.5f)
				{
					float nx = Dead(knob[View].x / max), ny = Dead(knob[View].y / max);
					if (nx != 0f || ny != 0f)
					{
						// The stick pushed right moves the view right, so the ground goes left (Pan takes a finger's movement).
						float step = viewSpeed * ViewScreensPerSecond * screenH * Time.deltaTime;
						Touch.PanCamera(new Vector2(-nx * step, -ny * step));
					}
				}
			}
			bool buttonsChanged = false;
			for (int b = 0; b < Buttons; b++)
			{
				if (releasePending[b] && Now >= releaseAt[b])
				{
					releasePending[b] = false;
					buttonsChanged = true;
				}
			}
			if (buttonsChanged) SyncButtons();
		}

		// ---- drawing ----

		/// <summary>
		/// GUI.ProcessPendingWindows 的重绘后置回调。此时窗口裁剪组已退出，按全屏像素绘制。
		/// 摇杆比虚拟按键先接收触摸，因此也画在按键上方。
		/// </summary>
		public static void AfterWindows()
		{
			if (Event.current?.type != EventType.Repaint || !CanOperate || (!AnyOn && !EditMode) ||
				(Find.UIRoot.screenshotMode?.FiltersCurrentEvent ?? false))
			{
				return;
			}
			bool drawOverlay = !skipDraw || EditMode;
			if (!drawOverlay && !overlayLogged)
			{
				overlayLogged = true;
				Console.WriteLine("[mobile] sticks: drawing skipped by stickSkipDraw=1 (input remains active)");
			}
			ComputeGeometry();
			if (!drawOverlay) return;
			RefreshCoverage();
			Matrix4x4 oldMatrix = GUI.matrix;
			Color oldColor = GUI.color;
			try
			{
				// 此时已经离开所有游戏窗口的裁剪组，屏幕像素可以直接使用。
				GUI.matrix = Matrix4x4.identity;
				for (int i = 0; i < Count; i++)
				{
					if (on[i] || EditMode) DrawElement(i);
				}
				if (EditMode)
				{
					DrawEditLabels();
					GUI.matrix = Matrix4x4.identity;
				}
				GUI.color = Color.white;
				if ((on[Mouse] || on[ClickL] || on[ClickR]) && pointerReady) DrawPointer();
				if (!overlayLogged)
				{
					overlayLogged = true;
					Console.WriteLine("[mobile] sticks: first overlay repaint at " + screenW + "x" + screenH + ", UI scale " + geometryUiScale);
				}
			}
			finally
			{
				GUI.matrix = oldMatrix;
				GUI.color = oldColor;
			}
		}

		private static Texture2D CursorTexture()
		{
			if (cursorTexture == null)
			{
				cursorTexture = ContentFinder<Texture2D>.Get("UI/Cursors/CursorCustom", false);
				if (cursorTexture == null || cursorTexture == BaseContent.BadTex)
				{
					// The game's cursor is not to be had here: an arrow of the same shape and hotspot stands in for it.
					Console.WriteLine("[mobile] sticks: UI/Cursors/CursorCustom was not found; the pointer is drawn as a plain arrow");
					cursorTexture = FallbackArrow;
				}
			}
			return cursorTexture;
		}

		private static void DrawPointer()
		{
			Texture2D texture = CursorTexture();
			float k = Mathf.Max(1f, geometryUiScale) * pointerSize;
			// 保留原版热点；靠边时让视口裁掉贴图，不挪动热点。
			GUI.DrawTexture(new Rect(pointer.x - 3f * k, pointer.y - 3f * k, texture.width * k, texture.height * k), texture, ScaleMode.ScaleToFit, true);
		}

		private static void DrawEditLabels()
		{
			float unit = geometryUiScale;
			GUI.matrix = Matrix4x4.Scale(new Vector3(unit, unit, 1f));
			GameFont oldFont = Text.Font;
			TextAnchor oldAnchor = Text.Anchor;
			bool oldWrap = Text.WordWrap;
			try
			{
				Text.Font = GameFont.Tiny;
				Text.Anchor = TextAnchor.UpperCenter;
				Text.WordWrap = false;
				GUI.color = new Color(1f, 0.9f, 0.6f, 0.95f);
				for (int i = 0; i < Count; i++)
				{
					Vector2 c = CentrePx(i) / unit;
					float r = Radius(i) / unit;
					float y = c.y + r + 4f;
					if (y + 18f > screenH / unit) y = c.y - r - 22f;
					Widgets.Label(new Rect(c.x - 60f, Mathf.Max(0f, y), 120f, 18f), Name(i));
				}
			}
			finally
			{
				Text.WordWrap = oldWrap;
				Text.Anchor = oldAnchor;
				Text.Font = oldFont;
			}
		}

		private static void DrawElement(int element)
		{
			Texture2D sheet = Atlas;
			float r = Radius(element);
			Vector2 c = CentrePx(element);
			bool held = owner[element] >= 0 || dragElement == element;
			// RimDroid's alphas: alpha is 0..255 there, so "alpha + 30" is a rim a little stronger than the fill.
			float fill = opacity * (element == Mouse ? 0.30f : element == View ? 0.20f : 0.35f);
			if (held)
			{
				// Every element shows that it is held: the sticks a little, the click buttons as RimDroid does.
				fill = element >= ClickL ? Mathf.Min(1f, opacity + 60f / 255f) : Mathf.Min(1f, fill * 1.8f + 0.06f);
			}
			float rim = Mathf.Min(1f, opacity + 30f / 255f);
			float ink = Mathf.Clamp(opacity + 75f / 255f, 0.3f, 1f);
			if (!on[element])
			{
				// Switched off, shown for the studio only.
				fill *= 0.35f;
				rim *= 0.5f;
				ink *= 0.5f;
			}
			else if (covered[element])
			{
				// A window of the game lies over it: it stays in sight, but it says that it is not in command.
				fill *= 0.5f;
				rim *= 0.55f;
				ink *= 0.55f;
			}
			var outer = new Rect(c.x - r, c.y - r, r * 2f, r * 2f);
			Color old = GUI.color;
			// The studio keeps the decorative layers; in play, draw only the glass, rim, knob and glyphs.
			if (EditMode)
			{
				GUI.color = new Color(0f, 0f, 0f, Mathf.Min(1f, rim * 0.55f));
				GUI.DrawTextureWithTexCoords(outer.ExpandedBy(r * 0.06f + 2f), sheet, UvDisc);
			}
			GUI.color = new Color(1f, 1f, 1f, fill);
			GUI.DrawTextureWithTexCoords(outer, sheet, UvDisc);
			GUI.color = new Color(1f, 1f, 1f, rim);
			GUI.DrawTextureWithTexCoords(outer, sheet, UvOutline);
			if (element <= Mouse)
			{
				float kr = KnobRadius(element);
				if (EditMode)
				{
					// A faint ring where the knob comes to rest at full push.
					float travel = Mathf.Max(0f, r - kr);
					if (travel > 4f)
					{
						GUI.color = new Color(1f, 1f, 1f, rim * 0.35f);
						GUI.DrawTextureWithTexCoords(new Rect(c.x - travel, c.y - travel, travel * 2f, travel * 2f), sheet, UvOutline);
					}
				}
				Vector2 k = c + knob[element];
				var inner = new Rect(k.x - kr, k.y - kr, kr * 2f, kr * 2f);
				if (EditMode)
				{
					GUI.color = new Color(0f, 0f, 0f, Mathf.Min(1f, rim * 0.5f));
					GUI.DrawTextureWithTexCoords(new Rect(inner.x + kr * 0.1f, inner.y + kr * 0.16f, inner.width, inner.height), sheet, UvDisc);
				}
				GUI.color = new Color(1f, 1f, 1f, Mathf.Min(1f, opacity * 0.75f + 0.12f));
				GUI.DrawTextureWithTexCoords(inner, sheet, UvDisc);
				if (EditMode)
				{
					GUI.color = new Color(1f, 1f, 1f, Mathf.Min(1f, rim + 0.25f));
					GUI.DrawTextureWithTexCoords(inner, sheet, UvOutline);
					float hl = kr * 0.42f;
					GUI.color = new Color(1f, 1f, 1f, Mathf.Min(1f, rim * 0.6f));
					GUI.DrawTextureWithTexCoords(new Rect(k.x - kr * 0.48f, k.y - kr * 0.52f, hl, hl), sheet, UvDisc);
				}
				// What the stick is: four arrows round the view stick (push to move the camera), the mouse's arrow on
				// the mouse stick. They go with the knob, and fade while it is pushed.
				GUI.color = new Color(1f, 1f, 1f, held ? ink * 0.45f : ink);
				if (element == View)
				{
					float s = r * 1.8f;
					GUI.DrawTextureWithTexCoords(new Rect(k.x - s * 0.5f, k.y - s * 0.5f, s, s), sheet, UvMoveGlyph);
				}
				else
				{
					// The arrow's own middle (10, 14 of 32) on the knob's.
					float s = kr * 1.25f;
					GUI.DrawTextureWithTexCoords(new Rect(k.x - s * 0.31f, k.y - s * 0.44f, s, s), sheet, UvArrow);
				}
			}
			else
			{
				// A mouse with the button that is clicked filled in, as RimDroid's icons show it.
				float s = r * 1.2f;
				GUI.color = new Color(1f, 1f, 1f, ink);
				GUI.DrawTextureWithTexCoords(new Rect(c.x - s * 0.5f, c.y - s * 0.5f, s, s), sheet, element == ClickL ? UvMouseLeft : UvMouseRight);
			}
			if (EditMode)
			{
				// Blue while it is being dragged, red where it lies over a virtual key, a HUD zone or another stick
				// (the studio's overlap count), white for the one the page is working on, gold for the rest.
				Color frame = dragElement == element
					? new Color(0.2f, 0.75f, 1f, 0.95f)
					: HudEditor.IsStickOverlapping(element)
						? new Color(1f, 0.35f, 0.35f, 0.95f)
						: Selected == element
							? new Color(1f, 1f, 1f, 0.9f)
							: new Color(1f, 0.85f, 0.35f, 0.6f);
				HudEditor.DrawOutline(outer, Selected == element || dragElement == element ? 3f : 2f, frame);
			}
			GUI.color = old;
		}

		private const int AtlasSize = 256;
		private static readonly Rect UvDisc = new Rect(2f / AtlasSize, 2f / AtlasSize, 124f / AtlasSize, 124f / AtlasSize);
		private static readonly Rect UvOutline = new Rect(130f / AtlasSize, 2f / AtlasSize, 124f / AtlasSize, 124f / AtlasSize);
		private static readonly Rect UvMoveGlyph = new Rect(2f / AtlasSize, 130f / AtlasSize, 64f / AtlasSize, 64f / AtlasSize);
		private static readonly Rect UvMouseLeft = new Rect(70f / AtlasSize, 130f / AtlasSize, 64f / AtlasSize, 64f / AtlasSize);
		private static readonly Rect UvMouseRight = new Rect(138f / AtlasSize, 130f / AtlasSize, 64f / AtlasSize, 64f / AtlasSize);
		private static readonly Rect UvArrow = new Rect(206f / AtlasSize, 130f / AtlasSize, 32f / AtlasSize, 32f / AtlasSize);

		private static Texture2D atlas, arrow;

		/// <summary>
		/// Single 256x256 RGBA32 sheet holding all six stick textures with 4px gutters so control rendering stays in one batch.
		/// </summary>
		private static Texture2D Atlas
		{
			get
			{
				if (atlas == null)
				{
					atlas = new Texture2D(AtlasSize, AtlasSize, TextureFormat.RGBA32, false);
					atlas.hideFlags = HideFlags.HideAndDontSave;
					var pixels = new Color32[AtlasSize * AtlasSize];
					PaintDisc(pixels, 2, 2, 124, AtlasSize);
					PaintOutline(pixels, 130, 2, 124, AtlasSize);
					PaintMoveGlyph(pixels, 2, 130, 64, AtlasSize);
					PaintMouseIcon(pixels, 70, 130, 64, AtlasSize, false);
					PaintMouseIcon(pixels, 138, 130, 64, AtlasSize, true);
					PaintArrow(pixels, 206, 130, 32, AtlasSize);
					atlas.SetPixels32(pixels);
					atlas.Apply(false, false);
				}
				return atlas;
			}
		}

		/// <summary>
		/// The stand-in for the game's cursor when its texture is not to be had: the same arrow shape (white, a dark
		/// rim), with its tip at the same hotspot (3, 3).
		/// </summary>
		private static Texture2D FallbackArrow
		{
			get
			{
				if (arrow == null)
				{
					const int size = 32;
					arrow = new Texture2D(size, size, TextureFormat.RGBA32, false);
					arrow.hideFlags = HideFlags.HideAndDontSave;
					var pixels = new Color32[size * size];
					PaintArrow(pixels, 0, 0, size, size);
					arrow.SetPixels32(pixels);
					arrow.Apply(false, false);
				}
				return arrow;
			}
		}

		private static void PaintArrow(Color32[] pixels, int ox, int oy, int size, int stride)
		{
			Vector2[] shape =
			{
				new Vector2(3f, 3f), new Vector2(3f, 22f), new Vector2(7.5f, 17.5f), new Vector2(11f, 25f),
				new Vector2(14.5f, 23.5f), new Vector2(11f, 16.5f), new Vector2(17.5f, 16.5f)
			};
			for (int y = 0; y < size; y++)
			{
				// The rows of a texture start at the bottom: the shape is drawn in y-down coordinates.
				float py = size - (y + 0.5f);
				for (int x = 0; x < size; x++)
				{
					bool inside = InArrow(x + 0.5f, py, shape);
					bool edge = inside && !(InArrow(x - 0.5f, py, shape) && InArrow(x + 1.5f, py, shape)
						&& InArrow(x + 0.5f, py - 0.5f, shape) && InArrow(x + 0.5f, py + 1.5f, shape));
					pixels[(oy + y) * stride + (ox + x)] = inside ? (edge ? new Color32(20, 20, 20, 255) : new Color32(255, 255, 255, 255)) : new Color32(0, 0, 0, 0);
				}
			}
		}

		private static bool InArrow(float x, float y, Vector2[] shape)
		{
			bool inside = false;
			for (int i = 0, j = shape.Length - 1; i < shape.Length; j = i++)
			{
				if ((shape[i].y > y) != (shape[j].y > y) && x < (shape[j].x - shape[i].x) * (y - shape[i].y) / (shape[j].y - shape[i].y) + shape[i].x)
				{
					inside = !inside;
				}
			}
			return inside;
		}

		private static void PaintDisc(Color32[] pixels, int ox, int oy, int size, int stride)
		{
			float r = size / 2f - 1.5f;
			for (int y = 0; y < size; y++)
			{
				for (int x = 0; x < size; x++)
				{
					float d = new Vector2(x + 0.5f - size / 2f, y + 0.5f - size / 2f).magnitude;
					float alpha = Mathf.Clamp01(r - d + 0.5f);
					pixels[(oy + y) * stride + (ox + x)] = new Color32(255, 255, 255, (byte)(alpha * 255f));
				}
			}
		}

		/// <summary>The rim of a disc: the same disc, hollowed out to a thin ring (RimDroid's 2 dp stroke).</summary>
		private static void PaintOutline(Color32[] pixels, int ox, int oy, int size, int stride)
		{
			float r = size / 2f - 1.5f;
			float thickness = size * 0.035f;
			for (int y = 0; y < size; y++)
			{
				for (int x = 0; x < size; x++)
				{
					float d = new Vector2(x + 0.5f - size / 2f, y + 0.5f - size / 2f).magnitude;
					float alpha = Mathf.Clamp01(r - d + 0.5f) * Mathf.Clamp01(d - (r - thickness) + 0.5f);
					pixels[(oy + y) * stride + (ox + x)] = new Color32(255, 255, 255, (byte)(alpha * 255f));
				}
			}
		}

		/// <summary>Four arrows pointing out of the view stick: push it that way to move the camera.</summary>
		private static void PaintMoveGlyph(Color32[] pixels, int ox, int oy, int size, int stride)
		{
			Vector2[] dirs = { new Vector2(0f, -1f), new Vector2(1f, 0f), new Vector2(0f, 1f), new Vector2(-1f, 0f) };
			for (int y = 0; y < size; y++)
			{
				for (int x = 0; x < size; x++)
				{
					Vector2 p = new Vector2(x + 0.5f - size / 2f, y + 0.5f - size / 2f);
					float alpha = 0f;
					for (int i = 0; i < dirs.Length; i++)
					{
						// A triangle with its tip at 27 from the centre and its base at 17.
						float along = Vector2.Dot(p, dirs[i]);
						float across = Mathf.Abs(p.x * dirs[i].y - p.y * dirs[i].x);
						if (along <= 27f && along >= 17f && across <= 7f * (27f - along) / 10f)
						{
							alpha = 1f;
						}
					}
					pixels[(oy + y) * stride + (ox + x)] = new Color32(255, 255, 255, (byte)(alpha * 255f));
				}
			}
		}

		/// <summary>A mouse, with the button it clicks filled in (RimDroid's click and right-click icons).</summary>
		private static void PaintMouseIcon(Color32[] pixels, int ox, int oy, int size, int stride, bool right)
		{
			for (int y = 0; y < size; y++)
			{
				// The rows of a texture start at the bottom: the mouse is drawn in y-down coordinates, buttons on top.
				float py = size - (y + 0.5f);
				for (int x = 0; x < size; x++)
				{
					float px = x + 0.5f;
					// The body: a rounded rectangle 30 wide and 48 high.
					float dx = Mathf.Abs(px - 32f) - (15f - 13f), dy = Mathf.Abs(py - 32f) - (24f - 13f);
					float d = new Vector2(Mathf.Max(dx, 0f), Mathf.Max(dy, 0f)).magnitude + Mathf.Min(Mathf.Max(dx, dy), 0f) - 13f;
					float alpha = 0f;
					if (d < 0.5f)
					{
						bool rim = d > -2.5f;
						bool buttons = py < 29f;
						bool split = buttons && Mathf.Abs(px - 32f) < 1.2f;
						bool line = Mathf.Abs(py - 29.5f) < 1.2f;
						bool pressed = buttons && !split && (right ? px > 32f : px < 32f);
						alpha = rim || split || line ? 1f : pressed ? 0.95f : 0.16f;
					}
					pixels[(oy + y) * stride + (ox + x)] = new Color32(255, 255, 255, (byte)(Mathf.Clamp01(alpha) * 255f));
				}
			}
		}
	}
}
