#if QUEUE_TEST
// Compile only with WorkshopQueue.cs and HEADLESS_WORKSHOP,QUEUE_TEST.
// Deterministic fake Steam responses, no login, no game files, no actual downloads.
using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Collections.Generic;

namespace PortWorkshop
{
    internal static class Session { internal static ulong OnlineUser = 100; }
    internal enum ItemState { Unknown, Installed, Failed, Queued, Downloading, Installing, Outdated }
    internal class Item
    {
        public ulong Id, Manifest = 1;
        public string Error = "", Title = "", FileUrl = "";
        public ItemState State;
        public bool Selected, Collection = false;
    }
    internal static class Downloads
    {
        public static string Status;
        public static bool Busy;
        public static List<Item> Items = new List<Item>();
        public static List<ulong> Started = new List<ulong>();
        public static List<Item> Snapshot() => Items.ToList();
        public static void CancelOne(ulong id) {}
        public static void CancelDownloads() {}
        public static void ClearIdleItems() => Items.Clear();
        public static void Run(string status, Func<Task> work) => work().GetAwaiter().GetResult();
        public static Task<HashSet<ulong>> Add(List<ulong> ids, bool select, Dictionary<ulong,ulong[]> edges)
        {
            if (ids.Contains(11)) edges[11] = new ulong[] {12,13};
            if (ids.Contains(66)) { edges[66] = new ulong[] {12,67}; ids.AddRange(edges[66]); }
            if (ids.Contains(11)) ids.AddRange(new ulong[] { 12, 13 });
            foreach (ulong id in ids)
                if (!Items.Any(i => i.Id == id))
                    Items.Add(new Item { Id = id, State = id == 13 ? ItemState.Installed : ItemState.Unknown,
                        Selected = select && id != 13 });
            return Task.FromResult(ids.ToHashSet());
        }
        public static void StartDownloadQueue(List<Item> chosen)
        {
            foreach (var item in chosen) { Started.Add(item.Id); item.State = ItemState.Downloading; }
            Busy = true;
        }
    }

    internal static class QueueTest
    {
        static void Check(bool yes) { if (!yes) throw new Exception("Queue test failed"); }
        public static void Main()
        {
            string root = Path.Combine(Path.GetTempPath(), "RimeGua-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(root);
            try
            {
                var q = new WorkshopQueue(root);
                q.Pump();
                q.Enqueue(new ulong[] { 99 }, false);
                q.Pump(); q.Pump();
                Check(Downloads.Started.Count == 0);
                q.Enqueue(new ulong[] { 11, 11 }, true);
                q.Pump(); q.Pump();
                Check(Downloads.Started.SequenceEqual(new ulong[] {11,12}));
                q.Enqueue(new ulong[] { 11, 22, 33 }, true);
                q.Cancel(33); q.Pump();
                Check(q.Waiting.SequenceEqual(new ulong[] {22}));
                Downloads.Busy = false;
                q.Pump(); q.Pump();
                Check(Downloads.Started.SequenceEqual(new ulong[] {11,12,22}));
                // Simulate process death while a download and a later request are pending.
                q.Enqueue(new ulong[] {44},true);
                Downloads.Busy = false;
                Downloads.Started.Clear();
                q = new WorkshopQueue(root);
                q.Pump(); q.Pump();
                Check(Downloads.Started.Count == 0 && Downloads.Items.Any(i => i.Id == 44));
                Session.OnlineUser = 200;
                q.Pump();
                Check(Downloads.Items.Count == 0 && !q.Waiting.Any());
                q.Enqueue(new ulong[] {11,66},true);
                q.Pump();
                q.Cancel(11);
                q.Pump();
                Check(Downloads.Started.ToHashSet().SetEquals(new ulong[] {12,66,67}));
                Check(!Downloads.Items.Any(i => i.Id == 11 || i.Id == 13));
                Downloads.Busy=false;
                Downloads.Started.Clear();
                q.Enqueue(new ulong[] {88,89},true);
                q.Pump();
                q.CancelAll();
                q.Pump();
                Check(!Downloads.Started.Any() && !Downloads.Items.Any(i => i.Id == 88 || i.Id == 89));
                Console.WriteLine("Workshop queue OK");
            }
            finally
            {
                foreach (string f in Directory.GetFiles(root)) File.Delete(f);
                Directory.Delete(root);
            }
        }
    }
}
#endif
