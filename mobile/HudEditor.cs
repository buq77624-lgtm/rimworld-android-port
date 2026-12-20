using System;
using System.Collections.Generic;
using System.Linq;
using RimWorld;
using UnityEngine;
using Verse;
using Verse.Sound;

namespace PortMobile
{
	/// <summary>
	/// Dedicated, non-blocking mobile-game-style studio ("布局与界面调控中心") for tuning both
	/// overall UI scale / individual vanilla HUD regions and 1st-level virtual keys directly over the live canvas.
	/// Draws click-through alignment/HUD guides in Entry.AfterUIRootOnGUI(), hosts compact Super-layer
	/// floating control bars, and coordinates the dockable Dialog_HudAndKeys inspector drawer.
	/// </summary>
	internal static class HudEditor
	{
		internal enum DockSide
		{
			Left,
			Center,
			Right
		}

		private sealed class StudioSnapshot
		{
			public float UiScale;
			public bool RightLink;
			public float RightScale;
			public float RightInfoScale;
			public bool RightBacking;
			public float MainBarScale;
			public float ResourceScale;
			public float ResourceHeightFrac;
			public float ResourceWidthScale;
			public float BottomLeftScale;
			public float LearningHelperScale;
			public bool KeysEnabled;
			public string KeyMode;
			public float FlatSize;
			public float FlatAlpha;
			public string FlatShape;
			public List<KeyWheel.FlatButton> Buttons;
			public Sticks.Snapshot Sticks;
		}

		private const int TopBarWindowId = 73196180;
		private const int MiniBarWindowId = 73196181;

		internal static bool IsOpen { get; private set; }
		internal static int ActiveTab { get; set; }
		internal static bool Collapsed { get; private set; }
		internal static DockSide Dock { get; private set; } = DockSide.Left;
		internal static bool ShowHudGuides { get; set; } = true;
		internal static bool SnapToGrid { get; set; } = true;
		internal static float NudgeStep { get; set; } = 2f;
		internal static string HighlightZoneId { get; private set; }
		internal static bool ModalSubDialogOpen => IsOpen && Find.WindowStack != null && (Find.WindowStack.WindowOfType<Dialog_AddFlatKey>() != null || Find.WindowStack.WindowOfType<Dialog_KeyWheel>() != null);
		internal static Rect TopBarRect { get; private set; }
		internal static Rect MiniBarRect { get; private set; }
		internal static Rect DrawerRect { get; set; }
		internal static int OverlapCount { get; private set; }
		internal static string StatusText { get; private set; } = "";
		internal static double StatusUntil { get; private set; }
		internal static bool SuppressDrawerClose { get; set; }

		private static string pendingHighlightZoneId;
		private static readonly HashSet<string> overlappingButtonIds = new HashSet<string>();
		private static readonly bool[] stickOverlapping = new bool[Sticks.Elements];
		private static readonly Rect[] stickRects = new Rect[Sticks.Elements];
		private static Rect[] buttonRects = Array.Empty<Rect>();
		private static readonly List<HudScale.HudZoneRect> cachedZones = new List<HudScale.HudZoneRect>();
		private static StudioSnapshot snapshot;

		internal static void SetStatus(string msg)
		{
			StatusText = msg ?? "";
			StatusUntil = Time.realtimeSinceStartupAsDouble + 3.5;
		}

		internal static void SetHoverZone(string zoneId)
		{
			pendingHighlightZoneId = zoneId;
		}

		internal static bool IsButtonOverlapping(string id)
		{
			return !string.IsNullOrEmpty(id) && overlappingButtonIds.Contains(id);
		}

		internal static void CaptureSnapshot()
		{
			snapshot = new StudioSnapshot
			{
				UiScale = UiScale.Current,
				RightLink = HudScale.RightHudLink,
				RightScale = HudScale.RightHudScale,
				RightInfoScale = HudScale.RightHudInfoScale,
				RightBacking = HudScale.RightHudBacking,
				MainBarScale = HudScale.MainBarScale,
				ResourceScale = HudScale.ResourceScale,
				ResourceHeightFrac = HudScale.ResourceHeightFrac,
				ResourceWidthScale = HudScale.ResourceWidthScale,
				BottomLeftScale = HudScale.BottomLeftScale,
				LearningHelperScale = HudScale.LearningHelperScale,
				KeysEnabled = KeyWheel.ConfiguredEnabled,
				KeyMode = KeyWheel.Mode,
				FlatSize = KeyWheel.FlatSize,
				FlatAlpha = KeyWheel.FlatAlpha,
				FlatShape = KeyWheel.FlatShape,
				Buttons = KeyWheel.CloneFlatButtons(),
				Sticks = Sticks.Capture(),
			};
		}

		internal static void Open(int initialTab = 0, bool closeOptions = true)
		{
			if (!IsOpen)
			{
				CaptureSnapshot();
				Settings.SetDeferred(true);
			}
			if (closeOptions && Current.ProgramState == ProgramState.Playing && Find.WindowStack != null)
			{
				Find.WindowStack.WindowOfType<Dialog_Options>()?.Close();
			}
			IsOpen = true;
			Collapsed = false;
			ActiveTab = initialTab == 1 ? 1 : initialTab == 2 ? 2 : 0;
			Dock = Current.ProgramState == ProgramState.Playing
				? (ActiveTab == 0 ? DockSide.Left : DockSide.Right)
				: DockSide.Center;
			if (Current.ProgramState == ProgramState.Playing && KeyWheel.IsFlatMode)
			{
				KeyWheel.EditMode = true;
			}
			Sticks.EditMode = ActiveTab == 2;
			EnsureDrawerOpen();
		}

		internal static void ToggleOpen(int initialTab = 0)
		{
			if (IsOpen)
			{
				Close(save: true);
			}
			else
			{
				Open(initialTab, closeOptions: false);
			}
		}

		internal static void EnsureDrawerOpen()
		{
			if (Find.WindowStack == null || Collapsed)
			{
				return;
			}
			var existing = Find.WindowStack.WindowOfType<Dialog_HudAndKeys>();
			if (existing == null)
			{
				Find.WindowStack.Add(new Dialog_HudAndKeys());
			}
			else
			{
				existing.ApplyDockPosition(avoidSticks: true);
			}
		}

		internal static void Close(bool save = true)
		{
			IsOpen = false;
			Collapsed = false;
			KeyWheel.EditMode = false;
			Sticks.EditMode = false;
			TopBarRect = default(Rect);
			MiniBarRect = default(Rect);
			DrawerRect = default(Rect);
			overlappingButtonIds.Clear();
			OverlapCount = 0;
			pendingHighlightZoneId = null;
			HighlightZoneId = null;
			try
			{
				if (save)
				{
					KeyWheel.SaveFlatButtons();
				}
			}
			finally
			{
				Settings.SetDeferred(false, flushOnEnd: true);
			}
			var existing = Find.WindowStack?.WindowOfType<Dialog_HudAndKeys>();
			if (existing != null)
			{
				SuppressDrawerClose = true;
				try
				{
					existing.Close();
				}
				finally
				{
					SuppressDrawerClose = false;
				}
			}
		}

		internal static void SetCollapsed(bool collapsed)
		{
			if (Current.ProgramState != ProgramState.Playing)
			{
				Collapsed = false;
				EnsureDrawerOpen();
				return;
			}
			Collapsed = collapsed;
			if (collapsed)
			{
				var existing = Find.WindowStack?.WindowOfType<Dialog_HudAndKeys>();
				if (existing != null)
				{
					SuppressDrawerClose = true;
					try
					{
						existing.Close();
					}
					finally
					{
						SuppressDrawerClose = false;
					}
				}
				DrawerRect = default(Rect);
			}
			else
			{
				EnsureDrawerOpen();
			}
		}

		internal static void CycleDock()
		{
			SetDock(Dock == DockSide.Left ? DockSide.Center : Dock == DockSide.Center ? DockSide.Right : DockSide.Left);
			Find.WindowStack?.WindowOfType<Dialog_HudAndKeys>()?.ApplyDockPosition();
		}

		/// <summary>The drawer takes this side (the drawer moves itself off the sticks when it is opened).</summary>
		internal static void SetDock(DockSide side)
		{
			Dock = side;
		}

		internal static void RevertSnapshot()
		{
			if (snapshot == null)
			{
				return;
			}
			UiScale.SetScale(snapshot.UiScale);
			HudScale.SetRightHudLink(snapshot.RightLink);
			HudScale.SetRightHudScale(snapshot.RightScale);
			HudScale.SetRightHudInfoScale(snapshot.RightInfoScale);
			HudScale.SetRightHudBacking(snapshot.RightBacking);
			HudScale.SetMainBarScale(snapshot.MainBarScale);
			HudScale.SetResourceScale(snapshot.ResourceScale);
			HudScale.SetResourceHeightFrac(snapshot.ResourceHeightFrac);
			HudScale.SetResourceWidthScale(snapshot.ResourceWidthScale);
			HudScale.SetBottomLeftScale(snapshot.BottomLeftScale);
			HudScale.SetLearningHelperScale(snapshot.LearningHelperScale);
			KeyWheel.RestoreFlatSnapshot(snapshot.Buttons, snapshot.FlatSize, snapshot.FlatAlpha, snapshot.FlatShape, snapshot.KeysEnabled, snapshot.KeyMode);
			Sticks.Restore(snapshot.Sticks);
			if (Current.ProgramState == ProgramState.Playing && KeyWheel.IsFlatMode)
			{
				KeyWheel.EditMode = true;
			}
			Find.WindowStack?.WindowOfType<Dialog_HudAndKeys>()?.ApplyDockPosition();
			SoundDefOf.Tick_Low.PlayOneShotOnCamera();
			SetStatus(Texts.Chinese ? "已恢复至进入编辑前的设置" : "Reverted to snapshot");
		}

		internal static bool CoversUiPoint(Vector2 ui)
		{
			if (!IsOpen)
			{
				return false;
			}
			if (ModalSubDialogOpen)
			{
				return true;
			}
			if (TopBarRect.width > 1f && TopBarRect.Contains(ui))
			{
				return true;
			}
			if (Collapsed && MiniBarRect.width > 1f && MiniBarRect.Contains(ui))
			{
				return true;
			}
			if (!Collapsed && DrawerRect.width > 1f && DrawerRect.Contains(ui))
			{
				return true;
			}
			return false;
		}

