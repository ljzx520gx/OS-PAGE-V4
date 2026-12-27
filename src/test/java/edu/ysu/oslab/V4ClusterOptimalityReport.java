package edu.ysu.oslab;

import edu.ysu.oslab.cluster.ClusterConfig;
import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.core.PageSimulator;
import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.WorkloadGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 在簇式缺页下检查 OPT（Belady）是否真的“所有B都最少缺页”。
 * 也验证 B=1 的 OPT 与 V2 原 PageSimulator 逐值一致（排除实现偏袒）。
 */
public final class V4ClusterOptimalityReport {
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 40;
        int count = 240;
        int maxAddress = 0x7FFF;
        int frames = 10;
        int maxB = 10;
        long bulkMapNs = 200;
        long[] perBTotal = new long[maxB + 1];
        long[] perBOptTieBest = new long[maxB + 1];
        long[] perBOptStrictBest = new long[maxB + 1];
        long[] perBOptNotBest = new long[maxB + 1];
        long[] perBSumOpt = new long[maxB + 1];
        long[] perBSumOtherBest = new long[maxB + 1];
        long b1Checked = 0;
        List<String> nonOptWins = new ArrayList<>();
        for (WorkloadGenerator.Mode mode : WorkloadGenerator.Mode.values()) {
            long modeOptBest = 0;
            long modeTotal = 0;
            for (int seed = 1; seed <= seeds; seed++) {
                List<Integer> seq = WorkloadGenerator.generate(count, maxAddress, mode, seed);
                SimulationConfig cfg = new SimulationConfig(seq, 16, frames, true, 100, 10, 2000, 0);
                // 先验证 B=1 的 OPT 与 V2 原 OPT 完全一致
                PageSimulator ref = new PageSimulator(cfg, Policy.OPT);
                for (int i = 0; i < seq.size(); i++) ref.access(i);
                ClusterConfig b1cfg = new ClusterConfig(seq, 16, frames, true, 100, 10, 2000,
                        bulkMapNs, 1, false, Policy.OPT);
                ClusterSimulator.Result b1 = new ClusterSimulator(b1cfg).run();
                if (ref.faultCount() != b1.faultEvents() || ref.cumulativeNs() != b1.totalNs()) {
                    throw new AssertionError("OPT B=1 mismatch mode="+mode+" seed="+seed);
                }
                b1Checked++;
                for (int b = 1; b <= maxB; b++) {
                    List<ClusterSimulator.Result> rs = new ArrayList<>();
                    for (Policy policy : Policy.values()) {
                        ClusterConfig cc = new ClusterConfig(seq, 16, frames, true, 100, 10, 2000,
                                bulkMapNs, b, false, policy);
                        rs.add(new ClusterSimulator(cc).run());
                    }
                    int optFaults = rs.get(Policy.OPT.ordinal()).faultEvents();
                    int minFaults = rs.stream().mapToInt(ClusterSimulator.Result::faultEvents).min().orElse(-1);
                    perBTotal[b]++;
                    perBSumOpt[b] += optFaults;
                    perBSumOtherBest[b] += minFaults;
                    if (optFaults < minFaults) {
                        throw new AssertionError("OPT不应低于五算法最小值");
                    }
                    if (optFaults == minFaults) {
                        perBOptTieBest[b]++;
                        modeOptBest++;
                        if (rs.stream().filter(r -> r != rs.get(Policy.OPT.ordinal()))
                                .allMatch(r -> r.faultEvents() > optFaults)) {
                            perBOptStrictBest[b]++;
                        }
                    } else {
                        perBOptNotBest[b]++;
                        StringBuilder candidates = new StringBuilder();
                        for (int pi = 0; pi < Policy.values().length; pi++) {
                            if (Policy.values()[pi] != Policy.OPT
                                    && rs.get(pi).faultEvents() == minFaults) {
                                if (candidates.length() > 0) candidates.append("/");
                                candidates.append(Policy.values()[pi]);
                            }
                        }
                        nonOptWins.add(String.format(Locale.ROOT,
                                "mode=%s seed=%d B=%d OPT=%d, 其他更优=%d (%s)",
                                mode.name(), seed, b, optFaults, minFaults, candidates));
                    }
                    modeTotal++;
                }
            }
            System.out.printf(Locale.ROOT, "%s: OPT是（并列）最少缺页 %d/%d = %.1f%% (%d seeds, frames=%d, Bmax=%d, bulk=%d)%n",
                    mode, modeOptBest, modeTotal, 100.0*modeOptBest/modeTotal, seeds, frames, maxB, bulkMapNs);
        }
        System.out.println("B=1 OPT vs V2 PageSimulator exact checks="+b1Checked);
        System.out.println("按B汇总（全部模式/种子）: B | OPT并列最少占比 | OPT严格最少占比 | 平均OPT缺页 | 平均五算法最小缺页");
        for (int b = 1; b <= maxB; b++) {
            System.out.printf(Locale.ROOT, "B=%d | %d/%d=%.1f%% | %d=%.1f%% | %.2f | %.2f%n",
                    b, perBOptTieBest[b], perBTotal[b], 100.0*perBOptTieBest[b]/perBTotal[b],
                    perBOptStrictBest[b], 100.0*perBOptStrictBest[b]/perBTotal[b],
                    (double)perBSumOpt[b]/perBTotal[b], (double)perBSumOtherBest[b]/perBTotal[b]);
        }
        System.out.println("非OPT严格更少的案例数="+nonOptWins.size());
        for (String line : nonOptWins) {
            System.out.println("  "+line);
        }
    }
}
