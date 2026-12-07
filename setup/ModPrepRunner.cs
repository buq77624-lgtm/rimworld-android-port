using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Text;
using System.Xml.Linq;

namespace PortModPrep
{
	/// <summary>
	/// Standalone offline ModPrep v16 runner executed in the isolated ":modprep" service process
	/// from the Port17 Launcher. Calls v0.7.1 PortHooks.dll's exact ModPrepHost.Prepare() so newly
	/// imported PC modpacks are 100% precompiled and stamped before launching RimWorld.
	/// Usage: PortModPrep.dll <extDir> <mode:active|all> <force:0|1>
	/// </summary>
	internal static class Program
	{
		public static int Main(string[] args)
		{
			if (args.Length < 1)
			{
				Console.Error.WriteLine("[modprep] missing extDir");
				return 1;
			}
			string ext = args[0];
			string mode = args.Length >= 2 ? args[1] : "active";
			bool force = args.Length >= 3 && args[2] == "1";

			string setupDir = Path.Combine(ext, "setup");
			string gameDir = Path.Combine(ext, "game");
			string modsDir = Path.Combine(gameDir, "Mods");
			string progressPath = Path.Combine(setupDir, "modprep-progress.txt");
			string resultPath = Path.Combine(setupDir, "modprep-result.txt");
			string cancelPath = Path.Combine(setupDir, "modprep-cancel");

			try
			{
				Directory.CreateDirectory(setupDir);
				if (File.Exists(cancelPath)) File.Delete(cancelPath);
				WriteText(progressPath, "0/0|正在初始化离线预编译引擎...|0|0|0");

				string hooksPath = Path.Combine(gameDir, "PortHooks.dll");
				if (!File.Exists(hooksPath))
				{
					WriteText(resultPath, "error\n未找到 PortHooks.dll，请先启动一次游戏完成内核解压。");
					return 2;
				}

				Assembly hooksAsm = Assembly.LoadFrom(hooksPath);
				Type modPrepType = hooksAsm.GetType("ModPrep");
				Type hostType = hooksAsm.GetType("PortHooks.ModPrepHost");
				if (modPrepType == null || hostType == null)
				{
					WriteText(resultPath, "error\n当前 PortHooks.dll 不包含 ModPrep 入口。");
					return 3;
				}
				MethodInfo isPreparedFn = modPrepType.GetMethod("IsPrepared", BindingFlags.Public | BindingFlags.Static);
				MethodInfo prepareFn = hostType.GetMethod("Prepare", BindingFlags.Public | BindingFlags.Static);
				MethodInfo releaseFn = hostType.GetMethod("Release", BindingFlags.Public | BindingFlags.Static);
				FieldInfo stampField = modPrepType.GetField("StampName", BindingFlags.Public | BindingFlags.Static);
				string stampName = stampField != null ? (string)stampField.GetRawConstantValue() : ".port17-prepared";

				if (isPreparedFn == null || prepareFn == null)
				{
					WriteText(resultPath, "error\n未找到 ModPrep.Prepare 方法。");
					return 4;
				}

				List<string> targetDirs = CollectTargetModDirs(ext, modsDir, mode);
				var sw = Stopwatch.StartNew();
				int total = targetDirs.Count;
				int prepped = 0, skipped = 0, failed = 0;

				for (int i = 0; i < total; i++)
				{
					if (File.Exists(cancelPath))
					{
						File.Delete(cancelPath);
						WriteText(resultPath, $"ok\n已中止离线预编译：已完成 {prepped} 个，命中缓存 {skipped} 个，耗时 {sw.Elapsed.TotalSeconds:F1} 秒。");
						return 0;
					}
					string dir = targetDirs[i];
					string folderName = Path.GetFileName(dir);
					try
					{
						if (force)
						{
							string st = Path.Combine(dir, stampName);
							if (File.Exists(st)) File.Delete(st);
						}
						bool already = !force && (bool)isPreparedFn.Invoke(null, new object[] { dir });
						if (already)
						{
							skipped++;
						}
						else
						{
							WriteText(progressPath, $"{i}/{total}|正在预编译：{folderName}|{prepped}|{skipped}|{sw.ElapsedMilliseconds}");
							Action<string> logger = line => Console.WriteLine("[modprep] " + line);
							prepareFn.Invoke(null, new object[] { dir, logger });
							prepped++;
							if (prepped % 12 == 0)
							{
								if (releaseFn != null)
								{
									try { releaseFn.Invoke(null, null); } catch { }
								}
								GC.Collect();
							}
						}
					}
					catch (Exception ex)
					{
						failed++;
						Console.Error.WriteLine("[modprep] failed on " + folderName + ": " + ex.Message);
					}
					if ((i + 1) % 3 == 0 || i + 1 == total)
					{
						WriteText(progressPath, $"{i + 1}/{total}|已处理：{folderName}|{prepped}|{skipped}|{sw.ElapsedMilliseconds}");
					}
				}

				if (releaseFn != null)
				{
					try { releaseFn.Invoke(null, null); } catch { }
				}

				string summary = failed > 0
					? $"ok\n离线预编译完成：新预编译 {prepped} 个，已命中 v16 缓存 {skipped} 个，跳过异常 {failed} 个，耗时 {sw.Elapsed.TotalSeconds:F1} 秒。"
					: $"ok\n离线预编译完成：新预编译 {prepped} 个，已命中 v16 缓存 {skipped} 个，总耗时 {sw.Elapsed.TotalSeconds:F1} 秒。下次进游戏将直接跳过模组预处理。";
				WriteText(resultPath, summary);
				return 0;
			}
			catch (Exception e)
			{
				Console.Error.WriteLine("[modprep] fatal: " + e);
				WriteText(resultPath, "error\n离线预编译异常：" + e.Message);
				return 5;
			}
		}

