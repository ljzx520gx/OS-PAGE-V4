package edu.ysu.oslab;

import edu.ysu.oslab.cluster.ClusterConfig;
import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.core.AddressUtils;
import edu.ysu.oslab.core.WorkloadGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V4 开发期实验报告：对比顺序扫描、工作集循环、均匀随机下 B=1/2/4/自适应。
 */
public final class ClusterExperimentReport {
    public static void main(String[] args) {
        List<Integer> seq = new ArrayList<>();
        for (int p = 0; p < 16; p++) seq.add(p * 1024 + 0x28);
        for (int p = 0; p < 16; p++) seq.add(p * 1024 + 0x28);
        run("顺序扫描 16页×2遍, 6帧", seq, 6);

        List<Integer> ws = new ArrayList<>();
        for (int i = 0; i < 60; i++) ws.add((i % 4) * 1024 + 0x28);
        run("工作集循环 4页×60次, 6帧", ws, 6);

        List<Integer> random = WorkloadGenerator.generate(240, 0x7FFF,
                WorkloadGenerator.Mode.UNIFORM, 20261226);
        run("均匀随机 32页×240次, seed20261226, 6帧", random, 6);
    }

    private static void run(String title, List<Integer> seq, int frames) {
        System.out.println("\n===== " + title + " =====");
        for (int b : new int[]{1, 2, 4}) {
            ClusterConfig cfg = new ClusterConfig(seq, 16, frames, true, 100, 10, 2000, 20, b, false);
            print("静态 B=" + b, new ClusterSimulator(cfg).run());
        }
        ClusterConfig adaptive = new ClusterConfig(seq, 16, frames, true, 100, 10, 2000, 20, 4, true);
        print("自适应 Bmax=4", new ClusterSimulator(adaptive).run());
    }

    private static void print(String label, ClusterSimulator.Result r) {
        String useful = Double.isNaN(r.prefetchUseRate()) ? "—"
                : String.format(Locale.ROOT, "%.1f%%", r.prefetchUseRate() * 100);
        System.out.printf(Locale.ROOT,
                "%-12s faults(events)=%2d installed=%2d totalNs=%7d avg=%7.2f tlbHits=%2d prefetch=%2d used=%2d wasted=%2d useful=%s%n",
                label, r.faultEvents(), r.pagesInstalled(), r.totalNs(), r.averageNs(),
                r.tlbHits(), r.prefetchedPages(), r.prefetchedUsed(), r.prefetchedWasted(), useful);
    }
}
