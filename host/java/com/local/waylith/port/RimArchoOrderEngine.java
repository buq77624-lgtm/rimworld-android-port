package com.local.waylith.port;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Java port of ToumanLin/RimArcho's sorting & constraint-strength engine (internal/order/*.go):
 *  - Official chain: Core -> Royalty -> Ideology -> Biotech -> Anomaly -> Odyssey -> ludeon.rimworld.*
 *  - Exemption from "official-first" ONLY for mods declaring loadBefore/forceLoadBefore on official packages (e.g. Harmony)
 *  - Dependency stand-in resolution via alternativePackageIds (no false missing-dep errors)
 *  - RimSort Community-Rules-Database + loadTop / loadBottom tier propagation
 *  - Log-corpus calibrated constraint strength (observed.json: Harmful=Strong, Harmless=Harmless)
 *  - Tarjan SCC + iterative dropOfficialFirst + intra-cycle weakest-first breaking + component Kahn sort
 *    that preserves existing relative order wherever hard constraints permit (zero churn on repeat runs).
 */
final class RimArchoOrderEngine
{
    static final int STRENGTH_HARMLESS = 0;
    static final int STRENGTH_WEAK     = 1;
    static final int STRENGTH_STRONG   = 2;

    static final String KIND_OFFICIAL     = "official";
    static final String KIND_DEPENDENCY   = "dependency";
    static final String KIND_LOAD_BEFORE  = "loadBefore";
    static final String KIND_LOAD_AFTER   = "loadAfter";
    static final String KIND_FORCE_BEFORE = "forceLoadBefore";
    static final String KIND_FORCE_AFTER  = "forceLoadAfter";
    static final String KIND_COMMUNITY    = "community";

    private static final String[] OFFICIAL_ORDER = {
        "ludeon.rimworld",
        "ludeon.rimworld.royalty",
        "ludeon.rimworld.ideology",
        "ludeon.rimworld.biotech",
        "ludeon.rimworld.anomaly",
        "ludeon.rimworld.odyssey"
    };

    static int officialRank(String normPkg)
    {
        if (normPkg == null || normPkg.isEmpty()) return -1;
        for (int i = 0; i < OFFICIAL_ORDER.length; i++)
        {
            if (OFFICIAL_ORDER[i].equals(normPkg)) return i;
        }
        if (normPkg.startsWith("ludeon.rimworld.")) return OFFICIAL_ORDER.length;
        return -1;
    }

    private static final class Edge
    {
        int from;
        int to;
        String kind;
        String field;
        String target;
        int owner;
    }

    private static final class PairGroup
    {
        int from;
        int to;
        int maxKey;
        final List<Edge> edges = new ArrayList<Edge>();
    }

    private static final class GraphState
    {
        final List<String> origUniqueRaw = new ArrayList<String>();
        final List<String> norms = new ArrayList<String>();
        final Map<String, Integer> normToIdx = new HashMap<String, Integer>();
        final List<Edge> edges = new ArrayList<Edge>();
        final List<String> notes = new ArrayList<String>();
        Map<String, LauncherBackend.ModInspectItem> lookupMap;
        RimArchoRules.RulesBundle rules;
        int removedDuplicates;
        int communityEdgesUsed;
        int droppedUnsatisfiable;
    }

    private static String displayName(GraphState g, int idx)
    {
        if (idx < 0 || idx >= g.norms.size()) return "";
        String norm = g.norms.get(idx);
        LauncherBackend.ModInspectItem m = g.lookupMap.get(norm);
        if (m != null && m.name != null && !m.name.isEmpty()) return m.name;
        if ("brrainz.harmony".equals(norm)) return "Harmony";
        if ("ludeon.rimworld".equals(norm)) return "Core";
        if ("ludeon.rimworld.royalty".equals(norm)) return "Royalty";
        if ("ludeon.rimworld.ideology".equals(norm)) return "Ideology";
        if ("ludeon.rimworld.biotech".equals(norm)) return "Biotech";
        if ("ludeon.rimworld.anomaly".equals(norm)) return "Anomaly";
        if ("ludeon.rimworld.odyssey".equals(norm)) return "Odyssey";
        return norm;
    }

    private static void addEdge(GraphState g, int from, int to, String kind, String field, String target, int owner)
    {
        if (from == to || from < 0 || to < 0) return;
        if (!KIND_OFFICIAL.equals(kind))
        {
            int rf = officialRank(g.norms.get(from));
            int rt = officialRank(g.norms.get(to));
            if (rf >= 0 && rt >= 0 && rf > rt)
            {
                g.droppedUnsatisfiable++;
                g.notes.add("已忽略与官方顺位冲突的声明：" + displayName(g, from) + " -> " + displayName(g, to));
                return;
            }
        }
        Edge e = new Edge();
        e.from = from;
        e.to = to;
        e.kind = kind;
        e.field = field;
        e.target = target;
        e.owner = owner;
        g.edges.add(e);
        if (KIND_COMMUNITY.equals(kind)) g.communityEdgesUsed++;
    }

