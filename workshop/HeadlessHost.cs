using System;
using System.Collections;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Xml.Linq;
using PortHooks;
using QRCoder;

namespace PortWorkshop
{
	/// <summary>
	/// Installs a Workshop-staged mod folder directly into game/Mods/ using Port17's exact packageId + .workshop
	/// deduplication rules and runs ModPrep v16 in-process via PortHooks.PortPlatform.PrepareModFolder.
	/// </summary>
	internal static class HeadlessInstall
	{
		private static readonly object installGate = new object();

		public static bool Install(string stage, string modsRoot, Version gameVersion, out string problems)
		{
			problems = "";
			try
			{
				Directory.CreateDirectory(modsRoot);
				var found = new List<string>();
				FindMods(stage, 0, found);
				if (found.Count == 0)
				{
					problems = "未找到有效模组（缺少 About/About.xml）";
					return false;
				}

				var issueList = new List<string>();
				lock (installGate)
				{
					var present = IndexInstalledByPackageId(modsRoot);
					foreach (string folder in found)
					{
						string about = AboutFile(folder, true);
						Describe(about, out string id, out string name);
						string shown = string.IsNullOrEmpty(name) ? Path.GetFileName(folder) : name;

						string target = null;
						if (!string.IsNullOrEmpty(id) && present.TryGetValue(id, out List<string> same))
						{
							ulong item = WorkshopItem(folder);
							target = same.FirstOrDefault(f => WorkshopItem(f) == item)
								?? same.FirstOrDefault(f => item == 0 || WorkshopItem(f) == 0);
						}
						if (target != null)
						{
							Directory.Delete(target, true);
						}
						else
						{
							target = Path.Combine(modsRoot, Path.GetFileName(folder));
							for (int n = 2; Directory.Exists(target); n++)
							{
								target = Path.Combine(modsRoot, Path.GetFileName(folder) + "_" + n);
							}
						}

						MoveDirectoryCrossSafe(folder, target);
						if (!string.IsNullOrEmpty(id))
						{
							if (!present.TryGetValue(id, out List<string> list))
							{
								present[id] = list = new List<string>();
							}
							if (!list.Contains(target))
							{
								list.Add(target);
							}
						}

						if (HasAssemblies(target))
						{
							try
							{
								Version v = gameVersion ?? new Version(1, 7);
								string report = PortPlatform.PrepareModFolder(target, v.Major, v.Minor, out string[] unprepared);
								Console.WriteLine("[workshop-host] prep " + shown + ": " + report);
								if (unprepared != null && unprepared.Length > 0)
								{
									issueList.Add("预编译警告：" + string.Join("; ", unprepared.Take(2)));
								}
							}
							catch (Exception e)
							{
								issueList.Add("预编译失败：" + e.Message);
								Console.WriteLine("[workshop-host] prep failed for " + shown + ": " + e);
							}
						}
					}
					try
					{
						PortPlatform.ReleaseModPrep();
					}
					catch (Exception)
					{
					}
				}
				problems = string.Join("; ", issueList);
				return true;
			}
			catch (Exception e)
			{
				problems = e.Message;
				Console.WriteLine("[workshop-host] install failed: " + e);
				return false;
			}
		}

		private static Dictionary<string, List<string>> IndexInstalledByPackageId(string modsRoot)
		{
			var map = new Dictionary<string, List<string>>(StringComparer.OrdinalIgnoreCase);
			if (!Directory.Exists(modsRoot)) return map;
			foreach (string folder in Directory.GetDirectories(modsRoot))
			{
				try
				{
					string about = AboutFile(folder, false);
					if (about == null) continue;
					Describe(about, out string id, out _);
					if (!string.IsNullOrEmpty(id))
					{
						if (!map.TryGetValue(id, out List<string> list))
						{
							map[id] = list = new List<string>();
						}
						list.Add(folder);
					}
				}
				catch (Exception)
				{
				}
			}
			return map;
		}

