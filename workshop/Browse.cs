#if HEADLESS_WORKSHOP
using System;
using System.IO;
using System.Linq;
using System.Collections.Generic;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using SteamKit2.Internal;

namespace PortWorkshop
{
	// A browse result belongs to one request. It must never enter the download queue or state.json.
	internal static class Browse
	{
		private static readonly SemaphoreSlim slots = new SemaphoreSlim(2);

		internal static void Request(string directory, JsonElement command)
		{
			string id = command.GetProperty("req").GetString();
			if (!Regex.IsMatch(id ?? "", @"\A[a-f0-9]{32}\z")) return;
			var args = command.Clone();
			var account = Session.Account;
			_ = Task.Run(async () =>
			{
				string file = Path.Combine(directory, "browse_" + id + ".json");
				try
				{
					using var buffer = new MemoryStream();
					using (var w = new Utf8JsonWriter(buffer))
					{
						if (!await slots.WaitAsync(3000)) throw new Exception("工坊查询繁忙，请稍后重试");
						try
						{
							if (!Session.Online || account != Session.Account) throw new Exception("请重新连接 Steam");
							await Query(w, args);
							if (!Session.Online || account != Session.Account) throw new Exception("账号已切换");
						}
						finally { slots.Release(); }
					}
					File.WriteAllBytes(file + ".tmp", buffer.ToArray());
					File.Move(file + ".tmp", file, true);
				}
				catch (Exception e)
				{
					try
					{
						File.WriteAllText(file + ".tmp", JsonSerializer.Serialize(new Dictionary<string,string> { ["error"] = e.Message }));
						File.Move(file + ".tmp", file, true);
					}
					catch (IOException) {}
				}
			});
		}

		private static async Task Query(Utf8JsonWriter w, JsonElement args)
		{
			var installed = Downloads.Installed(Downloads.ModsFolder);
			string mode = args.GetProperty("scope").GetString();
			List<PublishedFileDetails> files;
			bool more = false;
			int unavailable = 0;
			switch (mode)
			{
				case "subscriptions":
					files = await Session.Subscriptions();
					break;
				case "updates":
					var tracked = installed.Where(x => x.Value != null).Select(x => x.Key).ToList();
					files = await Session.Details(tracked);
					unavailable = tracked.Count - files.Count(Usable);
					files = files.Where(f => Usable(f) && installed.TryGetValue(f.publishedfileid, out var stamp) &&
						stamp != null && !Downloads.UpToDate(stamp, f.hcontent_file, f.time_updated)).ToList();
					break;
				case "detail":
					var one = await Session.FullDetails(ulong.Parse(args.GetProperty("id").GetString()));
					if (!Usable(one)) throw new Exception("条目不可用或不属于 RimWorld");
					files = new List<PublishedFileDetails> { one };
					break;
				case "discover":
					uint page = Math.Clamp(args.GetProperty("page").GetUInt32(), 1u, 1000u);
					string[] tags = args.GetProperty("tags").EnumerateArray().Select(x => x.GetString()).Take(2).ToArray();
					var result = await Session.Browse(args.GetProperty("query").GetString(), args.GetProperty("sort").GetUInt32(),
						args.GetProperty("days").GetUInt32(), page, tags);
					files = result.publishedfiledetails;
					more = page * 30 < result.total && page < 1000;
					break;
				default: throw new ArgumentException("未知工坊页面");
			}
			w.WriteStartObject();
			w.WriteBoolean("more", more);
			w.WriteNumber("unavailable", Math.Max(0, unavailable));
			w.WriteStartArray("items");
			foreach (var f in files.Where(Usable))
			{
				w.WriteStartObject();
				w.WriteString("publishedfileid", f.publishedfileid.ToString());
				w.WriteString("title", f.title ?? "");
				w.WriteString("preview_url", f.preview_url ?? "");
				w.WriteString("short_description", mode == "detail" ? f.file_description : f.short_description);
				w.WriteNumber("file_size", f.file_size);
				w.WriteNumber("file_type", f.file_type);
				w.WriteNumber("time_updated", f.time_updated);
				w.WriteNumber("subscriptions", f.subscriptions);
				w.WriteString("tagNames", string.Join(",", f.tags.Select(t => t.tag).Take(20)));
				if (installed.TryGetValue(f.publishedfileid, out var stamp))
					w.WriteString("state", stamp == null ? "Untracked" :
						Downloads.UpToDate(stamp, f.hcontent_file, f.time_updated) ? "Installed" : "Outdated");
				w.WriteStartArray("children");
				foreach (var child in f.children.Take(500)) w.WriteStringValue(child.publishedfileid.ToString());
				w.WriteEndArray();
				w.WriteEndObject();
			}
			w.WriteEndArray();
			w.WriteEndObject();
		}

		private static bool Usable(PublishedFileDetails f) => f != null && f.result == 1 &&
			f.publishedfileid != 0 && (f.consumer_appid == Session.App || f.consumer_appid == 0);
	}
}
#endif