		public static void OnGui()
		{
			if (!IsOpen || Find.WindowStack == null || LongEventHandler.ShouldWaitForEvent)
			{
				TopBarRect = default(Rect);
				MiniBarRect = default(Rect);
				return;
			}
			bool modalOpen = ModalSubDialogOpen;
			if (Current.ProgramState != ProgramState.Playing)
			{
				TopBarRect = default(Rect);
				MiniBarRect = default(Rect);
				if (!modalOpen && Find.WindowStack.WindowOfType<Dialog_HudAndKeys>() == null)
				{
					Close(save: true);
				}
				return;
			}
			if (Find.UIRoot?.screenshotMode != null && Find.UIRoot.screenshotMode.FiltersCurrentEvent)
			{
				return;
			}

			HudScale.GetVisualZoneRects(cachedZones);
			RecomputeOverlaps();

			if (!modalOpen && Event.current != null && Event.current.type == EventType.Repaint)
			{
				HighlightZoneId = pendingHighlightZoneId;
				DrawCanvasOverlay(Texts.Chinese);
				pendingHighlightZoneId = null;
			}

			if (!modalOpen)
			{
				float screenW = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
				float barW = Mathf.Clamp(screenW - 24f, 320f, 780f);
				Rect rawTop = new Rect((screenW - barW) * 0.5f, 6f, barW, 40f);
				TopBarRect = Cutout.ClearOf(rawTop);
				Find.WindowStack.ImmediateWindow(TopBarWindowId, TopBarRect, WindowLayer.Super, () => DrawTopBar(TopBarRect.AtZero()), doBackground: false, absorbInputAroundWindow: false, shadowAlpha: 0f);

				if (Collapsed && ActiveTab == 1 && KeyWheel.Enabled && KeyWheel.IsFlatMode && KeyWheel.SelectedFlatButton() != null)
				{
					float miniW = Mathf.Clamp(screenW - 24f, 320f, 600f);
					Rect rawMini = new Rect((screenW - miniW) * 0.5f, TopBarRect.yMax + 4f, miniW, 34f);
					MiniBarRect = Cutout.ClearOf(rawMini);
					Find.WindowStack.ImmediateWindow(MiniBarWindowId, MiniBarRect, WindowLayer.Super, () => DrawMiniBar(MiniBarRect.AtZero()), doBackground: false, absorbInputAroundWindow: false, shadowAlpha: 0f);
				}
				else
				{
					MiniBarRect = default(Rect);
				}
			}
			else
			{
				TopBarRect = default(Rect);
				MiniBarRect = default(Rect);
			}
		}

		private static Rect EstimatedButtonRect(KeyWheel.FlatButton b)
		{
			if (b.ShownRect.width > 1f)
			{
				return b.ShownRect;
			}
			float sw = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
			float sh = UI.screenHeight > 0 ? UI.screenHeight : 576f;
			float unit = Mathf.Clamp(sh / 576f, 0.85f, 1.65f);
			string shName = (b.Shape == "circle" || b.Shape == "rounded" || b.Shape == "pill") ? b.Shape : KeyWheel.FlatShape;
			float sz = (b.Size > 1f ? b.Size : KeyWheel.FlatSize) * unit;
			float bw = shName == "pill" ? sz * 1.48f : sz;
			float bh = shName == "pill" ? sz * 0.84f : sz;
			return new Rect(b.Nx * sw - bw * 0.5f, b.Ny * sh - bh * 0.5f, bw, bh);
		}

		private static void RecomputeOverlaps()
		{
			overlappingButtonIds.Clear();
			Array.Clear(stickOverlapping, 0, stickOverlapping.Length);
			OverlapCount = 0;
			// The sticks and their click buttons (the third page): what they lie over is counted with the rest, and they
			// are outlined in red on that page.
			int stickCount = stickRects.Length;
			for (int i = 0; i < stickCount; i++)
			{
				stickRects[i] = (Sticks.IsOn(i) || ActiveTab == 2) ? Sticks.UiRect(i).ContractedBy(0.5f) : default(Rect);
			}
			for (int i = 0; i < stickCount; i++)
			{
				if (stickRects[i].width < 1f)
				{
					continue;
				}
				for (int j = i + 1; j < stickCount; j++)
				{
					if (stickRects[j].width >= 1f && stickRects[i].Overlaps(stickRects[j]))
					{
						OverlapCount++;
						stickOverlapping[i] = stickOverlapping[j] = true;
					}
				}
				for (int z = 0; z < cachedZones.Count; z++)
				{
					if (stickRects[i].Overlaps(cachedZones[z].Rect))
					{
						OverlapCount++;
						stickOverlapping[i] = true;
					}
				}
			}
			if (!KeyWheel.Enabled || !KeyWheel.IsFlatMode)
			{
				return;
			}
			List<KeyWheel.FlatButton> buttons = KeyWheel.FlatButtons;
			if (buttonRects.Length < buttons.Count)
			{
				buttonRects = new Rect[Math.Max(buttons.Count, buttonRects.Length * 2)];
			}
			Rect[] rects = buttonRects;
			for (int i = 0; i < buttons.Count; i++)
			{
				rects[i] = EstimatedButtonRect(buttons[i]).ContractedBy(0.5f);
			}
			for (int i = 0; i < buttons.Count; i++)
			{
				for (int j = i + 1; j < buttons.Count; j++)
				{
					if (rects[i].Overlaps(rects[j]))
					{
						OverlapCount++;
						overlappingButtonIds.Add(buttons[i].Id);
						overlappingButtonIds.Add(buttons[j].Id);
					}
				}
				for (int z = 0; z < cachedZones.Count; z++)
				{
					if (rects[i].Overlaps(cachedZones[z].Rect))
					{
						OverlapCount++;
						overlappingButtonIds.Add(buttons[i].Id);
					}
				}
				for (int s = 0; s < stickCount; s++)
				{
					if (stickRects[s].width >= 1f && rects[i].Overlaps(stickRects[s]))
					{
						OverlapCount++;
						overlappingButtonIds.Add(buttons[i].Id);
						stickOverlapping[s] = true;
					}
				}
			}
		}

		/// <summary>Whether a stick or click button lies over a virtual key, a HUD zone or another stick (Sticks draws it red).</summary>
		internal static bool IsStickOverlapping(int element)
		{
			return element >= 0 && element < stickOverlapping.Length && stickOverlapping[element];
		}

		/// <summary>Whether a studio rect (the drawer) would lie over a stick or click button that is shown.</summary>
		internal static bool OverlapsSticks(Rect rect)
		{
			for (int i = 0; i < Sticks.Elements; i++)
			{
				if ((Sticks.IsOn(i) || ActiveTab == 2) && rect.Overlaps(Sticks.UiRect(i)))
				{
					return true;
				}
			}
			return false;
		}

		private static void DrawCanvasOverlay(bool cn)
		{
			float w = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
			float h = UI.screenHeight > 0 ? UI.screenHeight : 576f;

			// 1. Snap grid & center axes while editing virtual buttons
			if (ActiveTab == 1 && SnapToGrid && KeyWheel.Enabled && KeyWheel.IsFlatMode)
			{
				float step = 32f * Mathf.Clamp(w / 1024f, 0.7f, 2f);
				Color gridCol = new Color(1f, 1f, 1f, 0.045f);
				for (float gx = step; gx < w; gx += step)
				{
					Widgets.DrawBoxSolid(new Rect(gx, 0f, 1f, h), gridCol);
				}
				for (float gy = step; gy < h; gy += step)
				{
					Widgets.DrawBoxSolid(new Rect(0f, gy, w, 1f), gridCol);
				}
				Color centerCol = new Color(0.45f, 0.78f, 1f, 0.14f);
				Widgets.DrawBoxSolid(new Rect(w * 0.5f, 0f, 1f, h), centerCol);
				Widgets.DrawBoxSolid(new Rect(0f, h * 0.5f, w, 1f), centerCol);
			}

			// 2. Vanilla HUD zone outlines & % pill badges
			if (ShowHudGuides && !Compat.On)
			{
				Color oldCol = GUI.color;
				GameFont oldFont = Text.Font;
				TextAnchor oldAnchor = Text.Anchor;
				bool oldWrap = Text.WordWrap;
				Text.Font = GameFont.Tiny;
				Text.Anchor = TextAnchor.MiddleCenter;
				Text.WordWrap = false;

				for (int i = 0; i < cachedZones.Count; i++)
				{
					HudScale.HudZoneRect z = cachedZones[i];
					bool hl = HighlightZoneId == z.Id;
					if (hl)
					{
						Widgets.DrawBoxSolid(z.Rect, new Color(z.Color.r, z.Color.g, z.Color.b, 0.12f));
					}
					DrawOutline(z.Rect, hl ? 2f : 1f, new Color(z.Color.r, z.Color.g, z.Color.b, hl ? 0.96f : 0.52f));

					string tagText = (cn ? z.LabelCn : z.LabelEn) + " " + Mathf.RoundToInt(z.Scale * 100f) + "%";
					float tagW = Mathf.Clamp(Text.CalcSize(tagText).x + 12f, 54f, Mathf.Max(54f, z.Rect.width - 4f));
					float tagH = 18f;
					float tagX = z.Rect.x >= w * 0.5f ? Mathf.Max(z.Rect.x + 2f, z.Rect.xMax - tagW - 4f) : z.Rect.x + 4f;
					float tagY = z.Rect.y < h * 0.45f ? Mathf.Max(2f, z.Rect.yMax - tagH - 2f) : z.Rect.y + 2f;
					if (z.Id == "bar")
					{
						tagX = w * 0.5f - tagW * 0.5f;
						tagY = z.Rect.y - tagH - 2f;
					}
					var tagRect = new Rect(tagX, tagY, tagW, tagH);
					Widgets.DrawBoxSolid(tagRect, new Color(0.06f, 0.08f, 0.11f, hl ? 0.92f : 0.78f));
					DrawOutline(tagRect, 1f, new Color(z.Color.r, z.Color.g, z.Color.b, hl ? 0.95f : 0.55f));
					GUI.color = z.Color;
					Widgets.Label(tagRect, tagText);
				}

				Text.WordWrap = oldWrap;
				Text.Anchor = oldAnchor;
				Text.Font = oldFont;
				GUI.color = oldCol;
			}

			// 3. Magnetic alignment crosshairs & live (x, y) badge while dragging a button
			int dragIdx = KeyWheel.DraggingFlatIndex;
			if (dragIdx >= 0 && dragIdx < KeyWheel.FlatButtons.Count)
			{
				Color snapCol = new Color(0.25f, 0.90f, 1f, 0.88f);
				if (KeyWheel.HasGuideX)
				{
					Widgets.DrawBoxSolid(new Rect(KeyWheel.GuideX, 0f, 1f, h), snapCol);
				}
				if (KeyWheel.HasGuideY)
				{
					Widgets.DrawBoxSolid(new Rect(0f, KeyWheel.GuideY, w, 1f), snapCol);
				}
				KeyWheel.FlatButton b = KeyWheel.FlatButtons[dragIdx];
				Rect sr = EstimatedButtonRect(b);
				string coords = "(" + Mathf.RoundToInt(b.Nx * 1024f) + ", " + Mathf.RoundToInt(b.Ny * 576f) + ")";
				var pill = new Rect(Mathf.Clamp(sr.center.x - 42f, 4f, w - 88f), sr.y > 26f ? sr.y - 22f : sr.yMax + 4f, 84f, 18f);
				Color oldCol = GUI.color;
				GameFont oldFont = Text.Font;
				TextAnchor oldAnchor = Text.Anchor;
				Widgets.DrawBoxSolid(pill, new Color(0.05f, 0.07f, 0.11f, 0.90f));
				DrawOutline(pill, 1f, snapCol);
				GUI.color = Color.white;
				Text.Font = GameFont.Tiny;
				Text.Anchor = TextAnchor.MiddleCenter;
				Widgets.Label(pill, coords);
				Text.Anchor = oldAnchor;
				Text.Font = oldFont;
				GUI.color = oldCol;
			}
		}