		private static List<string> CollectTargetModDirs(string ext, string modsDir, string mode)
		{
			var result = new List<string>();
			if (!Directory.Exists(modsDir)) return result;

			HashSet<string> activeIds = null;
			if (string.Equals(mode, "active", StringComparison.OrdinalIgnoreCase))
			{
				string cfg = Path.Combine(ext, "home", "unity3d", "Ludeon Studios", "RimWorld by Ludeon Studios", "Config", "ModsConfig.xml");
				if (File.Exists(cfg))
				{
					activeIds = ReadActiveIds(cfg);
				}
			}

			foreach (string dir in Directory.GetDirectories(modsDir))
			{
				string name = Path.GetFileName(dir);
				if (string.IsNullOrEmpty(name) || name.StartsWith(".")) continue;
				if (!HasAnyDll(dir, 0)) continue;
				if (activeIds != null && activeIds.Count > 0)
				{
					string pid = NormalizePkgId(ReadPackageId(dir));
					if (string.IsNullOrEmpty(pid) || !activeIds.Contains(pid)) continue;
				}
				result.Add(dir);
			}
			result.Sort(StringComparer.OrdinalIgnoreCase);
			return result;
		}

		private static string NormalizePkgId(string id)
		{
			if (string.IsNullOrWhiteSpace(id)) return "";
			string s = id.Trim().ToLowerInvariant();
			if (s.EndsWith("_steam", StringComparison.Ordinal)) s = s.Substring(0, s.Length - 6);
			return s;
		}

		private static HashSet<string> ReadActiveIds(string xmlPath)
		{
			var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
			try
			{
				var doc = XDocument.Load(xmlPath);
				var active = doc.Root?.Element("activeMods");
				if (active != null)
				{
					foreach (var li in active.Elements("li"))
					{
						string v = NormalizePkgId(li.Value);
						if (v.Length > 0) set.Add(v);
					}
				}
			}
			catch { }
			return set;
		}

		private static string ReadPackageId(string modDir)
		{
			string about = Path.Combine(modDir, "About", "About.xml");
			if (!File.Exists(about)) return null;
			try
			{
				var doc = XDocument.Load(about);
				foreach (var el in doc.Root.Elements())
				{
					if (string.Equals(el.Name.LocalName, "packageId", StringComparison.OrdinalIgnoreCase))
					{
						return (el.Value ?? "").Trim();
					}
				}
			}
			catch { }
			return null;
		}

		private static bool HasAnyDll(string dir, int depth)
		{
			if (depth > 3) return false;
			try
			{
				foreach (string f in Directory.EnumerateFiles(dir, "*.dll")) return true;
				foreach (string sub in Directory.EnumerateDirectories(dir))
				{
					string nm = Path.GetFileName(sub).ToLowerInvariant();
					if (nm == "assemblies" || nm == "1.7" || nm == "1.6" || nm == "1.5" || nm == "common" || nm == "v1.7")
					{
						if (HasAnyDll(sub, depth + 1)) return true;
					}
				}
			}
			catch { }
			return false;
		}

		private static void WriteText(string path, string text)
		{
			try { File.WriteAllText(path, text, new UTF8Encoding(false)); } catch { }
		}
	}
}
