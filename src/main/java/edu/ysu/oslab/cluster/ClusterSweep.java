package edu.ysu.oslab.cluster;

import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;

import java.util.ArrayList;
import java.util.List;

/**
 * V4：对全部五种置换算法扫描簇大小 B=1..maxB，并自动找出“缺页中断次数最少”的静态簇大小。
 * 判定目标就是缺页中断次数；并列时选较小的 B（更少预取、较少内存/带宽风险）。
 */
public final class ClusterSweep {
    private ClusterSweep() {
    }

    public record PolicyScan(
            Policy policy,
            List<ClusterSimulator.Result> staticResults,
            ClusterSimulator.Result adaptiveResult,
            int bestB,
            ClusterSimulator.Result bestResult,
            ClusterSimulator.Result baseline
    ) {
        public int maxB() {
            return staticResults.size();
        }
    }

    public record Sweep(SimulationConfig baseConfig, long bulkMapNs, List<PolicyScan> policies) {
    }

    public static Sweep run(SimulationConfig config, long bulkMapNs, int maxB, boolean includeAdaptive) {
        int limit = Math.max(1, Math.min(maxB, config.frames()));
        List<PolicyScan> scans = new ArrayList<>();
        for (Policy policy : Policy.values()) {
            List<ClusterSimulator.Result> staticResults = new ArrayList<>();
            ClusterSimulator.Result baseline = null;
            ClusterSimulator.Result best = null;
            int bestB = 1;
            for (int b = 1; b <= limit; b++) {
                ClusterConfig cc = new ClusterConfig(config.sequence(), config.addressBits(),
                        config.frames(), config.tlbEnabled(), config.memoryNs(), config.tlbNs(),
                        config.faultNs(), bulkMapNs, b, false, policy);
                ClusterSimulator.Result r = new ClusterSimulator(cc).run();
                staticResults.add(r);
                if (b == 1) {
                    baseline = r;
                    best = r;
                    bestB = 1;
                } else if (r.faultEvents() < best.faultEvents()) {
                    best = r;
                    bestB = b;
                }
                // 若缺页中断次数相同，保留更小 B（循环从小到大，不替换）。
            }
            ClusterSimulator.Result adaptiveResult = null;
            if (includeAdaptive) {
                ClusterConfig cc = new ClusterConfig(config.sequence(), config.addressBits(),
                        config.frames(), config.tlbEnabled(), config.memoryNs(), config.tlbNs(),
                        config.faultNs(), bulkMapNs, limit, true, policy);
                adaptiveResult = new ClusterSimulator(cc).run();
            }
            scans.add(new PolicyScan(policy, List.copyOf(staticResults), adaptiveResult,
                    bestB, best, baseline));
        }
        return new Sweep(config, bulkMapNs, List.copyOf(scans));
    }
}