		private static void FindMods(string folder, int depth, List<string> into)
		{
			if (AboutFile(folder, false) != null)
			{
				into.Add(folder);
				return;
			}
			if (depth < 3 && Directory.Exists(folder))
			{
				foreach (string inside in Directory.GetDirectories(folder))
				{
					FindMods(inside, depth + 1, into);
				}
			}
		}

		private static string AboutFile(string folder, bool fixSpelling)
		{
			string expected = Path.Combine(folder, "About", "About.xml");
			if (File.Exists(expected)) return expected;
			string about = Lookup(folder, "About", true);
			string file = about == null ? null : Lookup(about, "About.xml", false);
			if (file == null || !fixSpelling) return file;
			if (Path.GetFileName(file) != "About.xml") File.Move(file, Path.Combine(about, "About.xml"));
			if (Path.GetFileName(about) != "About") Directory.Move(about, Path.Combine(folder, "About"));
			return expected;
		}

		private static string Lookup(string parent, string wanted, bool dir)
		{
			try
			{
				IEnumerable<string> entries = dir ? Directory.EnumerateDirectories(parent) : Directory.EnumerateFiles(parent);
				return entries.FirstOrDefault(e => Path.GetFileName(e).Equals(wanted, StringComparison.OrdinalIgnoreCase));
			}
			catch (Exception)
			{
				return null;
			}
		}

		private static void Describe(string aboutFile, out string packageId, out string name)
		{
			packageId = "";
			name = "";
			if (string.IsNullOrEmpty(aboutFile) || !File.Exists(aboutFile)) return;
			try
			{
				var doc = XDocument.Load(aboutFile);
				if (doc.Root != null)
				{
					foreach (var el in doc.Root.Elements())
					{
						if (string.Equals(el.Name.LocalName, "packageId", StringComparison.OrdinalIgnoreCase))
							packageId = (el.Value ?? "").Trim();
						else if (string.Equals(el.Name.LocalName, "name", StringComparison.OrdinalIgnoreCase))
							name = (el.Value ?? "").Trim();
					}
					if (!string.IsNullOrEmpty(packageId) || !string.IsNullOrEmpty(name)) return;
				}
			}
			catch (Exception)
			{
			}
			try
			{
				string xml = File.ReadAllText(aboutFile);
				xml = Regex.Replace(xml, "<(modDependencies\\w*|loadAfter\\w*|loadBefore\\w*|incompatibleWith\\w*|forceLoad\\w*)>.*?</\\1>", "", RegexOptions.Singleline | RegexOptions.IgnoreCase);
				var m1 = Regex.Match(xml, "<packageId>\\s*([^<]*?)\\s*</packageId>", RegexOptions.IgnoreCase);
				if (m1.Success) packageId = m1.Groups[1].Value.Trim();
				var m2 = Regex.Match(xml, "<name>\\s*([^<]*?)\\s*</name>", RegexOptions.IgnoreCase);
				if (m2.Success) name = m2.Groups[1].Value.Trim();
			}
			catch (Exception)
			{
			}
		}

		private static bool HasAssemblies(string folder)
		{
			try
			{
				return Directory.EnumerateFiles(folder, "*.dll", SearchOption.AllDirectories).Any();
			}
			catch (Exception)
			{
				return false;
			}
		}

		private static ulong WorkshopItem(string folder)
		{
			try
			{
				string stamp = Path.Combine(folder, ".workshop");
				if (File.Exists(stamp))
				{
					string[] lines = File.ReadAllLines(stamp);
					if (lines.Length > 0 && ulong.TryParse(lines[0], out ulong downloaded) && downloaded != 0)
						return downloaded;
				}
				string about = Lookup(folder, "About", true);
				string pub = about == null ? null : Lookup(about, "PublishedFileId.txt", false);
				if (pub != null && ulong.TryParse(File.ReadAllText(pub).Trim(), out ulong uploaded) && uploaded != 0)
					return uploaded;
			}
			catch (Exception)
			{
			}
			string nm = Path.GetFileName(folder);
			return Regex.IsMatch(nm, "^[0-9]{6,20}$") && ulong.TryParse(nm, out ulong named) ? named : 0;
		}

