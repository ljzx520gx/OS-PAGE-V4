package edu.ysu.oslab;

import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.cluster.ClusterSweep;
import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.WorkloadGenerator;

import java.util.Locale;

/**
 * 多次可复现实验：回答“B=1 为最优的概率是不是很高、簇式是否没用”。
 *
 * 对三种访问模式各100个种子，frames=3/6/10、Bmax=min(4,frames)、count=240、
 * maxAddress=32767、bulkMapNs=20、全部5种置换算法分别做静态B扫描。
 *
 * 两类“最优”：
 *  1) 缺页中断次数最少（并列取小B）——主口径；
 *  2) 总EAT(ns)最少（并列取小B）——性能口径。
 */
public final class V4ClusterMultiTrialReport {
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 100;
        int count = 240;
        int maxAddress = 0x7FFF;
        int[] frameCases = {3, 6, 10};
        for (WorkloadGenerator.Mode mode : WorkloadGenerator.Mode.values()) {
            for (int frames : frameCases) {
                runOne(mode, frames, seeds, count, maxAddress);
            }
        }
    }

    private static void runOne(WorkloadGenerator.Mode mode, int frames, int seeds,
                               int count, int maxAddress) {
        int limit = Math.min(4, frames);
        long totalTrials = 0;
        long improvedTrials = 0;
        long totalFaultReduction = 0;
        long totalBestFaults = 0;
        long totalBaseFaults = 0;
        long b1Optimal = 0;
        long b1OptimalByTime = 0;
        long timeImproved = 0;
        long totalTimeReduction = 0;
        long totalBaseNs = 0;
        long totalBestNs = 0;
        long[][] hist = new long[Policy.values().length][limit + 1];
        long[][] histTime = new long[Policy.values().length][limit + 1];
        long[] policyImproved = new long[Policy.values().length];
        long[] policyBaseFault = new long[Policy.values().length];
        long[] policyBestFault = new long[Policy.values().length];
        for (int seed = 1; seed <= seeds; seed++) {
            var seq = WorkloadGenerator.generate(count, maxAddress, mode, seed);
            SimulationConfig cfg = new SimulationConfig(seq, 16, frames, true, 100, 10, 2000, 0);
            ClusterSweep.Sweep sweep = ClusterSweep.run(cfg, 20, limit, false);
            for (int pi = 0; pi < sweep.policies().size(); pi++) {
                ClusterSweep.PolicyScan ps = sweep.policies().get(pi);
                Policy policy = ps.policy();
                int bestB = ps.bestB();
                hist[pi][bestB]++;
                boolean improved = ps.bestResult().faultEvents() < ps.baseline().faultEvents();
                if (improved) {
                    improvedTrials++;
                    policyImproved[pi]++;
                } else if (bestB == 1) {
                    b1Optimal++;
                }
                int red = ps.baseline().faultEvents() - ps.bestResult().faultEvents();
                totalFaultReduction += red;
                totalBaseFaults += ps.baseline().faultEvents();
                totalBestFaults += ps.bestResult().faultEvents();
                policyBaseFault[pi] += ps.baseline().faultEvents();
                policyBestFault[pi] += ps.bestResult().faultEvents();
                // total EAT optimal
                int timeBestB = 1;
                long timeBestNs = Long.MAX_VALUE;
                for (ClusterSimulator.Result r : ps.staticResults()) {
                    if (r.totalNs() < timeBestNs) {
                        timeBestNs = r.totalNs();
                        timeBestB = r.config().clusterSize();
                    }
                }
                histTime[pi][timeBestB]++;
                if (timeBestB == 1) {
                    b1OptimalByTime++;
                } else {
                    timeImproved++;
                }
                totalTimeReduction += ps.baseline().totalNs() - timeBestNs;
                totalBaseNs += ps.baseline().totalNs();
                totalBestNs += timeBestNs;
                totalTrials++;
            }
        }
        System.out.println("\n=== " + mode.name() + "，frames=" + frames + "，Bmax=" + limit
                + "，seeds=" + seeds + "，count=" + count + " ===");
        System.out.printf(Locale.ROOT,
                "按缺页中断最少（并列取小B）：B*=1占 %d/%d = %.1f%%；B*>1严格改善占 %.1f%%；"
                        + "平均缺页 %.2f→%.2f，降幅 %.1f%%；改善样本平均降 %d 次%n",
                b1Optimal, totalTrials, 100.0 * b1Optimal / totalTrials,
                100.0 * improvedTrials / totalTrials,
                (double) totalBaseFaults / totalTrials, (double) totalBestFaults / totalTrials,
                100.0 * (totalBaseFaults - totalBestFaults) / Math.max(1, totalBaseFaults),
                improvedTrials == 0 ? 0 : totalFaultReduction / improvedTrials);
        System.out.printf(Locale.ROOT,
                "按总EAT最少（并列取小B）：B*=1占 %.1f%%；B*>1占 %.1f%%；平均EAT总时间 %d→%d ns，降 %.1f%%%n",
                100.0 * b1OptimalByTime / totalTrials, 100.0 * timeImproved / totalTrials,
                totalBaseNs / totalTrials, totalBestNs / totalTrials,
                100.0 * (totalBaseNs - totalBestNs) / Math.max(1, totalBaseNs));
        System.out.print("各算法缺页最优B分布：");
        for (int pi = 0; pi < Policy.values().length; pi++) {
            System.out.print(Policy.values()[pi] + "=");
            for (int b = 1; b <= limit; b++) {
                if (b > 1) System.out.print("/");
                System.out.print(hist[pi][b]);
            }
            System.out.print(" ");
        }
        System.out.println();
        System.out.print("各算法严格改善率：");
        for (int pi = 0; pi < Policy.values().length; pi++) {
            System.out.printf(Locale.ROOT, "%s=%.0f%% ", Policy.values()[pi],
                    100.0 * policyImproved[pi] / seeds);
        }
        System.out.println();
        System.out.print("各算法按总EAT最优B分布：");
        for (int pi = 0; pi < Policy.values().length; pi++) {
            System.out.print(Policy.values()[pi] + "=");
            for (int b = 1; b <= limit; b++) {
                if (b > 1) System.out.print("/");
                System.out.print(histTime[pi][b]);
            }
            System.out.print(" ");
        }
        System.out.println();
    }
}