    private static GraphState buildGraph(Context c, List<String> activeIds, List<LauncherBackend.ModInspectItem> modIndex, boolean trackMissingDeps)
    {
        GraphState g = new GraphState();
        g.lookupMap = LauncherBackend.buildModLookupMap(modIndex);
        g.rules = (c != null) ? RimArchoRules.get(c) : new RimArchoRules.RulesBundle();
        if (activeIds == null) return g;

        for (String raw : activeIds)
        {
            if (raw == null) continue;
            String norm = LauncherBackend.normalizePkgId(raw);
            if (norm.isEmpty()) continue;
            if (g.normToIdx.containsKey(norm))
            {
                g.removedDuplicates++;
                continue;
            }
            g.normToIdx.put(norm, g.norms.size());
            g.origUniqueRaw.add(raw.trim().toLowerCase(Locale.US));
            g.norms.add(norm);
        }

        final int n = g.norms.size();
        if (n == 0) return g;

        // 1. Official edges + official-first exemptions (loadBefore/forceLoadBefore an official package)
        boolean[] exempt = new boolean[n];
        List<Integer> officials = new ArrayList<Integer>();
        for (int i = 0; i < n; i++)
        {
            String norm = g.norms.get(i);
            if (officialRank(norm) >= 0)
            {
                officials.add(i);
                continue;
            }
            LauncherBackend.ModInspectItem m = g.lookupMap.get(norm);
            if (m != null)
            {
                for (String p : m.loadBefore)
                {
                    if (officialRank(LauncherBackend.normalizePkgId(p)) >= 0) { exempt[i] = true; break; }
                }
                if (!exempt[i])
                {
                    for (String p : m.forceLoadBefore)
                    {
                        if (officialRank(LauncherBackend.normalizePkgId(p)) >= 0) { exempt[i] = true; break; }
                    }
                }
            }
        }
        Collections.sort(officials, new Comparator<Integer>()
        {
            @Override public int compare(Integer a, Integer b)
            {
                return Integer.compare(officialRank(g.norms.get(a)), officialRank(g.norms.get(b)));
            }
        });
        for (int k = 1; k < officials.size(); k++)
        {
            int prev = officials.get(k - 1);
            int cur = officials.get(k);
            addEdge(g, prev, cur, KIND_OFFICIAL, "official-order", g.norms.get(prev), cur);
        }
        if (!officials.isEmpty())
        {
            int lastOff = officials.get(officials.size() - 1);
            String lastPkg = g.norms.get(lastOff);
            for (int i = 0; i < n; i++)
            {
                if (officialRank(g.norms.get(i)) >= 0 || exempt[i]) continue;
                addEdge(g, lastOff, i, KIND_OFFICIAL, "official-first", lastPkg, i);
            }
        }

        // 2. Mod About.xml declarations (dependencies w/ alternativePackageIds stand-ins + loadAfter/Before/Force)
        for (int i = 0; i < n; i++)
        {
            LauncherBackend.ModInspectItem m = g.lookupMap.get(g.norms.get(i));
            if (m == null) continue;

            for (String dep : m.dependencies)
            {
                String depNorm = LauncherBackend.normalizePkgId(dep);
                if (depNorm.isEmpty()) continue;
                Integer target = g.normToIdx.get(depNorm);
                if (target == null)
                {
                    List<String> alts = m.depAlternatives.get(depNorm);
                    if (alts != null)
                    {
                        for (String alt : alts)
                        {
                            Integer altIdx = g.normToIdx.get(LauncherBackend.normalizePkgId(alt));
                            if (altIdx != null)
                            {
                                target = altIdx;
                                break;
                            }
                        }
                    }
                }
                if (target != null)
                {
                    addEdge(g, target, i, KIND_DEPENDENCY, "modDependencies", g.norms.get(target), i);
                }
            }
            for (String la : m.loadAfter)
            {
                String p = LauncherBackend.normalizePkgId(la);
                Integer u = g.normToIdx.get(p);
                if (u != null) addEdge(g, u, i, KIND_LOAD_AFTER, "loadAfter", p, i);
            }
            for (String fla : m.forceLoadAfter)
            {
                String p = LauncherBackend.normalizePkgId(fla);
                Integer u = g.normToIdx.get(p);
                if (u != null) addEdge(g, u, i, KIND_FORCE_AFTER, "forceLoadAfter", p, i);
            }
            for (String lb : m.loadBefore)
            {
                String p = LauncherBackend.normalizePkgId(lb);
                Integer v = g.normToIdx.get(p);
                if (v != null) addEdge(g, i, v, KIND_LOAD_BEFORE, "loadBefore", p, i);
            }
            for (String flb : m.forceLoadBefore)
            {
                String p = LauncherBackend.normalizePkgId(flb);
                Integer v = g.normToIdx.get(p);
                if (v != null) addEdge(g, i, v, KIND_FORCE_BEFORE, "forceLoadBefore", p, i);
            }
        }

        // 3. RimSort Community-Rules-Database
        for (int i = 0; i < n; i++)
        {
            String pkg = g.norms.get(i);
            List<String> cAfter = g.rules.loadAfter.get(pkg);
            if (cAfter != null)
            {
                for (String p : cAfter)
                {
                    Integer u = g.normToIdx.get(p);
                    if (u != null) addEdge(g, u, i, KIND_COMMUNITY, "loadAfter", p, i);
                }
            }
            List<String> cBefore = g.rules.loadBefore.get(pkg);
            if (cBefore != null)
            {
                for (String p : cBefore)
                {
                    Integer v = g.normToIdx.get(p);
                    if (v != null) addEdge(g, i, v, KIND_COMMUNITY, "loadBefore", p, i);
                }
            }
        }
        return g;
    }

