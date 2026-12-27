package edu.ysu.oslab.storage;

import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.SimulationRunner;
import edu.ysu.oslab.core.StepRecord;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自描述实验档案：配置、每算法最终帧、逐次 StepRecord。
 */
public record ExperimentArchive(
        int schemaVersion,
        String id,
        String createdAt,
        String note,
        String application,
        SimulationConfig config,
        List<SimulationRunner.Bundle> bundles
) {
    public static final int CURRENT_SCHEMA = 1;

    public ExperimentArchive {
        bundles = List.copyOf(bundles);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", (long) schemaVersion);
        root.put("id", id);
        root.put("createdAt", createdAt);
        root.put("note", note == null ? "" : note);
        root.put("application", application == null ? "PageLab V4" : application);
        root.put("config", configToMap(config));
        List<Object> arr = new ArrayList<>();
        for (SimulationRunner.Bundle bundle : bundles) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("policy", bundle.policy().name());
            b.put("finalFrames", intList(bundle.finalFrames()));
            List<Object> recs = new ArrayList<>();
            for (StepRecord r : bundle.records()) {
                recs.add(recordToMap(r));
            }
            b.put("records", recs);
            arr.add(b);
        }
        root.put("bundles", arr);
        return root;
    }

    public static ExperimentArchive fromMap(Map<String, Object> root) {
        int version = number(root.get("schemaVersion")).intValue();
        if (version > CURRENT_SCHEMA) {
            throw new IllegalArgumentException("实验档案版本 " + version + " 高于当前程序支持的版本 " + CURRENT_SCHEMA);
        }
        String id = str(root.get("id"));
        String createdAt = str(root.get("createdAt"));
        String note = str(root.get("note"));
        String application = str(root.get("application"));
        @SuppressWarnings("unchecked")
        Map<String, Object> cfgMap = (Map<String, Object>) root.get("config");
        SimulationConfig cfg = configFromMap(cfgMap);
        List<SimulationRunner.Bundle> bundles = new ArrayList<>();
        Object bundlesObj = root.get("bundles");
        if (!(bundlesObj instanceof List<?> bl)) {
            throw new IllegalArgumentException("实验档案缺少 bundles 数组");
        }
        for (Object bundleObj : bl) {
            if (!(bundleObj instanceof Map<?, ?> bm)) {
                throw new IllegalArgumentException("bundles 元素不是对象");
            }
            Policy policy = Policy.valueOf(str(bm.get("policy")));
            int[] finalFrames = intArray((List<?>) bm.get("finalFrames"));
            List<StepRecord> records = new ArrayList<>();
            for (Object recObj : (List<?>) bm.get("records")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> rm = (Map<String, Object>) recObj;
                records.add(recordFromMap(rm, policy));
            }
            bundles.add(new SimulationRunner.Bundle(policy, List.copyOf(records), finalFrames));
        }
        return new ExperimentArchive(version, id, createdAt, note, application, cfg, bundles);
    }

    private static Map<String, Object> configToMap(SimulationConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sequence", intList(c.sequence()));
        m.put("addressBits", (long) c.addressBits());
        m.put("frames", (long) c.frames());
        m.put("tlbEnabled", c.tlbEnabled());
        m.put("memoryNs", c.memoryNs());
        m.put("tlbNs", c.tlbNs());
        m.put("faultNs", c.faultNs());
        m.put("stepDelayMs", (long) c.stepDelayMs());
        return m;
    }

    @SuppressWarnings("unchecked")
    private static SimulationConfig configFromMap(Map<String, Object> m) {
        List<Integer> seq = new ArrayList<>();
        for (Object o : (List<Object>) m.get("sequence")) {
            seq.add(number(o).intValue());
        }
        return new SimulationConfig(seq,
                number(m.get("addressBits")).intValue(),
                number(m.get("frames")).intValue(),
                Boolean.TRUE.equals(m.get("tlbEnabled")),
                number(m.get("memoryNs")).longValue(),
                number(m.get("tlbNs")).longValue(),
                number(m.get("faultNs")).longValue(),
                number(m.get("stepDelayMs")).intValue());
    }

    private static Map<String, Object> recordToMap(StepRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stepIndex", (long) r.stepIndex());
        m.put("virtualAddress", (long) r.virtualAddress());
        m.put("pageNumber", (long) r.pageNumber());
        m.put("offset", (long) r.offset());
        m.put("frameIndex", (long) r.frameIndex());
        m.put("physicalAddress", (long) r.physicalAddress());
        m.put("tlbEnabled", r.tlbEnabled());
        m.put("tlbHit", r.tlbHit());
        m.put("pageFault", r.pageFault());
        m.put("evictedPage", (long) r.evictedPage());
        m.put("tlbAccessNs", r.tlbAccessNs());
        m.put("pageTableAccessNs", r.pageTableAccessNs());
        m.put("faultHandlingNs", r.faultHandlingNs());
        m.put("restartAccessNs", r.restartAccessNs());
        m.put("dataAccessNs", r.dataAccessNs());
        m.put("accessTimeNs", r.accessTimeNs());
        m.put("cumulativeNs", r.cumulativeNs());
        m.put("decisionReason", r.decisionReason());
        return m;
    }

    private static StepRecord recordFromMap(Map<String, Object> m, Policy policy) {
        return new StepRecord(policy,
                number(m.get("stepIndex")).intValue(),
                number(m.get("virtualAddress")).intValue(),
                number(m.get("pageNumber")).intValue(),
                number(m.get("offset")).intValue(),
                number(m.get("frameIndex")).intValue(),
                number(m.get("physicalAddress")).intValue(),
                Boolean.TRUE.equals(m.get("tlbEnabled")),
                Boolean.TRUE.equals(m.get("tlbHit")),
                Boolean.TRUE.equals(m.get("pageFault")),
                number(m.get("evictedPage")).intValue(),
                number(m.get("tlbAccessNs")).longValue(),
                number(m.get("pageTableAccessNs")).longValue(),
                number(m.get("faultHandlingNs")).longValue(),
                number(m.get("restartAccessNs")).longValue(),
                number(m.get("dataAccessNs")).longValue(),
                number(m.get("accessTimeNs")).longValue(),
                number(m.get("cumulativeNs")).longValue(),
                str(m.get("decisionReason")));
    }

    private static List<Object> intList(List<Integer> values) {
        List<Object> out = new ArrayList<>(values.size());
        for (Integer v : values) {
            out.add(v.longValue());
        }
        return out;
    }

    private static List<Object> intList(int[] values) {
        List<Object> out = new ArrayList<>(values.length);
        for (int v : values) {
            out.add((long) v);
        }
        return out;
    }

    private static int[] intArray(List<?> list) {
        int[] a = new int[list.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = number(list.get(i)).intValue();
        }
        return a;
    }

    private static Number number(Object o) {
        if (o instanceof Number n) {
            return n;
        }
        throw new IllegalArgumentException("期望数字，实际为: " + o);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