		private static void MoveDirectoryCrossSafe(string src, string dst)
		{
			try
			{
				Directory.Move(src, dst);
			}
			catch (IOException)
			{
				CopyDirectory(src, dst);
				Directory.Delete(src, true);
			}
		}

		private static void CopyDirectory(string src, string dst)
		{
			Directory.CreateDirectory(dst);
			foreach (string file in Directory.GetFiles(src))
				File.Copy(file, Path.Combine(dst, Path.GetFileName(file)), true);
			foreach (string sub in Directory.GetDirectories(src))
				CopyDirectory(sub, Path.Combine(dst, Path.GetFileName(sub)));
		}
	}

	/// <summary>
	/// Standalone headless Steam Workshop service entry point running inside ":workshop" CoreCLR process.
	/// Communicates with the Android Launcher UI via atomic JSON files under &lt;ext&gt;/workshop_ipc/.
	/// </summary>
	internal static class HeadlessHost
	{
		private static string ipcDir;
		private static string stateFile;
		private static volatile bool shutdownRequested;

		private static string lastQrUrl = "";
		private static int cachedQrSize;
		private static string cachedQrBits = "";
		private static string lastWrittenJson = "";

		public static void MarkModsDirty()
		{
			try
			{
				if (!string.IsNullOrEmpty(ipcDir))
				{
					Directory.CreateDirectory(ipcDir);
					File.WriteAllText(Path.Combine(ipcDir, "mods_dirty"), DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString());
				}
			}
			catch (Exception)
			{
			}
		}

		public static int Main(string[] args)
		{
			if (args == null || args.Length < 1 || string.IsNullOrWhiteSpace(args[0]))
			{
				Console.Error.WriteLine("[workshop-host] missing extDir");
				return 1;
			}

			string extDir = args[0];
			ipcDir = Path.Combine(extDir, "workshop_ipc");
			stateFile = Path.Combine(ipcDir, "state.json");
			Directory.CreateDirectory(ipcDir);

			Downloads.ModsFolder = Path.Combine(extDir, "game", "Mods");
			Directory.CreateDirectory(Downloads.ModsFolder);
			Downloads.GameVersion = ReadGameVersion(Path.Combine(extDir, "game", "Version.txt"));
			LoadAndApplyNetConfig(ipcDir);

			Console.WriteLine("[workshop-host] started for " + Downloads.ModsFolder + " (ver " + Downloads.GameVersion + ")");
			Session.Start();
			WriteStateSnapshot(force: true);

			long tick = 0;
			while (!shutdownRequested)
			{
				ProcessCommands();
				WriteStateSnapshot(force: (tick % 8 == 0));
				Thread.Sleep(180);
				tick++;
			}

			try
			{
				Session.Stop();
			}
			catch (Exception)
			{
			}
			WriteStateSnapshot(force: true);
			Console.WriteLine("[workshop-host] shutdown cleanly");
			return 0;
		}

		private static Version ReadGameVersion(string versionFile)
		{
			try
			{
				if (File.Exists(versionFile))
				{
					string first = File.ReadAllLines(versionFile).FirstOrDefault() ?? "";
					var m = Regex.Match(first, "(\\d+)\\.(\\d+)");
					if (m.Success)
					{
						return new Version(int.Parse(m.Groups[1].Value), int.Parse(m.Groups[2].Value));
					}
				}
			}
			catch (Exception)
			{
			}
			return new Version(1, 7);
		}