		private struct BarItem
		{
			public string Label;
			public float Weight;
			public bool Active;
			public Color? Accent;
			public Action OnClick;
		}

		private static void DrawTopBar(Rect r)
		{
			bool cn = Texts.Chinese;
			Widgets.DrawBoxSolid(r, new Color(0.08f, 0.10f, 0.14f, 0.92f));
			DrawOutline(r, 1f, new Color(0.35f, 0.45f, 0.62f, 0.65f));

			string dockText = Dock == DockSide.Left ? (cn ? "靠左" : "Left") : Dock == DockSide.Center ? (cn ? "居中" : "Mid") : (cn ? "靠右" : "Right");
			// The three pages. What else the bar carries belongs to the page: the zone guides to the first two, the
			// snap and the drag/test switch to the virtual keys. The sticks page has nothing but its four controls.
			var items = new List<BarItem>
			{
				new BarItem
				{
					Label = cn ? "界面大小" : "HUD Size",
					Weight = 1.25f,
					Active = ActiveTab == 0,
					OnClick = () =>
					{
						ActiveTab = 0;
						Sticks.EditMode = false;
						if (Collapsed) SetCollapsed(false);
					}
				},
				new BarItem
				{
					Label = cn ? "虚拟按键" : "Keys",
					Weight = 1.25f,
					Active = ActiveTab == 1,
					OnClick = () =>
					{
						ActiveTab = 1;
						Sticks.EditMode = false;
						if (KeyWheel.IsFlatMode) KeyWheel.EditMode = true;
						if (Collapsed) SetCollapsed(false);
					}
				},
				new BarItem
				{
					Label = cn ? "摇杆" : "Sticks",
					Weight = 1.0f,
					Active = ActiveTab == 2,
					OnClick = () =>
					{
						ActiveTab = 2;
						Sticks.EditMode = true;
						if (Collapsed) SetCollapsed(false);
					}
				},
			};

			if (ActiveTab != 2)
			{
				items.Add(new BarItem
				{
					Label = cn ? "分区框" : "Guides",
					Weight = 1.0f,
					Active = ShowHudGuides,
					OnClick = () => ShowHudGuides = !ShowHudGuides
				});
			}
			if (ActiveTab == 1)
			{
				items.Add(new BarItem
				{
					Label = cn ? "吸附" : "Snap",
					Weight = 0.85f,
					Active = SnapToGrid,
					OnClick = () => SnapToGrid = !SnapToGrid
				});
				items.Add(new BarItem
				{
					Label = KeyWheel.EditMode ? (cn ? "拖动中" : "Drag") : (cn ? "试按中" : "Test"),
					Weight = 1.05f,
					Active = KeyWheel.EditMode,
					Accent = KeyWheel.EditMode ? (Color?)new Color(0.95f, 0.72f, 0.22f) : new Color(0.45f, 0.86f, 0.55f),
					OnClick = () =>
					{
						KeyWheel.EditMode = !KeyWheel.EditMode;
						if (!KeyWheel.EditMode) KeyWheel.SaveFlatButtons();
					}
				});
			}

			items.Add(new BarItem
			{
				Label = dockText,
				Weight = 0.85f,
				Active = false,
				OnClick = CycleDock
			});
			items.Add(new BarItem
			{
				Label = Collapsed ? (cn ? "展开" : "Panel") : (cn ? "收起" : "Hide"),
				Weight = 0.85f,
				Active = !Collapsed,
				OnClick = () => SetCollapsed(!Collapsed)
			});

			if (OverlapCount > 0)
			{
				items.Add(new BarItem
				{
					Label = "⚠" + OverlapCount + (cn ? "重叠" : "Ovlp"),
					Weight = 1.05f,
					Active = true,
					Accent = new Color(0.96f, 0.35f, 0.35f),
					OnClick = () => SetStatus(cn ? ("当前共有 " + OverlapCount + " 处按钮/HUD 重叠（红框标出）") : (OverlapCount + " overlaps highlighted in red"))
				});
			}

			items.Add(new BarItem
			{
				Label = cn ? "撤销" : "Undo",
				Weight = 0.85f,
				Active = false,
				OnClick = RevertSnapshot
			});
			items.Add(new BarItem
			{
				Label = cn ? "保存退出" : "Save",
				Weight = 1.25f,
				Active = true,
				Accent = new Color(0.32f, 0.78f, 0.45f),
				OnClick = () => Close(save: true)
			});

			DrawFlexBarRow(r.ContractedBy(6f, 5f), items);
		}

		private static void DrawMiniBar(Rect r)
		{
			bool cn = Texts.Chinese;
			KeyWheel.FlatButton sel = KeyWheel.SelectedFlatButton();
			if (sel == null)
			{
				return;
			}
			Widgets.DrawBoxSolid(r, new Color(0.08f, 0.11f, 0.15f, 0.90f));
			DrawOutline(r, 1f, new Color(0.85f, 0.65f, 0.22f, 0.65f));

			Rect inner = r.ContractedBy(6f, 4f);
			string title = (string.IsNullOrEmpty(sel.Label) ? sel.Name : sel.Label)
				+ " (" + Mathf.RoundToInt(sel.Nx * 1024f) + "," + Mathf.RoundToInt(sel.Ny * 576f) + ")";
			float infoW = Mathf.Min(138f, inner.width * 0.27f);
			Color old = GUI.color;
			GameFont oldFont = Text.Font;
			TextAnchor oldAnchor = Text.Anchor;
			Text.Font = GameFont.Tiny;
			Text.Anchor = TextAnchor.MiddleLeft;
			GUI.color = new Color(0.95f, 0.85f, 0.45f);
			Widgets.Label(new Rect(inner.x + 2f, inner.y, infoW - 4f, inner.height), title);
			Text.Anchor = oldAnchor;
			Text.Font = oldFont;
			GUI.color = old;

			float stepX = NudgeStep / 1024f, stepY = NudgeStep / 576f;
			var items = new List<BarItem>
			{
				new BarItem { Label = cn ? "尺寸-" : "S-", Weight = 1.0f, OnClick = () => AdjustSelectedSize(sel, -2f) },
				new BarItem { Label = cn ? "尺寸+" : "S+", Weight = 1.0f, OnClick = () => AdjustSelectedSize(sel, 2f) },
				new BarItem { Label = "←", Weight = 0.65f, OnClick = () => NudgeButton(sel, -stepX, 0f) },
				new BarItem { Label = "↑", Weight = 0.65f, OnClick = () => NudgeButton(sel, 0f, -stepY) },
				new BarItem { Label = "↓", Weight = 0.65f, OnClick = () => NudgeButton(sel, 0f, stepY) },
				new BarItem { Label = "→", Weight = 0.65f, OnClick = () => NudgeButton(sel, stepX, 0f) },
				new BarItem { Label = cn ? "复制" : "Copy", Weight = 0.95f, OnClick = () => KeyWheel.DuplicateFlatButton(sel.Id) },
				new BarItem { Label = cn ? "删" : "Del", Weight = 0.80f, Accent = new Color(0.95f, 0.45f, 0.45f), OnClick = () => KeyWheel.RemoveFlatButton(sel.Id) },
				new BarItem { Label = cn ? "+加键" : "+Add", Weight = 1.0f, Active = true, OnClick = () => Find.WindowStack.Add(new Dialog_AddFlatKey()) },
			};

			Rect btnArea = new Rect(inner.x + infoW, inner.y, inner.width - infoW, inner.height);
			DrawFlexBarRow(btnArea, items);
		}

		private static void AdjustSelectedSize(KeyWheel.FlatButton sel, float delta)
		{
			if (sel.Size > 1f)
			{
				sel.Size = Mathf.Clamp(sel.Size + delta, 22f, 80f);
				KeyWheel.SaveFlatButtons();
			}
			else
			{
				KeyWheel.SetFlatStyle(KeyWheel.FlatSize + delta, KeyWheel.FlatAlpha, KeyWheel.FlatShape);
			}
		}

		private static void NudgeButton(KeyWheel.FlatButton sel, float dx, float dy)
		{
			sel.Nx = Mathf.Clamp(sel.Nx + dx, 0.02f, 0.98f);
			sel.Ny = Mathf.Clamp(sel.Ny + dy, 0.02f, 0.98f);
			KeyWheel.SaveFlatButtons();
		}

