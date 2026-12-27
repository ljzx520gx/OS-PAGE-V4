package edu.ysu.oslab.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 不依赖界面的批量实验器：对“负载模式 × 帧数 × 随机种子 × 算法”做可复现统计。
 * 用于满足“多次不同设置实验并总结数据”的要求（R10）。
 */
public final class BatchExperiment {
    private BatchExperiment() {
    }

    public record Request(
            int addressBits,
            int count,
            int maxAddress,
            List<Integer> frames,
            List<WorkloadGenerator.Mode> modes,
            int seeds,
            boolean tlbEnabled,
            long memoryNs,
            long tlbNs,
            long faultNs
    ) {
        public Request {
            frames = List.copyOf(frames);
            modes = List.copyOf(modes);
        }
    }

    public record Row(
            WorkloadGenerator.Mode mode,
            int frames,
            Policy policy,
            int samples,
            double meanFaults,
            double stdFaults,
            double meanTotalNs,
            double meanTlbHitRate
    ) {
        public String key() {
            return mode.name() + "|" + frames + "|" + policy.name();
        }
    }

    public static List<Row> run(Request request) {
        validate(request);
        List<Row> rows = new ArrayList<>();
        for (WorkloadGenerator.Mode mode : request.modes()) {
            for (int frames : request.frames()) {
                for (Policy policy : Policy.values()) {
                    int n = request.seeds();
                    double sumFaults = 0;
                    double sumSqFaults = 0;
                    double sumNs = 0;
                    double sumTlbHitRate = 0;
                    for (int seed = 1; seed <= n; seed++) {
                        List<Integer> seq = WorkloadGenerator.generate(request.count(), request.maxAddress(),
                                mode, seed);
                        SimulationConfig cfg = new SimulationConfig(seq, request.addressBits(), frames,
                                request.tlbEnabled(), request.memoryNs(), request.tlbNs(),
                                request.faultNs(), 0);
                        PageSimulator sim = new PageSimulator(cfg, policy);
                        for (int i = 0; i < seq.size(); i++) {
                            sim.access(i);
                        }
                        int faults = sim.faultCount();
                        sumFaults += faults;
                        sumSqFaults += (double) faults * faults;
                        sumNs += sim.cumulativeNs();
                        sumTlbHitRate += request.tlbEnabled() ? (double) sim.tlbHitCount() / seq.size() : 0;
                    }
                    double mean = sumFaults / n;
                    double variance = Math.max(0, sumSqFaults / n - mean * mean);
                    rows.add(new Row(mode, frames, policy, n, mean,
                            Math.sqrt(variance), sumNs / n, sumTlbHitRate / n));
                }
            }
        }
        return rows;
    }

    private static void validate(Request request) {
        if (request.addressBits() != 16 && request.addressBits() != 20) {
            throw new IllegalArgumentException("批量实验仅支持 16/20 位地址模式");
        }
        if (request.count() < 1 || request.count() > 5000) {
            throw new IllegalArgumentException("批量实验的访问次数应在 1–5000 之间");
        }
        if (request.maxAddress() < 0 || request.maxAddress() > ((1 << request.addressBits()) - 1)) {
            throw new IllegalArgumentException("最大地址超出当前地址位宽");
        }
        if (request.seeds() < 1 || request.seeds() > 50) {
            throw new IllegalArgumentException("随机种子数应在 1–50 之间");
        }
        if (request.modes().isEmpty()) {
            throw new IllegalArgumentException("至少选择一种负载类型");
        }
        if (request.frames().isEmpty()) {
            throw new IllegalArgumentException("至少输入一个帧数，例如 1,2,3");
        }
        for (int f : request.frames()) {
            if (f < 1 || f > 64) {
                throw new IllegalArgumentException("帧数应在 1–64 之间");
            }
        }
    }

    public static String summarize(List<Row> rows) {
        if (rows == null || rows.isEmpty()) {
            return "运行批量实验后，这里会列出缺少/表现差异与解释。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【批量实验结果】共 ").append(rows.size()).append(" 组“负载×帧数×算法”\n");
        Map<String, Row> lookup = new LinkedHashMap<>();
        for (Row r : rows) {
            lookup.put(r.key(), r);
        }
        // 对每组（负载、帧数）找出缺页均值最低的算法，并显示 FIFO/LRU 差
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        for (Row r : rows) {
            String key = r.mode().name() + "|" + r.frames();
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
        }
        for (Map.Entry<String, List<Row>> e : groups.entrySet()) {
            List<Row> group = e.getValue();
            Row best = group.stream().min(java.util.Comparator.comparingDouble(Row::meanFaults)).orElseThrow();
            Row fifo = lookup.get(e.getKey() + "|FIFO");
            Row lru = lookup.get(e.getKey() + "|LRU");
            sb.append(String.format(Locale.ROOT, "%-11s %-16s 帧=%-2d 平均缺页最少：%-6s (%.1f)",
                    group.get(0).mode().name(), group.get(0).mode(), group.get(0).frames(),
                    best.policy().displayName(), best.meanFaults()));
            if (fifo != null && lru != null) {
                sb.append(String.format(Locale.ROOT, "；FIFO %.1f，LRU %.1f", fifo.meanFaults(), lru.meanFaults()));
            }
            sb.append('\n');
        }
        sb.append("\n说明：所有平均值均由固定种子 1…N 独立运行得到；标准差反映随机波动，不能只看单次最优结果。\n");
        sb.append("均匀随机负载适合作为无局部性基线；工作集/顺序负载下 LRU、LFU、OPT 等才更容易拉开差距。\n");
        return sb.toString();
    }

    public static String toCsv(Request req, List<Row> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("负载模式,帧数,算法,样本数,平均缺页,缺页标准差,平均总耗时ns,平均TLB命中率\n");
        for (Row r : rows) {
            sb.append(r.mode().name()).append(',')
                    .append(r.frames()).append(',')
                    .append(r.policy().name()).append(',')
                    .append(r.samples()).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", r.meanFaults())).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", r.stdFaults())).append(',')
                    .append(String.format(Locale.ROOT, "%.2f", r.meanTotalNs())).append(',')
                    .append(String.format(Locale.ROOT, "%.6f", r.meanTlbHitRate())).append('\n');
        }
        return sb.toString();
    }
}
