package edu.ysu.oslab;

import edu.ysu.oslab.cluster.ClusterConfig;
import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.cluster.ClusterSweep;
import edu.ysu.oslab.cluster.ClusterStepRecord;
import edu.ysu.oslab.core.AddressUtils;
import edu.ysu.oslab.core.PageSimulator;
import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.WorkloadGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * V4 自检：B=1 退化为 LRU；B>1 摊薄缺页中断；预取页首次访问走 210ns 页表命中；
 * 自适应簇在某些负载回退/启用；bulkMapNs 与时间账本自洽。
 */
public final class V4ClusterSelfTest {
    private static int checks = 0;

    public static void main(String[] args) {
        // 1. B=1 精确退化为 V2 的 LRU（默认序列，3帧，TLB开）
        List<Integer> def = AddressUtils.parseSequence(
                "0E8AH, 0AF4H, 0577H, 0DBAH, 12C5H, 07EAH, 0C58H, 1496H", 16);
        SimulationConfig baseCfg = new SimulationConfig(def, 16, 3, true, 100, 10, 2000, 0);
        PageSimulator lru = new PageSimulator(baseCfg, Policy.LRU);
        for (int i = 0; i < def.size(); i++) lru.access(i);
        ClusterSimulator.Result clusterB1 = run(def, 3, true, 20, 1, false);
        assertEquals(lru.faultCount(), clusterB1.faultEvents(), "B=1 缺页中断=普通LRU缺页数");
        assertEquals(lru.tlbHitCount(), clusterB1.tlbHits(), "B=1 TLB命中=普通LRU");
        assertEquals(lru.cumulativeNs(), clusterB1.totalNs(), "B=1 总时间=普通LRU");
        assertEquals(5, clusterB1.faultEvents(), "默认序列 LRU=5缺页");
        assertEquals(11430L, clusterB1.totalNs(), "默认序列 LRU=11430ns");
        for (ClusterStepRecord r : clusterB1.records()) {
            assertTimeBalance(r);
            if (r.pageFault()) assertEquals(2220L, r.accessTimeNs(), "B=1缺页=2220ns");
            else assertEquals(110L, r.accessTimeNs(), "B=1命中=110ns");
        }

        // 2. 顺序扫描：B从1到4，缺页中断下降，固定开销被摊薄
        List<Integer> sequential = new ArrayList<>();
        for (int round = 0; round < 2; round++) {
            for (int p = 0; p < 16; p++) sequential.add(p * 1024 + 0x28);
        }
        ClusterSimulator.Result seq1 = run(sequential, 6, true, 20, 1, false);
        ClusterSimulator.Result seq2 = run(sequential, 6, true, 20, 2, false);
        ClusterSimulator.Result seq4 = run(sequential, 6, true, 20, 4, false);
        assertEquals(32, seq1.faultEvents(), "顺序扫描 B=1 32次缺页");
        assertEquals(16, seq2.faultEvents(), "顺序扫描 B=2 16次缺页中断");
        assertEquals(8, seq4.faultEvents(), "顺序扫描 B=4 8次缺页中断");
        assertEquals(32, seq4.pagesInstalled(), "装入页数仍为32");
        assertEquals(24, seq4.prefetchedPages(), "B=4预取24页");
        assertEquals(24, seq4.prefetchedUsed(), "顺序扫描预取全用到");
        assertEquals(0, seq4.prefetchedWasted(), "顺序扫描无浪费");
        assertTrue(seq4.totalNs() < seq2.totalNs() && seq2.totalNs() < seq1.totalNs(),
                "顺序扫描 B越大，总时间越小");
        assertEquals(71040L, seq1.totalNs(), "B=1顺序总时间");
        assertEquals(23280L, seq4.totalNs(), "B=4顺序总时间");
        assertTrue(seq4.averageNs() < seq1.averageNs() * 0.4, "B=4平均EAT降到约1/3");

        // 3. 预取页首次访问：TLB未命中但pagePresent，210ns；再次访问110ns
        List<Integer> ws = new ArrayList<>();
        for (int i = 0; i < 60; i++) ws.add((i % 4) * 1024 + 0x28);
        ClusterSimulator.Result ws4 = run(ws, 6, true, 20, 4, false);
        assertEquals(1, ws4.faultEvents(), "工作集4页 B=4 仅1次缺页");
        assertEquals(4, ws4.pagesInstalled(), "一次性装入4页");
        ClusterStepRecord s1 = ws4.records().get(0);
        ClusterStepRecord s2 = ws4.records().get(1);
        ClusterStepRecord s5 = ws4.records().get(4);
        assertTrue(s1.pageFault(), "第一次访问P0缺页");
        assertEquals(4, s1.pagesInstalled(), "一次装入4页");
        assertTrue(!s2.pageFault() && !s2.tlbHit() && s2.pageWasPresent(),
                "预取邻居P1首次访问：TLB未命中但页已存在");
        assertEquals(210L, s2.accessTimeNs(), "预取页首次访问是210ns（TLB miss但页在主存）");
        assertTrue(s5.tlbHit(), "已访问过的P0在TLB命中");
        assertEquals(110L, s5.accessTimeNs(), "TLB热命中110ns");
        assertEquals(9070L, ws4.totalNs(), "工作集4页 B=4 总时间");
        assertTrue(ws4.tlbHits() > ws4.faultEvents(), "工作集重复访问后TLB命中很多");

        // 4. 自适应：顺序负载启用大簇后比B=1少很多缺页；随机负载基本退回B=1
        ClusterSimulator.Result adaptiveSeq = run(sequential, 6, true, 20, 4, true);
        assertTrue(adaptiveSeq.faultEvents() < seq1.faultEvents(), "顺序负载自适应簇减少缺页");
        assertTrue(adaptiveSeq.faultEvents() >= seq4.faultEvents(),
                "自适应开头按页学习，通常比全程静态大簇多几次");
        List<Integer> random = WorkloadGenerator.generate(240, 0x7FFF,
                WorkloadGenerator.Mode.UNIFORM, 20261226);
        ClusterSimulator.Result rand1 = run(random, 6, true, 20, 1, false);
        ClusterSimulator.Result rand4 = run(random, 6, true, 20, 4, false);
        ClusterSimulator.Result randAdaptive = run(random, 6, true, 20, 4, true);
        assertTrue(rand4.prefetchedWasted() > rand4.prefetchedUsed(),
                "随机负载下B=4大部分预取页被浪费");
        assertTrue(rand4.averageNs() <= rand1.averageNs() * 1.02,
                "随机负载B=4预取污染明显但固定开销低; 不强制它一定变慢");
        assertTrue(randAdaptive.faultEvents() >= rand1.faultEvents(),
                "随机负载自适应几乎退回B=1");

        // 5. bulkMapNs 进入时间账本：提高 bulkMapNs 会增大批量缺页的耗时
        ClusterSimulator.Result ws4Expensive = run(ws, 6, true, 500, 4, false);
        assertTrue(ws4Expensive.totalNs() > ws4.totalNs(), "bulkMapNs 增大总耗时");
        assertEquals(60, ws4Expensive.records().size(), "记录数未变");

        // 6. 全算法：B=1 时五种策略都必须与 V2 原 PageSimulator 逐值一致
        //    用工作集随机负载，使 FIFO/LRU/LFU/OPT/CLOCK 的差异更明显。
        List<Integer> varied = WorkloadGenerator.generate(80, 0x1FFF,
                WorkloadGenerator.Mode.WORKING_SET, 7);
        SimulationConfig variedCfg = new SimulationConfig(varied, 16, 3, true, 100, 10, 2000, 0);
        for (Policy policy : Policy.values()) {
            PageSimulator original = new PageSimulator(variedCfg, policy);
            for (int i = 0; i < varied.size(); i++) original.access(i);
            ClusterSimulator.Result cluster = run(varied, 3, true, 20, 1, false, policy);
            assertEquals(original.faultCount(), cluster.faultEvents(),
                    "B=1 "+policy+" 缺页次数与V2原算法一致");
            assertEquals(original.tlbHitCount(), cluster.tlbHits(),
                    "B=1 "+policy+" TLB命中与V2原算法一致");
            assertEquals(original.cumulativeNs(), cluster.totalNs(),
                    "B=1 "+policy+" 总时间与V2原算法一致");
            for (ClusterStepRecord r : cluster.records()) assertTimeBalance(r);
        }

        // 7. 全算法扫描 + 自动找“缺页中断次数最少”的静态B
        SimulationConfig seqCfg = new SimulationConfig(sequential, 16, 6, true, 100, 10, 2000, 0);
        ClusterSweep.Sweep seqSweep = ClusterSweep.run(seqCfg, 20, 4, true);
        assertEquals(5, seqSweep.policies().size(), "扫描覆盖全部5种算法");
        for (ClusterSweep.PolicyScan scan : seqSweep.policies()) {
            assertEquals(4, scan.staticResults().size(), "B=1..4 全部扫描");
            assertEquals(4, scan.bestB(), "顺序扫描 "+scan.policy()+" 自动检出最优B=4");
            assertEquals(8, scan.bestResult().faultEvents(), "顺序扫描最优缺页8");
            assertTrue(scan.adaptiveResult() != null, "同时包含自适应maxB对照");
            int min = scan.staticResults().stream().mapToInt(ClusterSimulator.Result::faultEvents).min().orElse(-1);
            assertEquals(min, scan.bestResult().faultEvents(), "bestResult确为最小缺页");
        }
        // 同一组随机/工作集负载下，自动最优不是恒定 B=4；并列时取较小的B
        ClusterSweep.Sweep variedSweep = ClusterSweep.run(variedCfg, 20, 3, true);
        for (ClusterSweep.PolicyScan scan : variedSweep.policies()) {
            int expectedBestB = 1;
            int expectedMin = Integer.MAX_VALUE;
            for (ClusterSimulator.Result r : scan.staticResults()) {
                if (r.faultEvents() < expectedMin) {
                    expectedMin = r.faultEvents();
                    expectedBestB = r.config().clusterSize();
                }
            }
            assertEquals(expectedBestB, scan.bestB(), "自动最优B按最小缺页/并列取小B："+scan.policy());
            assertEquals(expectedMin, scan.bestResult().faultEvents(), "自动最优缺页值："+scan.policy());
        }
        System.out.println("五算法自动扫描(顺序16x2,6帧): "
                + seqSweep.policies().stream().map(p -> p.policy()+"->B"+p.bestB()+"/faults"+p.bestResult().faultEvents())
                .reduce((a,b) -> a+", "+b).orElse(""));

        System.out.println("V4ClusterSelfTest passed: " + checks + " checks");
        System.out.println("顺序扫描: B=1 缺页事件=" + seq1.faultEvents() + " 总=" + seq1.totalNs()
                + "ns；B=4 缺页事件=" + seq4.faultEvents() + " 总=" + seq4.totalNs() + "ns");
        System.out.println("工作集4页: B=1 总=" + run(ws, 6, true, 20, 1, false).totalNs()
                + "ns；B=4 总=" + ws4.totalNs() + "ns；预取页首次访问=210ns");
        System.out.println("随机负载: B=4 预取pages=" + rand4.prefetchedPages()
                + " used=" + rand4.prefetchedUsed() + " wasted=" + rand4.prefetchedWasted());
    }

    private static ClusterSimulator.Result run(List<Integer> seq, int frames, boolean tlb,
                                                long bulkMapNs, int b, boolean adaptive) {
        ClusterConfig cfg = new ClusterConfig(seq, 16, frames, tlb, 100, 10, 2000,
                bulkMapNs, b, adaptive);
        return new ClusterSimulator(cfg).run();
    }

    private static ClusterSimulator.Result run(List<Integer> seq, int frames, boolean tlb,
                                                long bulkMapNs, int b, boolean adaptive, Policy policy) {
        ClusterConfig cfg = new ClusterConfig(seq, 16, frames, tlb, 100, 10, 2000,
                bulkMapNs, b, adaptive, policy);
        return new ClusterSimulator(cfg).run();
    }

    private static void assertTimeBalance(ClusterStepRecord r) {
        long sum = r.tlbAccessNs() + r.pageTableAccessNs() + r.faultNs() + r.bulkMapNs()
                + r.restartNs() + r.dataNs();
        assertEquals(sum, r.accessTimeNs(), "时间分项之和");
    }

    private static void assertTrue(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        checks++;
    }

    private static void assertEquals(Object expected, Object actual, String what) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(what + ": expected=" + expected + ", actual=" + actual);
        }
        checks++;
    }
}
