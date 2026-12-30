#if RESUME_TEST
using System;
using System.IO;
using System.Threading;
using System.Security.Cryptography;

namespace PortWorkshop
{
    internal static class DepotResumeTest
    {
        static void Check(bool ok) { if (!ok) throw new Exception("Resume test failed"); }
        public static void Main()
        {
            string dir = Directory.CreateTempSubdirectory("RimeGuaResume").FullName;
            try
            {
                string target = Path.Combine(dir,"asset.bin");
                var data = new byte[]{1,2,3,4,5,6};
                byte[] digest = SHA1.HashData(data.AsSpan(0,3));
                string part = new DepotResume(dir,1,2,3).Prepare(target,6,out bool reused);
                Check(!reused);
                File.WriteAllBytes(part,data);
                var next = new DepotResume(dir,1,2,3);
                Check(part==next.Prepare(target,6,out reused) && reused);
                Check(DepotResume.Matches(part,0,3,digest));
                Check(!DepotResume.Matches(part,3,3,digest));
                Check(!DepotResume.Matches(part,4,3,digest));
                Check(!DepotResume.Matches(part,0,0,digest));
                Check(part!=new DepotResume(dir,2,2,3).Prepare(target,6,out reused) && !reused);
                DepotResume.Clear(dir,2);
                Check(File.Exists(part));
                try { next.Publish(new CancellationToken(true)); throw new Exception(); }
                catch (OperationCanceledException) {}
                Check(File.Exists(part) && !File.Exists(target));
                next.Publish(CancellationToken.None);
                Check(File.ReadAllBytes(target).AsSpan().SequenceEqual(data) && !File.Exists(part));
                string old = new DepotResume(dir,1,2,3).Prepare(target,6,out reused);
                new DepotResume(dir,1,2,4).Prepare(target,6,out reused);
                Check(!reused && !File.Exists(old));
                Console.WriteLine("PASS chunk verification, restart, cancellation, publish, version and account isolation");
            }
            finally { Directory.Delete(dir,true); }
        }
    }
}
#endif
