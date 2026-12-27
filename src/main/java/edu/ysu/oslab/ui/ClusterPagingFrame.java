package edu.ysu.oslab.ui;

import edu.ysu.oslab.cluster.ClusterConfig;
import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.cluster.ClusterStepRecord;
import edu.ysu.oslab.core.AddressUtils;
import edu.ysu.oslab.core.WorkloadGenerator;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V4 唯一亮点的独立窗口：簇式缺页与批量映射。
 *
 * <p>一句话：缺页的固定陷阱/处理开销很贵，利用空间局部性，用一次缺页把相邻的一簇页
 * 一起建立页表映射，把固定成本摊薄；只有当前访问页进 TLB，预取邻居首次访问是 210ns 的
 * “TLB miss 但页在主存”。</p>
 */
public final class ClusterPagingFrame extends JFrame {
    private static final String[] PRESETS = {
            "顺序扫描：0–15号页访问2遍（32次）",
            "工作集循环：0–3号页循环60次",
            "均匀随机：32页、240次、seed=20261226",
            "自定义（编辑下方十六进制地址序列）"
    };
    private final JComboBox<String> presetBox = new JComboBox<>(new DefaultComboBoxModel<>(PRESETS));
    private final JTextArea sequenceArea = new JTextArea(3, 70);
    private final JSpinner framesSpinner = new JSpinner(new SpinnerNumberModel(6, 1, 10, 1));
    private final JCheckBox tlbBox = new JCheckBox("启用 TLB（只填当前访问页）", true);
    private final JSpinner memorySpinner = new JSpinner(new SpinnerNumberModel(100, 1, 100000, 10));
    private final JSpinner tlbSpinner = new JSpinner(new SpinnerNumberModel(10, 1, 100000, 1));
    private final JSpinner faultSpinner = new JSpinner(new SpinnerNumberModel(2000, 0, 1000000, 100));
    private final JSpinner bulkMapSpinner = new JSpinner(new SpinnerNumberModel(20, 0, 100000, 5));
    private final JTextField batchListField = new JTextField("1,2,4", 12);
    private final JCheckBox adaptiveBox = new JCheckBox("加入自适应簇（连续顺序时启用最大B，否则B=1）", true);
    private final UiKit.RoundedButton runButton =
            new UiKit.RoundedButton("运行批量映射对照", new Color(194, 65, 12), Color.WHITE);
    private final UiKit.RoundedButton exportButton =
            new UiKit.RoundedButton("导出对照 CSV", new Color(15, 23, 42), Color.WHITE);
    private final JLabel statusLabel = UiKit.label("默认 E1：顺序扫描16页×2遍、6帧；点击运行对照。",
            Font.PLAIN, 12, UiKit.MUTED);
    private final DefaultTableModel summaryModel = new DefaultTableModel(
            new Object[]{"模式", "簇B", "缺页中断", "装入页数", "总耗时(ns)", "平均(ns/次)",
                    "预取页有用率", "预取浪费页", "TLB命中率"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final DefaultTableModel detailModel = new DefaultTableModel(
            new Object[]{"模式", "步", "逻辑地址", "页号", "TLB", "缺页", "本次装入", "本次淘汰", "帧",
                    "物理地址", "TLB(ns)", "页表(ns)", "缺页(ns)", "批量映射(ns)", "重执行(ns)",
                    "数据(ns)", "本次(ns)", "累计(ns)", "说明"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTable summaryTable = new JTable(summaryModel);
    private final JTable detailTable = new JTable(detailModel);
    private final JTextArea insightArea = new JTextArea(
            "点击“运行批量映射对照”。\n\n本实验只加入一个机制：簇式缺页/批量映射。"
                    + "\nB=1 等价于普通逐页LRU；B>1 时一次缺页装入相邻一簇页。"
                    + "\n额外页的 bulkMapNs、簇大小都是实验参数，报告须公开假设并做敏感性实验。");
    private List<RunRow> lastRows = List.of();
    private int lastFrames = 6;
    private long lastBulkMap = 20;
    private boolean lastTlb;

    private record RunRow(String label, int clusterSize, boolean adaptive, ClusterSimulator.Result result) {
    }

    public ClusterPagingFrame() {
        super("簇式缺页与批量映射 · 页序实验室 V4 唯一亮点");
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        java.awt.Rectangle usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        int w = Math.min(1460, Math.max(1080, usable.width - 20));
        int h = Math.min(900, Math.max(680, usable.height - 16));
        setSize(w, h);
        setMinimumSize(new Dimension(Math.min(1120, w), Math.min(680, h)));
        setLocationRelativeTo(null);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);
        root.add(buildHeader(), BorderLayout.NORTH);
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.setBorder(new EmptyBorder(10, 14, 12, 14));
        body.add(buildControls(), BorderLayout.NORTH);
        body.add(buildResults(), BorderLayout.CENTER);
        root.add(body, BorderLayout.CENTER);
        setContentPane(root);
        wireActions();
        applyPreset(0);
    }

    private JComponent buildHeader() {
        UiKit.GradientHeader header = new UiKit.GradientHeader();
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.add(UiKit.label("簇式缺页 · 批量映射", Font.BOLD, 26, Color.WHITE));
        JLabel sub = UiKit.label("V4 唯一亮点  ·  一次缺页服务相邻一簇页  ·  摊薄固定陷阱/处理成本  ·  TLB只填当前页",
                Font.PLAIN, 12, new Color(219, 234, 254));
        sub.setBorder(new EmptyBorder(3, 0, 0, 0));
        left.add(sub);
        JLabel right = UiKit.label("页序实验室 · V4 簇式批量缺页版", Font.PLAIN, 12, new Color(191, 219, 254));
        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private JComponent buildControls() {
        JPanel outer = UiKit.borderedPanel(new BorderLayout(), UiKit.SURFACE, 16, UiKit.BORDER);
        outer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER), new EmptyBorder(10, 13, 9, 13)));
        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 2));
        row1.setOpaque(false);
        row1.setAlignmentX(Component.LEFT_ALIGNMENT);
        presetBox.setFont(UiKit.font(Font.PLAIN, 12));
        presetBox.setPreferredSize(new Dimension(420, 28));
        row1.add(UiKit.label("实验场景", Font.BOLD, 12, UiKit.INK));
        row1.add(presetBox);
        row1.add(fieldCol("总物理帧数", framesSpinner));
        row1.add(fieldCol("一次缺页处理(ns)", faultSpinner));
        row1.add(fieldCol("额外页映射 bulkMapNs", bulkMapSpinner));
        tlbBox.setOpaque(false);
        tlbBox.setFont(UiKit.font(Font.PLAIN, 12));
        tlbBox.setBorder(new EmptyBorder(15, 5, 0, 0));
        row1.add(tlbBox);
        content.add(row1);
        content.add(Box.createVerticalStrut(2));

        sequenceArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        sequenceArea.setLineWrap(true);
        sequenceArea.setWrapStyleWord(false);
        sequenceArea.setForeground(UiKit.INK);
        sequenceArea.setBackground(new Color(248, 250, 252));
        sequenceArea.setBorder(new EmptyBorder(5, 7, 5, 7));
        JScrollPane seqScroll = new JScrollPane(sequenceArea);
        seqScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        seqScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        seqScroll.setPreferredSize(new Dimension(0, 58));
        seqScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
        JLabel seqLabel = UiKit.label("逻辑地址序列（16位十六进制，逗号/空格分隔；演示页偏移固定0x28）",
                Font.PLAIN, 11, UiKit.MUTED);
        seqLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(seqLabel);
        content.add(seqScroll);
        content.add(Box.createVerticalStrut(4));

        JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        row3.setOpaque(false);
        row3.setAlignmentX(Component.LEFT_ALIGNMENT);
        row3.add(fieldCol("内存(ns)", memorySpinner));
        row3.add(fieldCol("TLB(ns)", tlbSpinner));
        row3.add(fieldCol("静态簇大小列表 B", batchListField));
        adaptiveBox.setOpaque(false);
        adaptiveBox.setFont(UiKit.font(Font.PLAIN, 12));
        adaptiveBox.setBorder(new EmptyBorder(15, 4, 0, 0));
        row3.add(adaptiveBox);
        runButton.setPreferredSize(new Dimension(150, 34));
        exportButton.setPreferredSize(new Dimension(130, 34));
        exportButton.setEnabled(false);
        row3.add(runButton);
        row3.add(exportButton);
        content.add(row3);
        content.add(Box.createVerticalStrut(2));
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusLabel.setFont(UiKit.font(Font.PLAIN, 11));
        content.add(statusLabel);
        outer.add(content, BorderLayout.CENTER);
        return outer;
    }

    private JPanel fieldCol(String label, JComponent c) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        JLabel l = UiKit.label(label, Font.PLAIN, 11, UiKit.MUTED);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (c instanceof JSpinner sp) {
            sp.setPreferredSize(new Dimension(88, 26));
        }
        if (c instanceof JTextField tf) {
            tf.setPreferredSize(new Dimension(120, 26));
        }
        p.add(l);
        p.add(c);
        return p;
    }

    private JComponent buildResults() {
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(UiKit.font(Font.BOLD, 13));
        tabs.addTab("对比结果", buildSummaryTab());
        tabs.addTab("逐次访问明细", buildDetailTab());
        p.add(tabs, BorderLayout.CENTER);
        return p;
    }

    private JComponent buildSummaryTab() {
        styleTable(summaryTable);
        JScrollPane top = new JScrollPane(summaryTable);
        top.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        top.setPreferredSize(new Dimension(0, 145));
        insightArea.setEditable(false);
        insightArea.setFont(UiKit.font(Font.PLAIN, 13));
        insightArea.setForeground(UiKit.INK);
        insightArea.setBackground(UiKit.SURFACE);
        insightArea.setLineWrap(true);
        insightArea.setWrapStyleWord(true);
        insightArea.setBorder(new EmptyBorder(11, 14, 11, 14));
        JScrollPane bottom = new JScrollPane(insightArea);
        bottom.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
        split.setBorder(null);
        split.setDividerSize(6);
        split.setResizeWeight(0.36);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(split, BorderLayout.CENTER);
        return wrap;
    }

    private JComponent buildDetailTab() {
        styleTable(detailTable);
        detailTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = {130, 44, 74, 44, 58, 46, 62, 62, 46, 72, 56, 58, 62, 88, 64, 58,
                76, 76, 360};
        for (int i = 0; i < widths.length && i < detailTable.getColumnCount(); i++) {
            detailTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        JScrollPane scroll = new JScrollPane(detailTable);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        scroll.getHorizontalScrollBar().setUnitIncrement(18);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(8, 0, 0, 0));
        p.add(scroll, BorderLayout.CENTER);
        return p;
    }

    private void wireActions() {
        presetBox.addActionListener(e -> {
            int index = presetBox.getSelectedIndex();
            if (index >= 0 && index < PRESETS.length - 1) {
                applyPreset(index);
            }
        });
        runButton.addActionListener(e -> runAll());
        exportButton.addActionListener(e -> exportCsv());
    }

    private void applyPreset(int index) {
        List<Integer> addresses = new ArrayList<>();
        switch (index) {
            case 0 -> {
                for (int round = 0; round < 2; round++) {
                    for (int p = 0; p < 16; p++) {
                        addresses.add(p * 1024 + 0x28);
                    }
                }
                framesSpinner.setValue(6);
            }
            case 1 -> {
                for (int i = 0; i < 60; i++) {
                    addresses.add((i % 4) * 1024 + 0x28);
                }
                framesSpinner.setValue(6);
            }
            case 2 -> {
                List<Integer> seq = WorkloadGenerator.generate(240, 0x7FFF,
                        WorkloadGenerator.Mode.UNIFORM, 20261226L);
                addresses.addAll(seq);
                framesSpinner.setValue(6);
            }
            default -> throw new IllegalStateException();
        }
        sequenceArea.setText(formatAddresses(addresses));
        sequenceArea.setCaretPosition(0);
        statusLabel.setText("已载入 " + PRESETS[index] + "；点击运行。");
    }

    private static String formatAddresses(List<Integer> addresses) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < addresses.size(); i++) {
            if (i > 0) {
                sb.append((i % 8 == 0) ? ",\n" : ", ");
            }
            sb.append(String.format(Locale.ROOT, "%04XH", addresses.get(i)));
        }
        return sb.toString();
    }

    private static List<Integer> parseBatchList(String text, int frames) {
        List<Integer> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("簇大小列表不能为空，例如 1,2,4");
        }
        for (String token : text.trim().split("[,，\\s]+")) {
            if (token.isBlank()) {
                continue;
            }
            int b;
            try {
                b = Integer.parseInt(token);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("簇大小只接受整数：" + token);
            }
            if (b < 1 || b > frames) {
                throw new IllegalArgumentException("簇大小 " + b + " 必须在 1–" + frames + "（帧数）之间");
            }
            if (!out.contains(b)) {
                out.add(b);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("至少输入一个簇大小");
        }
        out.sort(Integer::compareTo);
        if (!out.contains(1)) {
            out.add(0, 1);
        }
        return out;
    }

    private void runAll() {
        final List<Integer> seq;
        final int frames;
        final List<Integer> batches;
        final long memory;
        final long tlb;
        final long fault;
        final long bulkMap;
        final boolean tlbEnabled;
        try {
            seq = AddressUtils.parseSequence(sequenceArea.getText(), 16);
            frames = ((Number) framesSpinner.getValue()).intValue();
            batches = parseBatchList(batchListField.getText(), frames);
            memory = ((Number) memorySpinner.getValue()).longValue();
            tlb = ((Number) tlbSpinner.getValue()).longValue();
            fault = ((Number) faultSpinner.getValue()).longValue();
            bulkMap = ((Number) bulkMapSpinner.getValue()).longValue();
            tlbEnabled = tlbBox.isSelected();
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "输入有误", JOptionPane.WARNING_MESSAGE);
            return;
        }
        List<RunRow> rows = new ArrayList<>();
        try {
            // 若用户没写 B=1，parseBatchList 自动补在开头作为基准。
            for (int b : batches) {
                ClusterConfig cfg = new ClusterConfig(seq, 16, frames, tlbEnabled,
                        memory, tlb, fault, bulkMap, b, false);
                rows.add(new RunRow("静态 B=" + b + (b == 1 ? "（逐页基准）" : ""),
                        b, false, new ClusterSimulator(cfg).run()));
            }
            if (adaptiveBox.isSelected()) {
                int maxB = batches.get(batches.size() - 1);
                ClusterConfig cfg = new ClusterConfig(seq, 16, frames, tlbEnabled,
                        memory, tlb, fault, bulkMap, maxB, true);
                rows.add(new RunRow("自适应 maxB=" + maxB, maxB, true,
                        new ClusterSimulator(cfg).run()));
            }
        } catch (RuntimeException ex) {
            ex.printStackTrace();
            JOptionPane.showMessageDialog(this, "簇式缺页模拟异常：\n" + ex, "错误",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        lastRows = List.copyOf(rows);
        lastFrames = frames;
        lastBulkMap = bulkMap;
        lastTlb = tlbEnabled;
        fillTables(rows, memory, tlb, fault, bulkMap, tlbEnabled);
        statusLabel.setText("完成：共 " + rows.size() + " 组簇大小对照");
        exportButton.setEnabled(true);
    }

    private void fillTables(List<RunRow> rows, long memory, long tlb, long fault,
                            long bulkMap, boolean tlbEnabled) {
        summaryModel.setRowCount(0);
        detailModel.setRowCount(0);
        for (RunRow row : rows) {
            ClusterSimulator.Result r = row.result();
            String useful = Double.isNaN(r.prefetchUseRate()) ? "—"
                    : String.format(Locale.ROOT, "%.1f%%", r.prefetchUseRate() * 100);
            summaryModel.addRow(new Object[]{row.label(), row.clusterSize(),
                    r.faultEvents(), r.pagesInstalled(),
                    String.format(Locale.ROOT, "%,d", r.totalNs()),
                    String.format(Locale.ROOT, "%.2f", r.averageNs()),
                    useful, r.prefetchedWasted(),
                    tlbEnabled ? String.format(Locale.ROOT, "%.1f%%", r.tlbHitRate() * 100) : "关闭"});
            for (ClusterStepRecord rec : r.records()) {
                detailModel.addRow(detailRow(row.label(), rec));
            }
        }
        insightArea.setText(buildInsight(rows, memory, tlb, fault, bulkMap, tlbEnabled));
        insightArea.setCaretPosition(0);
    }

    private Object[] detailRow(String label, ClusterStepRecord r) {
        String tlb = r.tlbHit() ? "命中" : "未命中";
        String evicted = r.evictedCount() == 0 ? "—" : Integer.toString(r.evictedCount());
        return new Object[]{label, r.stepNumber(), String.format(Locale.ROOT, "%04XH", r.virtualAddress()),
                "P" + r.pageNumber(), tlb, r.pageFault() ? "是" : "否", r.pagesInstalled(), evicted,
                "F" + r.frameId(), String.format(Locale.ROOT, "%04XH", r.physicalAddress()),
                r.tlbAccessNs(), r.pageTableAccessNs(), r.faultNs(), r.bulkMapNs(), r.restartNs(),
                r.dataNs(), r.accessTimeNs(), r.cumulativeNs(), r.decisionReason()};
    }

    private static String buildInsight(List<RunRow> rows, long memory, long tlb, long fault,
                                       long bulkMap, boolean tlbEnabled) {
        if (rows.isEmpty()) {
            return "没有结果。";
        }
        RunRow baseline = rows.stream().filter(r -> !r.adaptive() && r.clusterSize() == 1)
                .findFirst().orElse(rows.get(0));
        ClusterSimulator.Result br = baseline.result();
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "【配置】%d 次访问，%d 帧，TLB %s；内存=%dns，TLB=%dns，缺页=%dns，额外页映射 bulkMapNs=%d。%n",
                br.records().size(), rows.get(0).result().config().frames(), tlbEnabled ? "开" : "关",
                memory, tlb, fault, bulkMap));
        sb.append("【核心口径】B=1 是普通逐页LRU；B>1 一次缺页把当前页及相邻页一起装入，只付一次 faultNs，每多装1页加 bulkMapNs。\n");
        sb.append("【TLB】只把真正访问的当前页放进 TLB；被预取邻居第一次访问时是“TLB未命中但页在主存”，约210ns，不是缺页，也不是110ns命中。\n\n");
        sb.append(String.format(Locale.ROOT, "基准 B=1：缺页中断 %d 次，装入 %d 页，总耗时 %dns，平均 %.2fns/次。%n",
                br.faultEvents(), br.pagesInstalled(), br.totalNs(), br.averageNs()));
        for (RunRow row : rows) {
            if (row == baseline) {
                continue;
            }
            ClusterSimulator.Result r = row.result();
            String useful = Double.isNaN(r.prefetchUseRate()) ? "—"
                    : String.format(Locale.ROOT, "%.1f%%", r.prefetchUseRate() * 100);
            double timeDelta = (double) (r.totalNs() - br.totalNs()) / Math.max(1, br.totalNs()) * 100;
            sb.append(String.format(Locale.ROOT,
                    "%s：缺页中断 %d（变化 %+d），装入 %d 页，总耗时 %dns（%+.1f%%），平均 %.2fns/次；预取有用率 %s，浪费 %d 页。%n",
                    row.label(), r.faultEvents(), r.faultEvents() - br.faultEvents(),
                    r.pagesInstalled(), r.totalNs(), timeDelta, r.averageNs(), useful,
                    r.prefetchedWasted()));
        }
        RunRow best = rows.stream().min(java.util.Comparator.comparingLong(
                r -> r.result().totalNs())).orElse(rows.get(0));
        sb.append("\n【自动观察】总耗时最低：").append(best.label()).append("（")
                .append(String.format(Locale.ROOT, "%,d", best.result().totalNs())).append("ns）。\n");
        RunRow last = rows.get(rows.size() - 1);
        if (last.result().faultEvents() < br.faultEvents()) {
            sb.append("相比 B=1，").append(last.label()).append(" 的缺页中断从 ")
                    .append(br.faultEvents()).append(" 降到 ").append(last.result().faultEvents())
                    .append("，说明固定缺页开销确实被摊薄。\n");
        }
        if (last.result().prefetchedPages() > 0) {
            sb.append("预取页有用率=").append(String.format(Locale.ROOT, "%.1f%%",
                    last.result().prefetchUseRate() * 100)).append("，浪费 ")
                    .append(last.result().prefetchedWasted()).append(" 页。"
                            + "有用率低表示预取了很多之后没用就被淘汰的页；这就是空间局部性不足时的预取污染。\n");
        }
        sb.append("\n【为什么能快】缺页贵在固定陷阱/处理（faultNs）；B页共用一次缺页，把固定成本摊到B页。"
                + "代价是额外页的 bulkMapNs、可能的预取浪费和内存压力。\n");
        sb.append("【为什么不能吹大】如果没有空间局部性（如均匀随机），预取邻居可能不被用且会挤掉热页；"
                + "B>帧数会自伤，因此本程序限制 B≤帧数。bulkMapNs=0 或很大时结论会变化，必须做敏感性实验。\n");
        return sb.toString();
    }

    private void exportCsv() {
        if (lastRows.isEmpty()) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("保存簇式缺页对照 CSV");
        chooser.setSelectedFile(new java.io.File("簇式缺页对照_"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path path = chooser.getSelectedFile().toPath();
        if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            path = path.resolveSibling(path.getFileName() + ".csv");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("模式,簇B,缺页中断,装入页数,总耗时ns,平均ns每次,预取页总数,预取有用页,预取浪费页,预取有用率,TLB命中数,TLB命中率\n");
        for (RunRow row : lastRows) {
            ClusterSimulator.Result r = row.result();
            double use = r.prefetchUseRate();
            sb.append(csv(row.label())).append(',').append(row.clusterSize()).append(',')
                    .append(r.faultEvents()).append(',').append(r.pagesInstalled()).append(',')
                    .append(r.totalNs()).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", r.averageNs())).append(',')
                    .append(r.prefetchedPages()).append(',').append(r.prefetchedUsed()).append(',')
                    .append(r.prefetchedWasted()).append(',')
                    .append(Double.isNaN(use) ? "" : String.format(Locale.ROOT, "%.4f", use)).append(',')
                    .append(r.tlbHits()).append(',')
                    .append(String.format(Locale.ROOT, "%.4f", r.tlbHitRate())).append('\n');
        }
        sb.append("\n逐次记录（所有模式）\n模式,步,逻辑地址,页号,TLB命中,缺页,本次装入页数,本次淘汰数,帧,物理地址,TLB_ns,页表_ns,缺页_ns,批量映射_ns,重执行_ns,数据_ns,本次ns,累计ns,说明\n");
        for (RunRow row : lastRows) {
            for (ClusterStepRecord r : row.result().records()) {
                sb.append(csv(row.label())).append(',').append(r.stepNumber()).append(',')
                        .append(String.format(Locale.ROOT, "%04XH", r.virtualAddress())).append(',')
                        .append(r.pageNumber()).append(',').append(r.tlbHit()).append(',')
                        .append(r.pageFault()).append(',').append(r.pagesInstalled()).append(',')
                        .append(r.evictedCount()).append(',').append(r.frameId()).append(',')
                        .append(String.format(Locale.ROOT, "%04XH", r.physicalAddress())).append(',')
                        .append(r.tlbAccessNs()).append(',').append(r.pageTableAccessNs()).append(',')
                        .append(r.faultNs()).append(',').append(r.bulkMapNs()).append(',')
                        .append(r.restartNs()).append(',').append(r.dataNs()).append(',')
                        .append(r.accessTimeNs()).append(',').append(r.cumulativeNs()).append(',')
                        .append(csv(r.decisionReason())).append('\n');
            }
        }
        try {
            Files.writeString(path, "\uFEFF" + sb, StandardCharsets.UTF_8);
            JOptionPane.showMessageDialog(this, "结果已保存：\n" + path.toAbsolutePath(),
                    "保存成功", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage(), "文件错误",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String csv(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static void styleTable(JTable table) {
        table.setFont(UiKit.font(Font.PLAIN, 12));
        table.setForeground(UiKit.INK);
        table.setBackground(UiKit.SURFACE);
        table.setGridColor(new Color(232, 238, 246));
        table.setRowHeight(25);
        table.setSelectionBackground(new Color(219, 234, 254));
        table.setSelectionForeground(UiKit.INK);
        table.setShowVerticalLines(false);
        table.setFillsViewportHeight(true);
        JTableHeader header = table.getTableHeader();
        header.setFont(UiKit.font(Font.BOLD, 12));
        header.setForeground(UiKit.MUTED);
        header.setBackground(new Color(248, 250, 252));
        header.setPreferredSize(new Dimension(0, 30));
        header.setReorderingAllowed(false);
        DefaultTableCellRenderer r = new DefaultTableCellRenderer();
        r.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultRenderer(Object.class, r);
    }
}