		private static void ProcessCommands()
		{
			try
			{
				string[] files = Directory.GetFiles(ipcDir, "cmd*.json");
				if (files.Length == 0) return;
				Array.Sort(files, StringComparer.Ordinal);
				foreach (string file in files)
				{
					string raw = "";
					try
					{
						raw = File.ReadAllText(file, Encoding.UTF8);
						File.Delete(file);
					}
					catch (Exception)
					{
						continue;
					}
					if (string.IsNullOrWhiteSpace(raw)) continue;
					try
					{
						using JsonDocument doc = JsonDocument.Parse(raw);
						JsonElement root = doc.RootElement;
						string cmd = root.TryGetProperty("cmd", out JsonElement cEl) ? (cEl.GetString() ?? "") : "";
						Console.WriteLine("[workshop-host] cmd: " + cmd);
						switch (cmd)
						{
							case "connect":
								Session.Start();
								break;
							case "disconnect":
								Session.Stop();
								break;
							case "restart_auth":
								Session.Restart();
								break;
							case "login_password":
								{
									string acc = GetStr(root, "account");
									string pwd = GetStr(root, "password");
									bool preferCode = root.TryGetProperty("preferCode", out JsonElement pcEl) && pcEl.ValueKind == JsonValueKind.True;
									if (!string.IsNullOrWhiteSpace(acc) && !string.IsNullOrEmpty(pwd))
									{
										Session.SignInWithPassword(acc, pwd, preferCode);
									}
								}
								break;
							case "switch_to_code":
								Session.SwitchApprovalToCode();
								break;
							case "submit_code":
								{
									string code = GetStr(root, "code");
									if (!string.IsNullOrWhiteSpace(code))
									{
										Session.SubmitCode(code);
									}
								}
								break;
							case "sign_out":
								Session.SignOut();
								break;
							case "add_links":
								Downloads.AddFromText(GetStr(root, "text"));
								break;
							case "load_subscriptions":
								Downloads.AddSubscriptions();
								break;
							case "check_updates":
								Downloads.AddInstalled();
								break;
							case "download_selected":
								Downloads.DownloadSelected();
								break;
							case "toggle_select":
								if (root.TryGetProperty("id", out JsonElement idEl) && ulong.TryParse(idEl.ToString(), out ulong tid))
								{
									bool sel = root.TryGetProperty("selected", out JsonElement sEl) && sEl.GetBoolean();
									Downloads.ToggleSelect(tid, sel);
								}
								break;
							case "select_all":
								{
									bool selAll = root.TryGetProperty("selected", out JsonElement sEl) && sEl.GetBoolean();
									Downloads.SelectAllDownloadable(selAll);
								}
								break;
							case "clear_list":
								Downloads.ClearIdleItems();
								break;
							case "switch_node":
								Session.SwitchNodeAndReconnect();
								break;
							case "apply_net_config":
								{
									string netMode = GetStr(root, "netMode");
									uint cellId = GetUInt(root, "cellId", 0);
									string proxyUrl = GetStr(root, "proxyUrl");
									int concurrency = GetInt(root, "concurrency", 8);
									bool reconnect = !root.TryGetProperty("reconnect", out JsonElement recEl) || recEl.GetBoolean();
									SaveNetConfig(ipcDir, netMode, cellId, proxyUrl, concurrency);
									Session.ApplyNetworkConfig(netMode, cellId, proxyUrl, concurrency, reconnect);
								}
								break;
							case "cancel_downloads":
								Downloads.CancelDownloads();
								break;
							case "download_one":
								if (root.TryGetProperty("id", out JsonElement dIdEl) && ulong.TryParse(dIdEl.ToString(), out ulong dId))
								{
									Downloads.DownloadOne(dId);
								}
								break;
							case "remove_item":
								if (root.TryGetProperty("id", out JsonElement rIdEl) && ulong.TryParse(rIdEl.ToString(), out ulong rId))
								{
									Downloads.RemoveItem(rId);
								}
								break;
							case "select_updatable":
								Downloads.SelectUpdatable();
								break;
							case "shutdown":
								shutdownRequested = true;
								break;
						}
						WriteStateSnapshot(force: true);
					}
					catch (Exception e)
					{
						Console.WriteLine("[workshop-host] bad command json: " + e.Message);
					}
				}
			}
			catch (Exception e)
			{
				Console.WriteLine("[workshop-host] ProcessCommands error: " + e.Message);
			}
		}

