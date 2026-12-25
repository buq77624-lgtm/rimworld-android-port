using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.CompilerServices;
using HarmonyLib;
using UnityEngine;
using RimWorld;
using Verse;
using Verse.AI;
using R = Verse.AI.ReservationManager.Reservation;

namespace RimeGuaTPS
{
    // One index per list. Do not retain map objects after unloading.
    internal sealed class Index
    {
        internal static readonly bool Arm = RuntimeInformation.ProcessArchitecture == Architecture.Arm64;
        internal static readonly int Threshold = Arm ? 48 : 32;
        internal static long Builds;
        // One bit per bucket. Collisions only cost an original scan.
        readonly ulong[] bits;
        int stamp, queries, count, penalty;
        internal static long deferred;
        internal static bool conservative;
        bool built;
        internal Index() : this(Arm) {}
        internal Index(bool compact) { bits = new ulong[compact ? 64 : 128]; }

        [MethodImpl(MethodImplOptions.AggressiveInlining)]
        static uint Hash(LocalTargetInfo value)
        {
            uint x = unchecked((uint)value.GetHashCode());
            x ^= x >> 16;
            x = unchecked(x * 0x7feb352du);
            return x ^ (x >> 15);
        }
        internal bool Absent(List<R> list, int version, LocalTargetInfo target)
        {
            if (stamp != version || count != list.Count) {
                // Short-lived indexes amortize poorly. Back off only after an actual build.
                if (built) penalty = queries < 24 ? Math.Min(32, penalty + 8) : Math.Max(0, penalty - 8);
                stamp = version;
                count = list.Count;
                queries = 0;
                built = false;
            }
            if (queries < 128) ++queries;
            if (!built) {
                // Defer clearing until enough reads justify rebuilding.
                int delay = (bits.Length == 64 ? 8 : 6) + penalty + (conservative ? 12 : 0);
                if (queries < delay) { deferred++; return false; }
                Array.Clear(bits, 0, bits.Length);
                for (int i=0; i<count; i++) {
                    var r = list[i];
                    if (r == null) { queries = 0; return false; }
                    uint h = Hash(r.Target);
                    bits[(h >> 6) & (uint)(bits.Length-1)] |= 1UL << (int)(h & 63);
                }
                built = true;
                Builds++;
            }
            uint key = Hash(target);
            return (bits[(key >> 6) & (uint)(bits.Length-1)] & (1UL << (int)(key & 63))) == 0;
        }
    }

    public sealed class Options : ModSettings
    {
        public bool enabled = true, conservative;
        public override void ExposeData()
        {
            Scribe_Values.Look(ref enabled, "enabled", true);
            Scribe_Values.Look(ref conservative, "conservative", false);
        }
    }

    public sealed class MobileTPS : Mod
    {
        const string Owner = "rimegua.mobile.tps";
        static ConditionalWeakTable<List<R>,Index> cache = new ConditionalWeakTable<List<R>,Index>();
        static AccessTools.FieldRef<List<R>,int> version;
        static int thread;
        static bool ready;
        static Options prefs;
        static string state = "等待加载";
        Vector2 scroll;
        static readonly ConditionalWeakTable<List<R>,Index>.CreateValueCallback factory = Create;
        static long checks, shortcuts;
        public MobileTPS(ModContentPack content) : base(content)
        {
            prefs = GetSettings<Options>();
            Index.conservative = prefs.conservative;
            LongEventHandler.ExecuteWhenFinished(Install);
        }

        static void Install()
        {
            try {
                foreach (var mod in LoadedModManager.RunningModsListForReading)
                    if ((mod.Name ?? "").Replace(" ", "").IndexOf("RimTurbo", StringComparison.OrdinalIgnoreCase)>=0 ||
                        (mod.PackageId ?? "").IndexOf("rimturbo", StringComparison.OrdinalIgnoreCase)>=0) {
                        state = "检测到 RimTurbo，已避让";
                        Log.Message("[RimeGuaTPS] RimTurbo detected, inactive"); return;
                    }
                thread = Environment.CurrentManagedThreadId;
                version = AccessTools.FieldRefAccess<List<R>,int>("_version");
                var probe = new List<R>();
                int before = version(probe);
                probe.Add(null);
                if (before == version(probe)) { state="当前运行时不支持"; return; }
                var h = new Harmony(Owner);
                int count = 0;
                foreach (MethodInfo method in typeof(ReservationManager).GetMethods(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly)) {
                    if (method.IsGenericMethod || method.ReturnType != typeof(bool)) continue;
                    var p = method.GetParameters();
                    bool second = method.Name=="IsAlreadyReserved" && p.Length==4 && p[0].ParameterType==typeof(Pawn)
                        && p[1].ParameterType==typeof(LocalTargetInfo) && p[2].ParameterType==typeof(ReservationLayerDef) && p[3].ParameterType==typeof(int);
                    bool first = (method.Name=="IsReserved" && p.Length==1 ||
                        method.Name=="ReservedBy" && p.Length==3 && p[1].ParameterType==typeof(Pawn) && p[2].ParameterType==typeof(Job) ||
                        method.Name=="IsReservedAndRespected" && p.Length==2 && p[1].ParameterType==typeof(Faction))
                        && p[0].ParameterType==typeof(LocalTargetInfo);
                    if (!first && !second) continue;
                    var info = Harmony.GetPatchInfo(method);
                    if (info != null && info.Owners.Count > 0) {
                        Log.Message("[RimeGuaTPS] skipped patched method " + method.Name); continue;
                    }
                    h.Patch(method, prefix:new HarmonyMethod(typeof(MobileTPS), second ? nameof(Second) : nameof(First)) { priority = Priority.Last });
                    count++;
                }
                ready = count>0;
                state = ready ? "已接入 " + count + " 项预约查询" : "没有可用的查询补丁";
                Log.Message("[RimeGuaTPS] installed=" + count + " arch=" + RuntimeInformation.ProcessArchitecture + " threshold=" + Index.Threshold);
            } catch (Exception e) { Disable(e); }
        }