    private static boolean beforeOfficial(GraphState g, Edge e)
    {
        if (KIND_LOAD_BEFORE.equals(e.kind) || KIND_FORCE_BEFORE.equals(e.kind) || KIND_COMMUNITY.equals(e.kind))
        {
            return officialRank(g.norms.get(e.from)) < 0 && officialRank(g.norms.get(e.to)) >= 0;
        }
        return false;
    }

    private static int assessStrength(GraphState g, Edge e, StringBuilder outReason)
    {
        if (KIND_OFFICIAL.equals(e.kind)) return STRENGTH_STRONG;
        String fromPkg = g.norms.get(e.from);
        String toPkg = g.norms.get(e.to);

        boolean[] harmfulOut = new boolean[1];
        RimArchoRules.ObservedEntry obs = g.rules.lookupObserved(e.kind, fromPkg, toPkg, harmfulOut);
        if (obs != null)
        {
            if (outReason != null)
            {
                outReason.append("日志语料库：违背时 ").append(obs.violatedSrc).append("/").append(obs.violated)
                    .append("，遵守时 ").append(obs.keptSrc).append("/").append(obs.kept);
            }
            return harmfulOut[0] ? STRENGTH_STRONG : STRENGTH_HARMLESS;
        }

        boolean fromOff = officialRank(fromPkg) >= 0;
        boolean toOff = officialRank(toPkg) >= 0;
        if (!fromOff && toOff && beforeOfficial(g, e))
        {
            if (outReason != null) outReason.append("在核心/DLC之前加载为兼容偏好（语料库无额外报错）");
            return STRENGTH_HARMLESS;
        }
        if (fromOff && !toOff)
        {
            if (KIND_DEPENDENCY.equals(e.kind) || KIND_LOAD_AFTER.equals(e.kind) || KIND_FORCE_AFTER.equals(e.kind))
            {
                return STRENGTH_STRONG;
            }
            return STRENGTH_WEAK;
        }
        if (KIND_DEPENDENCY.equals(e.kind) || KIND_LOAD_BEFORE.equals(e.kind)
            || KIND_FORCE_AFTER.equals(e.kind) || KIND_FORCE_BEFORE.equals(e.kind))
        {
            return STRENGTH_STRONG;
        }
        return STRENGTH_WEAK;
    }

    private static int kindRank(String kind)
    {
        if (KIND_COMMUNITY.equals(kind)) return 0;
        if (KIND_LOAD_AFTER.equals(kind)) return 1;
        if (KIND_LOAD_BEFORE.equals(kind) || KIND_FORCE_AFTER.equals(kind) || KIND_FORCE_BEFORE.equals(kind)) return 2;
        if (KIND_DEPENDENCY.equals(kind)) return 3;
        return 4;
    }

    private static int giveKey(GraphState g, Edge e)
    {
        int k = assessStrength(g, e, null) * 20 + kindRank(e.kind) * 2;
        if (e.from < e.to) k++; // prefer breaking edges the current order already breaks
        return k;
    }

    private static final class SccResult
    {
        int[] comp;
        List<List<Integer>> members;
        boolean[][] compAdjExists;
    }