		private static void DrawFlexBarRow(Rect area, List<BarItem> items)
		{
			if (items.Count == 0 || area.width < 10f)
			{
				return;
			}
			const float gap = 4f;
			float totalWeight = 0f;
			for (int i = 0; i < items.Count; i++) totalWeight += items[i].Weight;
			float avail = Mathf.Max(20f, area.width - gap * (items.Count - 1));
			float x = area.x;

			GameFont oldFont = Text.Font;
			Color oldCol = GUI.color;
			Text.Font = GameFont.Tiny;
			for (int i = 0; i < items.Count; i++)
			{
				BarItem it = items[i];
				float w = (i == items.Count - 1) ? (area.xMax - x) : Mathf.Floor(avail * (it.Weight / totalWeight));
				var rect = new Rect(x, area.y, Mathf.Max(16f, w), area.height);
				if (it.Accent.HasValue)
				{
					Color ac = it.Accent.Value;
					Widgets.DrawBoxSolid(rect, new Color(ac.r, ac.g, ac.b, it.Active ? 0.28f : 0.14f));
					GUI.color = ac;
				}
				else if (it.Active)
				{
					Widgets.DrawBoxSolid(rect, new Color(0.82f, 0.60f, 0.16f, 0.30f));
					GUI.color = new Color(1f, 0.86f, 0.38f);
				}
				else
				{
					GUI.color = Color.white;
				}
				if (Widgets.ButtonText(rect, it.Label))
				{
					it.OnClick?.Invoke();
				}
				x += w + gap;
			}
			GUI.color = oldCol;
			Text.Font = oldFont;
		}

		internal static void DrawOutline(Rect r, float t, Color c)
		{
			Color old = GUI.color;
			Widgets.DrawBoxSolid(new Rect(r.x, r.y, r.width, t), c);
			Widgets.DrawBoxSolid(new Rect(r.x, r.yMax - t, r.width, t), c);
			Widgets.DrawBoxSolid(new Rect(r.x, r.y, t, r.height), c);
			Widgets.DrawBoxSolid(new Rect(r.xMax - t, r.y, t, r.height), c);
			GUI.color = old;
		}
	}

	/// <summary>
	/// Dockable inspector drawer for the dedicated Layout & UI Size Studio.
	/// Sits on WindowLayer.Super above all virtual buttons (SubSuper) and remembers last Left/Center/Right dock position.
	/// </summary>
	internal sealed class Dialog_HudAndKeys : Window
	{
		private static readonly string[] ShapeIds = { "inherit", "rounded", "circle", "pill" };
		private static readonly string[] ShapeNamesCn = { "全局", "圆角", "圆形", "胶囊" };
		private static readonly string[] ShapeNamesEn = { "Auto", "Round", "Circle", "Pill" };
		private static readonly string[] ColorIds = { "default", "accent", "blue", "green", "red" };
		private static readonly string[] ColorNamesCn = { "默认", "琥珀", "蓝", "绿", "红" };
		private static readonly string[] ColorNamesEn = { "Def", "Gold", "Blue", "Grn", "Red" };

		private Vector2 hudScroll, keyScroll, sticksScroll;
		private bool flatSizeDirty;

		public Dialog_HudAndKeys(int initialTab = -1)
		{
			if (initialTab >= 0)
			{
				HudEditor.ActiveTab = initialTab == 1 ? 1 : initialTab == 2 ? 2 : 0;
			}
			layer = WindowLayer.Super;
			doCloseX = true;
			doCloseButton = false;
			closeOnClickedOutside = false;
			absorbInputAroundWindow = false;
			forcePause = false;
			preventCameraMotion = false;
			draggable = true;
		}

		protected override float Margin => 10f;

		public override Vector2 InitialSize => new Vector2(390f, 450f);

		protected override void SetInitialSizeAndPosition()
		{
			base.SetInitialSizeAndPosition();
			ApplyDockPosition(avoidSticks: true);
		}

		/// <summary>
		/// Where the drawer sits for the dock side. When it is opened (or shown again) and a stick or click button lies
		/// under it, the drawer takes the first side that is clear; a side the player picks with the dock button is kept.
		/// </summary>
		internal void ApplyDockPosition(bool avoidSticks = false)
		{
			float sw = UI.screenWidth > 0 ? UI.screenWidth : 1024f;
			float sh = UI.screenHeight > 0 ? UI.screenHeight : 576f;
			float topReserve = Current.ProgramState == ProgramState.Playing ? 52f : 14f;
			float bottomReserve = (Current.ProgramState == ProgramState.Playing ? HudScale.BottomBarHeight : 0f) + 8f;
			float w = Mathf.Min(InitialSize.x, Mathf.Max(260f, sw - 16f));
			float h = Mathf.Min(InitialSize.y, Mathf.Max(220f, sh - topReserve - bottomReserve));
			float y = Mathf.Clamp(topReserve, 8f, Mathf.Max(8f, sh - h - bottomReserve));

			Rect chosen = RectFor(HudEditor.Dock, w, h, sw, y);
			if (avoidSticks && HudEditor.OverlapsSticks(chosen))
			{
				foreach (HudEditor.DockSide other in new[] { HudEditor.DockSide.Left, HudEditor.DockSide.Right, HudEditor.DockSide.Center })
				{
					Rect candidate = RectFor(other, w, h, sw, y);
					if (!HudEditor.OverlapsSticks(candidate))
					{
						HudEditor.SetDock(other);
						chosen = candidate;
						break;
					}
				}
			}
			windowRect = chosen.Rounded();
		}

		private static Rect RectFor(HudEditor.DockSide side, float w, float h, float sw, float y)
		{
			float x = side == HudEditor.DockSide.Left ? 10f : side == HudEditor.DockSide.Right ? sw - w - 10f : (sw - w) * 0.5f;
			return new Rect(Mathf.Clamp(x, 8f, Mathf.Max(8f, sw - w - 8f)), y, w, h);
		}

		public override void PostClose()
		{
			base.PostClose();
			HudEditor.DrawerRect = default(Rect);
			if (!HudEditor.SuppressDrawerClose && HudEditor.IsOpen)
			{
				HudEditor.Close(save: true);
			}
		}

		public override void DoWindowContents(Rect inRect)
		{
			HudEditor.DrawerRect = windowRect;
			bool cn = Texts.Chinese;

			// Header strip (compact title + dock/collapse)
			Text.Font = GameFont.Small;
			GUI.color = new Color(0.95f, 0.85f, 0.45f);
			Widgets.Label(new Rect(inRect.x, inRect.y + 2f, inRect.width - 132f, 24f), cn ? "界面与按键调控中心" : "HUD & Key Studio");
			GUI.color = Color.white;

			float hx = inRect.xMax - 126f;
			if (Current.ProgramState == ProgramState.Playing)
			{
				if (Widgets.ButtonText(new Rect(hx, inRect.y, 48f, 24f), cn ? "靠边" : "Dock"))
				{
					HudEditor.CycleDock();
				}
				if (Widgets.ButtonText(new Rect(hx + 52f, inRect.y, 48f, 24f), cn ? "收起" : "Hide"))
				{
					HudEditor.SetCollapsed(true);
					return;
				}
			}

			// Mode tabs inside drawer (also synced with TopBar)
			float tabY = inRect.y + 28f;
			float tabW = (inRect.width - 12f) / 3f;
			if (TabButton(new Rect(inRect.x, tabY, tabW, 26f), cn ? "1. HUD 大小" : "1. HUD Size", HudEditor.ActiveTab == 0))
			{
				HudEditor.ActiveTab = 0;
				Sticks.EditMode = false;
			}
			if (TabButton(new Rect(inRect.x + tabW + 6f, tabY, tabW, 26f), cn ? "2. 虚拟按键" : "2. Virtual Keys", HudEditor.ActiveTab == 1))
			{
				HudEditor.ActiveTab = 1;
				Sticks.EditMode = false;
				if (Current.ProgramState == ProgramState.Playing && KeyWheel.IsFlatMode)
				{
					KeyWheel.EditMode = true;
				}
			}
			if (TabButton(new Rect(inRect.x + (tabW + 6f) * 2f, tabY, tabW, 26f), cn ? "3. 摇杆" : "3. Sticks", HudEditor.ActiveTab == 2))
			{
				HudEditor.ActiveTab = 2;
				Sticks.EditMode = true;
			}

			Rect body = new Rect(inRect.x, tabY + 30f, inRect.width, inRect.yMax - (tabY + 30f) - 36f);
			if (HudEditor.ActiveTab == 0)
			{
				DrawHudTab(body, cn);
			}
			else if (HudEditor.ActiveTab == 1)
			{
				DrawKeysTab(body, cn);
			}
			else
			{
				DrawSticksTab(body, cn);
			}

			// Footer status + Undo + Save & Exit
			float footY = inRect.yMax - 30f;
			if (!string.IsNullOrEmpty(HudEditor.StatusText) && Time.realtimeSinceStartupAsDouble < HudEditor.StatusUntil)
			{
				Text.Font = GameFont.Tiny;
				GUI.color = new Color(0.55f, 0.92f, 0.65f);
				Widgets.Label(new Rect(inRect.x, footY + 3f, inRect.width - 170f, 26f), HudEditor.StatusText);
				GUI.color = Color.white;
				Text.Font = GameFont.Small;
			}
			else if (HudEditor.OverlapCount > 0)
			{
				Text.Font = GameFont.Tiny;
				GUI.color = new Color(1f, 0.52f, 0.52f);
				Widgets.Label(new Rect(inRect.x, footY + 3f, inRect.width - 170f, 26f), cn ? ("⚠ 检测到 " + HudEditor.OverlapCount + " 处重叠") : ("⚠ " + HudEditor.OverlapCount + " overlaps"));
				GUI.color = Color.white;
				Text.Font = GameFont.Small;
			}
			else if (HudEditor.OverlapsSticks(windowRect))
			{
				// The drawer was dragged (or docked) over a stick: the stick lies on top of it and takes the fingers there.
				Text.Font = GameFont.Tiny;
				GUI.color = new Color(1f, 0.82f, 0.35f);
				Widgets.Label(new Rect(inRect.x, footY + 3f, inRect.width - 170f, 26f), cn ? "面板压住了摇杆：点「靠边」换一侧" : "The panel covers a stick: dock it elsewhere");
				GUI.color = Color.white;
				Text.Font = GameFont.Small;
			}

			if (Widgets.ButtonText(new Rect(inRect.xMax - 166f, footY, 72f, 28f), cn ? "撤销还原" : "Undo"))
			{
				HudEditor.RevertSnapshot();
			}
			GUI.color = new Color(0.55f, 0.95f, 0.65f);
			if (Widgets.ButtonText(new Rect(inRect.xMax - 88f, footY, 88f, 28f), cn ? "保存完成" : "Save"))
			{
				HudEditor.Close(save: true);
			}
			GUI.color = Color.white;
		}