		private static string GetStr(JsonElement root, string prop)
		{
			return root.TryGetProperty(prop, out JsonElement el) ? (el.ValueKind == JsonValueKind.String ? (el.GetString() ?? "") : el.ToString()) : "";
		}

		private static int GetInt(JsonElement root, string prop, int fallback)
		{
			if (!root.TryGetProperty(prop, out JsonElement el)) return fallback;
			if (el.ValueKind == JsonValueKind.Number && el.TryGetInt32(out int v)) return v;
			return int.TryParse(el.ToString(), out int parsed) ? parsed : fallback;
		}

		private static uint GetUInt(JsonElement root, string prop, uint fallback)
		{
			if (!root.TryGetProperty(prop, out JsonElement el)) return fallback;
			if (el.ValueKind == JsonValueKind.Number && el.TryGetUInt32(out uint v)) return v;
			return uint.TryParse(el.ToString(), out uint parsed) ? parsed : fallback;
		}

		private static void LoadAndApplyNetConfig(string folder)
		{
			try
			{
				string cfg = Path.Combine(folder, "net_config.json");
				if (!File.Exists(cfg)) return;
				string raw = File.ReadAllText(cfg, Encoding.UTF8);
				if (string.IsNullOrWhiteSpace(raw)) return;
				using JsonDocument doc = JsonDocument.Parse(raw);
				JsonElement root = doc.RootElement;
				string netMode = GetStr(root, "netMode");
				uint cellId = GetUInt(root, "cellId", 0);
				string proxyUrl = GetStr(root, "proxyUrl");
				int concurrency = GetInt(root, "concurrency", 8);
				Session.ApplyNetworkConfig(netMode, cellId, proxyUrl, concurrency, reconnect: false);
			}
			catch (Exception e)
			{
				Console.WriteLine("[workshop-host] net_config load ignored: " + e.Message);
			}
		}

		private static void SaveNetConfig(string folder, string netMode, uint cellId, string proxyUrl, int concurrency)
		{
			try
			{
				string cfg = Path.Combine(folder, "net_config.json");
				using var ms = new MemoryStream();
				using (var w = new Utf8JsonWriter(ms))
				{
					w.WriteStartObject();
					w.WriteString("netMode", string.IsNullOrEmpty(netMode) ? "auto" : netMode);
					w.WriteNumber("cellId", cellId);
					w.WriteString("proxyUrl", proxyUrl ?? "");
					w.WriteNumber("concurrency", Math.Clamp(concurrency, 2, 12));
					w.WriteEndObject();
				}
				File.WriteAllBytes(cfg, ms.ToArray());
			}
			catch (Exception e)
			{
				Console.WriteLine("[workshop-host] net_config save failed: " + e.Message);
			}
		}

		private static void UpdateQrCache(string url)
		{
			if (string.IsNullOrEmpty(url))
			{
				lastQrUrl = "";
				cachedQrSize = 0;
				cachedQrBits = "";
				return;
			}
			if (url == lastQrUrl && cachedQrSize > 0) return;
			try
			{
				using var gen = new QRCodeGenerator();
				using QRCodeData data = gen.CreateQrCode(url, QRCodeGenerator.ECCLevel.M);
				int n = data.ModuleMatrix.Count;
				var sb = new StringBuilder(n * n);
				for (int r = 0; r < n; r++)
				{
					BitArray row = data.ModuleMatrix[r];
					for (int c = 0; c < n; c++)
					{
						sb.Append(row[c] ? '1' : '0');
					}
				}
				lastQrUrl = url;
				cachedQrSize = n;
				cachedQrBits = sb.ToString();
			}
			catch (Exception e)
			{
				Console.WriteLine("[workshop-host] QR encode failed: " + e.Message);
				lastQrUrl = "";
				cachedQrSize = 0;
				cachedQrBits = "";
			}
		}