    private static SccResult computeSccs(int n, List<Edge> edges)
    {
        @SuppressWarnings("unchecked")
        List<Integer>[] adj = new List[n];
        for (int i = 0; i < n; i++) adj[i] = new ArrayList<Integer>();
        Set<Long> edgeSeen = new HashSet<Long>();
        for (Edge e : edges)
        {
            long key = (((long) e.from) << 32) | (e.to & 0xFFFFFFFFL);
            if (edgeSeen.add(key)) adj[e.from].add(e.to);
        }
        for (int i = 0; i < n; i++) Collections.sort(adj[i]);

        int[] index = new int[n];
        int[] low = new int[n];
        boolean[] onStack = new boolean[n];
        int[] comp = new int[n];
        Arrays.fill(index, -1);
        int[] stack = new int[n];
        int[] sp = { 0 };
        int[] nextIdx = { 0 };
        int[] nComp = { 0 };

        // Iterative Tarjan avoids stack overflow even on adversarial graphs
        int[] frameNode = new int[n];
        int[] frameEdge = new int[n];
        for (int start = 0; start < n; start++)
        {
            if (index[start] >= 0) continue;
            int fp = 0;
            index[start] = low[start] = nextIdx[0]++;
            stack[sp[0]++] = start;
            onStack[start] = true;
            frameNode[fp] = start;
            frameEdge[fp] = 0;
            fp++;

            while (fp > 0)
            {
                int v = frameNode[fp - 1];
                int ei = frameEdge[fp - 1];
                if (ei < adj[v].size())
                {
                    frameEdge[fp - 1] = ei + 1;
                    int w = adj[v].get(ei);
                    if (index[w] < 0)
                    {
                        index[w] = low[w] = nextIdx[0]++;
                        stack[sp[0]++] = w;
                        onStack[w] = true;
                        frameNode[fp] = w;
                        frameEdge[fp] = 0;
                        fp++;
                    }
                    else if (onStack[w])
                    {
                        low[v] = Math.min(low[v], index[w]);
                    }
                }
                else
                {
                    if (low[v] == index[v])
                    {
                        int cid = nComp[0]++;
                        while (true)
                        {
                            int w = stack[--sp[0]];
                            onStack[w] = false;
                            comp[w] = cid;
                            if (w == v) break;
                        }
                    }
                    fp--;
                    if (fp > 0)
                    {
                        int parent = frameNode[fp - 1];
                        low[parent] = Math.min(low[parent], low[v]);
                    }
                }
            }
        }

        SccResult r = new SccResult();
        r.comp = comp;
        r.members = new ArrayList<List<Integer>>(nComp[0]);
        for (int c = 0; c < nComp[0]; c++) r.members.add(new ArrayList<Integer>());
        for (int i = 0; i < n; i++) r.members.get(comp[i]).add(i);
        return r;
    }

    private static SccResult dropOfficialFirst(GraphState g, int n)
    {
        for (int round = 0; ; round++)
        {
            SccResult scc = computeSccs(n, g.edges);
            if (round >= 4) return scc;

            Set<Integer> cyclicOfficialComps = new HashSet<Integer>();
            for (Edge e : g.edges)
            {
                if (KIND_OFFICIAL.equals(e.kind) && scc.comp[e.from] == scc.comp[e.to])
                {
                    cyclicOfficialComps.add(scc.comp[e.from]);
                }
            }
            if (cyclicOfficialComps.isEmpty()) return scc;

            List<Edge> kept = new ArrayList<Edge>(g.edges.size());
            boolean droppedAny = false;
            for (Edge e : g.edges)
            {
                int c = scc.comp[e.from];
                if (c == scc.comp[e.to] && cyclicOfficialComps.contains(c) && beforeOfficial(g, e))
                {
                    droppedAny = true;
                    g.droppedUnsatisfiable++;
                    g.notes.add("跳过不可满足声明「" + displayName(g, e.from) + "」应在「" + displayName(g, e.to) + "」之前的规则（存在核心后依赖）");
                }
                else
                {
                    kept.add(e);
                }
            }
            if (!droppedAny) return scc;
            g.edges.clear();
            g.edges.addAll(kept);
        }
    }

    private static List<Integer> orderCycle(GraphState g, List<Integer> ms, List<Edge> cycleEdges, LauncherBackend.AutoSortResult res)
    {
        Collections.sort(ms);
        Map<Long, PairGroup> byPair = new LinkedHashMap<Long, PairGroup>();
        List<PairGroup> pairs = new ArrayList<PairGroup>();
        for (Edge e : cycleEdges)
        {
            long k = (((long) e.from) << 32) | (e.to & 0xFFFFFFFFL);
            PairGroup p = byPair.get(k);
            if (p == null)
            {
                p = new PairGroup();
                p.from = e.from;
                p.to = e.to;
                p.maxKey = -1;
                byPair.put(k, p);
                pairs.add(p);
            }
            p.maxKey = Math.max(p.maxKey, giveKey(g, e));
            p.edges.add(e);
        }
        Collections.sort(pairs, new Comparator<PairGroup>()
        {
            @Override public int compare(PairGroup a, PairGroup b)
            {
                if (a.maxKey != b.maxKey) return Integer.compare(b.maxKey, a.maxKey);
                if (a.from != b.from) return Integer.compare(a.from, b.from);
                return Integer.compare(a.to, b.to);
            }
        });

        Map<Integer, List<Integer>> keptAdj = new HashMap<Integer, List<Integer>>();
        for (int m : ms) keptAdj.put(m, new ArrayList<Integer>());

        for (PairGroup p : pairs)
        {
            if (reaches(keptAdj, p.to, p.from))
            {
                if (res != null)
                {
                    res.cycleBreaks += p.edges.size();
                    Edge rep = p.edges.get(0);
                    g.notes.add("循环约束让步 [" + rep.kind + "]：" + displayName(g, p.from) + " -> " + displayName(g, p.to));
                }
                continue;
            }
            keptAdj.get(p.from).add(p.to);
        }

        Map<Integer, Integer> indeg = new HashMap<Integer, Integer>();
        for (int m : ms) indeg.put(m, 0);
        for (List<Integer> ws : keptAdj.values())
        {
            for (int w : ws) indeg.put(w, indeg.get(w) + 1);
        }
        Set<Integer> done = new HashSet<Integer>();
        List<Integer> order = new ArrayList<Integer>(ms.size());
        while (order.size() < ms.size())
        {
            boolean progressed = false;
            for (int m : ms)
            {
                if (!done.contains(m) && indeg.get(m) == 0)
                {
                    done.add(m);
                    order.add(m);
                    for (int w : keptAdj.get(m)) indeg.put(w, indeg.get(w) - 1);
                    progressed = true;
                    break;
                }
            }
            if (!progressed) break;
        }
        return order;
    }

