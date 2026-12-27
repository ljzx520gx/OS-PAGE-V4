package edu.ysu.oslab.storage;

import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.SimulationRunner;
import edu.ysu.oslab.core.SimulationSummary;
import edu.ysu.oslab.core.StepRecord;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 本地实验档案库（默认在用户目录下，不依赖数据库）。
 * 每次保存是一个 .json 文件；启动后可以查询、查看、重放、删除。
 */
public final class ExperimentRepository {
    private final Path directory;

    public ExperimentRepository() {
        this(resolveDefaultDirectory());
    }

    private static Path resolveDefaultDirectory() {
        String override = System.getProperty("pagelab.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".pagelab-v4", "experiments");
    }

    public ExperimentRepository(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    public Path directory() {
        return directory;
    }

    public ExperimentArchive save(String note, SimulationConfig config,
                                  List<SimulationRunner.Bundle> bundles) throws IOException {
        Files.createDirectories(directory);
        LocalDateTime now = LocalDateTime.now();
        String id = now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        ExperimentArchive archive = new ExperimentArchive(ExperimentArchive.CURRENT_SCHEMA, id,
                now.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), note == null ? "" : note.trim(),
                "PageLab V4", config, bundles);
        Path target = fileFor(id);
        if (Files.exists(target)) {
            id = id + "-" + Integer.toHexString((int) (System.nanoTime() & 0xFFFF));
            archive = new ExperimentArchive(archive.schemaVersion(), id, archive.createdAt(),
                    archive.note(), archive.application(), archive.config(), archive.bundles());
            target = fileFor(id);
        }
        Path tmp = directory.resolve(id + ".json.tmp");
        Files.writeString(tmp, MiniJson.stringify(archive.toMap()), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return archive;
    }

    /** 返回所有可读实验，按创建时间倒序；损坏文件会被跳过（对应文件仍在目录里）。 */
    public List<ExperimentArchive> listAll() {
        List<ExperimentArchive> out = new ArrayList<>();
        if (!Files.isDirectory(directory)) {
            return out;
        }
        try (var stream = Files.list(directory)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .forEach(p -> {
                        try {
                            out.add(loadFile(p));
                        } catch (Exception ex) {
                            System.err.println("跳过损坏的实验档案: " + p + " -> " + ex.getMessage());
                        }
                    });
        } catch (IOException ex) {
            System.err.println("读取历史目录失败: " + ex.getMessage());
        }
        out.sort(Comparator.comparing(ExperimentArchive::createdAt).reversed()
                .thenComparing(ExperimentArchive::id, Comparator.reverseOrder()));
        return out;
    }

    public ExperimentArchive load(String id) throws IOException {
        return loadFile(fileFor(id));
    }

    public void delete(String id) throws IOException {
        Files.deleteIfExists(fileFor(id));
    }

    private ExperimentArchive loadFile(Path file) throws IOException {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        Object root = MiniJson.parse(json);
        if (!(root instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("档案顶层不是 JSON 对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> rootMap = (Map<String, Object>) map;
        return ExperimentArchive.fromMap(rootMap);
    }

    private Path fileFor(String id) {
        if (id == null || !id.matches("[0-9A-Za-z._-]+")) {
            throw new IllegalArgumentException("非法实验编号: " + id);
        }
        return directory.resolve(id + ".json");
    }

    /** 历史列表用的显示元数据，避免界面反复计算长 JSON 的派生字段。 */
    public record HistoryRow(String id, String createdAt, String note, String configBrief,
                             String faultBrief) {
    }

    public static HistoryRow historyRow(ExperimentArchive archive) {
        SimulationConfig c = archive.config();
        StringBuilder cfg = new StringBuilder();
        cfg.append(c.addressBits()).append("位 · ").append(c.sequence().size()).append("次 · ")
                .append(c.frames()).append("帧 · TLB").append(c.tlbEnabled() ? "开" : "关");
        StringBuilder fault = new StringBuilder();
        int count = 0;
        for (SimulationRunner.Bundle b : archive.bundles()) {
            SimulationSummary s = b.summary();
            if (count++ > 0) {
                fault.append("  ");
            }
            fault.append(s.policy().displayName()).append('=').append(s.faults());
        }
        String note = archive.note() == null || archive.note().isBlank() ? "（未命名）" : archive.note();
        return new HistoryRow(archive.id(), archive.createdAt(), note, cfg.toString(), fault.toString());
    }

    public static Map<String, Object> noteFromArchive(ExperimentArchive archive) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", archive.id());
        m.put("createdAt", archive.createdAt());
        return m;
    }
}