        static void Disable(Exception e) {
            ready=false; state="异常，已恢复原逻辑";
            Log.Warning("[RimeGuaTPS] fallback to original methods: " + e.Message);
        }
        static bool First(ReservationManager __instance, LocalTargetInfo __0, ref bool __result)
            => Run(__instance,__0,ref __result);
        static bool Second(ReservationManager __instance, LocalTargetInfo __1, ref bool __result)
            => Run(__instance,__1,ref __result);
        static Index Create(List<R> _) => new Index();
        static bool Run(ReservationManager manager, LocalTargetInfo target, ref bool result)
        {
            if (!ready || !prefs.enabled || Environment.CurrentManagedThreadId != thread) return true;
            try {
                var list = manager.ReservationsReadOnly;
                if (list.Count < (Index.conservative ? 96 : Index.Threshold) || !target.IsValid || Current.ProgramState != ProgramState.Playing) return true;
                checks++;
                if (!cache.GetValue(list, factory).Absent(list,version(list),target)) return true;
                shortcuts++;
                result=false;
                return false;
            } catch (Exception e) { Disable(e); return true; }
        }

        public override string SettingsCategory() => "RimeGua TPS";
        public override void DoSettingsWindowContents(UnityEngine.Rect rect)
        {
            float w = Math.Max(1f, rect.width-22f);
            bool narrow = w < 340f;
            float height = narrow ? 552f : 470f;
            Widgets.BeginScrollView(rect,ref scroll,new Rect(0,0,w,height));
            try {
                float y=0f;
                Widgets.DrawBoxSolid(new Rect(0,y,w,52),new Color(.13f,.20f,.24f));
                Widgets.Label(new Rect(10,y+11,w-16,38),state);
                y+=62;
                if (Widgets.ButtonText(new Rect(0,y,w,54), prefs.enabled ? "预约索引   ·   已打开" : "预约索引   ·   已关闭")) {
                    prefs.enabled=!prefs.enabled;
                    Apply();
                }
                y+=66;
                float bw=narrow ? w : (w-10)/2;
                for(int n=0;n<2;n++) {
                    bool safe=n==1;
                    Rect b=new Rect(narrow?0:n*(bw+10),y+(narrow?n*59:0),bw,51);
                    if (Widgets.ButtonText(b,(safe==prefs.conservative ? "✓  " : "")+(safe?"保守":"自动")) && prefs.conservative!=safe) {
                        prefs.conservative=safe;
                        Apply();
                    }
                }
                y+=narrow?121:63;
                Widgets.Label(new Rect(4,y,w-8,70),prefs.conservative ?
                    "至少 96 条预约，列表稳定后再建索引。适合频繁换工作的殖民地。" :
                    "至少 "+Index.Threshold+" 条预约才建索引。工作变化频繁时自动延后。");
                y+=narrow?78:59;
                Widgets.Label(new Rect(4,y,w-8,104),"参与查询   "+checks+"\n跳过扫描   "+shortcuts+"\n重建索引   "+Index.Builds);
                y+=96;
                if (Widgets.ButtonText(new Rect(0,y,w,50),"清零统计")) checks=shortcuts=Index.Builds=Index.deferred=0;
                Widgets.Label(new Rect(4,y+56,w-8,56),"统计为本次运行次数，不代表 TPS 增幅。");
            } finally { Widgets.EndScrollView(); }
        }

        static void Apply()
        {
            Index.conservative=prefs.conservative;
            cache=new ConditionalWeakTable<List<R>,Index>();
            prefs.Write();
        }
    }
}
