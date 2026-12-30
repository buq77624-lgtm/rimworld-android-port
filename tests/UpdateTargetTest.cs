#if UPDATE_TEST
using System;
using System.IO;
using System.Text.Json;
using System.Linq;
using PortWorkshop;

namespace PortHooks
{
    internal static class PortPlatform
    {
        public static bool IsModAssembly(string path) => false;
        public static void ReleaseModPrep() {}
        public static string PrepareModFolder(string d,int a,int b,out string[] errors)
            => throw new InvalidOperationException();
    }
}

class UpdateTargetTest
{
    const ulong Id=2009463077;
    static readonly string root=Path.Combine(Path.GetTempPath(),"rg-test-"+Guid.NewGuid().ToString("N"));
    static readonly string mods=Path.Combine(root,"game","Mods");
    static readonly string stage=Path.Combine(root,"stage");
    static readonly string local=Path.Combine(mods,"MyLocalCopy");
    static readonly string item=Path.Combine(stage,Id.ToString());
    static readonly string nonce=Guid.NewGuid().ToString();

    static void Check(bool ok) { if (!ok) throw new Exception("Test failed"); }
    static void Metadata(string dir,string id) {
        Directory.CreateDirectory(Path.Combine(dir,"About"));
        File.WriteAllText(Path.Combine(dir,"About","About.xml"),
            "<ModMetaData><packageId>"+id+"</packageId></ModMetaData>");
    }
    static void Bind(string kind) {
        File.WriteAllText(Path.Combine(local,UpdateTarget.Choice),JsonSerializer.Serialize(new {
            kind, packageId="test.mod",folder=Path.GetFileName(local),steamId=Id.ToString(),nonce,pending=true
        }));
    }
    static bool Install(string approval) => HeadlessInstall.Install(stage,mods,new Version(1,7),
        HeadlessInstall.Installation(mods),Id,approval,out _);
    static void Prepare() {
        Metadata(item,"Test.Mod_steam");
        File.WriteAllText(Path.Combine(item,".workshop"),Id+"\n7\n8\nTest");
    }
    public static void Main() {
        try {
            Metadata(local,"Test.Mod");
            File.WriteAllText(Path.Combine(local,"local.txt"),"manual");
            Prepare();
            Check(!Install(null));
            Bind("steam");
            Check(!Install(null));
            Check(!Install(Guid.NewGuid().ToString()));
            Metadata(item,"wrong.id");
            Check(!Install(nonce));
            Prepare();
            Bind("local");
            Check(!Install(nonce));
            Bind("source");
            Check(!Install(nonce));
            Bind("steam");
            Check(Install(nonce));
            Check(Directory.Exists(local) && !File.Exists(Path.Combine(local,"local.txt")));
            Check(!File.Exists(Path.Combine(local,UpdateTarget.Choice)));
            string backup=Directory.GetDirectories(Path.Combine(root,"launcher","workshop-previous"),"*.old").Single();
            Check(File.ReadAllText(Path.Combine(backup,"local.txt"))=="manual");
            Prepare();
            Check(!Install(nonce));
            Check(Install(null));
            Prepare();
            Bind("local");
            Check(!Install(null));
            Console.WriteLine("PASS Steam first replacement, receipt, stale choices, package mismatch, archive and unlink");
        } finally { if (Directory.Exists(root)) Directory.Delete(root,true); }
    }
}
#endif
