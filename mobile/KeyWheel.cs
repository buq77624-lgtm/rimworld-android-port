using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using RimWorld;
using UnityEngine;
using Verse;
using Verse.Sound;

namespace PortMobile
{
	/// <summary>
	/// On-screen virtual keys for touch play. Supports two modes (Options / Dialog_HudAndKeys, persisted in mobile.txt):
	///   - "flat"  (default): direct 1st-level virtual buttons drawn individually with zero 2nd-level radial menu,
	///             resolution-independent normalized coordinates (nx, ny), customizable shape/size/opacity/color/label,
	///             includes PgUp/PgDn zoom keys, Mouse Left/Right/Middle, Shift/Ctrl/Alt toggles, and live in-game editing via @Gear.
	///   - "wheel": the original expandable circular wheel hub + slot ring.
	/// Left out while a hardware keyboard is in use (InputMode).
	/// </summary>
	internal static class KeyWheel
	{
		[DllImport("glfw")] private static extern void glfwAndroidInjectKey(int key, int action, int mods);

		private const int Press = 1, Release = 0;
		private const int HubId = 73195801, SlotIdBase = 73195810, FlatIdBase = 73196000;
		internal const float HubSize = 54f, Spacing = 8f;
		private const float SlotSize = 64f;
		private const int SetupSlot = -3, NoTouch = -2, HubTouch = -1;

		internal const string ModeFlat = "flat", ModeWheel = "wheel";

		// The phone's own keys.
		internal const string ShiftName = "@Shift", CtrlName = "@Ctrl", AltName = "@Alt", MouseMiddleName = "@MouseMiddle";
		internal const string MouseLeftName = "@MouseLeft", MouseRightName = "@MouseRight";
		internal const string ReportName = "@Report", GearName = "@Gear", SquadTapName = "@SquadTap";
		internal static readonly string[] Specials = { CtrlName, ShiftName, AltName, MouseLeftName, MouseRightName, MouseMiddleName, SquadTapName, ReportName, GearName };
		internal const string RawPrefix = "@K:";

		public static readonly string[] Defaults = { "TogglePause", "TimeSpeed_Normal", "TimeSpeed_Fast", "TimeSpeed_Superfast", ShiftName, MouseMiddleName, "Designator_RotateLeft", "Designator_RotateRight", "Command_ColonistDraft", "NextColonist", ReportName };

		/// <summary>A key of the keyboard: GLFW's code, the name it is stored by, what it shows.</summary>
		internal struct KeyboardKey
		{
			public int Code;
			public string Name, Shown;
		}

		internal sealed class FlatButton
		{
			public string Id;
			public string Name;
			public string Label;
			public string Sub;
			public bool ShowSub;
			public string Kind;   // "key", "toggle", "lmb", "rmb", "gear", "report"
			public float Nx, Ny;  // normalized center [0..1] in current UI.screenWidth x UI.screenHeight
			public float Size;    // <= 0 means inherit global flatSize (on 576 reference height)
			public string Shape;  // "inherit", "circle", "rounded", "pill"
			public string Color;  // "default", "accent", "blue", "green", "red"
			public WheelKey Resolved;
			public bool CheckedResolve;
			public Rect ShownRect;
		}

		/// <summary>Every key of a PC keyboard that the Android GLFW can give the engine.</summary>
		internal static readonly KeyboardKey[] Keyboard = BuildKeyboard();

		private static KeyboardKey[] BuildKeyboard()
		{
			var list = new List<KeyboardKey>();
			void Add(int code, string name, string shown = null) => list.Add(new KeyboardKey { Code = code, Name = name, Shown = shown ?? name });
			for (char c = 'A'; c <= 'Z'; c++) Add(c, c.ToString());
			for (char c = '0'; c <= '9'; c++) Add(c, c.ToString());
			for (int f = 1; f <= 12; f++) Add(289 + f, "F" + f);
			Add(32, "Space");
			Add(257, "Enter");
			Add(256, "Esc");
			Add(258, "Tab");
			Add(259, "Backspace");
			Add(260, "Insert");
			Add(261, "Delete");
			Add(268, "Home");
			Add(269, "End");
			Add(266, "PageUp", "PgUp");
			Add(267, "PageDown", "PgDn");
			Add(265, "Up", "↑");
			Add(264, "Down", "↓");
			Add(263, "Left", "←");
			Add(262, "Right", "→");
			Add(96, "BackQuote", "`");
			Add(45, "Minus", "-");
			Add(61, "Equals", "=");
			Add(91, "LeftBracket", "[");
			Add(93, "RightBracket", "]");
			Add(92, "Backslash", "\\");
			Add(59, "Semicolon", ";");
			Add(39, "Quote", "'");
			Add(44, "Comma", ",");
			Add(46, "Period", ".");
			Add(47, "Slash", "/");
			for (int k = 0; k <= 9; k++) Add(320 + k, "Kp" + k);
			Add(330, "KpPeriod", "Kp.");
			Add(331, "KpDivide", "Kp/");
			Add(332, "KpMultiply", "Kp*");
			Add(333, "KpMinus", "Kp-");
			Add(334, "KpPlus", "Kp+");
			Add(335, "KpEnter");
			return list.ToArray();
		}

		private static bool enabled, expanded;
		private static string mode = ModeWheel;
		private static Vector2 hubCenter = new Vector2(-1f, -1f);
		private static Vector2 shownCenter = new Vector2(-1f, -1f);
		private static List<string> names = new List<string>();
		private static List<WheelKey> keys;
		private static readonly Dictionary<string, string> labels = new Dictionary<string, string>();
		private static readonly List<Vector2> slotCenters = new List<Vector2>();
		private static int drawnFrame = -100;

		private static int touching = NoTouch;
		private static Vector2 touchStart, grabOffset, pickedUpAt;
		private static bool dragged;
		private static double touchTime;
		private static bool restedLong;
		private static readonly List<int> held = new List<int>();
		private static int heldFrame;
		private static bool traced;
		private static Texture2D disc, roundedTex, pillTex;

		// ---- 1st-level flat buttons state ----
		private static List<FlatButton> flatButtons = new List<FlatButton>();
		private static float flatSize = 32f;
		private static float flatAlpha = 0.82f;
		private static string flatShape = "rounded";
		private static int flatTouching = -1;
		private static Vector2 flatTouchStart, flatGrabOffset;
		private static bool flatDragged, flatRestedLong;
		private static double flatTouchTime;
		private static int flatNextSeq = 300;
		private static int flatLastDrawnCount;

		internal static bool EditMode { get; set; }
		internal static string SelectedFlatId { get; set; }
		internal static bool HasGuideX { get; private set; }
		internal static bool HasGuideY { get; private set; }
		internal static float GuideX { get; private set; }
		internal static float GuideY { get; private set; }
		internal static int DraggingFlatIndex => (EditMode && flatDragged && flatTouching >= 0 && flatTouching < flatButtons.Count) ? flatTouching : -1;
		internal static bool HasGearButton => flatButtons.Any(b => b.Name == GearName);

		/// <summary>Shown: switched on, and no hardware keyboard in use (InputMode).</summary>
		public static bool Enabled => enabled && !InputMode.Keyboard;

		internal static bool ConfiguredEnabled => enabled;

		internal static bool IsFlatMode => mode == ModeFlat;
		internal static string Mode => mode;
		internal static float FlatSize => flatSize;
		internal static float FlatAlpha => flatAlpha;
		internal static string FlatShape => flatShape;
		internal static List<FlatButton> FlatButtons => flatButtons;

		/// <summary>True when flat mode is active and includes dedicated Left or Right mouse buttons.</summary>
		internal static bool HandlesMouseButtons => IsFlatMode && flatButtons.Any(b => b.Name == MouseLeftName || b.Name == MouseRightName);

		private static void ReloadFromSettings()
		{
			bool nextEnabled = Settings.Get("keyWheel", true);
			if (enabled != nextEnabled)
			{
				enabled = nextEnabled;
				if (!enabled)
				{
					ReleaseKey();
					expanded = false;
					flatTouching = -1;
					EditMode = false;
				}
			}
			string rawMode = Settings.Get("keyWheelMode", ModeWheel);
			string nextMode = rawMode == ModeWheel ? ModeWheel : ModeFlat;
			if (mode != nextMode)
			{
				ReleaseKey();
				expanded = false;
				touching = NoTouch;
				flatTouching = -1;
				EditMode = false;
				mode = nextMode;
			}
		}

		public static void Start()
		{
			Settings.Changed += ReloadFromSettings;
			enabled = Settings.Get("keyWheel", true);
			string rawMode = Settings.Get("keyWheelMode", ModeWheel);
			mode = rawMode == ModeWheel ? ModeWheel : ModeFlat;

			// Wheel settings
			string list = Settings.Get("keyWheelKeys", null);
			names = list != null ? list.Split(new[] { ',' }, StringSplitOptions.RemoveEmptyEntries).Select(n => n.Trim()).ToList() : Defaults.ToList();
			int version = Settings.Get("keyWheelVersion", 1);
			if (list != null && version < 3)
			{
				int before = names.Count;
				if (version < 2 && !names.Any(n => n.StartsWith("@")))
				{
					names.InsertRange(Math.Min(4, names.Count), new[] { ShiftName, MouseMiddleName });
				}
				if (names.RemoveAll(n => n == MouseLeftName || n == MouseRightName) > 0)
				{
					Console.WriteLine("[mobile] key wheel: the left and right mouse buttons are buttons of their own now, out of the keys");
				}
				if (names.Count != before)
				{
					Settings.Set("keyWheelKeys", string.Join(",", names));
				}
			}
			if (version < 3)
			{
				Settings.Set("keyWheelVersion", "3");
			}
			if (TryParsePlace(Settings.Get("keyWheelAt", null), out Vector2 at))
			{
				hubCenter = at;
			}

			// Flat buttons settings
			var inv = CultureInfo.InvariantCulture;
			if (float.TryParse(Settings.Get("flatSize", null), NumberStyles.Float, inv, out float fs))
			{
				flatSize = Mathf.Clamp(fs, 22f, 80f);
			}
			if (float.TryParse(Settings.Get("flatAlpha", null), NumberStyles.Float, inv, out float fa))
			{
				flatAlpha = Mathf.Clamp(fa, 0.30f, 1.00f);
			}
			string sh = Settings.Get("flatShape", null);
			if (sh == "circle" || sh == "rounded" || sh == "pill")
			{
				flatShape = sh;
			}
			LoadFlatButtons();

			Console.WriteLine("[mobile] key pad " + (enabled ? "on" : "off") + " (mode=" + mode + ", wheel=" + names.Count + ", flat=" + flatButtons.Count + ")");
		}

		// ---- Mode & Global Flat Style ----

		internal static void SetMode(string newMode)
		{
			string normalized = newMode == ModeWheel ? ModeWheel : ModeFlat;
			if (mode == normalized)
			{
				return;
			}
			ReleaseKey();
			expanded = false;
			touching = NoTouch;
			flatTouching = -1;
			EditMode = false;
			mode = normalized;
			Settings.Set("keyWheelMode", mode);
		}

		internal static void SetFlatStyle(float size, float alpha, string shape)
		{
			var inv = CultureInfo.InvariantCulture;
			flatSize = Mathf.Clamp(size, 22f, 80f);
			flatAlpha = Mathf.Clamp(alpha, 0.30f, 1.00f);
			flatShape = (shape == "circle" || shape == "rounded" || shape == "pill") ? shape : "rounded";
			Settings.Set("flatSize", flatSize.ToString("F0", inv));
			Settings.Set("flatAlpha", flatAlpha.ToString("F2", inv));
			Settings.Set("flatShape", flatShape);
		}

		internal static FlatButton SelectedFlatButton()
		{
			if (string.IsNullOrEmpty(SelectedFlatId))
			{
				return null;
			}
			return flatButtons.FirstOrDefault(b => b.Id == SelectedFlatId);
		}

		// ---- Flat Button Defaults (22-key preset including PgUp & PgDn zoom, zero overlaps) ----

		private static FlatButton MakePreset(string id, string name, string label, string sub, bool showSub, float x576, float y576, float sizeOverride = 0f, string shape = "inherit", string color = "default")
		{
			return new FlatButton
			{
				Id = id,
				Name = name,
				Label = label,
				Sub = sub,
				ShowSub = showSub,
				Kind = KindForName(name),
				Nx = x576 / 1024f,
				Ny = y576 / 576f,
				Size = sizeOverride,
				Shape = shape,
				Color = color,
			};
		}