    private static boolean reaches(Map<Integer, List<Integer>> adj, int from, int to)
    {
        if (from == to) return true;
        Set<Integer> seen = new HashSet<Integer>();
        seen.add(from);
        List<Integer> stack = new ArrayList<Integer>();
        stack.add(from);
        while (!stack.isEmpty())
        {
            int v = stack.remove(stack.size() - 1);
            List<Integer> ws = adj.get(v);
            if (ws == null) continue;
            for (int w : ws)
            {
                if (w == to) return true;
                if (seen.add(w)) stack.add(w);
            }
        }
        return false;
    }

    private static int[] resolveTiers(GraphState g, int n, LauncherBackend.AutoSortResult res)
    {
        int[] own = new int[n];
        List<Integer> anchors = new ArrayList<Integer>();
        for (int i = 0; i < n; i++)
        {
            String pkg = g.norms.get(i);
            if (officialRank(pkg) >= 0) continue;
            int t = g.rules.positionOf(pkg);
            if (t != RimArchoRules.TIER_NORMAL)
            {
                own[i] = t;
                anchors.add(i);
                if (res != null)
                {
                    if (t == RimArchoRules.TIER_TOP) res.topAnchorCount++;
                    else res.bottomAnchorCount++;
                }
            }
        }
        if (anchors.isEmpty()) return own;

        @SuppressWarnings("unchecked")
        List<Integer>[] fwd = new List[n];
        @SuppressWarnings("unchecked")
        List<Integer>[] back = new List[n];
        for (int i = 0; i < n; i++) { fwd[i] = new ArrayList<Integer>(); back[i] = new ArrayList<Integer>(); }
        for (Edge e : g.edges)
        {
            fwd[e.from].add(e.to);
            back[e.to].add(e.from);
        }

        boolean[] top = new boolean[n];
        boolean[] bottom = new boolean[n];
        for (int a : anchors)
        {
            boolean isTop = (own[a] == RimArchoRules.TIER_TOP);
            List<Integer>[] adj = isTop ? back : fwd;
            boolean[] mark = isTop ? top : bottom;
            Set<Integer> seen = new HashSet<Integer>();
            seen.add(a);
            List<Integer> stack = new ArrayList<Integer>();
            stack.add(a);
            mark[a] = true;
            while (!stack.isEmpty())
            {
                int v = stack.remove(stack.size() - 1);
                for (int w : adj[v])
                {
                    if (seen.add(w))
                    {
                        stack.add(w);
                        if (officialRank(g.norms.get(w)) < 0) mark[w] = true;
                    }
                }
            }
        }

        int[] out = new int[n];
        for (int i = 0; i < n; i++)
        {
            if (own[i] != RimArchoRules.TIER_NORMAL) out[i] = own[i];
            else if (top[i] && !bottom[i]) out[i] = RimArchoRules.TIER_TOP;
            else if (bottom[i] && !top[i]) out[i] = RimArchoRules.TIER_BOTTOM;
        }
        return out;
    }

