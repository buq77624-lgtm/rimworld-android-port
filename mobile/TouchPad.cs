using System;
using System.Globalization;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// A virtual touchpad (a "precise pointer") that works on the main menu as well as in a game. It is off by default
	/// in mobile.txt (touchPad=1 turns it on): a small tab at the right edge opens it, and tapping the tab again folds it
	/// away. Inside the pad a finger moves an injected mouse pointer (the game's UI is drawn for a mouse, so this is
	/// exactly what the game hit-tests); a tap clicks there, two fingers scroll, and the two zones at the bottom of the
	/// pad hold the left/right mouse button for dragging a slider or painting a selection.
	///
	/// It is drawn after UIRootOnGUI (Entry.AfterUIRootOnGUI) and fed from Touch.Apply, before the finger reaches the
	/// normal touch handling: the touches that begin on the pad or its tab never move the game's camera or press a
	/// window at the finger's place. Outside the pad and the tab nothing changes.
	/// </summary>
	internal static class TouchPad
	{
		private const int Down = 1, Move = 2, Up = 3, Cancel = 4, EditorAction = 5;
		private const int Left = 0, Right = 1;

		private const float TapSeconds = 0.34f;
		private const float HoldSeconds = 0.55f;

		private static bool enabled;
		private static bool open;
		private static float sensitivity = 1f;
		private static float opacity = 0.16f;
		private static bool acceleration = true;
		private static bool scrollOn = true;
		private static bool longPressRight = true;

		private static Vector2 cursor;
		private static bool cursorReady;
		private static int primary = -1, secondary = -1;
		private static Vector2 lastPrimary, lastSecondary;
		private static double downAt;
		private static float travelled;
		private static int heldButton = -1;
		private static bool chipDown;
		private static Vector2 chipDownAt;
		private static bool chipMoved;
		private static int releaseFrames = -1;
		private static int releaseButton = -1;
		private static float scrollCarry;

		private static Rect padPx, chipPx;
		private static Texture2D white;
		private static GUIStyle labelStyle, titleStyle;
		private static int layoutFrame = -1;
		private static int layoutWidth, layoutHeight;

		static TouchPad()
		{
			Settings.Changed += ReloadFromSettings;
			ReloadFromSettings();
		}

		internal static void Start()
		{
			ReloadFromSettings();
		}

		internal static bool Enabled => enabled;
		internal static bool IsOpen => open;
		internal static float Sensitivity => sensitivity;

		/// <summary>From the in-game HUD studio: apply at once (Settings.Set alone does not fire Changed in this process).</summary>
		internal static void SetEnabled(bool on)
		{
			enabled = on;
			Settings.Set("touchPad", on ? "1" : "0");
			if (!on)
			{
				open = false;
				Settings.Set("touchPadOpen", "0");
				Reset();
			}
		}

		internal static void SetSensitivity(float value)
		{
			sensitivity = Mathf.Clamp(value, 0.3f, 3f);
			Settings.Set("touchPadSensitivity", sensitivity.ToString("F2", CultureInfo.InvariantCulture));
		}

		internal static void CenterCursor()
		{
			cursor = new Vector2(Screen.width * 0.5f, Screen.height * 0.5f);
			cursorReady = true;
			if (open) Touch.PadCursor(cursor);
		}

		private static void ReloadFromSettings()
		{
			enabled = Settings.Get("touchPad", false);
			open = enabled && Settings.Get("touchPadOpen", false);
			sensitivity = Number(Settings.Get("touchPadSensitivity", "1"), 1f, 0.3f, 3f);
			opacity = Number(Settings.Get("touchPadOpacity", "0.16"), 0.16f, 0.05f, 0.5f);
			acceleration = Settings.Get("touchPadAccel", true);
			scrollOn = Settings.Get("touchPadScroll", true);
			longPressRight = !"two".Equals(Settings.Get("touchPadRightClick", "long"), StringComparison.OrdinalIgnoreCase);
			if (!enabled)
			{
				Reset();
			}
		}

		private static float Number(string text, float fallback, float min, float max)
		{
			return float.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out float value)
				? Mathf.Clamp(value, min, max)
				: fallback;
		}

		private static double Now => Time.realtimeSinceStartupAsDouble;

		private static float Dp => Mathf.Max(1f, Touch.Density);

		private static float Slop => Mathf.Max(10f, Dp * 7f);

		private static void ComputeRects()
		{
			int w = Mathf.Max(1, Screen.width), h = Mathf.Max(1, Screen.height);
			if (layoutFrame == Time.frameCount && layoutWidth == w && layoutHeight == h)
			{
				return;
			}
			layoutFrame = Time.frameCount;
			layoutWidth = w;
			layoutHeight = h;
			float d = Dp;
			float chipW = Mathf.Clamp(d * 24f, 26f, 72f);
			float chipH = Mathf.Clamp(d * 50f, 56f, 150f);
			chipPx = new Rect(w - chipW - d * 5f, h * 0.40f, chipW, chipH);
			float padW = Mathf.Clamp(w * 0.46f, d * 180f, w * 0.78f);
			float padH = Mathf.Clamp(h * 0.22f, d * 96f, h * 0.32f);
			float bottom = Current.ProgramState == ProgramState.Playing ? h * 0.235f : h * 0.10f;
			padPx = new Rect((w - padW) * 0.5f, h - padH - bottom, padW, padH);
		}

		private static float ZoneHeight => Mathf.Clamp(padPx.height * 0.24f, 26f, 64f);

		private static Rect LeftZone => new Rect(padPx.x, padPx.yMax - ZoneHeight, padPx.width * 0.62f, ZoneHeight);

		private static Rect RightZone => new Rect(padPx.center.x + padPx.width * 0.12f, padPx.yMax - ZoneHeight, padPx.width * 0.26f, ZoneHeight);

		private static int ZoneAt(Vector2 p)
		{
			if (!open || !padPx.Contains(p)) return -1;
			float top = padPx.yMax - ZoneHeight;
			if (p.y < top) return -1;
			if (p.x <= padPx.center.x) return Left;
			if (p.x >= RightZone.x) return Right;
			return -1;
		}

		// ---- input (called from Touch.Apply, before the normal finger handling) ----

		internal static bool Handle(int type, int id, Vector2 pos)
		{
			if (!enabled || type == EditorAction) return false;
			if (LongEventHandler.AnyEventNowOrWaiting) return false;
			ComputeRects();
			if (type == Down)
			{
				if (!Touch.AllReleased && primary < 0 && secondary < 0 && !chipDown)
				{
					// A normal touch is in progress: let it alone.
					return false;
				}
				if (chipPx.Contains(pos))
				{
					ReleasePending();
					chipDown = true;
					chipDownAt = pos;
					chipMoved = false;
					return true;
				}
				if (open && padPx.Contains(pos))
				{
					ReleasePending();
					if (!Touch.AllReleased)
					{
						return true;
					}
					if (primary < 0)
					{
						primary = id;
						lastPrimary = pos;
						downAt = Now;
						travelled = 0f;
						heldButton = ZoneAt(pos);
						if (heldButton >= 0)
						{
							Touch.PadCursor(cursor);
							Touch.PadButton(heldButton, true);
						}
						return true;
					}
					if (secondary < 0 && heldButton < 0)
					{
						secondary = id;
						lastSecondary = pos;
						scrollCarry = 0f;
						return true;
					}
					return true;
				}
				return false;
			}
			if (type == Move)
			{
				if (chipDown)
				{
					if ((pos - chipDownAt).sqrMagnitude > Slop * Slop) chipMoved = true;
					return true;
				}
				if (id == primary)
				{
					Vector2 delta = pos - lastPrimary;
					lastPrimary = pos;
					travelled += delta.magnitude;
					if (secondary >= 0) return true;
					float factor = acceleration
						? Mathf.Clamp(0.45f + delta.magnitude / Mathf.Max(4f, Dp * 9f), 0.45f, 2.4f)
						: 1f;
					MoveCursor(delta * sensitivity * factor);
					return true;
				}
				if (id == secondary && scrollOn)
				{
					float dy = pos.y - lastSecondary.y;
					lastSecondary = pos;
					Scroll(dy);
					return true;
				}
				return false;
			}
			if (type == Up || type == Cancel)
			{
				if (chipDown)
				{
					chipDown = false;
					if (type == Up && !chipMoved && chipPx.Contains(pos))
					{
						Toggle();
					}
					return true;
				}
				if (id == primary)
				{
					bool holding = heldButton >= 0;
					if (holding)
					{
						Touch.PadButton(heldButton, false);
						heldButton = -1;
					}
					else if (type == Up && travelled < Slop)
					{
						double held = Now - downAt;
						if (held < TapSeconds)
						{
							Click(Left);
						}
						else if (longPressRight && held >= HoldSeconds)
						{
							Click(Right);
						}
						else if (!longPressRight)
						{
							Click(Left);
						}
					}
					primary = -1;
					return true;
				}
				if (id == secondary)
				{
					secondary = -1;
					return true;
				}
				return false;
			}
			return false;
		}

		private static void MoveCursor(Vector2 delta)
		{
			cursor.x = Mathf.Clamp(cursor.x + delta.x, 0f, Mathf.Max(0, Screen.width - 1));
			cursor.y = Mathf.Clamp(cursor.y + delta.y, 0f, Mathf.Max(0, Screen.height - 1));
			cursorReady = true;
			Touch.PadCursor(cursor);
		}

		private static void Click(int button)
		{
			if (!cursorReady)
			{
				cursor = new Vector2(Screen.width * 0.5f, Screen.height * 0.5f);
				cursorReady = true;
			}
			// The same snap a finger gets: a cursor that stopped just beside a 24 unit close cross still presses it.
			cursor = TapAssist.Adjust(cursor);
			Touch.PadCursor(cursor);
			Touch.PadButton(button, true);
			releaseButton = button;
			releaseFrames = 2;
		}

		private static void Scroll(float dy)
		{
			if (!scrollOn) return;
			scrollCarry += -dy / Mathf.Max(8f, Dp * 16f);
			if (Mathf.Abs(scrollCarry) >= 0.05f)
			{
				Touch.PadScroll(scrollCarry);
				scrollCarry = 0f;
			}
		}

		private static void ReleasePending()
		{
			if (releaseButton >= 0)
			{
				Touch.PadButton(releaseButton, false);
				releaseButton = -1;
				releaseFrames = -1;
			}
		}

		private static void Toggle()
		{
			open = !open;
			Settings.Set("touchPadOpen", open ? "1" : "0");
			if (open)
			{
				if (!cursorReady)
				{
					cursor = new Vector2(Screen.width * 0.5f, Screen.height * 0.5f);
					cursorReady = true;
				}
				Touch.PadCursor(cursor);
			}
			else
			{
				Reset();
			}
		}

		private static void Reset()
		{
			if (heldButton >= 0)
			{
				Touch.PadButton(heldButton, false);
				heldButton = -1;
			}
			ReleasePending();
			primary = -1;
			secondary = -1;
			chipDown = false;
			chipMoved = false;
			travelled = 0f;
			scrollCarry = 0f;
		}

		// ---- per frame, before the engine dispatches this frame's input (Touch.Step) ----

		internal static void Update()
		{
			if (!enabled) return;
			if (!cursorReady && open)
			{
				cursor = new Vector2(Screen.width * 0.5f, Screen.height * 0.5f);
				cursorReady = true;
				Touch.PadCursor(cursor);
			}
			if (releaseFrames > 0 && --releaseFrames == 0 && releaseButton >= 0)
			{
				Touch.PadButton(releaseButton, false);
				releaseButton = -1;
			}
		}


		// ---- drawing (Entry.AfterUIRootOnGUI) ----

		internal static void OnGui()
		{
			if (!enabled) return;
			if (Event.current == null || Event.current.type != EventType.Repaint) return;
			if (Find.UIRoot == null || LongEventHandler.AnyEventNowOrWaiting) return;
			ComputeRects();
			Matrix4x4 oldMatrix = GUI.matrix;
			Color oldColor = GUI.color;
			int oldDepth = GUI.depth;
			try
			{
				GUI.matrix = Matrix4x4.identity;
				GUI.depth = -1000;
				DrawChip();
				if (open)
				{
					DrawPad();
					if (cursorReady) DrawCursor();
				}
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] touch pad drawing failed: " + e.Message);
			}
			finally
			{
				GUI.matrix = oldMatrix;
				GUI.color = oldColor;
				GUI.depth = oldDepth;
			}
		}

		private static Texture2D White
		{
			get
			{
				if (white == null)
				{
					white = new Texture2D(1, 1, TextureFormat.RGBA32, false);
					white.SetPixel(0, 0, Color.white);
					white.Apply();
				}
				return white;
			}
		}

		private static void Fill(Rect r, Color c)
		{
			if (r.width <= 0f || r.height <= 0f) return;
			Color old = GUI.color;
			GUI.color = c;
			GUI.DrawTexture(r, White);
			GUI.color = old;
		}

		private static void Border(Rect r, Color c, float t)
		{
			Fill(new Rect(r.x, r.y, r.width, t), c);
			Fill(new Rect(r.x, r.yMax - t, r.width, t), c);
			Fill(new Rect(r.x, r.y, t, r.height), c);
			Fill(new Rect(r.xMax - t, r.y, t, r.height), c);
		}

		private static GUIStyle Style(ref GUIStyle style, int size, TextAnchor anchor)
		{
			if (style == null)
			{
				style = new GUIStyle(GUI.skin.label)
				{
					alignment = anchor,
					wordWrap = false,
					clipping = TextClipping.Clip,
				};
			}
			style.fontSize = Mathf.Max(8, size);
			return style;
		}

		private static void DrawChip()
		{
			Color accent = new Color(0.52f, 0.82f, 1f, 0.95f);
			Fill(chipPx, new Color(0.03f, 0.04f, 0.06f, 0.55f));
			Border(chipPx, new Color(0.52f, 0.82f, 1f, 0.45f), 1.5f);
			float cx = chipPx.center.x, cy = chipPx.center.y - chipPx.height * 0.16f;
			float arm = chipPx.width * 0.26f;
			Fill(new Rect(cx - arm, cy - 1f, arm * 2f, 2f), accent);
			Fill(new Rect(cx - 1f, cy - arm, 2f, arm * 2f), accent);
			Fill(new Rect(cx - 2f, cy - 2f, 4f, 4f), Color.white);
			// No text: a minus when the pad is open, a small chevron when it is folded away.
			float iy = chipPx.yMax - chipPx.height * 0.20f;
			if (open)
			{
				Fill(new Rect(cx - arm * 0.6f, iy, arm * 1.2f, 2f), accent);
			}
			else
			{
				for (int k = 0; k < 6; k++)
				{
					Fill(new Rect(cx - arm * 0.55f + k * arm * 0.18f, iy + k * 2f, 2f, 2f), accent);
					Fill(new Rect(cx + arm * 0.55f - k * arm * 0.18f, iy + k * 2f, 2f, 2f), accent);
				}
			}
		}

		private static void DrawPad()
		{
			Color line = new Color(0.55f, 0.75f, 1f, 0.30f);
			Fill(padPx, new Color(0.03f, 0.04f, 0.06f, opacity));
			Border(padPx, line, 2f);
			float d = Dp;
			for (int i = 1; i <= 3; i++)
			{
				float x = padPx.x + padPx.width * i / 4f;
				float y = padPx.y + padPx.height * i / 4f;
				Fill(new Rect(x, padPx.y + 4f, 1f, padPx.height - 8f), new Color(1f, 1f, 1f, 0.05f));
				Fill(new Rect(padPx.x + 4f, y, padPx.width - 8f, 1f), new Color(1f, 1f, 1f, 0.05f));
			}
			GUIStyle title = Style(ref titleStyle, Mathf.RoundToInt(Mathf.Clamp(d * 5.5f, 10f, 18f)), TextAnchor.UpperLeft);
			GUI.color = new Color(0.85f, 0.92f, 1f, 0.85f);
			GUI.Label(new Rect(padPx.x + Dp * 4f, padPx.y + Dp * 2.5f, padPx.width - Dp * 8f, Dp * 9f),
				"虚拟触控板 · 滑动移动 / 轻点点击 / 双指滚动", title);
			GUI.color = Color.white;

			Rect lz = LeftZone, rz = RightZone;
			Fill(lz, heldButton == Left ? new Color(0.35f, 0.75f, 1f, 0.35f) : new Color(1f, 1f, 1f, 0.06f));
			Fill(rz, heldButton == Right ? new Color(0.35f, 0.75f, 1f, 0.35f) : new Color(1f, 1f, 1f, 0.06f));
			GUIStyle zone = Style(ref labelStyle, Mathf.RoundToInt(Mathf.Clamp(d * 4.5f, 9f, 15f)), TextAnchor.MiddleCenter);
			GUI.color = new Color(0.9f, 0.95f, 1f, 0.9f);
			GUI.Label(lz, "左键拖拽", zone);
			GUI.Label(rz, "右键", zone);
			GUI.color = Color.white;
		}

		private static void DrawCursor()
		{
			Color c = new Color(0.58f, 0.9f, 1f, 0.95f);
			float x = cursor.x, y = cursor.y;
			float arm = Mathf.Clamp(Dp * 5f, 8f, 18f);
			Fill(new Rect(x - arm, y - 1f, arm * 2f, 2f), c);
			Fill(new Rect(x - 1f, y - arm, 2f, arm * 2f), c);
			Fill(new Rect(x - 3f, y - 3f, 6f, 6f), new Color(1f, 1f, 1f, 0.95f));
			Fill(new Rect(x - 2f, y - 2f, 4f, 4f), c);
		}
	}
}
