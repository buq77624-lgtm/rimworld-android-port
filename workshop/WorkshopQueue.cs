#if HEADLESS_WORKSHOP
using System;
using System.IO;
using System.Linq;
using System.Collections.Generic;

namespace PortWorkshop
{
	// Owned by the host command loop. Resolution and installs are serialized by Downloads.Run.
	// Only IDs survive restart. Refresh their metadata as the same user, never auto-install them.
	internal sealed class WorkshopQueue
	{
		private readonly string directory;
		private ulong user;
		private readonly Dictionary<ulong, bool> pending = new Dictionary<ulong, bool>();
		private readonly HashSet<ulong> ready = new HashSet<ulong>();
		private ulong[] resolving = Array.Empty<ulong>();
		private bool auto;
		private HashSet<ulong> resolved;
		private Dictionary<ulong, ulong[]> edges;
		private HashSet<ulong> existing;
		private readonly HashSet<ulong> cancelled = new HashSet<ulong>();
		private string saved;
		private string FileName => Path.Combine(directory, "queue_" + user + ".txt");

		internal WorkshopQueue(string directory) { this.directory = directory; }

		internal void Enqueue(IEnumerable<ulong> ids, bool start)
		{
			if (user == 0 || Session.OnlineUser != user) { Downloads.Status = "请先登录 Steam"; return; }
			var active = Downloads.Snapshot().Where(Active).Select(i => i.Id).ToHashSet();
			foreach (ulong id in ids.Where(x => x != 0).Distinct().Take(5000))
			{
				if (active.Contains(id) || ready.Contains(id)) continue;
				if (resolving.Contains(id) && (!start || auto)) continue;
				pending[id] = start || (pending.TryGetValue(id, out bool prior) && prior);
			}
			Save();
		}

		private static bool Active(Item i) => i.State == ItemState.Queued || i.State == ItemState.Downloading ||
			i.State == ItemState.Installing;

		internal IEnumerable<ulong> Waiting => pending.Keys.Concat(resolving).Concat(ready).Except(cancelled);

		internal void Cancel(ulong id)
		{
			pending.Remove(id);
			ready.Remove(id);
			if (resolving.Length > 0) cancelled.Add(id);
			Downloads.CancelOne(id);
			Save();
		}

		internal void CancelAll()
		{
			pending.Clear();
			ready.Clear();
			auto = false;
			cancelled.UnionWith(resolving);
			Downloads.CancelDownloads();
			Save();
		}

		// Traverse after Add has finished, so shared dependencies survive cancellation of a root.
		private HashSet<ulong> Reachable()
		{
			var keep = new HashSet<ulong>();
			var next = new Stack<ulong>(resolving);
			while (next.Count > 0)
			{
				ulong id = next.Pop();
				if (cancelled.Contains(id) || !keep.Add(id)) continue;
				if (edges.TryGetValue(id, out var children))
					foreach (ulong child in children) next.Push(child);
			}
			return keep;
		}

		internal void Pump()
		{
			ulong current = Session.OnlineUser;
			if (current == 0) return;
			if (current != user)
			{
				if (Downloads.Busy) { CancelAll(); return; }
				Downloads.ClearIdleItems();
				pending.Clear();
				ready.Clear();
				resolving = Array.Empty<ulong>();
				resolved = null;
				cancelled.Clear();
				saved = null;
				user = current;
				try
				{
					if (File.Exists(FileName))
						foreach (string id in File.ReadLines(FileName).Take(5000))
							if (ulong.TryParse(id, out ulong value) && value != 0) pending[value] = false;
				}
				catch (IOException) { Downloads.Status = "读取上次的下载列表失败"; }
			}
			if (Downloads.Busy) { Save(); return; }
			if (resolving.Length > 0 || resolved != null)
			{
				if (cancelled.Count > 0)
				{
					var keep = Reachable();
					resolved?.IntersectWith(keep);
					lock (Downloads.Items)
						Downloads.Items.RemoveAll(i => !existing.Contains(i.Id) && !keep.Contains(i.Id) && !Active(i));
				}
				if (resolved != null && auto) ready.UnionWith(resolved);
				if (resolved == null)
				{
					// Keep failed lookups visible and retryable without persisting any URL.
					lock (Downloads.Items)
						foreach (ulong id in resolving.Except(cancelled))
							if (!Downloads.Items.Any(i => i.Id == id))
								Downloads.Items.Add(new Item { Id = id, Title = id.ToString(), State = ItemState.Failed, Error = "无法读取条目，请重试" });
				}
				resolving = Array.Empty<ulong>();
				resolved = null;
				edges = null;
				existing = null;
				cancelled.Clear();
			}
			if (ready.Count != 0)
			{
				var chosen = Downloads.Snapshot().Where(i => ready.Contains(i.Id) &&
					(i.State == ItemState.Unknown || i.State == ItemState.Outdated) &&
					!i.Collection && (i.Manifest != 0 || i.FileUrl.Length > 0)).ToList();
				ready.Clear();
				if (chosen.Count > 0) Downloads.StartDownloadQueue(chosen);
				else Downloads.Status = "没有可自动安装的条目，请检查版本和权限";
			}
			if (!Downloads.Busy && pending.Count != 0)
			{
				auto = pending.First().Value;
				resolving = pending.Where(x => x.Value == auto).Select(x => x.Key).Take(500).ToArray();
				foreach (ulong id in resolving) pending.Remove(id);
				var batch = resolving.ToList();
				existing = Downloads.Snapshot().Select(i => i.Id).ToHashSet();
				edges = new Dictionary<ulong, ulong[]>();
				Downloads.Run("正在读取工坊条目与前置…", async () =>
				{
					resolved = await Downloads.Add(batch, true, edges);
				});
			}
			Save();
		}

		private void Save()
		{
			if (user == 0) return;
			string text = string.Join("\n", Waiting.Concat(Downloads.Snapshot().Where(i =>
				Active(i) || i.Selected || i.State == ItemState.Failed || i.State == ItemState.Unknown ||
				i.State == ItemState.Outdated).Select(i => i.Id)).Except(cancelled).Distinct().Take(5000));
			if (saved == text) return;
			try
			{
				File.WriteAllText(FileName + ".tmp", text);
				File.Move(FileName + ".tmp", FileName, true);
				saved = text;
			}
			catch (IOException) { Downloads.Status = "无法保存下载列表，请检查存储空间"; }
		}
	}
}
#endif
