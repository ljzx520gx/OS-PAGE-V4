package edu.ysu.oslab;

import edu.ysu.oslab.core.BatchExperiment;
import edu.ysu.oslab.core.PageSimulator;
import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.SimulationRunner;
import edu.ysu.oslab.core.SimulationSummary;
import edu.ysu.oslab.core.StepRecord;
import edu.ysu.oslab.core.WorkloadGenerator;
import edu.ysu.oslab.storage.ExperimentArchive;
import edu.ysu.oslab.storage.ExperimentRepository;
import edu.ysu.oslab.storage.MiniJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * V2 自检：JSON 读写、实验档案保存/查询/重放、批量实验统计。
 */
public final class V2StorageBatchSelfTest {
    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        // 1. MiniJson 往返（包括中文、引号、换行）
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("备注", "第一行\n\"引号\"\\斜线");
        root.put("num", 123L);
        root.put("bool", true);
        root.put("arr", List.of(1L, 2L, 3L));
        String json = MiniJson.stringify(root);
        @SuppressWarnings("unchecked")
        Map<String, Object> back = (Map<String, Object>) MiniJson.parse(json);
        assertEquals(root.get("备注"), back.get("备注"), "JSON 中文/转义往返");
        assertEquals(123L, back.get("num"), "JSON 整数往返");
        assertEquals(List.of(1L, 2L, 3L), back.get("arr"), "JSON 数组往返");

        // 2. 造一个真实 5 算法实验
        List<Integer> seq = edu.ysu.oslab.core.AddressUtils.parseSequence(
                "0E8AH, 0AF4H, 0577H, 0DBAH, 12C5H, 07EAH, 0C58H, 1496H", 16);
        SimulationConfig cfg = new SimulationConfig(seq, 16, 3, true, 100, 10, 2000, 0);
        List<SimulationRunner.Bundle> bundles = syncBundles(cfg);

        Path dir = Files.createTempDirectory("pagelab-v2-test-");
        try {
            ExperimentRepository repo = new ExperimentRepository(dir);
            ExperimentArchive saved = repo.save("测试档案 A / 中文备注", cfg, bundles);
            assertEquals("PageLab V4", saved.application(), "保存者标识");
            assertEquals(1, repo.listAll().size(), "保存后列表可查询");
            ExperimentArchive loaded = repo.load(saved.id());
            assertEquals(cfg, loaded.config(), "配置往返");
            assertEquals(5, loaded.bundles().size(), "五算法 Bundle 数");
            assertEquals(8, loaded.bundles().get(0).records().size(), "FIFO 记录数");
            assertEquals(recordsFingerprint(bundles), recordsFingerprint(loaded.bundles()), "明细与帧全部往返");
            assertEquals("测试档案 A / 中文备注", repo.load(saved.id()).note(), "备注保留");
            assertTrue(ExperimentRepository.historyRow(saved).faultBrief().contains("FIFO=6"),
                    "历史摘要含缺页数");
            assertTrue(ExperimentRepository.historyRow(saved).faultBrief().contains("LRU=5"),
                    "历史摘要含 LRU 缺页数");

            // 损坏档案不能拖垮列表
            Files.writeString(dir.resolve("corrupt.json"), "{not valid json", StandardCharsets.UTF_8);
            assertEquals(1, repo.listAll().size(), "损坏档案被跳过");
            Files.deleteIfExists(dir.resolve("corrupt.json"));

            repo.delete(saved.id());
            assertEquals(0, repo.listAll().size(), "删除后列表为空");
        } finally {
            deleteDirectory(dir);
        }

        // 3. 批量实验：与直接逐种子累计的结果一致，且有标准差和结论
        BatchExperiment.Request req = new BatchExperiment.Request(
                16, 60, 0x1FFF, List.of(2, 3),
                List.of(WorkloadGenerator.Mode.UNIFORM, WorkloadGenerator.Mode.WORKING_SET),
                2, true, 100, 10, 2000);
        List<BatchExperiment.Row> rows = BatchExperiment.run(req);
        assertEquals(2 * 2 * 5, rows.size(), "批量实验行数（负载×帧数×算法）");
        for (BatchExperiment.Row row : rows) {
            assertEquals(2, row.samples(), "每种子的样本数");
            double sum = 0;
            for (int seed = 1; seed <= 2; seed++) {
                List<Integer> s = WorkloadGenerator.generate(req.count(), req.maxAddress(), row.mode(), seed);
                SimulationConfig c = new SimulationConfig(s, 16, row.frames(), true, 100, 10, 2000, 0);
                PageSimulator sim = new PageSimulator(c, row.policy());
                for (int i = 0; i < s.size(); i++) {
                    sim.access(i);
                }
                sum += sim.faultCount();
            }
            assertEquals(sum / 2.0, row.meanFaults(), "均值与逐种子累计一致");
            assertTrue(row.stdFaults() >= 0, "标准差非负");
            assertTrue(row.meanTlbHitRate() >= 0 && row.meanTlbHitRate() <= 1, "TLB命中率范围");
        }
        String summary = BatchExperiment.summarize(rows);
        assertTrue(summary.contains("UNIFORM") && summary.contains("WORKING_SET"), "结论按负载分组");
        String csv = BatchExperiment.toCsv(req, rows);
        assertTrue(csv.contains("平均缺页") && csv.contains("LRU"), "批量 CSV 有表头和数据");
        assertEquals(1 + rows.size(), csv.strip().split("\\R").length, "批量 CSV 行数");

        System.out.println("V2StorageBatchSelfTest passed: " + checks + " checks");
    }

    private static List<SimulationRunner.Bundle> syncBundles(SimulationConfig cfg) {
        List<SimulationRunner.Bundle> out = new ArrayList<>();
        for (Policy p : Policy.values()) {
            PageSimulator sim = new PageSimulator(cfg, p);
            for (int i = 0; i < cfg.sequence().size(); i++) {
                sim.access(i);
            }
            out.add(new SimulationRunner.Bundle(p, List.copyOf(sim.records()), sim.framesSnapshot()));
        }
        return out;
    }

    private static String recordsFingerprint(List<SimulationRunner.Bundle> bundles) {
        List<SimulationRunner.Bundle> sorted = new ArrayList<>(bundles);
        sorted.sort(Comparator.comparing(b -> b.policy().name()));
        StringBuilder sb = new StringBuilder();
        for (SimulationRunner.Bundle b : sorted) {
            sb.append(b.policy()).append('|').append(java.util.Arrays.toString(b.finalFrames())).append('\n');
            for (StepRecord r : b.records()) {
                SimulationSummary s = SimulationSummary.from(b.policy(), b.records());
                sb.append(r.stepIndex()).append(':').append(r.virtualAddress()).append(':')
                        .append(r.frameIndex()).append(':').append(r.physicalAddress()).append(':')
                        .append(r.pageFault()).append(':').append(r.tlbHit()).append(':')
                        .append(r.evictedPage()).append(':').append(r.accessTimeNs()).append(':')
                        .append(r.cumulativeNs()).append(':').append(r.decisionReason()).append('\n');
            }
        }
        return sb.toString();
    }

    private static void deleteDirectory(Path dir) throws Exception {
        if (dir != null && Files.exists(dir)) {
            try (var s = Files.walk(dir)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    private static void assertTrue(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
        checks++;
    }

    private static void assertEquals(Object expected, Object actual, String what) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(what + ": expected=" + expected + ", actual=" + actual);
        }
        checks++;
    }
}
