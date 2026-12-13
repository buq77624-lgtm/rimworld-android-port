using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using System.Reflection.Emit;
using HarmonyLib;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// Windows that only go along with the pointer: a tool's icon and text beside the pointer (GenUI.DrawMouseAttachment,
	/// the text one 200 x 9999 units below and right of it) and tooltips (ActiveTip). With a mouse they are always just
	/// off the pointer, so they never get a click. On a touch screen the pointer stays where the last finger was, and
	/// the next touch below or right of it landed in such a window: the engine gives a press to the topmost window that
	/// holds it, and the tap was lost (with a tool selected, the Architect menu's categories on that side and the tool
	/// buttons below did nothing on the first tap). Here they are left out when the engine looks for the window under
	/// the pointer, and when the touch layer does.
	/// </summary>
	internal static class MouseDecorations
	{
		private interface IWindowListBridge
		{
			int Count { get; }
			void RemoveMatching(HashSet<int> following);
			void Restore();
			void Mark(bool[] marks, int count, HashSet<int> following);
		}

		private sealed class TypedWindowListBridge<T> : IWindowListBridge
		{
			private readonly List<T> list;
			private readonly Func<T, int> getId;
			private readonly List<(int index, T item)> removed = new List<(int, T)>();

			public TypedWindowListBridge(List<T> list, Func<T, int> getId)
			{
				this.list = list;
				this.getId = getId;
			}

			public int Count => list.Count;

			public void RemoveMatching(HashSet<int> following)
			{
				removed.Clear();
				for (int i = list.Count - 1; i >= 0; i--)
				{
					T item = list[i];
					if (following.Contains(getId(item)))
					{
						removed.Add((i, item));
						list.RemoveAt(i);
					}
				}
			}

			public void Restore()
			{
				for (int k = removed.Count - 1; k >= 0; k--)
				{
					list.Insert(removed[k].index, removed[k].item);
				}
				removed.Clear();
			}

			public void Mark(bool[] marks, int count, HashSet<int> following)
			{
				if (list.Count != count)
				{
					Array.Clear(marks, 0, Math.Min(marks.Length, count));
					return;
				}
				for (int i = 0; i < count; i++)
				{
					marks[i] = following.Count > 0 && following.Contains(getId(list[i]));
				}
			}
		}

		private sealed class ReflectionWindowListBridge : IWindowListBridge
		{
			private readonly IList list;
			private readonly FieldInfo idField;
			private readonly PropertyInfo idProperty;
			private readonly List<(int index, object item)> removed = new List<(int, object)>();

			public ReflectionWindowListBridge(IList list, FieldInfo idField, PropertyInfo idProperty)
			{
				this.list = list;
				this.idField = idField;
				this.idProperty = idProperty;
			}

			public int Count => list.Count;

			private int IdOf(object pendingWindow)
			{
				return (int)(idField != null ? idField.GetValue(pendingWindow) : idProperty.GetValue(pendingWindow));
			}

			public void RemoveMatching(HashSet<int> following)
			{
				removed.Clear();
				for (int i = list.Count - 1; i >= 0; i--)
				{
					object item = list[i];
					if (following.Contains(IdOf(item)))
					{
						removed.Add((i, item));
						list.RemoveAt(i);
					}
				}
			}

			public void Restore()
			{
				for (int k = removed.Count - 1; k >= 0; k--)
				{
					list.Insert(removed[k].index, removed[k].item);
				}
				removed.Clear();
			}

			public void Mark(bool[] marks, int count, HashSet<int> following)
			{
				if (list.Count != count)
				{
					Array.Clear(marks, 0, Math.Min(marks.Length, count));
					return;
				}
				for (int i = 0; i < count; i++)
				{
					marks[i] = following.Count > 0 && following.Contains(IdOf(list[i]));
				}
			}
		}

		private static IWindowListBridge bridge;
		private static readonly HashSet<int> ids = new HashSet<int>();

		public static void Start(Harmony harmony)
		{
			try
			{
				FieldInfo field = AccessTools.Field(typeof(GUI), "_lastWindows");
				object raw = field?.GetValue(null);
				if (!(raw is IList rawList))
				{
					Console.WriteLine("[mobile] mouse decorations: the engine's window list is not as expected; left out");
					return;
				}
				bridge = CreateBridge(field, raw, rawList);
				if (bridge == null)
				{
					Console.WriteLine("[mobile] mouse decorations: the engine's window list is not as expected; left out");
					return;
				}
				harmony.Patch(AccessTools.Method(typeof(GUI), nameof(GUI.DispatchInputToWindows)), prefix: new HarmonyMethod(typeof(MouseDecorations), nameof(BeforeDispatch)), finalizer: new HarmonyMethod(typeof(MouseDecorations), nameof(AfterDispatch)));
			}
			catch (Exception e)
			{
				Console.WriteLine("[mobile] mouse decorations not installed: " + e.Message);
				bridge = null;
			}
		}

		private static IWindowListBridge CreateBridge(FieldInfo field, object raw, IList rawList)
		{
			Type fieldType = field.FieldType;
			if (!fieldType.IsGenericType)
			{
				return null;
			}
			Type elem = fieldType.GetGenericArguments()[0];
			FieldInfo idField = AccessTools.Field(elem, "Id");
			PropertyInfo idProperty = idField == null ? AccessTools.Property(elem, "Id") : null;
			if (idField == null && idProperty == null)
			{
				return null;
			}
			if (typeof(List<>).MakeGenericType(elem).IsInstanceOfType(raw))
			{
				try
				{
					IWindowListBridge typed = (IWindowListBridge)typeof(MouseDecorations)
						.GetMethod(nameof(CreateTypedBridge), BindingFlags.NonPublic | BindingFlags.Static)
						.MakeGenericMethod(elem)
						.Invoke(null, new object[] { raw, idField, idProperty });
					if (typed != null)
					{
						return typed;
					}
				}
				catch (Exception)
				{
				}
			}
			return new ReflectionWindowListBridge(rawList, idField, idProperty);
		}

		private static IWindowListBridge CreateTypedBridge<T>(List<T> list, FieldInfo idField, PropertyInfo idProperty)
		{
			Func<T, int> getId = BuildIdAccessor<T>(idField, idProperty);
			return getId != null ? new TypedWindowListBridge<T>(list, getId) : null;
		}

		internal static Func<T, int> BuildIdAccessor<T>(FieldInfo idField, PropertyInfo idProperty)
		{
			if (idField != null)
			{
				if (idField.FieldType != typeof(int))
				{
					return null;
				}
				var dm = new DynamicMethod("MouseDecorations_GetId_" + typeof(T).Name, typeof(int), new[] { typeof(T) }, typeof(MouseDecorations), true);
				ILGenerator il = dm.GetILGenerator();
				il.Emit(OpCodes.Ldarg_0);
				il.Emit(OpCodes.Ldfld, idField);
				il.Emit(OpCodes.Ret);
				return (Func<T, int>)dm.CreateDelegate(typeof(Func<T, int>));
			}
			MethodInfo getter = idProperty?.GetGetMethod(true);
			if (getter == null || getter.ReturnType != typeof(int))
			{
				return null;
			}
			var propDm = new DynamicMethod("MouseDecorations_PropId_" + typeof(T).Name, typeof(int), new[] { typeof(T) }, typeof(MouseDecorations), true);
			ILGenerator pil = propDm.GetILGenerator();
			if (typeof(T).IsValueType)
			{
				pil.Emit(OpCodes.Ldarga_S, (byte)0);
				pil.Emit(OpCodes.Call, getter);
			}
			else
			{
				pil.Emit(OpCodes.Ldarg_0);
				pil.Emit(OpCodes.Callvirt, getter);
			}
			pil.Emit(OpCodes.Ret);
			return (Func<T, int>)propDm.CreateDelegate(typeof(Func<T, int>));
		}

		/// <summary>The ids (as the engine knows the windows) of the windows that go along with the pointer now.</summary>
		private static HashSet<int> Current()
		{
			ids.Clear();
			WindowStack stack = Find.UIRoot?.windows;
			if (stack == null)
			{
				return ids;
			}
			IList<Window> windows = stack.Windows;
			for (int i = 0; i < windows.Count; i++)
			{
				if (windows[i] is ImmediateWindow immediate && FollowsPointer(immediate.doWindowFunc?.Method.DeclaringType))
				{
					ids.Add(immediate.ID);
				}
			}
			return ids;
		}

		private static bool FollowsPointer(Type type)
		{
			for (; type != null; type = type.DeclaringType)
			{
				if (type == typeof(GenUI) || type == typeof(ActiveTip))
				{
					return true;
				}
			}
			return false;
		}

		/// <summary>Prefix of GUI.DispatchInputToWindows: for an event that goes by the pointer's position, those windows are taken out of the engine's list for the moment.</summary>
		public static void BeforeDispatch()
		{
			Event current = Event.current;
			if (bridge == null || current == null || current.rawType == EventType.KeyDown || current.rawType == EventType.KeyUp || bridge.Count == 0)
			{
				return;
			}
			HashSet<int> following = Current();
			if (following.Count == 0)
			{
				return;
			}
			bridge.RemoveMatching(following);
		}

		/// <summary>Finalizer: they go back where they were.</summary>
		public static Exception AfterDispatch(Exception __exception)
		{
			bridge?.Restore();
			return __exception;
		}

		/// <summary>For the touch layer, after the windows were drawn: which of this frame's windows (in drawing order) go along with the pointer.</summary>
		public static void Mark(bool[] marks, int count)
		{
			if (bridge == null)
			{
				Array.Clear(marks, 0, Math.Min(marks.Length, count));
				return;
			}
			bridge.Mark(marks, count, Current());
		}
	}
}
