using System;
using HarmonyLib;
using RimWorld;
using UnityEngine;
using Verse;

namespace PortMobile
{
	/// <summary>
	/// How long entering a game and loading a save take, in the log. "It feels slower" needs numbers: these are they,
	/// whatever the reason (a new APK's first runs, the phone's storage, the game's own work).
	/// </summary>
	internal static class LoadTiming
	{
		private static double startedAt;

		internal static void Start(Harmony harmony)
		{
			harmony.Patch(AccessTools.Method(typeof(Game), nameof(Game.InitNewGame)),
				prefix: new HarmonyMethod(typeof(LoadTiming), nameof(Before)),
				postfix: new HarmonyMethod(typeof(LoadTiming), nameof(AfterNewGame)));
			harmony.Patch(AccessTools.Method(typeof(Game), nameof(Game.LoadGame)),
				prefix: new HarmonyMethod(typeof(LoadTiming), nameof(Before)),
				postfix: new HarmonyMethod(typeof(LoadTiming), nameof(AfterLoad)));
		}

		private static void Before()
		{
			startedAt = Time.realtimeSinceStartupAsDouble;
		}

		private static void AfterNewGame()
		{
			Say("a new game");
		}

		private static void AfterLoad()
		{
			Say("loading a save");
		}

		private static void Say(string what)
		{
			Console.WriteLine("[mobile] " + what + " took "
				+ (Time.realtimeSinceStartupAsDouble - startedAt).ToString("F1", System.Globalization.CultureInfo.InvariantCulture) + " s");
		}
	}
}
