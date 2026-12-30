#if HEADLESS_WORKSHOP
using System;
using System.IO;
using System.Text;
using System.Linq;
using System.Security.Cryptography;
using System.Threading;
using System.Collections.Generic;

namespace PortWorkshop
{
    // Keep partial content out of the install tree. Only files in the current manifest are published.
    internal sealed class DepotResume
    {
        private readonly string directory;
        private readonly List<(string part,string target)> files = new();
        private readonly HashSet<string> paths = new(StringComparer.OrdinalIgnoreCase);

        internal static string Root(string stage, ulong account) =>
            Path.Combine(stage, "resume", account.ToString());

        internal DepotResume(string stage, ulong account, ulong id, ulong manifest)
        {
            if (account == 0 || id == 0 || manifest == 0) throw new IOException("请重新登录 Steam");
            string parent = Path.Combine(Root(stage, account), id.ToString());
            directory = Path.Combine(parent, manifest.ToString());
            Directory.CreateDirectory(directory);
            foreach (string old in Directory.GetDirectories(parent))
                if (old != directory && ulong.TryParse(Path.GetFileName(old), out _)) Directory.Delete(old, true);
        }

        internal string Prepare(string target, long size, out bool reuse)
        {
            if (size < 0 || !paths.Add(target)) throw new IOException("工坊清单包含重复路径或无效长度");
            string part = Path.Combine(directory, Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(target)))+".part");
            reuse = File.Exists(part) && new FileInfo(part).Length == size;
            if (!reuse)
            {
                using var stream = new FileStream(part, FileMode.Create, FileAccess.Write);
                stream.SetLength(size);
            }
            files.Add((part,target));
            return part;
        }

        internal static bool Matches(string part, ulong offset, uint length, byte[] chunkId)
        {
            if (chunkId == null || chunkId.Length != 20 || length == 0 || length > (16u << 20)) return false;
            using var file = File.OpenRead(part);
            if (offset > (ulong)file.Length || length > (ulong)file.Length - offset) return false;
            file.Position = (long)offset;
            byte[] buffer = System.Buffers.ArrayPool<byte>.Shared.Rent((int)length);
            try
            {
                file.ReadExactly(buffer.AsSpan(0,(int)length));
                return SHA1.HashData(buffer.AsSpan(0,(int)length)).AsSpan().SequenceEqual(chunkId);
            }
            finally { System.Buffers.ArrayPool<byte>.Shared.Return(buffer); }
        }

        internal void Publish(CancellationToken ct)
        {
            ct.ThrowIfCancellationRequested();
            foreach (var file in files) File.Move(file.part,file.target);
            Directory.Delete(directory,true);
        }

        internal static void Clear(string stage, ulong account)
        {
            if (account == 0) return;
            string root = Root(stage,account);
            if (Directory.Exists(root)) Directory.Delete(root,true);
        }
    }
}
#endif