		internal static string KindForName(string name)
		{
			switch (name)
			{
				case ShiftName:
				case CtrlName:
				case AltName:
				case MouseMiddleName:
				case SquadTapName:
					return "toggle";
				case MouseLeftName: return "lmb";
				case MouseRightName: return "rmb";
				case GearName: return "gear";
				case ReportName: return "report";
				default: return "key";
			}
		}

		internal static List<FlatButton> BuildDefaultFlatButtons()
		{
			// 22-button preset: user's 20 buttons (→ + entire D-pad nudged left 28px to clear 185% BR HUD;
			// Q/E separated; top row nudged to y=24; MMB nudged up to y=89) + PgUp & PgDn zoom keys.
			return new List<FlatButton>
			{
				MakePreset("b175", ShiftName, "Shift", "", false, 187f, 88f),
				MakePreset("b176", CtrlName, "Ctrl", "", false, 230f, 87f),
				MakePreset("b177", "Command_ColonistDraft", "征召", "R", true, 48f, 268f),
				MakePreset("b178", "Designator_RotateLeft", "左旋", "Q", true, 30f, 348f),
				MakePreset("b179", "Designator_RotateRight", "右旋", "E", true, 70f, 349f),
				MakePreset("b180", "NextColonist", "下一人", ".", true, 89f, 266f),
				MakePreset("b181", "Cancel", "取消", "Esc", true, 201f, 24f),
				MakePreset("b182", "@K:Ctrl+Z", "撤回", "Ctrl+Z", true, 262f, 182f),
				MakePreset("b183", "Command_ItemForbid", "允许", "F", true, 220f, 184f),
				MakePreset("b184", "@K:F5", "快存", "F5", true, 256f, 24f),
				MakePreset("b185", MouseLeftName, "左键", "", false, 905f, 126f),
				MakePreset("b186", MouseRightName, "右键", "", false, 973f, 127f),
				MakePreset("b187", MouseMiddleName, "中键", "", false, 938f, 89f),
				MakePreset("b188", GearName, "⚙", "", false, 833f, 24f, 28f),
				MakePreset("b189", "@K:PageUp", "放大", "PgUp", true, 673f, 451f),
				MakePreset("b190", "@K:PageDown", "缩小", "PgDn", true, 673f, 487f),
				MakePreset("b191", "@K:Left", "←", "", false, 717f, 487f),
				MakePreset("b192", "@K:Up", "↑", "", false, 754f, 451f),
				MakePreset("b193", "@K:Right", "→", "", false, 795f, 485f),
				MakePreset("b194", "@K:Down", "↓", "", false, 755f, 486f),
				MakePreset("b195", "MainTab_Architect", "建筑", "Tab", true, 182f, 185f),
				MakePreset("b197", "TogglePause", "暂停", "Space", true, 271f, 90f),
				MakePreset("b198", SquadTapName, "征召点移", "", false, 48f, 224f),
			};
		}

		internal static void LoadRecommendedPreset()
		{
			flatButtons = BuildDefaultFlatButtons();
			SelectedFlatId = flatButtons.Count > 0 ? flatButtons[0].Id : null;
			SetFlatStyle(32f, 0.82f, "rounded");
			SaveFlatButtons();
		}

		internal static void LoadCompact12Preset()
		{
			flatButtons = new List<FlatButton>
			{
				MakePreset("c1", ShiftName, "Shift", "", false, 187f, 88f),
				MakePreset("c2", CtrlName, "Ctrl", "", false, 230f, 87f),
				MakePreset("c3", "TogglePause", "暂停", "Space", true, 271f, 90f),
				MakePreset("c4", "Cancel", "取消", "Esc", true, 201f, 24f),
				MakePreset("c5", "Command_ColonistDraft", "征召", "R", true, 48f, 268f),
				MakePreset("c6", "Designator_RotateLeft", "左旋", "Q", true, 30f, 348f),
				MakePreset("c7", "Designator_RotateRight", "右旋", "E", true, 70f, 349f),
				MakePreset("c8", "@K:PageUp", "放大", "PgUp", true, 775f, 448f),
				MakePreset("c9", "@K:PageDown", "缩小", "PgDn", true, 775f, 492f),
				MakePreset("c10", MouseLeftName, "左键", "", false, 905f, 126f),
				MakePreset("c11", MouseRightName, "右键", "", false, 973f, 127f),
				MakePreset("c12", GearName, "⚙", "", false, 833f, 24f, 28f),
				MakePreset("c13", SquadTapName, "征召点移", "", false, 48f, 224f),
			};
			SelectedFlatId = flatButtons[0].Id;
			SetFlatStyle(34f, 0.82f, "rounded");
			SaveFlatButtons();
		}

		internal static List<FlatButton> CloneFlatButtons()
		{
			var copy = new List<FlatButton>(flatButtons.Count);
			foreach (FlatButton b in flatButtons)
			{
				copy.Add(new FlatButton
				{
					Id = b.Id,
					Name = b.Name,
					Label = b.Label,
					Sub = b.Sub,
					ShowSub = b.ShowSub,
					Kind = b.Kind,
					Nx = b.Nx,
					Ny = b.Ny,
					Size = b.Size,
					Shape = b.Shape,
					Color = b.Color,
					Resolved = b.Resolved,
					CheckedResolve = b.CheckedResolve,
				});
			}
			return copy;
		}

		internal static void RestoreFlatSnapshot(List<FlatButton> snapshot, float size, float alpha, string shape, bool wasEnabled, string wasMode)
		{
			if (snapshot != null)
			{
				flatButtons = new List<FlatButton>(snapshot.Count);
				foreach (FlatButton b in snapshot)
				{
					flatButtons.Add(new FlatButton
					{
						Id = b.Id,
						Name = b.Name,
						Label = b.Label,
						Sub = b.Sub,
						ShowSub = b.ShowSub,
						Kind = b.Kind,
						Nx = b.Nx,
						Ny = b.Ny,
						Size = b.Size,
						Shape = b.Shape,
						Color = b.Color,
						Resolved = b.Resolved,
						CheckedResolve = b.CheckedResolve,
					});
				}
				SelectedFlatId = flatButtons.Count > 0 ? flatButtons[0].Id : null;
			}
			SetFlatStyle(size, alpha, shape);
			SetEnabled(wasEnabled);
			SetMode(wasMode);
			SaveFlatButtons();
		}

		private static void ComputeSubAndLabel(WheelKey key, out string defaultLabel, out string sub, out bool showSub)
		{
			sub = "";
			showSub = false;
			if (key.IsRaw)
			{
				sub = key.RawShown;
				showSub = true;
			}
			else if (key.Def != null)
			{
				string kt = KeyText(key).Replace("\n", "");
				sub = kt;
				showSub = kt.Length > 0;
			}
			defaultLabel = ShortDefaultLabel(key);
		}

		internal static bool ReplaceFlatKey(string id, WheelKey key)
		{
			if (key == null || string.IsNullOrEmpty(id))
			{
				return false;
			}
			FlatButton target = flatButtons.FirstOrDefault(b => b.Id == id);
			if (target == null)
			{
				return false;
			}
			ComputeSubAndLabel(key, out string defLabel, out string sub, out bool showSub);
			target.Name = key.Name;
			target.Kind = KindForName(key.Name);
			target.Label = defLabel;
			target.Sub = sub;
			target.ShowSub = showSub;
			target.Resolved = key;
			target.CheckedResolve = true;
			SaveFlatButtons();
			return true;
		}

		internal static void EnsureGearButton()
		{
			if (HasGearButton)
			{
				return;
			}
			FlatButton gear = MakePreset("b" + (++flatNextSeq), GearName, "⚙", "", false, 833f, 24f, 28f);
			flatButtons.Add(gear);
			SelectedFlatId = gear.Id;
			SaveFlatButtons();
		}

		internal static FlatButton AddFlatKey(WheelKey key, string customLabel = null)
		{
			if (key == null)
			{
				return null;
			}
			ComputeSubAndLabel(key, out string defLabel, out string sub, out bool showSub);
			string label = !string.IsNullOrEmpty(customLabel) ? customLabel : defLabel;
			int idx = flatButtons.Count;
			float col = (idx % 5) * 0.065f;
			float row = (idx / 5) * 0.095f;
			var btn = new FlatButton
			{
				Id = "b" + (++flatNextSeq),
				Name = key.Name,
				Label = label,
				Sub = sub,
				ShowSub = showSub,
				Kind = KindForName(key.Name),
				Nx = Mathf.Clamp(0.38f + col, 0.06f, 0.94f),
				Ny = Mathf.Clamp(0.32f + row, 0.08f, 0.86f),
				Size = 0f,
				Shape = "inherit",
				Color = "default",
				Resolved = key,
				CheckedResolve = true,
			};
			flatButtons.Add(btn);
			SelectedFlatId = btn.Id;
			SaveFlatButtons();
			return btn;
		}

		private static string ShortDefaultLabel(WheelKey key)
		{
			if (key.Name == GearName) return "⚙";
			if (key.Name == ShiftName) return "Shift";
			if (key.Name == CtrlName) return "Ctrl";
			if (key.Name == AltName) return "Alt";
			if (key.Name == MouseLeftName) return Texts.Chinese ? "左键" : "LMB";
			if (key.Name == MouseRightName) return Texts.Chinese ? "右键" : "RMB";
			if (key.Name == MouseMiddleName) return Texts.Chinese ? "中键" : "MMB";
			if (key.Name == SquadTapName) return Texts.Chinese ? "征召点移" : "TapMove";
			if (key.Name == ReportName) return Texts.Chinese ? "记录" : "Log";
			if (key.Name == "@K:PageUp") return Texts.Chinese ? "放大" : "Zoom+";
			if (key.Name == "@K:PageDown") return Texts.Chinese ? "缩小" : "Zoom-";
			if (key.IsRaw) return key.RawShown;
			string raw = key.Def != null ? key.Def.LabelCap.ToString() : key.Label;
			if (raw.Length > 4)
			{
				int sp = raw.IndexOf(' ');
				if (sp > 0 && sp <= 6) return raw.Substring(0, sp);
				return raw.Substring(0, 4);
			}
			return raw;
		}

		internal static FlatButton DuplicateFlatButton(string id)
		{
			FlatButton src = flatButtons.FirstOrDefault(b => b.Id == id);
			if (src == null)
			{
				return null;
			}
			var copy = new FlatButton
			{
				Id = "b" + (++flatNextSeq),
				Name = src.Name,
				Label = src.Label,
				Sub = src.Sub,
				ShowSub = src.ShowSub,
				Kind = src.Kind,
				Nx = Mathf.Clamp(src.Nx + 18f / 1024f, 0.03f, 0.97f),
				Ny = Mathf.Clamp(src.Ny + 14f / 576f, 0.03f, 0.97f),
				Size = src.Size,
				Shape = src.Shape,
				Color = src.Color,
				Resolved = src.Resolved,
				CheckedResolve = src.CheckedResolve,
			};
			flatButtons.Add(copy);
			SelectedFlatId = copy.Id;
			SaveFlatButtons();
			return copy;
		}

		internal static void RemoveFlatButton(string id)
		{
			if (flatTouching >= 0 && flatTouching < flatButtons.Count && flatButtons[flatTouching].Id == id)
			{
				flatTouching = -1;
				ReleaseKey();
			}
			flatButtons.RemoveAll(b => b.Id == id);
			if (SelectedFlatId == id)
			{
				SelectedFlatId = flatButtons.Count > 0 ? flatButtons[0].Id : null;
			}
			SaveFlatButtons();
		}

		internal static void SaveFlatButtons()
		{
			try
			{
				string json = WriteButtonsJsonArray();
				Settings.Set("flatButtonsJson", json);
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] flat buttons not saved: " + e.Message);
			}
		}