		private static bool TabButton(Rect rect, string label, bool active)
		{
			Color old = GUI.color;
			if (active)
			{
				Widgets.DrawBoxSolid(rect, new Color(0.82f, 0.60f, 0.16f, 0.30f));
				GUI.color = new Color(1f, 0.85f, 0.35f);
			}
			bool clicked = Widgets.ButtonText(rect, label);
			GUI.color = old;
			return clicked;
		}

		private void DrawSticksTab(Rect area, bool cn)
		{
			Widgets.DrawMenuSection(area);
			Rect inner = area.ContractedBy(8f);
			float contentWidth = Mathf.Max(120f, inner.width - 18f);
			Rect view = new Rect(0f, 0f, contentWidth, 650f);
			Widgets.BeginScrollView(inner, ref sticksScroll, view);
			float x = 4f, width = contentWidth - 8f, y = 4f;

			// The four controls. A tap switches one on or off and picks it; the sliders below are the picked one's.
			float chipW = (width - 6f) * 0.5f, chipH = 30f;
			for (int i = 0; i < Sticks.Elements; i++)
			{
				int element = i;
				bool on = Sticks.IsOn(element);
				Rect chip = new Rect(x + (element % 2) * (chipW + 6f), y + (element / 2) * (chipH + 4f), chipW, chipH);
				if (Sticks.Selected == element)
				{
					Widgets.DrawBoxSolid(chip.ExpandedBy(2f), new Color(0.82f, 0.60f, 0.16f, 0.35f));
				}
				GUI.color = on ? new Color(0.55f, 0.95f, 0.65f) : new Color(1f, 0.78f, 0.35f);
				if (Widgets.ButtonText(chip, Sticks.Name(element)))
				{
					Sticks.Selected = element;
					Sticks.SetOn(element, !on);
					HudEditor.SetStatus(Sticks.Name(element) + (cn ? (!on ? " 已开启" : " 已关闭") : (!on ? " on" : " off")));
				}
				GUI.color = Color.white;
				// The lamp: lit when it is on.
				Widgets.DrawBoxSolid(new Rect(chip.x + 7f, chip.y + chip.height * 0.5f - 4f, 8f, 8f), on ? new Color(0.55f, 0.95f, 0.65f) : new Color(0.42f, 0.44f, 0.48f));
			}
			y += 2f * (chipH + 4f) + 6f;

			// The picked control.
			int sel = Sticks.Selected;
			Text.Font = GameFont.Tiny;
			GUI.color = new Color(0.75f, 0.84f, 0.96f);
			Widgets.Label(new Rect(x, y, width, 18f), (cn ? "当前：" : "Selected: ") + Sticks.Name(sel) + (cn ? "　（拖中间移动，拖边缘改大小）" : "  (drag its middle to move it, its rim to resize)"));
			GUI.color = Color.white;
			y += 20f;
			Vector2 c = Sticks.Centre(sel);
			DrawStickSlider(ref y, x, width, cn ? "左右" : "X", c.x, 0.02f, 0.98f, 0.02f,
				value => Sticks.SetCentre(sel, new Vector2(value, Sticks.Centre(sel).y)));
			DrawStickSlider(ref y, x, width, cn ? "上下" : "Y", c.y, 0.02f, 0.98f, 0.02f,
				value => Sticks.SetCentre(sel, new Vector2(Sticks.Centre(sel).x, value)));
			DrawStickSlider(ref y, x, width, cn ? "大小" : "Size", Sticks.Scale(sel), 0.4f, 2f, 0.05f,
				value => Sticks.SetScale(sel, value));
			y += 4f;

			// What they share.
			Func<float, string> times = value => "×" + value.ToString("F2", System.Globalization.CultureInfo.InvariantCulture);
			DrawSectionBanner(ref y, width, cn ? "通用" : "All of them");
			DrawStickSlider(ref y, x, width, cn ? "不透明度" : "Opacity", Sticks.Opacity, 0.05f, 1f, 0.05f, Sticks.SetOpacity);
			DrawStickSlider(ref y, x, width, cn ? "摇杆头" : "Knob", Sticks.KnobRatio, 0.25f, 0.9f, 0.05f, Sticks.SetKnobRatio);
			DrawStickSlider(ref y, x, width, cn ? "鼠标大小" : "Pointer", Sticks.PointerSize, 0.5f, 2f, 0.05f, Sticks.SetPointerSize, times);
			DrawStickSlider(ref y, x, width, cn ? "鼠标灵敏度" : "Mouse speed", Sticks.MouseSensitivity, 0.25f, 8f, 0.25f, Sticks.SetMouseSensitivity, times);
			DrawStickSlider(ref y, x, width, cn ? "视角速度" : "View speed", Sticks.ViewSpeed, 0.2f, 3f, 0.1f, Sticks.SetViewSpeed, times);

			bool fast = Sticks.Accelerate;
			GUI.color = fast ? new Color(0.55f, 0.95f, 0.65f) : new Color(1f, 0.78f, 0.35f);
			if (Widgets.ButtonText(new Rect(x, y, width, 26f), cn
				? (fast ? "鼠标加速与平滑：开（推得越快走得越远）" : "鼠标加速与平滑：关（匀速）")
				: (fast ? "Mouse acceleration and smoothing: ON" : "Mouse acceleration and smoothing: OFF")))
			{
				Sticks.SetAccelerate(!fast);
			}
			GUI.color = Color.white;
			y += 30f;

			bool vanilla = Sticks.VanillaMouse;
			GUI.color = vanilla ? new Color(0.55f, 0.95f, 0.65f) : new Color(1f, 0.78f, 0.35f);
			if (Widgets.ButtonText(new Rect(x, y, width, 26f), cn
				? (vanilla ? "原版鼠标处理：开" : "原版鼠标处理：关（按触屏习惯）")
				: (vanilla ? "Vanilla mouse handling: ON" : "Vanilla mouse handling: OFF (touch habits)")))
			{
				Sticks.SetVanillaMouse(!vanilla);
			}
			GUI.color = Color.white;
			y += 30f;

			if (Widgets.ButtonText(new Rect(x, y, width, 26f), cn ? "恢复默认位置与大小" : "Reset places and sizes"))
			{
				Sticks.ResetPlaces();
				HudEditor.SetStatus(cn ? "摇杆已回到默认位置" : "Sticks back at their default places");
			}
			Text.Font = GameFont.Small;
			Widgets.EndScrollView();
		}

		/// <summary>One line: the name, the slider with its two steps, and the value.</summary>
		private static void DrawStickSlider(ref float y, float x, float width, string label, float current, float min, float max, float step, Action<float> apply, Func<float, string> show = null)
		{
			Text.Font = GameFont.Tiny;
			TextAnchor oldAnchor = Text.Anchor;
			Text.Anchor = TextAnchor.MiddleLeft;
			Widgets.Label(new Rect(x, y + 3f, 78f, 18f), label);
			GUI.color = new Color(0.95f, 0.82f, 0.38f);
			Text.Anchor = TextAnchor.MiddleRight;
			Widgets.Label(new Rect(x + width - 50f, y + 3f, 50f, 18f), show != null ? show(current) : Mathf.RoundToInt(current * 100f) + "%");
			Text.Anchor = oldAnchor;
			GUI.color = Color.white;
			Text.Font = GameFont.Small;
			if (DrawSteppedSlider(new Rect(x + 80f, y, width - 80f - 54f, 24f), current, min, max, step, 0.01f, out float next))
			{
				apply(next);
			}
			y += 27f;
		}