		private static void WriteStateSnapshot(bool force)
		{
			try
			{
				SessionState st = Session.State;
				string qrUrl = st == SessionState.SignedOut ? (Session.QrUrl ?? "") : "";
				UpdateQrCache(qrUrl);

				List<Item> items = Downloads.Snapshot();
				using var ms = new MemoryStream();
				using (var w = new Utf8JsonWriter(ms))
				{
					w.WriteStartObject();
					w.WriteString("sessionState", st.ToString());
					w.WriteString("account", Session.Account ?? "");
					w.WriteString("message", Session.Message ?? "");
					w.WriteString("codePrompt", Session.CodePrompt ?? "");
					w.WriteString("qrUrl", qrUrl);
					w.WriteNumber("qrSize", cachedQrSize);
					w.WriteString("qrBits", cachedQrBits);
					w.WriteBoolean("busy", Downloads.Busy);
					w.WriteString("status", Downloads.Status ?? "");
					w.WriteBoolean("shuttingDown", shutdownRequested);
					w.WriteNumber("updatedAt", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
					w.WriteString("connectPhase", Session.ConnectPhase ?? "");
					w.WriteString("connectedHost", Session.ConnectedHost ?? "");
					w.WriteNumber("connectedPingMs", Session.ConnectedPingMs);
					w.WriteString("cdnHost", Session.ActiveCdnHost ?? "");
					w.WriteString("netMode", Session.NetMode ?? "auto");
					w.WriteNumber("cellId", Session.PreferredCellId);
					w.WriteString("proxyUrl", Session.ActiveProxyUrl ?? "");
					w.WriteNumber("concurrency", Session.ChunkConcurrency);
					w.WriteNumber("queueDone", Downloads.QueueDone);
					w.WriteNumber("queueTotal", Downloads.QueueTotal);
					w.WriteString("activeItemId", Downloads.ActiveDownloadId == 0 ? "" : Downloads.ActiveDownloadId.ToString());
					w.WriteStartArray("items");
					foreach (Item it in items)
					{
						w.WriteStartObject();
						w.WriteString("id", it.Id.ToString());
						w.WriteString("title", it.Title ?? "");
						w.WriteNumber("size", it.Size);
						w.WriteString("state", it.State.ToString());
						w.WriteNumber("progress", Math.Round(it.Progress, 3));
						w.WriteString("error", it.Error ?? "");
						w.WriteBoolean("selected", it.Selected);
						w.WriteString("requiredBy", it.RequiredBy == 0 ? "" : it.RequiredBy.ToString());
						w.WriteString("previewUrl", it.PreviewUrl ?? "");
						w.WriteString("summary", it.Summary ?? "");
						w.WriteString("tags", it.Tags ?? "");
						w.WriteNumber("updated", it.Updated);
						w.WriteNumber("subscriptions", it.Subscriptions);
						w.WriteNumber("downloaded", it.DownloadedBytes);
						w.WriteNumber("speed", it.SpeedBytesPerSec);
						w.WriteEndObject();
					}
					w.WriteEndArray();
					w.WriteEndObject();
				}

				string json = Encoding.UTF8.GetString(ms.ToArray());
				if (!force && json == lastWrittenJson) return;
				lastWrittenJson = json;

				string tmp = stateFile + ".tmp";
				File.WriteAllText(tmp, json, new UTF8Encoding(false));
				File.Move(tmp, stateFile, true);
			}
			catch (Exception e)
			{
				Console.WriteLine("[workshop-host] WriteStateSnapshot failed: " + e.Message);
			}
		}
	}
}
