#if HEADLESS_WORKSHOP
using System;
using System.IO;
using System.Linq;
using System.Collections.Generic;
using System.Text.Json;
using System.Xml.Linq;

namespace PortWorkshop
{
    internal static class UpdateTarget
    {
        internal const string Choice = ".rg-update.json";
        internal const string Source = ".rg-source.json";

        private static string Key(string value)
        {
            string key = value.Trim().ToLowerInvariant();
            return key.EndsWith("_steam", StringComparison.Ordinal) ? key.Substring(0, key.Length - 6) : key;
        }

        internal static string Package(string dir)
        {
            var about = Directory.EnumerateDirectories(dir).FirstOrDefault(d =>
                Path.GetFileName(d).Equals("About", StringComparison.OrdinalIgnoreCase));
            if (about == null) return "";
            string file = Directory.EnumerateFiles(about).FirstOrDefault(f =>
                Path.GetFileName(f).Equals("About.xml", StringComparison.OrdinalIgnoreCase));
            if (file == null || new FileInfo(file).Length > 2097152) return "";
            try {
                var root = XDocument.Load(file).Root;
                if (root == null || !root.Name.LocalName.Equals("ModMetaData",StringComparison.OrdinalIgnoreCase)) return "";
                var ids = root.Elements().Where(e => e.Name.LocalName.Equals("packageId",StringComparison.OrdinalIgnoreCase)).ToArray();
                return ids.Length == 1 && !ids[0].HasElements ? Key(ids[0].Value) : "";
            } catch (System.Xml.XmlException) { return ""; }
        }

        internal static ulong ChoiceId(string dir, string nonce = null, string pkg = null)
        {
            try {
                string file = Path.Combine(dir,Choice);
                if (!File.Exists(file) || new FileInfo(file).Length > 65536) return 0;
                using var doc = JsonDocument.Parse(File.ReadAllBytes(file));
                var o = doc.RootElement;
                if (o.GetProperty("kind").GetString() != "steam" ||
                    o.GetProperty("folder").GetString() != Path.GetFileName(dir) ||
                    !o.GetProperty("pending").GetBoolean() ||
                    (nonce != null && o.GetProperty("nonce").GetString() != nonce) ||
                    (pkg != null && o.GetProperty("packageId").GetString() != pkg)) return 0;
                return ulong.TryParse(o.GetProperty("steamId").GetString(),out var id) ? id : 0;
            } catch (Exception) { return 0; }
        }

        private static ulong Receipt(string dir)
        {
            if (File.Exists(Path.Combine(dir,Choice)) || File.Exists(Path.Combine(dir,Source))) return 0;
            string file=Path.Combine(dir,".workshop");
            if (!File.Exists(file)) return 0;
            var lines=File.ReadLines(file).Take(3).ToArray();
            if (lines.Length==3 && ulong.TryParse(lines[0],out ulong id) &&
                ulong.TryParse(lines[1],out _) && uint.TryParse(lines[2],out _)) return id;
            return 0;
        }

        // Called with the game-files lease held. Never infer permission to replace from a folder name.
        internal static string Resolve(string mods,string incoming,ulong item,string nonce,HashSet<string> batch=null)
        {
            string pkg=Package(incoming);
            if (item==0 || pkg.Length==0 || pkg=="ludeon.rimworld" || pkg.StartsWith("ludeon.rimworld."))
                throw new IOException("下载的模组缺少可核对的 packageId 或属于官方内容");
            string target=null;
            foreach (string dir in Directory.EnumerateDirectories(mods)) {
                if (Path.GetFileName(dir).StartsWith(".")) continue;
                ulong receipt=Receipt(dir);
                string present=Package(dir);
                bool same=present==pkg;
                if (!same && (receipt==item || ChoiceId(dir)==item) && (batch==null || !batch.Contains(present)))
                    throw new IOException("下载的 packageId 与原模组不符，已保留原版");
                if (!same) continue;
                if (target!=null) throw new IOException("存在多个相同 packageId 的目录，请先处理重复项");
                if (nonce==null ? receipt!=item : ChoiceId(dir,nonce,pkg)!=item)
                    throw new IOException("未授权替换此模组，请在本地模组详情的「更新来源」中确认");
                target=dir;
            }
            if (nonce!=null && target==null) throw new IOException("绑定或模组已变化，请重新确认");
            return target;
        }
    }
}
#endif