		private void DrawHudTab(Rect area, bool cn)
		{
			float contentH = Compat.On ? 195f : (HudScale.RightHudLink ? 635f : 685f);
			Widgets.DrawMenuSection(area);
			Rect view = new Rect(0f, 0f, area.width - 18f, Mathf.Max(area.height - 8f, contentH));
			Widgets.BeginScrollView(area.ContractedBy(4f), ref hudScroll, view);

			float y = 4f;
			float w = view.width - 6f;

			// Card 1: Global UI Scale (UiScale)
			DrawSectionBanner(ref y, w, cn ? "全局整屏 UI 缩放（影响文字、弹窗与基础倍率）" : "Global UI Scale (all menus & base HUD)");
			Text.Font = GameFont.Tiny;
			GUI.color = new Color(0.75f, 0.84f, 0.96f);
			int sw = UI.screenWidth, sh = UI.screenHeight;
			Widgets.Label(new Rect(4f, y, w, 20f), (cn ? "当前倍率: " : "Scale: ") + UiScale.Current.ToString("F2") + "x   (" + sw + " × " + sh + ")");
			GUI.color = Color.white;
			Text.Font = GameFont.Small;
			y += 20f;

			if (DrawSteppedSlider(new Rect(4f, y, w, 24f), UiScale.Current, 0.75f, 2.50f, 0.05f, 0.01f, out float nextGlobal))
			{
				UiScale.SetScale(nextGlobal);
				ApplyDockPosition();
			}
			y += 26f;

			float qw = (w - 12f) * 0.25f;
			float[] quickScales = { 1.40f, 1.60f, 1.85f, 2.00f };
			for (int i = 0; i < quickScales.Length; i++)
			{
				float target = quickScales[i];
				bool active = Mathf.Abs(UiScale.Current - target) < 0.02f;
				if (TabButton(new Rect(4f + i * (qw + 4f), y, qw, 24f), target.ToString("F2") + "x", active))
				{
					UiScale.SetScale(target);
					ApplyDockPosition();
					SoundDefOf.Tick_High.PlayOneShotOnCamera();
				}
			}
			y += 32f;

			// Card 2: Independent Vanilla HUD Region Scaling (HudScale)
			DrawSectionBanner(ref y, w, cn ? "原版 HUD 分区独立缩放（悬停行可高亮对应绿框）" : "Per-Region HUD Scale (hover row to highlight)");
			if (Compat.On)
			{
				GUI.color = new Color(1f, 0.78f, 0.35f);
				Widgets.Label(new Rect(4f, y, w, 64f), cn ? "当前开启了「兼容模式」，原版 HUD 分区缩放未启用。可继续在上方调节全局 UI 缩放，或切到「虚拟按键」页签编辑按键。" : "Compat mode is active; region scaling is off. Adjust global scale above or edit Virtual Keys.");
				GUI.color = Color.white;
				Widgets.EndScrollView();
				return;
			}

			float pw = (w - 8f) / 3f;
			if (Widgets.ButtonText(new Rect(4f, y, pw, 26f), cn ? "推荐触控" : "Touch Rec."))
			{
				HudScale.ApplyRecommendedPreset();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "已套用推荐 HUD 比例 (185/140/167/120)" : "Applied recommended preset");
			}
			if (Widgets.ButtonText(new Rect(4f + pw + 4f, y, pw, 26f), cn ? "适中舒适" : "Comfort"))
			{
				HudScale.ApplyComfortPreset();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "已套用适中舒适预设 (165/135/120)" : "Applied comfort preset");
			}
			if (Widgets.ButtonText(new Rect(4f + (pw + 4f) * 2f, y, pw, 26f), cn ? "原版 100%" : "Vanilla"))
			{
				HudScale.ResetVanilla();
				SoundDefOf.Tick_Low.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "已恢复全部 HUD 为 100%" : "Reset HUD to 100%");
			}
			y += 32f;

			bool link = HudScale.RightHudLink;
			Widgets.CheckboxLabeled(new Rect(4f, y, w, 24f), cn ? "右下角按钮与信息同步缩放" : "Link bottom-right controls & info", ref link);
			if (link != HudScale.RightHudLink)
			{
				HudScale.SetRightHudLink(link);
			}
			y += 28f;

			DrawZoneSlider(ref y, w, "brCtrl",
				HudScale.RightHudLink ? (cn ? "右下角整体（倍速+图标+日期）" : "Bottom-right HUD") : (cn ? "右下角按钮（倍速+显隐）" : "Bottom-right buttons"),
				HudScale.RightHudScale, 1.00f, 2.40f, HudScale.SetRightHudScale);

			if (!HudScale.RightHudLink)
			{
				DrawZoneSlider(ref y, w, "brInfo", cn ? "右下角文字（日期/天气/警报）" : "Bottom-right text & alerts",
					HudScale.RightHudInfoScale, 1.00f, 2.20f, HudScale.SetRightHudInfoScale);
			}

			DrawZoneSlider(ref y, w, "bar", cn ? "底部主菜单栏高度" : "Bottom main bar height", HudScale.MainBarScale, 1.00f, 1.80f, HudScale.SetMainBarScale);
			DrawZoneSlider(ref y, w, "res", cn ? "左上角资源列表" : "Top-left resources", HudScale.ResourceScale, 1.00f, 1.80f, HudScale.SetResourceScale);
			DrawZoneSlider(ref y, w, "res", cn ? "左上角资源纵向长度（覆盖左半屏高度）" : "Top-left resource height", HudScale.ResourceHeightFrac, 0.30f, 0.92f, HudScale.SetResourceHeightFrac);
			DrawZoneSlider(ref y, w, "res", cn ? "左上角资源横向宽度（宽栏/多列显示）" : "Top-left resource width", HudScale.ResourceWidthScale, 1.00f, 3.50f, HudScale.SetResourceWidthScale);
			DrawZoneSlider(ref y, w, "bl", cn ? "左下角详情、地形文字与命令" : "Bottom-left inspect, readout & gizmos", HudScale.BottomLeftScale, 0.75f, 1.50f, HudScale.SetBottomLeftScale);
			DrawZoneSlider(ref y, w, "tr", cn ? "右上角教学助手" : "Top-right learning helper", HudScale.LearningHelperScale, 0.80f, 1.40f, HudScale.SetLearningHelperScale);

			bool backing = HudScale.RightHudBacking;
			Widgets.CheckboxLabeled(new Rect(4f, y, w, 24f), cn ? "右下角暗色渐变底板（防浅色地形看不清）" : "Bottom-right dark gradient backing", ref backing);
			if (backing != HudScale.RightHudBacking)
			{
				HudScale.SetRightHudBacking(backing);
			}
			y += 28f;

			Text.Font = GameFont.Tiny;
			GUI.color = new Color(0.75f, 0.82f, 0.90f);
			Widgets.Label(new Rect(4f, y, w, 22f), (cn ? "当前底栏高度: " : "Bar height: ") + HudScale.BottomBarHeightInt + " px   |   " + (cn ? "重叠检测: " : "Overlaps: ") + HudEditor.OverlapCount);
			GUI.color = Color.white;
			Text.Font = GameFont.Small;

			Widgets.EndScrollView();
		}

		private static void DrawSectionBanner(ref float y, float w, string title)
		{
			Rect r = new Rect(4f, y, w, 22f);
			Widgets.DrawBoxSolid(r, new Color(0.22f, 0.28f, 0.38f, 0.55f));
			Text.Font = GameFont.Tiny;
			GUI.color = new Color(0.96f, 0.84f, 0.45f);
			Widgets.Label(new Rect(r.x + 6f, r.y + 2f, r.width - 10f, 18f), title);
			GUI.color = Color.white;
			Text.Font = GameFont.Small;
			y += 25f;
		}

		private static bool DrawSteppedSlider(Rect rect, float current, float min, float max, float stepButton, float sliderRound, out float nextVal)
		{
			nextVal = current;
			float bw = 38f;
			if (Widgets.ButtonText(new Rect(rect.x, rect.y, bw, rect.height), "-"))
			{
				float stepped = Mathf.Clamp(current - stepButton, min, max);
				nextVal = sliderRound > 0f ? Mathf.Clamp(Mathf.Round(stepped / sliderRound) * sliderRound, min, max) : stepped;
				return true;
			}
			// Pass roundTo: -1f so RimWorld's Widgets.HorizontalSlider does not trigger CheckPlayDragSliderSound()
			// on idle frames due to IEEE-754 rounding drift (e.g. 138 * 0.01f != 1.38f).
			float slider = Widgets.HorizontalSlider(new Rect(rect.x + bw + 4f, rect.y + 2f, rect.width - (bw + 4f) * 2f, rect.height - 2f), current, min, max, true, null, null, null, -1f);
			if (Widgets.ButtonText(new Rect(rect.xMax - bw, rect.y, bw, rect.height), "+"))
			{
				float stepped = Mathf.Clamp(current + stepButton, min, max);
				nextVal = sliderRound > 0f ? Mathf.Clamp(Mathf.Round(stepped / sliderRound) * sliderRound, min, max) : stepped;
				return true;
			}
			if (Mathf.Abs(slider - current) > 0.0005f)
			{
				float rounded = sliderRound > 0f ? Mathf.Round(slider / sliderRound) * sliderRound : slider;
				rounded = Mathf.Clamp(rounded, min, max);
				if (Mathf.Abs(rounded - current) > sliderRound * 0.4f)
				{
					nextVal = rounded;
					return true;
				}
			}
			return false;
		}

		private static void DrawZoneSlider(ref float y, float w, string zoneId, string label, float current, float min, float max, Action<float> apply)
		{
			var rowRect = new Rect(4f, y, w, 44f);
			if (Mouse.IsOver(rowRect))
			{
				HudEditor.SetHoverZone(zoneId);
				Widgets.DrawLightHighlight(rowRect);
			}
			Text.Font = GameFont.Tiny;
			Widgets.Label(new Rect(6f, y, w - 58f, 20f), label);
			GUI.color = new Color(0.95f, 0.82f, 0.38f);
			Widgets.Label(new Rect(w - 50f, y, 50f, 20f), Mathf.RoundToInt(current * 100f) + "%");
			GUI.color = Color.white;
			Text.Font = GameFont.Small;
			if (DrawSteppedSlider(new Rect(4f, y + 19f, w, 22f), current, min, max, 0.05f, 0.01f, out float next))
			{
				apply(next);
			}
			y += 46f;
		}

		private void DrawKeysTab(Rect area, bool cn)
		{
			float w = area.width;
			float yTop = area.y;

			bool keysOn = KeyWheel.ConfiguredEnabled;
			Widgets.CheckboxLabeled(new Rect(area.x, yTop, w * 0.46f, 24f), cn ? "显示虚拟按键" : "Show Keys", ref keysOn);
			if (keysOn != KeyWheel.ConfiguredEnabled)
			{
				KeyWheel.SetEnabled(keysOn);
				if (keysOn && Current.ProgramState == ProgramState.Playing && KeyWheel.IsFlatMode)
				{
					KeyWheel.EditMode = true;
				}
			}

			float modeW = (w * 0.52f - 4f) * 0.5f;
			float modeX = area.x + w * 0.48f;
			if (TabButton(new Rect(modeX, yTop, modeW, 24f), cn ? "一级直出" : "Flat", KeyWheel.IsFlatMode))
			{
				KeyWheel.SetMode(KeyWheel.ModeFlat);
				if (Current.ProgramState == ProgramState.Playing) KeyWheel.EditMode = true;
			}
			if (TabButton(new Rect(modeX + modeW + 4f, yTop, modeW, 24f), cn ? "二级圆盘" : "Wheel", !KeyWheel.IsFlatMode))
			{
				KeyWheel.SetMode(KeyWheel.ModeWheel);
			}

			if (!KeyWheel.IsFlatMode)
			{
				if (Widgets.ButtonText(new Rect(area.x, yTop + 34f, w, 30f), cn ? "打开传统圆盘配置..." : "Open Radial Wheel Setup..."))
				{
					Find.WindowStack.Add(new Dialog_KeyWheel());
				}
				GUI.color = new Color(0.8f, 0.8f, 0.8f);
				Widgets.Label(new Rect(area.x, yTop + 72f, w, 64f), cn ? "当前使用传统「二级圆盘」。切回「一级直出」可在屏幕直接铺开全部按键（含放大/缩小 PgUp/PgDn）、拖拽对齐并实时编辑每个按键。" : "Radial wheel active. Switch to Flat for direct 1st-level keys and live drag editing.");
				GUI.color = Color.white;
				return;
			}

			Rect listRect = new Rect(area.x, yTop + 28f, w, area.yMax - (yTop + 28f) - 32f);
			List<KeyWheel.FlatButton> buttons = KeyWheel.FlatButtons;
			int cols = 4;
			int rowsOfChips = Math.Max(1, (buttons.Count + cols - 1) / cols);
			KeyWheel.FlatButton sel = KeyWheel.SelectedFlatButton();
			float contentH = 148f + rowsOfChips * 26f + (sel != null ? 265f : 32f);

			Widgets.DrawMenuSection(listRect);
			Rect view = new Rect(0f, 0f, listRect.width - 18f, Mathf.Max(listRect.height - 8f, contentH));
			Widgets.BeginScrollView(listRect.ContractedBy(4f), ref keyScroll, view);

			float y = 4f;
			float vw = view.width - 6f;

			// Global style controls
			Text.Font = GameFont.Tiny;
			Widgets.Label(new Rect(4f, y, vw, 18f), (cn ? "全局基准尺寸: " : "Global size: ") + Mathf.RoundToInt(KeyWheel.FlatSize) + "   (" + (cn ? "透明度 " : "Alpha ") + Mathf.RoundToInt(KeyWheel.FlatAlpha * 100f) + "%)");
			Text.Font = GameFont.Small;
			y += 18f;

			if (DrawSteppedSlider(new Rect(4f, y, vw * 0.49f, 22f), KeyWheel.FlatSize, 22f, 72f, 2f, 1f, out float nextSize))
			{
				KeyWheel.SetFlatStyle(nextSize, KeyWheel.FlatAlpha, KeyWheel.FlatShape);
			}
			if (DrawSteppedSlider(new Rect(4f + vw * 0.51f, y, vw * 0.49f, 22f), KeyWheel.FlatAlpha, 0.30f, 1.00f, 0.05f, 0.02f, out float nextAlpha))
			{
				KeyWheel.SetFlatStyle(KeyWheel.FlatSize, nextAlpha, KeyWheel.FlatShape);
			}
			y += 26f;

			float sw = (vw - 64f) / 3f;
			Text.Font = GameFont.Tiny;
			Widgets.Label(new Rect(4f, y + 3f, 58f, 20f), cn ? "全局形状:" : "Shape:");
			Text.Font = GameFont.Small;
			if (TabButton(new Rect(62f, y, sw - 3f, 24f), cn ? "圆角" : "Round", KeyWheel.FlatShape == "rounded")) KeyWheel.SetFlatStyle(KeyWheel.FlatSize, KeyWheel.FlatAlpha, "rounded");
			if (TabButton(new Rect(62f + sw, y, sw - 3f, 24f), cn ? "圆形" : "Circle", KeyWheel.FlatShape == "circle")) KeyWheel.SetFlatStyle(KeyWheel.FlatSize, KeyWheel.FlatAlpha, "circle");
			if (TabButton(new Rect(62f + sw * 2f, y, sw - 3f, 24f), cn ? "胶囊" : "Pill", KeyWheel.FlatShape == "pill")) KeyWheel.SetFlatStyle(KeyWheel.FlatSize, KeyWheel.FlatAlpha, "pill");
			y += 28f;

			// Quick action presets row
			int actCount = KeyWheel.HasGearButton ? 3 : 4;
			float aw = (vw - 4f * (actCount - 1)) / actCount;
			if (Widgets.ButtonText(new Rect(4f, y, aw, 24f), cn ? "+ 添加" : "+ Add"))
			{
				Find.WindowStack.Add(new Dialog_AddFlatKey());
			}
			if (Widgets.ButtonText(new Rect(4f + aw + 4f, y, aw, 24f), cn ? "22键预设" : "22-Key"))
			{
				KeyWheel.LoadRecommendedPreset();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "已载入 22 键同步预设（含 PgUp/PgDn）" : "Loaded 22-key preset");
			}
			if (Widgets.ButtonText(new Rect(4f + (aw + 4f) * 2f, y, aw, 24f), cn ? "12键精简" : "12-Key"))
			{
				KeyWheel.LoadCompact12Preset();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "已载入 12 键精简布局" : "Loaded 12-key compact preset");
			}
			if (!KeyWheel.HasGearButton && Widgets.ButtonText(new Rect(4f + (aw + 4f) * 3f, y, aw, 24f), cn ? "+ 补回⚙" : "+ Gear"))
			{
				KeyWheel.EnsureGearButton();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
			}
			y += 28f;

			// Button chip grid (4 columns)
			Text.Font = GameFont.Tiny;
			Widgets.Label(new Rect(4f, y, vw, 18f), cn ? "点选按钮标签或在画面直接点选拖拽（红框=重叠）：" : "Tap pill or screen button (red = overlap):");
			Text.Font = GameFont.Small;
			y += 18f;

			float cw = (vw - 4f * (cols - 1)) / cols;
			for (int i = 0; i < buttons.Count; i++)
			{
				int r = i / cols, c = i % cols;
				var chip = new Rect(4f + c * (cw + 4f), y + r * 26f, cw, 22f);
				KeyWheel.FlatButton b = buttons[i];
				string chipLabel = string.IsNullOrEmpty(b.Label) ? b.Name : b.Label;
				bool isOverlap = HudEditor.IsButtonOverlapping(b.Id);
				bool isSel = KeyWheel.SelectedFlatId == b.Id;
				Color old = GUI.color;
				if (isOverlap)
				{
					Widgets.DrawBoxSolid(chip, new Color(0.85f, 0.20f, 0.20f, 0.34f));
					GUI.color = new Color(1f, 0.60f, 0.60f);
				}
				else if (isSel)
				{
					Widgets.DrawBoxSolid(chip, new Color(0.82f, 0.60f, 0.16f, 0.32f));
					GUI.color = new Color(1f, 0.86f, 0.38f);
				}
				if (Widgets.ButtonText(chip, chipLabel))
				{
					KeyWheel.SelectedFlatId = b.Id;
				}
				GUI.color = old;
			}
			y += rowsOfChips * 26f + 6f;

			// Selected button inspector
			if (sel != null)
			{
				Widgets.DrawBoxSolid(new Rect(4f, y, vw, 22f), new Color(0.20f, 0.28f, 0.42f, 0.50f));
				Text.Font = GameFont.Tiny;
				GUI.color = new Color(0.85f, 0.92f, 1f);
				Widgets.Label(new Rect(8f, y + 2f, vw - 76f, 18f), sel.Name + " (" + Mathf.RoundToInt(sel.Nx * 1024f) + "," + Mathf.RoundToInt(sel.Ny * 576f) + ")");
				GUI.color = Color.white;
				Text.Font = GameFont.Small;
				if (Widgets.ButtonText(new Rect(4f + vw - 70f, y, 70f, 22f), cn ? "换键..." : "Rebind..."))
				{
					Find.WindowStack.Add(new Dialog_AddFlatKey(sel.Id));
				}
				y += 26f;

				float halfW = (vw - 8f) * 0.5f;
				Text.Font = GameFont.Tiny;
				Widgets.Label(new Rect(4f, y + 3f, 44f, 20f), cn ? "主字:" : "Lbl:");
				Text.Font = GameFont.Small;
				string newLabel = Widgets.TextField(new Rect(48f, y, halfW - 48f, 24f), sel.Label ?? "");
				if (newLabel.Length > 10) newLabel = newLabel.Substring(0, 10);
				if (newLabel != (sel.Label ?? ""))
				{
					sel.Label = newLabel;
					KeyWheel.SaveFlatButtons();
				}

				Text.Font = GameFont.Tiny;
				Widgets.Label(new Rect(4f + halfW + 8f, y + 3f, 40f, 20f), cn ? "副标:" : "Sub:");
				Text.Font = GameFont.Small;
				string newSub = Widgets.TextField(new Rect(4f + halfW + 48f, y, halfW - 48f, 24f), sel.Sub ?? "");
				if (newSub.Length > 10) newSub = newSub.Substring(0, 10);
				if (newSub != (sel.Sub ?? ""))
				{
					sel.Sub = newSub;
					KeyWheel.SaveFlatButtons();
				}
				y += 28f;

				bool showSub = sel.ShowSub;
				Widgets.CheckboxLabeled(new Rect(4f, y, halfW, 24f), cn ? "显示副标签" : "Show sub", ref showSub);
				if (showSub != sel.ShowSub)
				{
					sel.ShowSub = showSub;
					KeyWheel.SaveFlatButtons();
				}
				bool inheritSize = sel.Size <= 1f;
				bool nextInherit = inheritSize;
				Widgets.CheckboxLabeled(new Rect(4f + halfW + 6f, y, halfW - 6f, 24f), cn ? "尺寸跟随全局" : "Global size", ref nextInherit);
				if (nextInherit != inheritSize)
				{
					sel.Size = nextInherit ? 0f : KeyWheel.FlatSize;
					KeyWheel.SaveFlatButtons();
				}
				y += 26f;

				if (sel.Size > 1f)
				{
					Text.Font = GameFont.Tiny;
					Widgets.Label(new Rect(4f, y + 3f, 70f, 20f), (cn ? "独立:" : "Size:") + Mathf.RoundToInt(sel.Size));
					Text.Font = GameFont.Small;
					if (DrawSteppedSlider(new Rect(76f, y, vw - 76f, 22f), sel.Size, 22f, 80f, 2f, 1f, out float nextBtnSz))
					{
						sel.Size = nextBtnSz;
						flatSizeDirty = true;
					}
					if (flatSizeDirty && Event.current != null && (Event.current.rawType == EventType.MouseUp || Event.current.type == EventType.MouseUp))
					{
						KeyWheel.SaveFlatButtons();
						flatSizeDirty = false;
					}
					y += 26f;
				}

				Text.Font = GameFont.Tiny;
				Widgets.Label(new Rect(4f, y + 3f, 44f, 20f), cn ? "形状:" : "Shp:");
				Text.Font = GameFont.Small;
				float shW = (vw - 46f) / 4f;
				string[] shapeNames = cn ? ShapeNamesCn : ShapeNamesEn;
				for (int i = 0; i < 4; i++)
				{
					if (TabButton(new Rect(48f + i * shW, y, shW - 2f, 22f), shapeNames[i], sel.Shape == ShapeIds[i]))
					{
						sel.Shape = ShapeIds[i];
						KeyWheel.SaveFlatButtons();
						flatSizeDirty = false;
					}
				}
				y += 26f;

				Text.Font = GameFont.Tiny;
				Widgets.Label(new Rect(4f, y + 3f, 44f, 20f), cn ? "配色:" : "Col:");
				Text.Font = GameFont.Small;
				float colW = (vw - 46f) / 5f;
				string[] colorNames = cn ? ColorNamesCn : ColorNamesEn;
				for (int i = 0; i < 5; i++)
				{
					if (TabButton(new Rect(48f + i * colW, y, colW - 2f, 22f), colorNames[i], sel.Color == ColorIds[i]))
					{
						sel.Color = ColorIds[i];
						KeyWheel.SaveFlatButtons();
						flatSizeDirty = false;
					}
				}
				y += 26f;

				// Step toggle + 4-way nudge + Copy + Delete
				float stepX = HudEditor.NudgeStep / 1024f, stepY = HudEditor.NudgeStep / 576f;
				if (Widgets.ButtonText(new Rect(4f, y, 54f, 24f), Mathf.RoundToInt(HudEditor.NudgeStep) + "px"))
				{
					HudEditor.NudgeStep = HudEditor.NudgeStep < 5f ? 8f : 2f;
				}
				if (Widgets.ButtonText(new Rect(61f, y, 28f, 24f), "←")) { sel.Nx = Mathf.Clamp(sel.Nx - stepX, 0.02f, 0.98f); KeyWheel.SaveFlatButtons(); }
				if (Widgets.ButtonText(new Rect(91f, y, 28f, 24f), "↑")) { sel.Ny = Mathf.Clamp(sel.Ny - stepY, 0.02f, 0.98f); KeyWheel.SaveFlatButtons(); }
				if (Widgets.ButtonText(new Rect(121f, y, 28f, 24f), "↓")) { sel.Ny = Mathf.Clamp(sel.Ny + stepY, 0.02f, 0.98f); KeyWheel.SaveFlatButtons(); }
				if (Widgets.ButtonText(new Rect(151f, y, 28f, 24f), "→")) { sel.Nx = Mathf.Clamp(sel.Nx + stepX, 0.02f, 0.98f); KeyWheel.SaveFlatButtons(); }

				if (Widgets.ButtonText(new Rect(vw - 114f, y, 54f, 24f), cn ? "复制" : "Copy"))
				{
					KeyWheel.DuplicateFlatButton(sel.Id);
					HudEditor.SetStatus(cn ? "已复制按键" : "Duplicated button");
				}
				GUI.color = new Color(1f, 0.55f, 0.55f);
				if (Widgets.ButtonText(new Rect(vw - 56f, y, 60f, 24f), cn ? "删除" : "Del"))
				{
					KeyWheel.RemoveFlatButton(sel.Id);
					HudEditor.SetStatus(cn ? "已删除按键" : "Removed button");
				}
				GUI.color = Color.white;
			}

			Widgets.EndScrollView();

			// Bottom import/export JSON bar
			float utilY = area.yMax - 28f;
			float ubw = (w - 6f) * 0.5f;
			if (Widgets.ButtonText(new Rect(area.x, utilY, ubw, 26f), cn ? "导入剪贴板 JSON" : "Import JSON"))
			{
				if (KeyWheel.TryImportFullLayoutJson(GUIUtility.systemCopyBuffer, out string err))
				{
					SoundDefOf.Tick_High.PlayOneShotOnCamera();
					HudEditor.SetStatus(cn ? "已从剪贴板导入完整布局" : "Imported layout JSON");
				}
				else
				{
					SoundDefOf.CancelMode.PlayOneShotOnCamera();
					HudEditor.SetStatus((cn ? "导入失败: " : "Import error: ") + err);
				}
			}
			if (Widgets.ButtonText(new Rect(area.x + ubw + 6f, utilY, ubw, 26f), cn ? "导出布局 JSON" : "Copy JSON"))
			{
				GUIUtility.systemCopyBuffer = KeyWheel.ExportFullLayoutJson();
				SoundDefOf.Tick_High.PlayOneShotOnCamera();
				HudEditor.SetStatus(cn ? "完整 JSON 已复制到剪贴板" : "Copied JSON to clipboard");
			}
		}
	}

	/// <summary>Searchable key catalog dialog for adding or rebinding a 1st-level virtual button (includes PgUp/PgDn, combinations, mods).</summary>
	internal sealed class Dialog_AddFlatKey : Window
	{
		private readonly string replaceButtonId;
		private string search = "";
		private bool withCtrl, withShift, withAlt;
		private Vector2 scroll;
		private int cachedMods = -1, cachedSig = -1;
		private bool cachedCn;
		private string cachedNeedle;
		private float cachedTotalH;
		private readonly List<KeyWheel.Choice> cachedList = new List<KeyWheel.Choice>();

		public Dialog_AddFlatKey(string replaceButtonId = null)
		{
			this.replaceButtonId = replaceButtonId;
			layer = WindowLayer.Super;
			doCloseX = true;
			doCloseButton = false;
			closeOnClickedOutside = true;
			absorbInputAroundWindow = true;
			forcePause = false;
		}

		public override Vector2 InitialSize => new Vector2(540f, 540f);

		public override void DoWindowContents(Rect inRect)
		{
			bool cn = Texts.Chinese;
			Text.Font = GameFont.Medium;
			string title = replaceButtonId != null
				? (cn ? "更换按键功能" : "Replace Key Binding")
				: (cn ? "添加一级虚拟按键" : "Add Virtual Key");
			Widgets.Label(new Rect(inRect.x, inRect.y, inRect.width - 40f, 34f), title);
			Text.Font = GameFont.Small;

			Widgets.Label(new Rect(inRect.x, inRect.y + 38f, 68f, 26f), cn ? "搜索:" : "Search:");
			search = Widgets.TextField(new Rect(inRect.x + 70f, inRect.y + 38f, inRect.width - 70f, 26f), search);

			float comboY = inRect.y + 70f;
			Widgets.Label(new Rect(inRect.x, comboY, 64f, 26f), cn ? "组合:" : "With:");
			Widgets.CheckboxLabeled(new Rect(inRect.x + 68f, comboY, 84f, 26f), "Ctrl", ref withCtrl);
			Widgets.CheckboxLabeled(new Rect(inRect.x + 158f, comboY, 84f, 26f), "Shift", ref withShift);
			Widgets.CheckboxLabeled(new Rect(inRect.x + 248f, comboY, 84f, 26f), "Alt", ref withAlt);

			int mods = (withCtrl ? LatchedKey.Ctrl.Mod : 0) | (withShift ? LatchedKey.Shift.Mod : 0) | (withAlt ? LatchedKey.Alt.Mod : 0);
			string needle = search.Trim();
			int sig = KeyWheel.ChoiceSignature();
			if (cachedMods != mods || cachedCn != cn || cachedSig != sig || !string.Equals(cachedNeedle, needle, StringComparison.Ordinal))
			{
				cachedList.Clear();
				IReadOnlyList<KeyWheel.Choice> raw = KeyWheel.GetCachedChoices(mods, cn);
				for (int i = 0; i < raw.Count; i++)
				{
					KeyWheel.Choice c = raw[i];
					if (c.Key == null)
					{
						continue;
					}
					if (needle.Length > 0 && c.Text.IndexOf(needle, StringComparison.OrdinalIgnoreCase) < 0 && c.Key.Name.IndexOf(needle, StringComparison.OrdinalIgnoreCase) < 0)
					{
						continue;
					}
					cachedList.Add(c);
				}
				float h = (mods != 0 ? 30f : 0f) + cachedList.Count * 32f + 12f;
				for (int i = 0; i < cachedList.Count; i++)
				{
					if (i == 0 || cachedList[i].Category != cachedList[i - 1].Category)
					{
						h += 28f;
					}
				}
				cachedTotalH = h;
				cachedMods = mods;
				cachedCn = cn;
				cachedSig = sig;
				cachedNeedle = needle;
			}

			Rect box = new Rect(inRect.x, comboY + 32f, inRect.width, inRect.yMax - (comboY + 32f) - 42f);
			Rect view = new Rect(0f, 0f, box.width - 18f, Mathf.Max(box.height, cachedTotalH));
			Widgets.DrawMenuSection(box);
			Widgets.BeginScrollView(box, ref scroll, view);

			float y = 2f;
			float visTop = scroll.y - 4f, visBot = scroll.y + box.height + 4f;
			if (mods != 0)
			{
				if (y + 28f >= visTop && y <= visBot)
				{
					GUI.color = new Color(0.7f, 0.85f, 1f);
					Widgets.Label(new Rect(8f, y, view.width - 16f, 26f), (cn ? "当前将设置组合键: " : "Combination: ") + KeyWheel.ModifierText(mods) + "...");
					GUI.color = Color.white;
				}
				y += 28f;
			}
			string lastCat = null;
			int rowIdx = 0;
			for (int i = 0; i < cachedList.Count; i++)
			{
				KeyWheel.Choice choice = cachedList[i];
				if (choice.Category != lastCat)
				{
					lastCat = choice.Category;
					if (y + 26f >= visTop && y <= visBot)
					{
						GUI.color = new Color(1f, 0.85f, 0.5f);
						Widgets.Label(new Rect(8f, y, view.width - 16f, 24f), choice.Category);
						GUI.color = Color.white;
					}
					y += 26f;
				}
				if (y + 32f >= visTop && y <= visBot)
				{
					Rect row = new Rect(4f, y, view.width - 8f, 30f);
					if ((rowIdx & 1) == 1)
					{
						Widgets.DrawLightHighlight(row);
					}
					if (Widgets.ButtonInvisible(row))
					{
						if (replaceButtonId != null)
						{
							KeyWheel.ReplaceFlatKey(replaceButtonId, choice.Key);
						}
						else
						{
							KeyWheel.AddFlatKey(choice.Key);
						}
						SoundDefOf.Tick_High.PlayOneShotOnCamera();
						Close();
						return;
					}
					Widgets.Label(new Rect(row.x + 10f, row.y + 3f, row.width - 14f, 26f), choice.Text);
				}
				rowIdx++;
				y += 32f;
			}
			Widgets.EndScrollView();

			if (Widgets.ButtonText(new Rect(inRect.xMax - 120f, inRect.yMax - 34f, 120f, 32f), cn ? "关闭" : "Close"))
			{
				Close();
			}
		}
	}
}