		private static void LoadFlatButtons()
		{
			string json = Settings.Get("flatButtonsJson", null);
			if (string.IsNullOrWhiteSpace(json))
			{
				flatButtons = BuildDefaultFlatButtons();
				SelectedFlatId = flatButtons[0].Id;
				return;
			}
			try
			{
				using (JsonDocument doc = JsonDocument.Parse(json))
				{
					if (doc.RootElement.ValueKind == JsonValueKind.Array)
					{
						List<FlatButton> loaded = ParseButtonsArray(doc.RootElement);
						if (loaded.Count > 0)
						{
							flatButtons = loaded;
							if (Settings.Get("squadBtnSeeded", 0) == 0)
							{
								Settings.Set("squadBtnSeeded", "1");
								if (!flatButtons.Any(b => b.Name == SquadTapName))
								{
									flatButtons.Add(MakePreset("b" + (++flatNextSeq), SquadTapName, "征召点移", "", false, 48f, 224f));
									SaveFlatButtons();
								}
							}
							SelectedFlatId = flatButtons[0].Id;
							return;
						}
					}
				}
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] flatButtonsJson invalid, using default preset: " + e.Message);
			}
			flatButtons = BuildDefaultFlatButtons();
			SelectedFlatId = flatButtons[0].Id;
		}

		private static string WriteButtonsJsonArray()
		{
			using (var buffer = new MemoryStream())
			{
				using (var w = new Utf8JsonWriter(buffer, new JsonWriterOptions
				{
					Indented = false,
					Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping
				}))
				{
					WriteButtonsArrayContent(w, normalizedOnly: true);
				}
				return Encoding.UTF8.GetString(buffer.ToArray());
			}
		}

		private static void WriteButtonsArrayContent(Utf8JsonWriter w, bool normalizedOnly)
		{
			w.WriteStartArray();
			foreach (FlatButton btn in flatButtons)
			{
				w.WriteStartObject();
				w.WriteString("id", btn.Id ?? "b");
				w.WriteString("name", btn.Name ?? "");
				w.WriteString("label", btn.Label ?? "");
				w.WriteString("sub", btn.Sub ?? "");
				w.WriteBoolean("showSub", btn.ShowSub);
				w.WriteString("kind", btn.Kind ?? KindForName(btn.Name));
				if (normalizedOnly)
				{
					w.WriteNumber("nx", Math.Round(btn.Nx, 4));
					w.WriteNumber("ny", Math.Round(btn.Ny, 4));
				}
				else
				{
					w.WriteNumber("x", Mathf.RoundToInt(btn.Nx * 1024f));
					w.WriteNumber("y", Mathf.RoundToInt(btn.Ny * 576f));
					w.WriteNumber("nx", Math.Round(btn.Nx, 4));
					w.WriteNumber("ny", Math.Round(btn.Ny, 4));
				}
				if (btn.Size > 1f)
				{
					w.WriteNumber("size", Mathf.RoundToInt(btn.Size));
				}
				else
				{
					w.WriteNull("size");
				}
				w.WriteString("shape", string.IsNullOrEmpty(btn.Shape) ? "inherit" : btn.Shape);
				w.WriteString("color", string.IsNullOrEmpty(btn.Color) ? "default" : btn.Color);
				w.WriteEndObject();
			}
			w.WriteEndArray();
		}

		/// <summary>Exports HUD scale + style + virtual buttons in the exact JSON format shared with the HTML studio.</summary>
		internal static string ExportFullLayoutJson()
		{
			using (var buffer = new MemoryStream())
			{
				using (var w = new Utf8JsonWriter(buffer, new JsonWriterOptions
				{
					Indented = true,
					Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping
				}))
				{
					w.WriteStartObject();
					w.WriteStartObject("hudScale");
					w.WriteBoolean("linkBr", HudScale.RightHudLink);
					w.WriteNumber("brCtrl", Mathf.RoundToInt(HudScale.RightHudScale * 100f));
					w.WriteNumber("brInfo", Mathf.RoundToInt(HudScale.RightHudInfoScale * 100f));
					w.WriteNumber("bar", Mathf.RoundToInt(HudScale.MainBarScale * 100f));
					w.WriteNumber("res", Mathf.RoundToInt(HudScale.ResourceScale * 100f));
					w.WriteNumber("resH", Mathf.RoundToInt(HudScale.ResourceHeightFrac * 100f));
					w.WriteNumber("resW", Mathf.RoundToInt(HudScale.ResourceWidthScale * 100f));
					w.WriteNumber("bl", Mathf.RoundToInt(HudScale.BottomLeftScale * 100f));
					w.WriteNumber("tr", Mathf.RoundToInt(HudScale.LearningHelperScale * 100f));
					w.WriteEndObject();

					w.WriteBoolean("brBacking", HudScale.RightHudBacking);

					w.WriteStartObject("style");
					w.WriteNumber("size", Mathf.RoundToInt(flatSize));
					w.WriteNumber("alpha", Math.Round(flatAlpha, 2));
					w.WriteString("shape", flatShape);
					w.WriteEndObject();

					w.WritePropertyName("buttons");
					WriteButtonsArrayContent(w, normalizedOnly: false);
					w.WriteEndObject();
				}
				return Encoding.UTF8.GetString(buffer.ToArray());
			}
		}

		/// <summary>Imports JSON from HTML preview studio (supports both normalized nx/ny and 1024x576 x/y coordinates).</summary>
		internal static bool TryImportFullLayoutJson(string json, out string error)
		{
			error = null;
			if (string.IsNullOrWhiteSpace(json))
			{
				error = Texts.Chinese ? "剪贴板为空" : "Clipboard is empty";
				return false;
			}
			try
			{
				using (JsonDocument doc = JsonDocument.Parse(json))
				{
					JsonElement root = doc.RootElement;
					if (root.ValueKind == JsonValueKind.Array)
					{
						List<FlatButton> onlyButtons = ParseButtonsArray(root);
						if (onlyButtons.Count == 0)
						{
							error = Texts.Chinese ? "未解析到有效按键" : "No valid buttons found";
							return false;
						}
						flatButtons = onlyButtons;
						SelectedFlatId = flatButtons[0].Id;
						SaveFlatButtons();
						return true;
					}
					if (root.ValueKind != JsonValueKind.Object)
					{
						error = Texts.Chinese ? "JSON 格式不正确" : "Invalid JSON root";
						return false;
					}
					if (root.TryGetProperty("hudScale", out JsonElement hs) && hs.ValueKind == JsonValueKind.Object)
					{
						if (hs.TryGetProperty("linkBr", out JsonElement lb) && (lb.ValueKind == JsonValueKind.True || lb.ValueKind == JsonValueKind.False))
							HudScale.SetRightHudLink(lb.GetBoolean());
						if (TryNum(hs, "brCtrl", out float v)) HudScale.SetRightHudScale(v / 100f);
						if (TryNum(hs, "brInfo", out v)) HudScale.SetRightHudInfoScale(v / 100f);
						if (TryNum(hs, "bar", out v)) HudScale.SetMainBarScale(v / 100f);
						if (TryNum(hs, "res", out v)) HudScale.SetResourceScale(v / 100f);
						if (TryNum(hs, "resH", out v)) HudScale.SetResourceHeightFrac(v / 100f);
						if (TryNum(hs, "resW", out v)) HudScale.SetResourceWidthScale(v / 100f);
						if (TryNum(hs, "bl", out v)) HudScale.SetBottomLeftScale(v / 100f);
						if (TryNum(hs, "tr", out v)) HudScale.SetLearningHelperScale(v / 100f);
					}
					if (root.TryGetProperty("brBacking", out JsonElement bb) && (bb.ValueKind == JsonValueKind.True || bb.ValueKind == JsonValueKind.False))
					{
						HudScale.SetRightHudBacking(bb.GetBoolean());
					}
					if (root.TryGetProperty("style", out JsonElement st) && st.ValueKind == JsonValueKind.Object)
					{
						float sz = TryNum(st, "size", out float sVal) ? sVal : flatSize;
						float al = TryNum(st, "alpha", out float aVal) ? aVal : flatAlpha;
						string sh = TryStr(st, "shape", flatShape);
						SetFlatStyle(sz, al, sh);
					}
					if (root.TryGetProperty("buttons", out JsonElement btns) && btns.ValueKind == JsonValueKind.Array)
					{
						List<FlatButton> parsed = ParseButtonsArray(btns);
						if (parsed.Count > 0)
						{
							flatButtons = parsed;
							SelectedFlatId = flatButtons[0].Id;
							SaveFlatButtons();
						}
					}
					return true;
				}
			}
			catch (Exception e)
			{
				error = e.Message;
				return false;
			}
		}

		private static List<FlatButton> ParseButtonsArray(JsonElement arr)
		{
			var result = new List<FlatButton>();
			int i = 0;
			foreach (JsonElement el in arr.EnumerateArray())
			{
				if (el.ValueKind != JsonValueKind.Object)
				{
					continue;
				}
				string name = TryStr(el, "name", "");
				if (string.IsNullOrEmpty(name))
				{
					continue;
				}
				string id = TryStr(el, "id", "b" + (++flatNextSeq + i));
				float nx = TryNum(el, "nx", out float vnx) ? vnx : (TryNum(el, "x", out float vx) ? vx / 1024f : 0.5f);
				float ny = TryNum(el, "ny", out float vny) ? vny : (TryNum(el, "y", out float vy) ? vy / 576f : 0.5f);
				float sz = TryNum(el, "size", out float vsz) ? vsz : 0f;
				string label = TryStr(el, "label", name);
				string sub = TryStr(el, "sub", "");
				bool showSub = el.TryGetProperty("showSub", out JsonElement ss) && ss.ValueKind == JsonValueKind.True;
				string kind = TryStr(el, "kind", KindForName(name));
				string shape = TryStr(el, "shape", "inherit");
				string color = TryStr(el, "color", "default");
				result.Add(new FlatButton
				{
					Id = id,
					Name = name,
					Label = label,
					Sub = sub,
					ShowSub = showSub,
					Kind = kind,
					Nx = Mathf.Clamp(nx, 0.01f, 0.99f),
					Ny = Mathf.Clamp(ny, 0.01f, 0.99f),
					Size = sz > 1f ? Mathf.Clamp(sz, 18f, 96f) : 0f,
					Shape = (shape == "circle" || shape == "rounded" || shape == "pill") ? shape : "inherit",
					Color = (color == "accent" || color == "blue" || color == "green" || color == "red") ? color : "default",
				});
				i++;
			}
			return result;
		}

		private static bool TryNum(JsonElement obj, string prop, out float value)
		{
			value = 0f;
			if (!obj.TryGetProperty(prop, out JsonElement el) || el.ValueKind != JsonValueKind.Number)
			{
				return false;
			}
			value = (float)el.GetDouble();
			return true;
		}

		private static string TryStr(JsonElement obj, string prop, string fallback)
		{
			return obj.TryGetProperty(prop, out JsonElement el) && el.ValueKind == JsonValueKind.String ? (el.GetString() ?? fallback) : fallback;
		}

		/// <summary>A place kept in mobile.txt ("X,Y", interface units); false when there is none or it does not read.</summary>
		internal static bool TryParsePlace(string text, out Vector2 place)
		{
			place = default(Vector2);
			if (text == null)
			{
				return false;
			}
			string[] parts = text.Split(',');
			var inv = CultureInfo.InvariantCulture;
			if (parts.Length == 2 && float.TryParse(parts[0], NumberStyles.Float, inv, out float x) && float.TryParse(parts[1], NumberStyles.Float, inv, out float y))
			{
				place = new Vector2(x, y);
				return true;
			}
			return false;
		}

		/// <summary>A place as mobile.txt keeps it.</summary>
		internal static string PlaceText(Vector2 place)
		{
			var inv = CultureInfo.InvariantCulture;
			return place.x.ToString("F0", inv) + "," + place.y.ToString("F0", inv);
		}

		// ---- the wheel's keys ----

		internal static List<WheelKey> Keys
		{
			get
			{
				if (keys == null)
				{
					keys = names.Select(WheelKey.Named).Where(k => k != null).ToList();
				}
				return keys;
			}
		}

		internal static string CustomLabel(WheelKey key)
		{
			if (!labels.TryGetValue(key.Name, out string text))
			{
				labels[key.Name] = text = Settings.Get("keyWheelLabel." + key.Name, "");
			}
			return text;
		}

		internal static void SetLabel(WheelKey key, string text)
		{
			text = (text ?? "").Replace('\n', ' ').Replace('\r', ' ').Trim();
			labels[key.Name] = text;
			Settings.Set("keyWheelLabel." + key.Name, text);
		}

		internal static void SetKeys(List<WheelKey> wheelKeys)
		{
			keys = wheelKeys.ToList();
			names = keys.Select(k => k.Name).ToList();
			Settings.Set("keyWheelKeys", string.Join(",", names));
		}

		/// <summary>The keys are on the screen: drawn in the last few frames.</summary>
		internal static bool Drawn => Time.frameCount - drawnFrame <= 3;

		/// <summary>Whether the wheel or flat pad holds a 左键 or a 右键 of its own.</summary>
		internal static bool HasMouseKeys => IsFlatMode ? HandlesMouseButtons : (names.Contains(MouseLeftName) || names.Contains(MouseRightName));

		/// <summary>Whether this point (interface units) is on one of the virtual buttons.</summary>
		internal static bool Covers(Vector2 ui)
		{
			return Drawn && OnWheel(ui);
		}

		/// <summary>Whether a finger at this point (window pixels) is on one of the virtual buttons.</summary>
		internal static bool At(Vector2 pixels)
		{
			return Enabled && Current.ProgramState == ProgramState.Playing && Time.frameCount - drawnFrame <= 3 && OnWheel(pixels / Prefs.UIScale);
		}

		private static bool OnWheel(Vector2 ui)
		{
			if (IsFlatMode)
			{
				if (HudEditor.ModalSubDialogOpen || HudEditor.CoversUiPoint(ui))
				{
					return false;
				}
				int count = Math.Min(flatLastDrawnCount, flatButtons.Count);
				for (int i = 0; i < count; i++)
				{
					if (flatButtons[i].ShownRect.width > 0.5f && flatButtons[i].ShownRect.Contains(ui))
					{
						return true;
					}
				}
				return false;
			}
			if (Square(shownCenter, HubSize).Contains(ui))
			{
				return true;
			}
			if (expanded)
			{
				foreach (Vector2 c in slotCenters)
				{
					if (Square(c, SlotSize).Contains(ui))
					{
						return true;
					}
				}
			}
			return false;
		}

		internal static bool RestsOn(Rect rect, out Rect hub)
		{
			if (IsFlatMode)
			{
				hub = default(Rect);
				return false;
			}
			hub = Square(touching == HubTouch && dragged ? pickedUpAt : shownCenter, HubSize);
			return Drawn && hub.Overlaps(rect);
		}

		private static Rect Square(Vector2 center, float size)
		{
			return new Rect(center.x - size / 2f, center.y - size / 2f, size, size);
		}

		private static LatchedKey Latched(string keyName)
		{
			switch (keyName)
			{
				case ShiftName: return LatchedKey.Shift;
				case CtrlName: return LatchedKey.Ctrl;
				case AltName: return LatchedKey.Alt;
				default: return null;
			}
		}

		private static bool IsOn(string keyName)
		{
			if (keyName == SquadTapName)
			{
				return Squad.Enabled;
			}
			LatchedKey latched = Latched(keyName);
			if (latched != null)
			{
				return latched.On;
			}
			return keyName == MouseMiddleName && MouseButtons.Active == MouseButtons.Middle;
		}

		private static void Toggle(string keyName)
		{
			if (keyName == SquadTapName)
			{
				expanded = false;
				bool next = !Squad.Enabled;
				Squad.SetEnabled(next);
				(next ? SoundDefOf.Checkbox_TurnedOn : SoundDefOf.Checkbox_TurnedOff).PlayOneShotOnCamera();
				return;
			}
			if (keyName == ReportName)
			{
				expanded = false;
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				Recorder.Mark(askForWords: true);
				return;
			}
			if (keyName == GearName)
			{
				expanded = false;
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.ToggleOpen();
				return;
			}
			bool on;
			LatchedKey latched = Latched(keyName);
			if (latched != null)
			{
				on = !latched.On;
				latched.Set(on);
			}
			else
			{
				on = MouseButtons.ToggleMiddle();
			}
			(on ? SoundDefOf.Checkbox_TurnedOn : SoundDefOf.Checkbox_TurnedOff).PlayOneShotOnCamera();
		}

		internal static void SetEnabled(bool value)
		{
			if (enabled == value)
			{
				return;
			}
			enabled = value;
			Settings.Set("keyWheel", value ? "1" : "0");
			if (!value)
			{
				ReleaseKey();
				expanded = false;
				flatTouching = -1;
				EditMode = false;
			}
		}

		internal static void ResetPlace()
		{
			hubCenter = DefaultCenter();
			Settings.Set("keyWheelAt", "");
		}

		private static Vector2 DefaultCenter()
		{
			return new Vector2(14f + HubSize / 2f, Mathf.Round(UI.screenHeight * 0.55f));
		}

		internal static string KeyText(WheelKey key)
		{
			if (key.IsRaw)
			{
				return key.RawShown;
			}
			if (key.Def == null)
			{
				switch (key.Name)
				{
					case ShiftName: return "Shift";
					case CtrlName: return "Ctrl";
					case AltName: return "Alt";
					case ReportName: return Texts.Chinese ? "记录\n问题" : "Report";
					case GearName: return "⚙";
					case MouseLeftName: return MouseButtons.Name(MouseButtons.Left);
					case MouseRightName: return MouseButtons.Name(MouseButtons.Right);
					case SquadTapName: return Texts.Chinese ? "点移" : "TapMv";
					default: return MouseButtons.Name(MouseButtons.Middle);
				}
			}
			KeyCode bound = BoundKey(key.Def);
			return bound == KeyCode.None ? "" : bound.ToStringReadable();
		}

		internal static string ModifierText(int mods)
		{
			string text = "";
			foreach (LatchedKey modifier in LatchedKey.All)
			{
				if ((mods & modifier.Mod) != 0)
				{
					text += modifier.Name + "+";
				}
			}
			return text;
		}

		internal static KeyCode BoundKey(KeyBindingDef def)
		{
			KeyCode key = KeyCode.None;
			try
			{
				key = KeyPrefs.KeyPrefsData.GetBoundKeyCode(def, KeyPrefs.BindingSlot.A);
				if (GlfwKey(key) < 0)
				{
					key = KeyPrefs.KeyPrefsData.GetBoundKeyCode(def, KeyPrefs.BindingSlot.B);
				}
			}
			catch (Exception)
			{
			}
			return GlfwKey(key) < 0 ? KeyCode.None : key;
		}

		internal static int GlfwKey(KeyCode key)
		{
			int k = (int)key;
			if (key >= KeyCode.A && key <= KeyCode.Z) return 65 + (k - (int)KeyCode.A);
			if (key >= KeyCode.Alpha0 && key <= KeyCode.Alpha9) return 48 + (k - (int)KeyCode.Alpha0);
			if (key >= KeyCode.F1 && key <= KeyCode.F15) return 290 + (k - (int)KeyCode.F1);
			if (key >= KeyCode.Keypad0 && key <= KeyCode.Keypad9) return 320 + (k - (int)KeyCode.Keypad0);
			switch (key)
			{
				case KeyCode.Space: return 32;
				case KeyCode.Quote: return 39;
				case KeyCode.Comma: return 44;
				case KeyCode.Minus: return 45;
				case KeyCode.Period: return 46;
				case KeyCode.Slash: return 47;
				case KeyCode.Semicolon: return 59;
				case KeyCode.Equals: return 61;
				case KeyCode.LeftBracket: return 91;
				case KeyCode.Backslash: return 92;
				case KeyCode.RightBracket: return 93;
				case KeyCode.BackQuote: return 96;
				case KeyCode.Escape: return 256;
				case KeyCode.Return: return 257;
				case KeyCode.Tab: return 258;
				case KeyCode.Backspace: return 259;
				case KeyCode.Insert: return 260;
				case KeyCode.Delete: return 261;
				case KeyCode.RightArrow: return 262;
				case KeyCode.LeftArrow: return 263;
				case KeyCode.DownArrow: return 264;
				case KeyCode.UpArrow: return 265;
				case KeyCode.PageUp: return 266;
				case KeyCode.PageDown: return 267;
				case KeyCode.Home: return 268;
				case KeyCode.End: return 269;
				case KeyCode.KeypadPeriod: return 330;
				case KeyCode.KeypadDivide: return 331;
				case KeyCode.KeypadMultiply: return 332;
				case KeyCode.KeypadMinus: return 333;
				case KeyCode.KeypadPlus: return 334;
				case KeyCode.KeypadEnter: return 335;
				case KeyCode.KeypadEquals: return 336;
				case KeyCode.LeftShift: return 340;
				case KeyCode.LeftControl: return 341;
				case KeyCode.LeftAlt: return 342;
				case KeyCode.RightShift: return 344;
				case KeyCode.RightControl: return 345;
				case KeyCode.RightAlt: return 346;
				default: return -1;
			}
		}

		private static void HoldKey(KeyBindingDef def)
		{
			ReleaseKey();
			int glfw = GlfwKey(BoundKey(def));
			if (glfw < 0)
			{
				Messages.Message(Texts.Chinese ? "“" + def.LabelCap + "”还没有绑定键盘按键：先选一个，之后点这个键就会按它。" : "\"" + def.LabelCap + "\" has no key yet: choose one, then this button presses it.", MessageTypeDefOf.NeutralEvent, false);
				BindKeys.Ask(def);
				return;
			}
			HoldCombination(0, glfw);
		}

		private static void HoldCombination(int mods, int key)
		{
			ReleaseKey();
			int down = LatchedKey.Mods;
			foreach (LatchedKey modifier in LatchedKey.All)
			{
				if ((mods & modifier.Mod) != 0 && (down & modifier.Mod) == 0)
				{
					glfwAndroidInjectKey(modifier.Glfw, Press, down);
					held.Add(modifier.Glfw);
					down |= modifier.Mod;
				}
			}
			glfwAndroidInjectKey(key, Press, down);
			held.Add(key);
			heldFrame = Time.frameCount;
			traced = false;
		}

		internal static void TapKey(KeyBindingDef def)
		{
			int glfw = GlfwKey(BoundKey(def));
			if (glfw < 0)
			{
				return;
			}
			int mods = LatchedKey.Mods;
			glfwAndroidInjectKey(glfw, Press, mods);
			glfwAndroidInjectKey(glfw, Release, mods);
		}

		private static void ReleaseKey()
		{
			for (int i = held.Count - 1; i >= 0; i--)
			{
				glfwAndroidInjectKey(held[i], Release, 0);
			}
			held.Clear();
		}

		// ---- every frame ----

		public static void Update()
		{
			if (IsFlatMode)
			{
				UpdateFlat();
				return;
			}
			if (!Enabled && (expanded || touching != NoTouch))
			{
				expanded = false;
				touching = NoTouch;
				ReleaseKey();
			}
			if (touching == NoTouch)
			{
				if (held.Count > 0)
				{
					ReleaseKey();
				}
				return;
			}
			bool down = Input.GetMouseButton(0);
			if (touching == HubTouch && down)
			{
				Vector2 at = UI.MousePositionOnUIInverted;
				if (!dragged && (at - touchStart).magnitude > 14f)
				{
					dragged = true;
				}
				if (dragged)
				{
					hubCenter = Clamp(at + grabOffset, HubSize / 2f);
				}
				return;
			}
			if (down && Current.ProgramState == ProgramState.Playing)
			{
				if (!restedLong && IsMouseKey(touching, MouseRightName) && Time.realtimeSinceStartupAsDouble - touchTime >= Touch.HoldSeconds)
				{
					restedLong = true;
					MouseButtons.HoldSound();
				}
				if (Touch.Verbose && held.Count > 0 && !traced && Time.frameCount > heldFrame + 2)
				{
					traced = true;
					Console.WriteLine("[mobile] key wheel holds " + string.Join(",", held) + ": the engine sees Ctrl " + Input.GetKey(KeyCode.LeftControl) + ", Shift " + Input.GetKey(KeyCode.LeftShift) + ", Alt " + Input.GetKey(KeyCode.LeftAlt) + ", any key " + Input.anyKey);
				}
				return;
			}
			int was = touching;
			touching = NoTouch;
			ReleaseKey();
			if (was == HubTouch)
			{
				if (dragged)
				{
					Settings.Set("keyWheelAt", PlaceText(hubCenter));
				}
				else
				{
					expanded = !expanded;
					(expanded ? SoundDefOf.Tick_High : SoundDefOf.Tick_Low).PlayOneShotOnCamera();
				}
			}
			else if (was == SetupSlot && Current.ProgramState == ProgramState.Playing)
			{
				expanded = false;
				Find.WindowStack.Add(new Dialog_KeyWheel());
			}
			else if (IsMouseKey(was, MouseLeftName) && Current.ProgramState == ProgramState.Playing)
			{
				MouseButtons.TapLeft("a tap on the key wheel's 左键");
			}
			else if (IsMouseKey(was, MouseRightName) && Current.ProgramState == ProgramState.Playing)
			{
				bool on = true;
				if (restedLong)
				{
					MouseButtons.LockRight("a hold on the key wheel's 右键");
				}
				else
				{
					on = MouseButtons.TapRight("a tap on the key wheel's 右键");
				}
				if (on)
				{
					expanded = false;
				}
			}
		}

		private static void UpdateFlat()
		{
			if (!Enabled || Current.ProgramState != ProgramState.Playing)
			{
				HasGuideX = false;
				HasGuideY = false;
				if (flatTouching >= 0)
				{
					if (flatDragged)
					{
						SaveFlatButtons();
					}
					flatTouching = -1;
					flatDragged = false;
				}
				if (held.Count > 0)
				{
					ReleaseKey();
				}
				return;
			}
			if (flatTouching < 0)
			{
				HasGuideX = false;
				HasGuideY = false;
				if (held.Count > 0)
				{
					ReleaseKey();
				}
				return;
			}
			bool down = Input.GetMouseButton(0);
			if (down)
			{
				if (EditMode)
				{
					if (flatTouching < flatButtons.Count)
					{
						Vector2 at = UI.MousePositionOnUIInverted;
						if (!flatDragged && (at - flatTouchStart).magnitude > 5f)
						{
							flatDragged = true;
						}
						if (flatDragged)
						{
							FlatButton btn = flatButtons[flatTouching];
							Vector2 target = at + flatGrabOffset;
							float w = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
							float h = UI.screenHeight > 0 ? UI.screenHeight : 576f;
							if (HudEditor.SnapToGrid)
							{
								float gx = 8f * (w / 1024f);
								float gy = 8f * (h / 576f);
								target.x = Mathf.Round(target.x / gx) * gx;
								target.y = Mathf.Round(target.y / gy) * gy;
							}
							float bestDx = 6f, bestDy = 6f;
							float snapX = target.x, snapY = target.y;
							bool gxHit = false, gyHit = false;
							for (int j = 0; j < flatButtons.Count; j++)
							{
								if (j == flatTouching)
								{
									continue;
								}
								Vector2 c = flatButtons[j].ShownRect.center;
								float dx = Mathf.Abs(c.x - target.x);
								if (dx < bestDx)
								{
									bestDx = dx;
									snapX = c.x;
									gxHit = true;
								}
								float dy = Mathf.Abs(c.y - target.y);
								if (dy < bestDy)
								{
									bestDy = dy;
									snapY = c.y;
									gyHit = true;
								}
							}
							HasGuideX = gxHit;
							HasGuideY = gyHit;
							if (gxHit)
							{
								target.x = snapX;
								GuideX = snapX;
							}
							if (gyHit)
							{
								target.y = snapY;
								GuideY = snapY;
							}
							btn.Nx = Mathf.Clamp(target.x / w, 0.02f, 0.98f);
							btn.Ny = Mathf.Clamp(target.y / h, 0.02f, 0.98f);
						}
						else
						{
							HasGuideX = false;
							HasGuideY = false;
						}
					}
					return;
				}
				HasGuideX = false;
				HasGuideY = false;
				if (!flatRestedLong && flatTouching < flatButtons.Count && flatButtons[flatTouching].Name == MouseRightName && Time.realtimeSinceStartupAsDouble - flatTouchTime >= Touch.HoldSeconds)
				{
					flatRestedLong = true;
					MouseButtons.HoldSound();
				}
				return;
			}

			HasGuideX = false;
			HasGuideY = false;
			int was = flatTouching;
			bool wasDragged = flatDragged;
			bool wasRestedLong = flatRestedLong;
			flatTouching = -1;
			flatDragged = false;
			flatRestedLong = false;
			ReleaseKey();

			if (was < 0 || was >= flatButtons.Count)
			{
				return;
			}
			FlatButton released = flatButtons[was];
			if (EditMode)
			{
				if (wasDragged)
				{
					SaveFlatButtons();
				}
				else if (released.Name == GearName)
				{
					HudEditor.ToggleOpen();
				}
				return;
			}
			if (released.Name == GearName)
			{
				Toggle(GearName);
			}
			else if (released.Name == ReportName)
			{
				Toggle(ReportName);
			}
			else if (released.Name == MouseLeftName)
			{
				MouseButtons.TapLeft("a tap on direct 左键");
			}
			else if (released.Name == MouseRightName)
			{
				if (wasRestedLong)
				{
					MouseButtons.LockRight("a hold on direct 右键");
				}
				else
				{
					MouseButtons.TapRight("a tap on direct 右键");
				}
			}
		}

		private static bool IsMouseKey(int index, string name)
		{
			return index >= 0 && index < Keys.Count && Keys[index].Name == name;
		}

		internal static Vector2 Clamp(Vector2 center, float radius)
		{
			return Clamp(center, radius, radius);
		}

		internal static Vector2 Clamp(Vector2 center, float halfW, float halfH)
		{
			return new Vector2(Mathf.Clamp(center.x, halfW + 2f, UI.screenWidth - halfW - 2f), Mathf.Clamp(center.y, halfH + 2f, UI.screenHeight - halfH - 2f));
		}

		private static readonly SlotDrawCache wheelDrawers = new SlotDrawCache(DrawSlot);
		private static readonly SlotDrawCache flatDrawers = new SlotDrawCache(DrawFlatSlot);
		private static readonly Action setupDrawer = () => DrawSlot(SetupSlot);

		public static void OnGui()
		{
			if (!Enabled || Current.ProgramState != ProgramState.Playing || Current.Game == null || Find.UIRoot == null || LongEventHandler.ShouldWaitForEvent)
			{
				return;
			}
			if (Find.UIRoot.screenshotMode != null && Find.UIRoot.screenshotMode.FiltersCurrentEvent)
			{
				return;
			}
			if (IsFlatMode)
			{
				OnGuiFlat();
				return;
			}
			if (hubCenter.x < 0f)
			{
				hubCenter = DefaultCenter();
			}
			hubCenter = Clamp(hubCenter, HubSize / 2f);
			shownCenter = Cutout.ClearOf(new Rect(hubCenter.x - HubSize / 2f, hubCenter.y - HubSize / 2f, HubSize, HubSize)).center;
			drawnFrame = Time.frameCount;
			if (expanded)
			{
				List<WheelKey> defs = Keys;
				Layout(defs.Count + 1);
				for (int i = 0; i < slotCenters.Count; i++)
				{
					int index = i < defs.Count ? i : SetupSlot;
					Vector2 c = slotCenters[i];
					var rect = new Rect(c.x - SlotSize / 2f, c.y - SlotSize / 2f, SlotSize, SlotSize);
					Find.WindowStack.ImmediateWindow(SlotIdBase + i, rect, WindowLayer.Super, index == SetupSlot ? setupDrawer : wheelDrawers.Get(index, MobilePerformance.Enabled), doBackground: false, absorbInputAroundWindow: false, shadowAlpha: 0f);
				}
			}
			var hubRect = new Rect(shownCenter.x - HubSize / 2f, shownCenter.y - HubSize / 2f, HubSize, HubSize);
			Find.WindowStack.ImmediateWindow(HubId, hubRect, WindowLayer.Super, DrawHub, doBackground: false, absorbInputAroundWindow: false, shadowAlpha: 0f);
		}

		private static readonly List<Rect> yieldFloatMenus = new List<Rect>();
		private static readonly List<Rect> yieldDialogs = new List<Rect>();
		private static readonly List<Rect> yieldMainTabs = new List<Rect>();

		private static void CollectYieldRects()
		{
			yieldFloatMenus.Clear();
			yieldDialogs.Clear();
			yieldMainTabs.Clear();
			if (EditMode || Find.WindowStack == null)
			{
				return;
			}
			var windows = Find.WindowStack.Windows;
			for (int i = 0; i < windows.Count; i++)
			{
				Window w = windows[i];
				if (w == null || !w.IsOpen || w is ImmediateWindow || w is Dialog_HudAndKeys)
				{
					continue;
				}
				Rect r = w.windowRect;
				if (r.width < 1f || r.height < 1f)
				{
					continue;
				}
				if (HudScale.BottomBarExtra > 0.5f && w is MainTabWindow && !(w is MainTabWindow_Inspect) && Mathf.Abs(r.yMax - (UI.screenHeight - HudScale.VanillaBarHeight)) <= 2f)
				{
					r.y -= HudScale.BottomBarExtra;
				}
				if (!Compat.On && !(w is MainTabWindow_Inspect))
				{
					r = WindowFit.Drawn(r);
				}
				if (w is FloatMenu)
				{
					yieldFloatMenus.Add(r);
				}
				else if (w.layer == WindowLayer.Dialog)
				{
					yieldDialogs.Add(r);
				}
				else if (w is MainTabWindow && !(w is MainTabWindow_Inspect) && !(w is MainTabWindow_Architect))
				{
					yieldMainTabs.Add(r);
				}
			}
		}

		private static bool ShouldYieldFlatButton(FlatButton btn, Rect placed)
		{
			if (EditMode)
			{
				return false;
			}
			for (int i = 0; i < yieldFloatMenus.Count; i++)
			{
				if (placed.Overlaps(yieldFloatMenus[i]))
				{
					return true;
				}
			}
			for (int i = 0; i < yieldDialogs.Count; i++)
			{
				if (placed.Overlaps(yieldDialogs[i]))
				{
					return true;
				}
			}
			if (yieldMainTabs.Count > 0)
			{
				bool isMouseTool = btn.Kind == "lmb" || btn.Kind == "rmb" || btn.Name == MouseMiddleName;
				if (!isMouseTool)
				{
					for (int i = 0; i < yieldMainTabs.Count; i++)
					{
						if (placed.Overlaps(yieldMainTabs[i]))
						{
							return true;
						}
					}
				}
			}
			return false;
		}

		private static void OnGuiFlat()
		{
			if (HudEditor.ModalSubDialogOpen)
			{
				flatLastDrawnCount = 0;
				return;
			}
			CollectYieldRects();
			float unit = Mathf.Clamp(UI.screenHeight / 576f, 0.85f, 1.65f);
			int count = flatButtons.Count;
			flatLastDrawnCount = count;
			for (int i = 0; i < count; i++)
			{
				FlatButton btn = flatButtons[i];
				string shape = (btn.Shape == "circle" || btn.Shape == "rounded" || btn.Shape == "pill") ? btn.Shape : flatShape;
				float baseSz = (btn.Size > 1f ? btn.Size : flatSize) * unit;
				float w = shape == "pill" ? baseSz * 1.48f : baseSz;
				float h = shape == "pill" ? baseSz * 0.84f : baseSz;
				Vector2 rawCenter = new Vector2(btn.Nx * UI.screenWidth, btn.Ny * UI.screenHeight);
				Vector2 clamped = Clamp(rawCenter, w / 2f, h / 2f);
				Rect placed = Cutout.ClearOf(new Rect(clamped.x - w / 2f, clamped.y - h / 2f, w, h));
				if (ShouldYieldFlatButton(btn, placed))
				{
					btn.ShownRect = default(Rect);
					if (flatTouching == i)
					{
						flatTouching = -1;
						flatDragged = false;
						flatRestedLong = false;
						ReleaseKey();
					}
					continue;
				}
				btn.ShownRect = placed;
				int idx = i;
				Find.WindowStack.ImmediateWindow(FlatIdBase + i, placed, WindowLayer.SubSuper, flatDrawers.Get(idx, MobilePerformance.Enabled), doBackground: false, absorbInputAroundWindow: false, shadowAlpha: 0f);
			}
			drawnFrame = Time.frameCount;
		}

		private static void Layout(int count)
		{
			slotCenters.Clear();
			var middle = new Vector2(UI.screenWidth / 2f, UI.screenHeight / 2f);
			Vector2 towards = middle - shownCenter;
			float baseAngle = Mathf.Atan2(towards.y, towards.x);
			float margin = SlotSize / 2f + 4f;
			for (int ring = 0; ring < 5 && slotCenters.Count < count; ring++)
			{
				float radius = HubSize / 2f + SlotSize / 2f + 10f + ring * (SlotSize + Spacing);
				int places = Mathf.Max(1, Mathf.FloorToInt(2f * Mathf.PI * radius / (SlotSize + Spacing)));
				float step = 2f * Mathf.PI / places;
				for (int k = 0; k < places && slotCenters.Count < count; k++)
				{
					int side = (k % 2 == 1) ? (k + 1) / 2 : -(k / 2);
					float angle = baseAngle + side * step;
					Vector2 p = shownCenter + new Vector2(Mathf.Cos(angle), Mathf.Sin(angle)) * radius;
					var slot = new Rect(p.x - SlotSize / 2f, p.y - SlotSize / 2f, SlotSize, SlotSize);
					if (p.x < margin || p.y < margin || p.x > UI.screenWidth - margin || p.y > UI.screenHeight - margin || Cutout.OverHole(slot) || MouseButtons.Overlaps(slot))
					{
						continue;
					}
					slotCenters.Add(p);
				}
			}
		}

		// ---- drawing textures ----

		private static Texture2D Disc
		{
			get
			{
				if (disc == null)
				{
					const int size = 96;
					disc = new Texture2D(size, size, TextureFormat.RGBA32, false);
					var pixels = new Color32[size * size];
					float r = size / 2f - 1f;
					for (int y = 0; y < size; y++)
					{
						for (int x = 0; x < size; x++)
						{
							float d = new Vector2(x + 0.5f - size / 2f, y + 0.5f - size / 2f).magnitude;
							float alpha = Mathf.Clamp01(r - d + 0.5f);
							byte shade = (byte)(d > r - 3f ? 255 : 205);
							pixels[y * size + x] = new Color32(shade, shade, shade, (byte)(alpha * 255f));
						}
					}
					disc.SetPixels32(pixels);
					disc.Apply();
				}
				return disc;
			}
		}

		private static Texture2D RoundedTex
		{
			get
			{
				if (roundedTex == null)
				{
					roundedTex = MakeRoundedRectTex(96, 96, 20f);
				}
				return roundedTex;
			}
		}

		private static Texture2D PillTex
		{
			get
			{
				if (pillTex == null)
				{
					pillTex = MakeRoundedRectTex(128, 72, 34f);
				}
				return pillTex;
			}
		}

		private static Texture2D MakeRoundedRectTex(int w, int h, float radius)
		{
			var tex = new Texture2D(w, h, TextureFormat.RGBA32, false);
			var pixels = new Color32[w * h];
			float halfW = w * 0.5f - 1f;
			float halfH = h * 0.5f - 1f;
			float r = Mathf.Min(radius, Mathf.Min(halfW, halfH));
			float bx = halfW - r;
			float by = halfH - r;
			for (int y = 0; y < h; y++)
			{
				for (int x = 0; x < w; x++)
				{
					float px = Mathf.Abs(x + 0.5f - w * 0.5f) - bx;
					float py = Mathf.Abs(y + 0.5f - h * 0.5f) - by;
					float qx = Mathf.Max(px, 0f);
					float qy = Mathf.Max(py, 0f);
					float dist = Mathf.Sqrt(qx * qx + qy * qy) + Mathf.Min(Mathf.Max(px, py), 0f) - r;
					float alpha = Mathf.Clamp01(0.5f - dist);
					byte shade = (byte)(dist > -3.2f ? 255 : 205);
					pixels[y * w + x] = new Color32(shade, shade, shade, (byte)(alpha * 255f));
				}
			}
			tex.SetPixels32(pixels);
			tex.Apply();
			return tex;
		}

		private static Texture2D ShapeTex(string shape)
		{
			switch (shape)
			{
				case "circle": return Disc;
				case "pill": return PillTex;
				default: return RoundedTex;
			}
		}

		/// <summary>A round key or button: the disc in its colour, the label in the middle (MouseButtons shares this).</summary>
		internal static void DrawRound(Rect rect, Color fill, string label, GameFont font)
		{
			if (Event.current.type != EventType.Repaint)
			{
				return;
			}
			Color colour = GUI.color;
			TextAnchor anchor = Text.Anchor;
			GameFont oldFont = Text.Font;
			bool wrap = Text.WordWrap;
			GUI.color = fill;
			GUI.DrawTexture(rect, Disc);
			GUI.color = Color.white;
			Text.Font = font;
			Text.Anchor = TextAnchor.MiddleCenter;
			Text.WordWrap = true;
			Widgets.Label(rect.ContractedBy(rect.width * 0.12f), label);
			Text.WordWrap = wrap;
			Text.Anchor = anchor;
			Text.Font = oldFont;
			GUI.color = colour;
		}

		private static void DrawFlatSlot(int idx)
		{
			if (idx < 0 || idx >= flatButtons.Count)
			{
				return;
			}
			FlatButton btn = flatButtons[idx];
			Rect rect = new Rect(0f, 0f, btn.ShownRect.width, btn.ShownRect.height);
			if (!btn.CheckedResolve)
			{
				btn.Resolved = WheelKey.Named(btn.Name);
				btn.CheckedResolve = true;
			}
			WheelKey key = btn.Resolved;
			bool heldNow = flatTouching == idx;
			string shape = (btn.Shape == "circle" || btn.Shape == "rounded" || btn.Shape == "pill") ? btn.Shape : flatShape;

			float a = heldNow ? Mathf.Min(1f, flatAlpha + 0.16f) : flatAlpha;
			Color fill = FlatBaseColor(btn.Color, a);
			string mainLabel = !string.IsNullOrEmpty(btn.Label) ? btn.Label : (key != null ? key.Label : btn.Name);
			string subLabel = btn.ShowSub ? (btn.Sub ?? "") : "";

			if (btn.Name == GearName)
			{
				fill = EditMode ? new Color(0.85f, 0.58f, 0.16f, 0.96f) : new Color(0.18f, 0.24f, 0.34f, a);
			}
			else if (btn.Name == SquadTapName)
			{
				if (Squad.Enabled)
				{
					fill = new Color(0.20f, 0.68f, 0.36f, Mathf.Max(a, 0.94f));
					subLabel = Texts.Chinese ? "开" : "ON";
				}
			}
			else if (btn.Name == MouseRightName && MouseButtons.RightLook(heldNow && flatRestedLong && !EditMode, Mathf.Max(a, 0.92f), out Color rightFill, out string word))
			{
				fill = rightFill;
				subLabel = word;
			}
			else if (key != null && key.IsSwitch && btn.Name != ReportName && btn.Name != GearName && btn.Name != MouseLeftName && btn.Name != MouseRightName)
			{
				if (IsOn(btn.Name))
				{
					fill = new Color(0.85f, 0.65f, 0.20f, 0.98f);
				}
			}
			else if (heldNow && !EditMode)
			{
				fill = new Color(0.85f, 0.65f, 0.20f, 0.98f);
			}

			if (Event.current.type == EventType.Repaint)
			{
				Color oldColor = GUI.color;
				TextAnchor oldAnchor = Text.Anchor;
				GameFont oldFont = Text.Font;
				bool oldWrap = Text.WordWrap;

				GUI.color = fill;
				GUI.DrawTexture(rect, ShapeTex(shape));

				if (EditMode)
				{
					bool isOverlap = HudEditor.IsButtonOverlapping(btn.Id);
					bool isSel = SelectedFlatId == btn.Id;
					Color border = isOverlap
						? new Color(0.96f, 0.28f, 0.28f, 0.96f)
						: (isSel ? new Color(1f, 0.85f, 0.2f, 0.98f) : new Color(0.45f, 0.82f, 1f, 0.60f));
					DrawOutline(rect.ContractedBy(1f), (isOverlap || isSel) ? 2f : 1f, border);
				}

				GUI.color = Color.white;
				Text.Anchor = TextAnchor.MiddleCenter;
				Text.WordWrap = false;
				bool compact = rect.height < 36f;
				Rect labelRect = new Rect(0f, -1f, rect.width, rect.height + 2f);
				if (!string.IsNullOrEmpty(subLabel))
				{
					string displayText = mainLabel + "\n<color=#b4becb>" + subLabel + "</color>";
					Text.Font = compact ? GameFont.Tiny : (mainLabel.Length <= 2 ? GameFont.Small : GameFont.Tiny);
					Widgets.Label(labelRect, displayText);
				}
				else
				{
					Text.Font = (mainLabel.Length <= 2 && rect.height >= 28f) ? GameFont.Small : GameFont.Tiny;
					Widgets.Label(labelRect, mainLabel);
				}

				Text.WordWrap = oldWrap;
				Text.Anchor = oldAnchor;
				Text.Font = oldFont;
				GUI.color = oldColor;
			}

			if (Event.current.type == EventType.MouseDown && Event.current.button == 0 && Mouse.IsOver(rect) && !HudEditor.ModalSubDialogOpen && !HudEditor.CoversUiPoint(UI.MousePositionOnUIInverted))
			{
				flatTouching = idx;
				flatTouchStart = UI.MousePositionOnUIInverted;
				flatGrabOffset = btn.ShownRect.center - flatTouchStart;
				flatDragged = false;
				flatRestedLong = false;
				flatTouchTime = Time.realtimeSinceStartupAsDouble;

				if (EditMode)
				{
					SelectedFlatId = btn.Id;
				}
				else if (key != null)
				{
					if (key.Def != null)
					{
						HoldKey(key.Def);
					}
					else if (key.IsRaw)
					{
						HoldCombination(key.RawMods, key.RawKey);
					}
					else if (btn.Name == ShiftName || btn.Name == CtrlName || btn.Name == AltName || btn.Name == MouseMiddleName || btn.Name == SquadTapName)
					{
						Toggle(btn.Name);
					}
				}
				Event.current.Use();
			}
		}

		private static void DrawOutline(Rect r, float t, Color c)
		{
			Widgets.DrawBoxSolid(new Rect(r.x, r.y, r.width, t), c);
			Widgets.DrawBoxSolid(new Rect(r.x, r.yMax - t, r.width, t), c);
			Widgets.DrawBoxSolid(new Rect(r.x, r.y, t, r.height), c);
			Widgets.DrawBoxSolid(new Rect(r.xMax - t, r.y, t, r.height), c);
		}

		private static Color FlatBaseColor(string name, float a)
		{
			switch (name)
			{
				case "accent": return new Color(0.75f, 0.56f, 0.16f, a);
				case "blue": return new Color(0.18f, 0.36f, 0.62f, a);
				case "green": return new Color(0.18f, 0.45f, 0.28f, a);
				case "red": return new Color(0.58f, 0.20f, 0.20f, a);
				default: return new Color(0.15f, 0.18f, 0.23f, a);
			}
		}

		private static void DrawHub()
		{
			var rect = new Rect(0f, 0f, HubSize, HubSize);
			bool heldNow = touching == HubTouch;
			string status = "";
			if (!expanded)
			{
				status = ModifierText(LatchedKey.Mods).TrimEnd('+');
				if (MouseButtons.Active != MouseButtons.Left)
				{
					status += (status.Length > 0 ? "\n" : "") + MouseButtons.Name(MouseButtons.Active);
				}
			}
			Color fill = expanded ? new Color(0.35f, 0.45f, 0.6f, heldNow ? 1f : 0.95f) : status.Length > 0 ? new Color(0.85f, 0.65f, 0.2f, heldNow ? 1f : 0.95f) : new Color(0.25f, 0.27f, 0.3f, heldNow ? 0.95f : 0.75f);
			DrawRound(rect, fill, expanded ? (Texts.Chinese ? "收起" : "Close") : status.Length > 0 ? status : (Texts.Chinese ? "按键" : "Keys"), status.Length > 0 ? GameFont.Tiny : GameFont.Small);
			if (Event.current.type == EventType.MouseDown && Event.current.button == 0 && Mouse.IsOver(rect))
			{
				touching = HubTouch;
				touchStart = UI.MousePositionOnUIInverted;
				grabOffset = shownCenter - touchStart;
				pickedUpAt = shownCenter;
				dragged = false;
				Event.current.Use();
			}
		}

		private static void DrawSlot(int index)
		{
			var rect = new Rect(0f, 0f, SlotSize, SlotSize);
			bool heldNow = touching == index;
			string label;
			Color fill;
			if (index == SetupSlot)
			{
				label = Texts.Chinese ? "设置" : "Setup";
				fill = new Color(0.3f, 0.3f, 0.32f, heldNow ? 1f : 0.85f);
			}
			else
			{
				WheelKey key = Keys[index];
				label = KeyText(key);
				string custom = CustomLabel(key);
				bool on = key.IsSwitch && key.Name != ReportName && key.Name != GearName && key.Name != MouseLeftName && key.Name != MouseRightName ? IsOn(key.Name) : heldNow;
				fill = label.Length == 0 ? new Color(0.3f, 0.2f, 0.2f, 0.7f) : on ? new Color(0.85f, 0.65f, 0.2f, 1f) : new Color(0.18f, 0.2f, 0.22f, 0.88f);
				if (label.Length == 0)
				{
					label = "—";
				}
				else if (key.Name == MouseRightName && MouseButtons.RightLook(heldNow && restedLong, 1f, out Color rightFill, out string word))
				{
					fill = rightFill;
					label = (custom.Length > 0 ? custom : label) + "\n" + word;
					custom = "";
				}
				else if (key.IsRaw && key.RawMods != 0)
				{
					string modifiers = ModifierText(key.RawMods);
					label = modifiers.TrimEnd('+').Replace("+", "\n") + "\n" + key.RawShown.Substring(modifiers.Length);
				}
				if (custom.Length > 0)
				{
					string keyText = key.IsRaw ? key.RawShown : KeyText(key).Replace("\n", "");
					bool both = keyText.Length > 0 && keyText != custom;
					DrawRound(rect, fill, both ? custom + "\n<color=#b4b4b4>" + keyText + "</color>" : custom, !both && custom.Length <= 3 ? GameFont.Small : GameFont.Tiny);
					label = null;
				}
			}
			if (label != null)
			{
				DrawRound(rect, fill, label, label.Length <= 5 ? GameFont.Small : GameFont.Tiny);
			}
			if (Event.current.type == EventType.MouseDown && Event.current.button == 0 && Mouse.IsOver(rect))
			{
				touching = index;
				if (index >= 0)
				{
					WheelKey key = Keys[index];
					if (key.Def != null)
					{
						HoldKey(key.Def);
					}
					else if (key.IsRaw)
					{
						HoldCombination(key.RawMods, key.RawKey);
					}
					else if (key.Name == MouseLeftName || key.Name == MouseRightName)
					{
						touchTime = Time.realtimeSinceStartupAsDouble;
						restedLong = false;
					}
					else
					{
						Toggle(key.Name);
					}
				}
				Event.current.Use();
			}
		}

		// ---- Options → Interface ----

		public static void OptionRow(Listing_Standard listing)
		{
			bool check = enabled;
			listing.CheckboxLabeled(Texts.Chinese ? "显示虚拟按键" : "Show virtual keys", ref check, Texts.Chinese
				? "开启屏幕虚拟按键。可选择“一级直出”（无二级圆盘，按预设平铺所有按键并通过屏幕上的 ⚙ 实时拖动与调节）或传统的“二级圆盘”（按键盘）。"
				: "Show on-screen virtual keys, either in direct 1st-level mode (no radial hub; edit live via the ⚙ button) or the traditional key wheel.", 30f, 0.6f);
			SetEnabled(check);

			if (enabled)
			{
				string modeLabel = mode == ModeFlat
					? (Texts.Chinese ? "一级直出（无二级菜单）" : "Direct flat buttons")
					: (Texts.Chinese ? "二级圆盘（传统按键盘）" : "Radial wheel");
				if (listing.ButtonTextLabeledPct(Texts.Chinese ? "虚拟按键模式" : "Virtual key mode", modeLabel, 0.6f, TextAnchor.MiddleLeft))
				{
					var choices = new List<FloatMenuOption>
					{
						new FloatMenuOption(Texts.Chinese ? "一级直出（无二级菜单）" : "Direct flat buttons", () => SetMode(ModeFlat)),
						new FloatMenuOption(Texts.Chinese ? "二级圆盘（传统按键盘）" : "Radial wheel", () => SetMode(ModeWheel)),
					};
					Find.WindowStack.Add(new FloatMenu(choices));
				}
			}
		}

		/// <summary>Full key catalog helper shared with Dialog_KeyWheel and Dialog_AddFlatKey.</summary>
		internal struct Choice
		{
			public string Category, Text;
			public WheelKey Key;
		}

		internal static IEnumerable<Choice> BuildChoices(int mods, bool chinese)
		{
			string grey(string s) => "  <color=#999999>" + s + "</color>";
			if (mods == 0)
			{
				foreach (string name in Specials)
				{
					WheelKey key = WheelKey.Named(name);
					yield return new Choice { Category = chinese ? "手机按键" : "Phone keys", Text = key.Label + grey(DescribeBound(key, chinese)), Key = key };
				}
			}
			string keyboard = mods == 0 ? (chinese ? "键盘按键" : "Keyboard") : (chinese ? "组合键" : "Combinations");
			for (int i = 0; i < Keyboard.Length; i++)
			{
				WheelKey key = WheelKey.Raw(mods, Keyboard[i]);
				yield return new Choice { Category = keyboard, Text = key.RawShown, Key = key };
			}
			foreach (KeyBindingDef def in DefDatabase<KeyBindingDef>.AllDefsListForReading.OrderBy(d => d.category != null ? d.category.index : 0))
			{
				string category = def.category != null ? def.category.LabelCap.ToString() : "";
				if (mods == 0)
				{
					var key = new WheelKey(def.defName, def);
					yield return new Choice { Category = category, Text = def.LabelCap + grey(DescribeBound(key, chinese)), Key = key };
					continue;
				}
				int code = GlfwKey(BoundKey(def));
				int index = Array.FindIndex(Keyboard, k => k.Code == code);
				if (index >= 0)
				{
					WheelKey key = WheelKey.Raw(mods, Keyboard[index]);
					yield return new Choice { Category = category, Text = def.LabelCap + grey(key.RawShown), Key = key };
				}
			}
		}

		private static int cachedSigFrame = -1, cachedSigValue;
		private static int cachedChoicesSig = -1, cachedChoicesMods = -1;
		private static bool cachedChoicesCn;
		private static List<Choice> cachedChoices;

		internal static int ChoiceSignature()
		{
			int frame = Time.frameCount;
			if (frame == cachedSigFrame)
			{
				return cachedSigValue;
			}
			unchecked
			{
				int h = 17;
				List<KeyBindingDef> defs = DefDatabase<KeyBindingDef>.AllDefsListForReading;
				int count = defs != null ? defs.Count : 0;
				h = h * 31 + count;
				for (int i = 0; i < count; i++)
				{
					h = h * 31 + (int)BoundKey(defs[i]);
				}
				h = h * 31 + (LanguageDatabase.activeLanguage != null ? LanguageDatabase.activeLanguage.GetHashCode() : 0);
				cachedSigFrame = frame;
				cachedSigValue = h;
				return h;
			}
		}

		internal static IReadOnlyList<Choice> GetCachedChoices(int mods, bool chinese)
		{
			int sig = ChoiceSignature();
			if (cachedChoices == null || cachedChoicesSig != sig || cachedChoicesMods != mods || cachedChoicesCn != chinese)
			{
				cachedChoices = new List<Choice>(BuildChoices(mods, chinese));
				cachedChoicesSig = sig;
				cachedChoicesMods = mods;
				cachedChoicesCn = chinese;
			}
			return cachedChoices;
		}

		internal static string DescribeBound(WheelKey key, bool chinese)
		{
			if (key.IsRaw)
			{
				return chinese ? "按住就是按住 " + key.RawShown : "held: " + key.RawShown + " held";
			}
			if (key.Def == null)
			{
				switch (key.Name)
				{
					case ShiftName:
					case CtrlName:
					case AltName:
						return chinese ? "开关，开着时一直按住" : "switch: held while on";
					case ReportName:
						return chinese ? "出问题时点一下：截图并保存运行数据" : "save screenshot and state";
					case GearName:
						return chinese ? "打开游戏内 HUD 缩放与按键调试面板" : "open HUD scale & key layout editor";
					case MouseLeftName:
						return chinese ? "回到鼠标左键" : "left click mode";
					case MouseRightName:
						return chinese ? "点一下用一次右键，按住半秒锁定" : "tap for once, hold to lock RMB";
					default:
						return chinese ? "开关，点屏幕即为鼠标中键" : "toggle middle mouse click";
				}
			}
			string text = KeyText(key);
			return text.Length == 0 ? (chinese ? "未绑定" : "unbound") : text;
		}
	}

	/// <summary>Setup dialog for traditional radial Wheel mode.</summary>
	internal sealed class Dialog_KeyWheel : Window
	{
		private Vector2 chosenScroll, allScroll;
		private string search = "";
		private bool withCtrl, withShift, withAlt;
		private int cachedMods = -1, cachedSig = -1, cachedChosenSig;
		private bool cachedCn;
		private string cachedNeedle;
		private float cachedAllHeight;
		private readonly HashSet<string> chosenSet = new HashSet<string>();
		private readonly List<KeyWheel.Choice> cachedAll = new List<KeyWheel.Choice>();

		public Dialog_KeyWheel()
		{
			layer = WindowLayer.Super;
			doCloseX = true;
			doCloseButton = false;
			closeOnClickedOutside = true;
			absorbInputAroundWindow = true;
			forcePause = true;
		}

		public override Vector2 InitialSize => new Vector2(900f, 620f);

		public override void DoWindowContents(Rect inRect)
		{
			bool chinese = Texts.Chinese;
			Text.Font = GameFont.Medium;
			Widgets.Label(new Rect(inRect.x, inRect.y, inRect.width - 40f, 36f), chinese ? "自定义按键盘" : "Key wheel");
			Text.Font = GameFont.Small;
			float top = inRect.y + 42f, bottom = inRect.yMax - 44f;
			float half = (inRect.width - 16f) / 2f;
			var left = new Rect(inRect.x, top, half, bottom - top);
			var right = new Rect(inRect.x + half + 16f, top, half, bottom - top);

			List<WheelKey> keys = KeyWheel.Keys.ToList();
			Widgets.Label(new Rect(left.x, left.y, left.width, 26f), chinese ? "按键盘上的按键（按顺序从圆钮旁往两边排）" : "The wheel's keys (in order, from beside the button outwards)");
			var listRect = new Rect(left.x, left.y + 28f, left.width, left.height - 28f);
			float rowH = 38f;
			var view = new Rect(0f, 0f, listRect.width - 16f, Math.Max(listRect.height, keys.Count * rowH + 8f));
			Widgets.DrawMenuSection(listRect);
			Widgets.BeginScrollView(listRect, ref chosenScroll, view);
			bool changed = false;
			for (int i = 0; i < keys.Count; i++)
			{
				var row = new Rect(0f, i * rowH, view.width, rowH);
				if (i % 2 == 1)
				{
					Widgets.DrawLightHighlight(row);
				}
				string custom = KeyWheel.CustomLabel(keys[i]);
				Widgets.Label(new Rect(row.x + 6f, row.y, row.width - 196f, rowH), (custom.Length > 0 ? "<color=#f2c14e>「" + custom + "」</color> " : "") + keys[i].Label + "  <color=#999999>" + KeyWheel.DescribeBound(keys[i], chinese) + "</color>");
				float x = row.xMax - 132f;
				if (Widgets.ButtonText(new Rect(x - 56f, row.y + 4f, 52f, rowH - 8f), chinese ? "改名" : "Name"))
				{
					Find.WindowStack.Add(new Dialog_KeyLabel(keys[i]));
				}
				if (i > 0 && Widgets.ButtonText(new Rect(x, row.y + 4f, 40f, rowH - 8f), "↑"))
				{
					WheelKey d = keys[i];
					keys[i] = keys[i - 1];
					keys[i - 1] = d;
					changed = true;
				}
				if (i < keys.Count - 1 && Widgets.ButtonText(new Rect(x + 44f, row.y + 4f, 40f, rowH - 8f), "↓"))
				{
					WheelKey d = keys[i];
					keys[i] = keys[i + 1];
					keys[i + 1] = d;
					changed = true;
				}
				if (Widgets.ButtonText(new Rect(x + 88f, row.y + 4f, 40f, rowH - 8f), "×"))
				{
					keys.RemoveAt(i);
					changed = true;
					break;
				}
			}
			Widgets.EndScrollView();

			Widgets.Label(new Rect(right.x, right.y, 120f, 26f), chinese ? "点一项添加：" : "Tap one to add:");
			search = Widgets.TextField(new Rect(right.x + 124f, right.y, right.width - 124f, 26f), search);
			var comboRow = new Rect(right.x, right.y + 30f, right.width, 28f);
			Widgets.Label(new Rect(comboRow.x, comboRow.y, 60f, 28f), chinese ? "组合：" : "With:");
			Widgets.CheckboxLabeled(new Rect(comboRow.x + 60f, comboRow.y, 90f, 28f), "Ctrl", ref withCtrl);
			Widgets.CheckboxLabeled(new Rect(comboRow.x + 160f, comboRow.y, 90f, 28f), "Shift", ref withShift);
			Widgets.CheckboxLabeled(new Rect(comboRow.x + 260f, comboRow.y, 90f, 28f), "Alt", ref withAlt);
			int mods = (withCtrl ? LatchedKey.Ctrl.Mod : 0) | (withShift ? LatchedKey.Shift.Mod : 0) | (withAlt ? LatchedKey.Alt.Mod : 0);
			var allRect = new Rect(right.x, comboRow.yMax + 2f, right.width, right.yMax - comboRow.yMax - 2f);
			string needle = search.Trim();
			int chosenSig = 17;
			unchecked
			{
				chosenSig = chosenSig * 31 + keys.Count;
				for (int i = 0; i < keys.Count; i++)
				{
					chosenSig = chosenSig * 31 + (keys[i].Name != null ? keys[i].Name.GetHashCode() : 0);
				}
			}
			int sig = KeyWheel.ChoiceSignature();
			if (cachedMods != mods || cachedCn != chinese || cachedSig != sig || cachedChosenSig != chosenSig || !string.Equals(cachedNeedle, needle, StringComparison.Ordinal))
			{
				chosenSet.Clear();
				for (int i = 0; i < keys.Count; i++)
				{
					chosenSet.Add(keys[i].Name);
				}
				cachedAll.Clear();
				IReadOnlyList<KeyWheel.Choice> raw = KeyWheel.GetCachedChoices(mods, chinese);
				for (int i = 0; i < raw.Count; i++)
				{
					KeyWheel.Choice c = raw[i];
					if (c.Key == null || chosenSet.Contains(c.Key.Name))
					{
						continue;
					}
					if (needle.Length > 0 && c.Text.IndexOf(needle, StringComparison.OrdinalIgnoreCase) < 0 && c.Key.Name.IndexOf(needle, StringComparison.OrdinalIgnoreCase) < 0)
					{
						continue;
					}
					cachedAll.Add(c);
				}
				float h = (mods != 0 ? 30f : 0f) + cachedAll.Count * 32f + 8f;
				for (int i = 0; i < cachedAll.Count; i++)
				{
					if (i == 0 || cachedAll[i].Category != cachedAll[i - 1].Category)
					{
						h += 30f;
					}
				}
				cachedAllHeight = h;
				cachedMods = mods;
				cachedCn = chinese;
				cachedSig = sig;
				cachedChosenSig = chosenSig;
				cachedNeedle = needle;
			}
			var allView = new Rect(0f, 0f, allRect.width - 16f, Math.Max(allRect.height, cachedAllHeight));
			Widgets.DrawMenuSection(allRect);
			Widgets.BeginScrollView(allRect, ref allScroll, allView);
			float y = 0f;
			float visTop = allScroll.y - 4f, visBot = allScroll.y + allRect.height + 4f;
			if (mods != 0)
			{
				if (y + 30f >= visTop && y <= visBot)
				{
					GUI.color = new Color(0.7f, 0.85f, 1f);
					Widgets.Label(new Rect(6f, y + 4f, allView.width - 12f, 26f), chinese ? "现在点下面的按键会添加组合键（" + KeyWheel.ModifierText(mods) + "…）" : "A tap below adds a combination (" + KeyWheel.ModifierText(mods) + "...)");
					GUI.color = Color.white;
				}
				y += 30f;
			}
			string lastCategory = null;
			for (int i = 0; i < cachedAll.Count; i++)
			{
				KeyWheel.Choice choice = cachedAll[i];
				if (choice.Category != lastCategory)
				{
					lastCategory = choice.Category;
					if (y + 30f >= visTop && y <= visBot)
					{
						GUI.color = new Color(1f, 0.85f, 0.5f);
						Widgets.Label(new Rect(6f, y + 4f, allView.width, 26f), choice.Category);
						GUI.color = Color.white;
					}
					y += 30f;
				}
				if (y + 32f >= visTop && y <= visBot)
				{
					var row = new Rect(0f, y, allView.width, 32f);
					Widgets.Label(new Rect(row.x + 14f, row.y + 3f, row.width - 20f, 28f), choice.Text);
					if (Widgets.ButtonInvisible(row))
					{
						keys.Add(choice.Key);
						changed = true;
					}
				}
				y += 32f;
			}
			Widgets.EndScrollView();

			if (changed)
			{
				KeyWheel.SetKeys(keys);
			}

			float bw = 155f;
			if (Widgets.ButtonText(new Rect(inRect.x, inRect.yMax - 38f, bw, 36f), chinese ? "恢复默认按键" : "Default keys"))
			{
				KeyWheel.SetKeys(KeyWheel.Defaults.Select(WheelKey.Named).Where(k => k != null).ToList());
			}
			var back = new Rect(inRect.x + bw + 10f, inRect.yMax - 38f, bw, 36f);
			if (Widgets.ButtonText(back, chinese ? "圆钮放回原处" : "Buttons back"))
			{
				KeyWheel.ResetPlace();
				MouseButtons.ResetPlaces();
			}
			TooltipHandler.TipRegion(back, chinese ? "“按键”“左键”“右键”三个圆钮都放回最初的位置。" : "Puts the three round buttons, Keys, LMB and RMB, back where they first were.");
			if (Widgets.ButtonText(new Rect(inRect.x + (bw + 10f) * 2f, inRect.yMax - 38f, 175f, 36f), chinese ? "界面与按键调控中心" : "HUD & Key Studio"))
			{
				Close();
				HudEditor.Open(1, closeOptions: false);
			}
			if (Widgets.ButtonText(new Rect(inRect.xMax - bw, inRect.yMax - 38f, bw, 36f), chinese ? "完成" : "Done"))
			{
				Close();
			}
		}
	}

	internal sealed class Dialog_KeyLabel : Window
	{
		private const string FieldName = "KeyWheelLabelField";
		private const int MaxLength = 12;
		private readonly WheelKey key;
		private string text;
		private bool focused;

		public Dialog_KeyLabel(WheelKey key)
		{
			this.key = key;
			text = KeyWheel.CustomLabel(key);
			doCloseX = true;
			closeOnClickedOutside = true;
			absorbInputAroundWindow = true;
			forcePause = true;
		}

		public override Vector2 InitialSize => new Vector2(560f, 260f);

		public override void DoWindowContents(Rect inRect)
		{
			bool chinese = Texts.Chinese;
			Text.Font = GameFont.Medium;
			Widgets.Label(new Rect(inRect.x, inRect.y, inRect.width - 40f, 36f), chinese ? "按键上显示的文字" : "Text on the key");
			Text.Font = GameFont.Small;
			string keyText = key.IsRaw ? key.RawShown : KeyWheel.KeyText(key).Replace("\n", "");
			Widgets.Label(new Rect(inRect.x, inRect.y + 40f, inRect.width, 50f), (chinese ? "按键：" : "Key: ") + key.Label + (keyText.Length > 0 ? "  <color=#999999>" + keyText + "</color>" : "")
				+ "\n<color=#999999>" + (chinese ? "建议 2～4 个字，比如“征召”“暂停”。留空就显示原来的按键。" : "Two to four characters fit best. Empty: the key itself.") + "</color>");
			GUI.SetNextControlName(FieldName);
			text = Widgets.TextField(new Rect(inRect.x, inRect.y + 98f, inRect.width, 36f), text);
			if (text.Length > MaxLength)
			{
				text = text.Substring(0, MaxLength);
			}
			if (!focused)
			{
				focused = true;
				GUI.FocusControl(FieldName);
			}
			float bw = 160f, y = inRect.yMax - 38f;
			if (Widgets.ButtonText(new Rect(inRect.x, y, bw, 36f), chinese ? "用功能名" : "Its function"))
			{
				text = key.Label.Length > MaxLength ? key.Label.Substring(0, MaxLength) : key.Label;
			}
			if (Widgets.ButtonText(new Rect(inRect.x + bw + 10f, y, bw, 36f), chinese ? "清除" : "Clear"))
			{
				text = "";
			}
			if (Widgets.ButtonText(new Rect(inRect.xMax - bw, y, bw, 36f), chinese ? "确定" : "OK"))
			{
				Save();
			}
		}

		public override void OnAcceptKeyPressed()
		{
			Save();
		}

		private void Save()
		{
			KeyWheel.SetLabel(key, text);
			Close();
		}
	}

	internal sealed class WheelKey
	{
		public readonly string Name;
		public readonly KeyBindingDef Def;
		public readonly int RawKey = -1, RawMods;
		public readonly string RawShown;

		public WheelKey(string name, KeyBindingDef def)
		{
			Name = name;
			Def = def;
		}

		private WheelKey(string name, int mods, KeyWheel.KeyboardKey key)
		{
			Name = name;
			RawKey = key.Code;
			RawMods = mods;
			RawShown = KeyWheel.ModifierText(mods) + key.Shown;
		}

		public bool IsRaw => RawKey >= 0;

		public bool IsSwitch => Def == null && !IsRaw;

		public static WheelKey Raw(int mods, KeyWheel.KeyboardKey key)
		{
			return new WheelKey(KeyWheel.RawPrefix + KeyWheel.ModifierText(mods) + key.Name, mods, key);
		}

		public static WheelKey Named(string name)
		{
			if (KeyWheel.Specials.Contains(name))
			{
				return new WheelKey(name, null);
			}
			if (name.Length == 5 && name.StartsWith("@Key", StringComparison.Ordinal) && char.IsDigit(name[4]))
			{
				return Raw(0, KeyWheel.Keyboard.First(k => k.Name == name.Substring(4)));
			}
			if (name.StartsWith(KeyWheel.RawPrefix, StringComparison.Ordinal))
			{
				string[] parts = name.Substring(KeyWheel.RawPrefix.Length).Split('+');
				int mods = 0;
				for (int i = 0; i < parts.Length - 1; i++)
				{
					LatchedKey modifier = LatchedKey.All.FirstOrDefault(m => string.Equals(m.Name, parts[i], StringComparison.OrdinalIgnoreCase));
					if (modifier == null)
					{
						return null;
					}
					mods |= modifier.Mod;
				}
				int index = Array.FindIndex(KeyWheel.Keyboard, k => string.Equals(k.Name, parts[parts.Length - 1], StringComparison.OrdinalIgnoreCase));
				return index >= 0 ? Raw(mods, KeyWheel.Keyboard[index]) : null;
			}
			KeyBindingDef def = DefDatabase<KeyBindingDef>.GetNamedSilentFail(name);
			return def != null ? new WheelKey(name, def) : null;
		}

		public string Label
		{
			get
			{
				if (Def != null)
				{
					return Def.LabelCap;
				}
				bool chinese = Texts.Chinese;
				if (IsRaw)
				{
					return (RawMods != 0 ? (chinese ? "组合键 " : "Combination ") : (chinese ? "键盘 " : "Key ")) + RawShown;
				}
				switch (Name)
				{
					case KeyWheel.ShiftName: return "Shift";
					case KeyWheel.CtrlName: return "Ctrl";
					case KeyWheel.AltName: return "Alt";
					case KeyWheel.ReportName: return chinese ? "记录问题" : "Record a problem";
					case KeyWheel.GearName: return chinese ? "界面与按键设置" : "HUD & Key Editor";
					case KeyWheel.MouseLeftName: return chinese ? "鼠标左键" : "Left mouse button";
					case KeyWheel.MouseRightName: return chinese ? "鼠标右键" : "Right mouse button";
					case KeyWheel.SquadTapName: return chinese ? "征召点移模式（开启后已征召小人点地图直接移动/攻击，免长按）" : "Draft Tap-Move mode (tap map to move/attack while drafted)";
					default: return chinese ? "鼠标中键" : "Middle mouse button";
				}
			}
		}
	}
}