    private static List<Integer> computeSortedOrderIndices(GraphState g, SccResult scc, LauncherBackend.AutoSortResult res)
    {
        final int n = g.norms.size();
        final int nComp = scc.members.size();
        // Order members inside each cyclic SCC (size >= 2)
        for (int cid = 0; cid < nComp; cid++)
        {
            List<Integer> ms = new ArrayList<Integer>(scc.members.get(cid));
            if (ms.size() < 2) continue;
            if (res != null) res.cycleCount++;
            List<Edge> cyEdges = new ArrayList<Edge>();
            for (Edge e : g.edges)
            {
                if (scc.comp[e.from] == cid && scc.comp[e.to] == cid) cyEdges.add(e);
            }
            List<Integer> orderedMs = orderCycle(g, ms, cyEdges, res);
            scc.members.set(cid, orderedMs);
        }

        int[] nodeTiers = resolveTiers(g, n, res);
        final int[] compTier = new int[nComp];
        final int[] compFirst = new int[nComp];
        for (int cid = 0; cid < nComp; cid++)
        {
            boolean hasTop = false, hasBot = false;
            int minIdx = Integer.MAX_VALUE;
            for (int m : scc.members.get(cid))
            {
                minIdx = Math.min(minIdx, m);
                if (nodeTiers[m] == RimArchoRules.TIER_TOP) hasTop = true;
                else if (nodeTiers[m] == RimArchoRules.TIER_BOTTOM) hasBot = true;
            }
            compFirst[cid] = minIdx;
            if (hasTop && !hasBot) compTier[cid] = RimArchoRules.TIER_TOP;
            else if (hasBot && !hasTop) compTier[cid] = RimArchoRules.TIER_BOTTOM;
            else compTier[cid] = RimArchoRules.TIER_NORMAL;
        }

        @SuppressWarnings("unchecked")
        Set<Integer>[] cadj = new Set[nComp];
        for (int cid = 0; cid < nComp; cid++) cadj[cid] = new HashSet<Integer>();
        int[] indeg = new int[nComp];
        for (Edge e : g.edges)
        {
            int cf = scc.comp[e.from];
            int ct = scc.comp[e.to];
            if (cf != ct && cadj[cf].add(ct))
            {
                indeg[ct]++;
            }
        }

        PriorityQueue<Integer> ready = new PriorityQueue<Integer>(Math.max(1, nComp), new Comparator<Integer>()
        {
            @Override public int compare(Integer a, Integer b)
            {
                int tc = Integer.compare(compTier[a], compTier[b]);
                if (tc != 0) return tc;
                return Integer.compare(compFirst[a], compFirst[b]);
            }
        });
        for (int cid = 0; cid < nComp; cid++)
        {
            if (indeg[cid] == 0) ready.add(cid);
        }

        List<Integer> finalOrder = new ArrayList<Integer>(n);
        while (!ready.isEmpty())
        {
            int cid = ready.poll();
            finalOrder.addAll(scc.members.get(cid));
            for (int d : cadj[cid])
            {
                indeg[d]--;
                if (indeg[d] == 0) ready.add(d);
            }
        }
        return finalOrder;
    }

    static LauncherBackend.AutoSortResult sort(Context c, List<String> activeIds, List<LauncherBackend.ModInspectItem> modIndex)
    {
        LauncherBackend.AutoSortResult res = new LauncherBackend.AutoSortResult();
        if (activeIds == null || activeIds.isEmpty()) return res;

        GraphState g = buildGraph(c, activeIds, modIndex, false);
        res.removedDuplicates = g.removedDuplicates;
        res.communityEdgesUsed = g.communityEdgesUsed;

        final int n = g.norms.size();
        if (n == 0) return res;

        SccResult scc = dropOfficialFirst(g, n);
        res.droppedUnsatisfiable = g.droppedUnsatisfiable;

        List<Integer> finalOrder = computeSortedOrderIndices(g, scc, res);
        for (int pos = 0; pos < finalOrder.size(); pos++)
        {
            int orig = finalOrder.get(pos);
            res.sortedIds.add(g.origUniqueRaw.get(orig));
            if (orig != pos) res.movedCount++;
        }
        res.notes.addAll(g.notes);
        return res;
    }

    static LauncherBackend.LoadOrderDiag diagnose(Context c, List<String> activeIds, List<LauncherBackend.ModInspectItem> modIndex)
    {
        LauncherBackend.LoadOrderDiag diag = new LauncherBackend.LoadOrderDiag();
        if (activeIds == null || activeIds.isEmpty()) return diag;

        Map<String, LauncherBackend.ModInspectItem> map = LauncherBackend.buildModLookupMap(modIndex);
        Map<String, Integer> activePos = new HashMap<String, Integer>();
        Set<String> dupSet = new HashSet<String>();
        for (int i = 0; i < activeIds.size(); i++)
        {
            String norm = LauncherBackend.normalizePkgId(activeIds.get(i));
            if (norm.isEmpty()) continue;
            if (activePos.containsKey(norm)) dupSet.add(norm);
            else activePos.put(norm, i);
        }

        // 1. Missing mod, duplicate entry, missing dependency (accounting for stand-ins!), incompatibleWith, DLL/version notes
        for (int i = 0; i < activeIds.size(); i++)
        {
            int curPos = i + 1;
            String raw = activeIds.get(i);
            String norm = LauncherBackend.normalizePkgId(raw);
            LauncherBackend.ModInspectItem m = map.get(norm);
            String nm = (m != null && m.name != null && !m.name.isEmpty()) ? m.name : norm;

            if (dupSet.contains(norm) && !Integer.valueOf(i).equals(activePos.get(norm)))
            {
                int firstPos = activePos.get(norm) + 1;
                addIssue(diag, 2, norm, nm, "排序中重复启用（与第 " + firstPos + " 位重复，建议移除）", curPos, firstPos, -1);
                continue;
            }
            if (m == null)
            {
                addIssue(diag, 2, norm, nm, "本地未安装此模组 (" + raw + ")", curPos, -1, -1);
                continue;
            }
            for (String dep : m.dependencies)
            {
                String depNorm = LauncherBackend.normalizePkgId(dep);
                if (depNorm.isEmpty()) continue;
                Integer dp = activePos.get(depNorm);
                if (dp == null || !map.containsKey(depNorm))
                {
                    // Check alternativePackageIds stand-in before reporting missing dependency!
                    List<String> alts = m.depAlternatives.get(depNorm);
                    boolean standInActive = false;
                    if (alts != null)
                    {
                        for (String alt : alts)
                        {
                            if (activePos.containsKey(LauncherBackend.normalizePkgId(alt)) && map.containsKey(alt))
                            {
                                standInActive = true;
                                break;
                            }
                        }
                    }
                    if (!standInActive)
                    {
                        String installed = ModWorkshop.installedDependency(depNorm, alts, map);
                        ModWorkshop.Target hint = m.dependencyHints.get(depNorm);
                        String label = hint == null ? depNorm : hint.label();
                        String message = installed != null ? "前置已安装，需启用：" + displayNameFromMap(map, installed)
                            : ModWorkshop.official(depNorm) ? "请导入游戏本体或官方 DLC：" + label
                            : "缺少前置：" + label;
                        addIssue(diag, 2, norm, nm, message, curPos, -1, -1);
                    }
                }
            }
            for (String inc : m.incompatibleWith)
            {
                String incNorm = LauncherBackend.normalizePkgId(inc);
                if (!incNorm.isEmpty() && activePos.containsKey(incNorm))
                {
                    int incPos = activePos.get(incNorm) + 1;
                    addIssue(diag, 2, norm, nm, "与已启用模组「" + displayNameFromMap(map, incNorm) + "」(第 " + incPos + " 位) 冲突", curPos, incPos, -1);
                }
            }
            if ("zetrith.prepatcher".equals(norm) || "prepatcher".equals(norm))
            {
                addIssue(diag, 2, norm, nm,
                    "1.6 Mono 专用底层补丁，不兼容 1.7 .NET 10 CoreCLR（会触发 Thread.Abort 并导致 VEF 等大量模组红字崩溃；请取消勾选，改用 1.7 兼容的 PurePatcher）",
                    curPos, -1, -1);
            }
            if (!m.isOfficial && m.dllCount > 0 && !m.preppedV16)
            {
                addIssue(diag, 0, norm, nm, "含未预编译程序集（建议先离线预编译）", curPos, -1, -1);
            }
            if (!m.isOfficial && !LauncherBackend.modSupports17(m))
            {
                addIssue(diag, 0, norm, nm, "未声明支持 1.7（如实际可运行可忽略）", curPos, -1, -1);
            }
        }

        // 2. Broken graph edges graded by RimArcho log-corpus constraint strength (Strong vs Weak/Harmless)
        // Compute the exact target order slots so every suggestion tells the user both the reference rank and recommended target rank.
        GraphState g = buildGraph(c, activeIds, modIndex, false);
        SccResult scc = dropOfficialFirst(g, g.norms.size());
        int[] suggestedSlot1Based = new int[g.norms.size()];
        if (!g.norms.isEmpty())
        {
            List<Integer> idealOrder = computeSortedOrderIndices(g, scc, null);
            for (int pos = 0; pos < idealOrder.size(); pos++)
            {
                int orig = idealOrder.get(pos);
                suggestedSlot1Based[orig] = pos + 1;
                if (orig != pos) diag.suggestedMoveCount++;
            }
        }

        StringBuilder sb = new StringBuilder();
        for (Edge e : g.edges)
        {
            if (e.from < e.to) continue; // currently satisfied
            if (scc.comp[e.from] == scc.comp[e.to] && scc.members.get(scc.comp[e.from]).size() > 1)
            {
                // Mutual cycle handled at info/summary level, avoid noisy per-edge alerts
                continue;
            }
            sb.setLength(0);
            int strength = assessStrength(g, e, sb);
            int sev = (strength == STRENGTH_STRONG) ? 1 : 0; // Strong = warnCount, Weak/Harmless = infoCount only

            boolean needBefore = KIND_LOAD_BEFORE.equals(e.kind)
                || KIND_FORCE_BEFORE.equals(e.kind)
                || (KIND_COMMUNITY.equals(e.kind) && "loadBefore".equals(e.field));
            int ownerIdx = needBefore ? e.from : e.to;
            int otherIdx = needBefore ? e.to : e.from;
            String ownerNorm = g.norms.get(ownerIdx);
            String ownerName = displayName(g, ownerIdx);
            String otherName = displayName(g, otherIdx);

            int ownerCur = activePos.containsKey(ownerNorm) ? (activePos.get(ownerNorm) + 1) : (ownerIdx + 1);
            String otherNorm = g.norms.get(otherIdx);
            int otherCur = activePos.containsKey(otherNorm) ? (activePos.get(otherNorm) + 1) : (otherIdx + 1);
            int ownerSug = (ownerIdx < suggestedSlot1Based.length && suggestedSlot1Based[ownerIdx] > 0)
                ? suggestedSlot1Based[ownerIdx] : -1;

            String otherRef = "「" + otherName + "」(第 " + otherCur + " 位)";
            int singleTarget = ownerSug;
            if (singleTarget <= 0)
            {
                singleTarget = needBefore ? Math.max(1, otherCur) : Math.min(activeIds.size(), otherCur);
            }
            else if (!needBefore && ownerCur < otherCur)
            {
                singleTarget = Math.max(ownerSug, otherCur);
            }
            else if (needBefore && ownerCur > otherCur)
            {
                singleTarget = Math.min(ownerSug, otherCur);
            }

            String rankSuffix;
            if (ownerSug > 0 && ownerSug != singleTarget)
            {
                rankSuffix = " · 建议排第 " + singleTarget + " 位（全表排序第 " + ownerSug + " 位）";
            }
            else
            {
                rankSuffix = " · 建议排第 " + singleTarget + " 位";
            }

            String msg;
            if (KIND_OFFICIAL.equals(e.kind))
            {
                sev = 1;
                msg = "official-order".equals(e.field)
                    ? ("官方顺位错误：需排在" + otherRef + "之后")
                    : ("排在官方核心/DLC" + otherRef + "之前");
            }
            else if (KIND_LOAD_BEFORE.equals(e.kind) || KIND_FORCE_BEFORE.equals(e.kind))
            {
                msg = (KIND_FORCE_BEFORE.equals(e.kind) ? "强制要求排在" : "建议排在") + otherRef + "之前";
            }
            else if (KIND_DEPENDENCY.equals(e.kind))
            {
                msg = "顺序倒置：需排在前置" + otherRef + "之后";
            }
            else if (KIND_COMMUNITY.equals(e.kind))
            {
                String prefix = (strength == STRENGTH_STRONG) ? "[高风险社区规则] " : "[社区参考] ";
                msg = prefix + "建议排在" + otherRef + (needBefore ? "之前" : "之后");
            }
            else
            {
                msg = "声明建议排在" + otherRef + "之后";
            }
            msg = msg + rankSuffix;
            if (sb.length() > 0) msg = msg + "（" + sb + "）";
            addIssue(diag, sev, ownerNorm, ownerName, msg, ownerCur, otherCur, singleTarget);
        }
        return diag;
    }

    private static String displayNameFromMap(Map<String, LauncherBackend.ModInspectItem> map, String normId)
    {
        LauncherBackend.ModInspectItem m = map.get(normId);
        if (m != null && m.name != null && !m.name.isEmpty()) return m.name;
        if ("brrainz.harmony".equals(normId)) return "Harmony";
        if ("ludeon.rimworld".equals(normId)) return "Core";
        if ("ludeon.rimworld.royalty".equals(normId)) return "Royalty";
        if ("ludeon.rimworld.ideology".equals(normId)) return "Ideology";
        if ("ludeon.rimworld.biotech".equals(normId)) return "Biotech";
        if ("ludeon.rimworld.anomaly".equals(normId)) return "Anomaly";
        if ("ludeon.rimworld.odyssey".equals(normId)) return "Odyssey";
        return normId;
    }

    private static void addIssue(LauncherBackend.LoadOrderDiag diag, int severity, String normPkg, String modName, String msg, int curPos, int refPos, int suggestedPos)
    {
        List<LauncherBackend.ModIssue> list = diag.byPkg.get(normPkg);
        if (list == null)
        {
            list = new ArrayList<LauncherBackend.ModIssue>();
            diag.byPkg.put(normPkg, list);
        }
        for (LauncherBackend.ModIssue existing : list)
        {
            if (msg.equals(existing.message)) return;
        }
        LauncherBackend.ModIssue issue = new LauncherBackend.ModIssue();
        issue.severity = severity;
        issue.isError = (severity >= 2);
        issue.currentPos = curPos;
        issue.refPos = refPos;
        issue.suggestedPos = suggestedPos;
        issue.packageId = normPkg;
        issue.modName = modName;
        issue.message = msg;
        list.add(issue);
        diag.allIssues.add(issue);
        if (severity >= 2) diag.errorCount++;
        else if (severity == 1) diag.warnCount++;
        else diag.infoCount++;
    }
}
