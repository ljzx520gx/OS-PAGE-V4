package edu.ysu.oslab.ui;

import edu.ysu.oslab.cluster.ClusterConfig;
import edu.ysu.oslab.cluster.ClusterSimulator;
import edu.ysu.oslab.cluster.ClusterSweep;
import edu.ysu.oslab.core.AddressUtils;
import edu.ysu.oslab.core.AnalysisUtils;
import edu.ysu.oslab.core.PageSimulator;
import edu.ysu.oslab.core.Policy;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.SimulationRunner;
import edu.ysu.oslab.core.SimulationSummary;
import edu.ysu.oslab.core.StepRecord;
import edu.ysu.oslab.core.WorkloadGenerator;
import edu.ysu.oslab.storage.ExperimentArchive;
import edu.ysu.oslab.storage.ExperimentRepository;
import edu.ysu.oslab.storage.ExperimentStore;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.Scrollable;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionListener;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 页序实验室主窗口：纯 JDK Swing，无第三方依赖。
 */
public final class PageLabFrame extends JFrame {
    private static final String SAMPLE_SEQUENCE =
            "0E8AH, 0AF4H, 0577H, 0DBAH,\n12C5H, 07EAH, 0C58H, 1496H";

    private final JTextArea sequenceArea = new JTextArea(SAMPLE_SEQUENCE, 4, 20);
    private final JComboBox<AddressMode> addressModeBox =
            new JComboBox<>(new AddressMode[]{new AddressMode(16, "16 位 · 题目默认（6 页号位）"),
                    new AddressMode(20, "20 位 · 兼容示例 2（10 页号位）")});
    private final JSpinner framesSpinner = new JSpinner(new SpinnerNumberModel(3, 1, 10, 1));
    private final JCheckBox tlbCheckBox = new JCheckBox("启用 TLB（初始为空，容量足够）", true);
    private final JSpinner memorySpinner = new JSpinner(new SpinnerNumberModel(100, 1, 100000, 10));
    private final JSpinner tlbSpinner = new JSpinner(new SpinnerNumberModel(10, 1, 100000, 1));
    private final JSpinner faultSpinner = new JSpinner(new SpinnerNumberModel(2000, 0, 1000000, 100));
    private final JComboBox<SpeedOption> speedBox = new JComboBox<>(new SpeedOption[]{
            new SpeedOption("慢速（800 ms / 步）", 800),
            new SpeedOption("标准（260 ms / 步）", 260),
            new SpeedOption("快速（60 ms / 步）", 60),
            new SpeedOption("瞬时（0 ms / 步）", 0)
    });

    private final UiKit.RoundedButton startButton =
            new UiKit.RoundedButton("开始实验", UiKit.PRIMARY, Color.WHITE);
    private final UiKit.RoundedButton pauseButton =
            new UiKit.RoundedButton("暂停", new Color(217, 119, 6), Color.WHITE);
    private final UiKit.RoundedButton resumeButton =
            new UiKit.RoundedButton("继续", new Color(5, 150, 105), Color.WHITE);
    private final UiKit.RoundedButton randomButton =
            new UiKit.RoundedButton("随机生成", new Color(241, 245, 249), UiKit.INK);
    private final UiKit.RoundedButton loadButton =
            new UiKit.RoundedButton("载入文件", new Color(241, 245, 249), UiKit.INK);
    private final UiKit.RoundedButton exportButton =
            new UiKit.RoundedButton("保存实验记录（CSV）", new Color(15, 23, 42), Color.WHITE);
    private final JCheckBox clusterToggle = new JCheckBox("启用簇式缺页 / 批量映射（V4 亮点）");
    private final JCheckBox clusterAdaptiveBox = new JCheckBox("自适应簇（连续顺序才用大B）", true);
    private final JSpinner clusterSizeSpinner = new JSpinner(new SpinnerNumberModel(4, 1, 10, 1));
    private final JSpinner bulkMapSpinner = new JSpinner(new SpinnerNumberModel(20, 0, 100000, 5));
    private final DefaultTableModel extensionModel = new DefaultTableModel(
            new Object[]{"扩展对照模式", "缺页中断", "装入页数", "总耗时(ns)", "平均(ns/次)",
                    "预取有用率", "浪费页", "TLB命中率"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JPanel extensionContent = new ScrollablePanel();
    private final JTextArea extensionNote = new JTextArea(
            "打开侧栏的“簇式缺页/批量映射”开关，运行一次实验后，这里会直接给出与普通LRU的对照。");
    private final CardLayout resultCardLayout = new CardLayout();
    private final JPanel resultCards = new JPanel(resultCardLayout);
    private JTable extensionTable;
    private JScrollPane extensionScroll;
    private final JTextField noteField = new JTextField("", 14);
    private final ExperimentRepository repository = new ExperimentRepository();

    private final JLabel progressLabel = UiKit.label("准备就绪", Font.BOLD, 19, UiKit.INK);
    private final JLabel statusLabel = UiKit.label("设置参数后点击“开始实验”", Font.PLAIN, 12, UiKit.MUTED);
    private final JProgressBar progressBar = new JProgressBar(0, 1);
    private final JTabbedPane tabs = new JTabbedPane();
    private JScrollPane dashboardScroll;
    private final Map<Policy, AlgorithmCard> cards = new EnumMap<>(Policy.class);
    private final InfoCard infoCard = new InfoCard();
    private final DefaultTableModel detailModel = new DefaultTableModel(
            new Object[]{"算法", "步", "逻辑地址", "页号", "页内偏移", "TLB", "缺页", "淘汰页", "帧",
                    "物理地址", "TLB(ns)", "页表(ns)", "缺页处理(ns)", "重执行(ns)", "数据(ns)",
                    "本次(ns)", "累计(ns)", "判定依据"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final DefaultTableModel summaryModel = new DefaultTableModel(
            new Object[]{"算法", "缺页次数", "缺页率", "TLB 命中率", "总耗时(ns)", "平均耗时(ns)",
                    "相对 OPT 多缺页"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTextArea insightArea = new JTextArea("运行一次实验后，这里会给出自动对比结论。");
    private final BarChartPanel chartPanel = new BarChartPanel();
    private JTable detailTable;
    private JTable summaryTable;
    private HistoryPanel historyPanel;

    private SimulationRunner runner;
    private SimulationConfig lastConfig;
    private List<SimulationRunner.Bundle> lastBundles = List.of();
    private boolean running = false;
    private boolean paused = false;

    public PageLabFrame() {
        super("页序实验室 V4 · 簇式缺页与批量映射 · 基于 V2 的唯一亮点版");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        java.awt.Rectangle usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds();
        int targetWidth = Math.min(1500, Math.max(900, usable.width - 16));
        int targetHeight = Math.min(940, Math.max(600, usable.height - 12));
        setMinimumSize(new Dimension(Math.min(1120, targetWidth), Math.min(690, targetHeight)));
        setSize(targetWidth, targetHeight);
        setLocationRelativeTo(null);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(UiKit.BG);
        root.add(buildHeader(), BorderLayout.NORTH);
        JPanel body = new JPanel(new BorderLayout(16, 0));
        body.setOpaque(false);
        body.setBorder(new EmptyBorder(14, 18, 16, 18));
        body.add(buildSidebar(), BorderLayout.WEST);
        body.add(buildMain(), BorderLayout.CENTER);
        root.add(body, BorderLayout.CENTER);
        setContentPane(root);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                SwingUtilities.invokeLater(PageLabFrame.this::scrollDashboardToTop);
            }
        });

        addressModeBox.setSelectedIndex(0);
        speedBox.setSelectedIndex(1);
        styleControls();
        wireActions();
        updateControlState();
        if (historyPanel != null) {
            historyPanel.refresh();
        }
    }

    private JPanel buildHeader() {
        UiKit.GradientHeader header = new UiKit.GradientHeader();
        JPanel left = new JPanel();
        left.setOpaque(false);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        JLabel title = UiKit.label("页序实验室 V4", Font.BOLD, 27, Color.WHITE);
        JLabel subtitle = UiKit.label("V2 全量达标 + 唯一亮点：一次缺页服务一簇页 · 批量映射 · TLB按需填充", Font.PLAIN, 13,
                new Color(219, 234, 254));
        subtitle.setBorder(new EmptyBorder(3, 1, 0, 0));
        left.add(title);
        left.add(subtitle);
        JLabel right = UiKit.label("操作系统课程设计 · V4 簇式批量缺页版", Font.PLAIN, 12,
                new Color(191, 219, 254));
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private JComponent buildSidebar() {
        JPanel content = new ScrollablePanel();
        content.setBackground(UiKit.SURFACE);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBorder(new EmptyBorder(16, 16, 16, 16));

        content.add(sectionTitle("实验配置"));
        content.add(vertical(8));

        content.add(rowLabel("访问序列（十六进制）"));
        sequenceArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        sequenceArea.setForeground(UiKit.INK);
        sequenceArea.setBackground(new Color(248, 250, 252));
        sequenceArea.setCaretColor(UiKit.PRIMARY);
        sequenceArea.setLineWrap(true);
        sequenceArea.setWrapStyleWord(false);
        sequenceArea.setBorder(new EmptyBorder(8, 9, 8, 9));
        JScrollPane sequenceScroll = new JScrollPane(sequenceArea);
        sequenceScroll.setPreferredSize(new Dimension(300, 108));
        sequenceScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 108));
        sequenceScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        content.add(sequenceScroll);
        content.add(vertical(4));
        JLabel inputHint = UiKit.label("支持 0E8AH / 0x0E8A，空格、逗号、换行或顿号分隔", Font.PLAIN, 11, UiKit.MUTED);
        inputHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(inputHint);
        content.add(vertical(9));

        addRow(content, "地址位宽", addressModeBox);
        addRow(content, "驻留帧数", framesSpinner);
        addRow(content, "播放速度", speedBox);
        tlbCheckBox.setOpaque(false);
        tlbCheckBox.setFont(UiKit.font(Font.PLAIN, 12));
        tlbCheckBox.setForeground(UiKit.INK);
        tlbCheckBox.setFocusPainted(false);
        tlbCheckBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(tlbCheckBox);
        content.add(vertical(8));

        content.add(sectionTitle("时间参数（ns）"));
        content.add(vertical(8));
        addRow(content, "一次内存访问", memorySpinner);
        addRow(content, "一次 TLB 访问", tlbSpinner);
        addRow(content, "一次缺页处理", faultSpinner);
        content.add(vertical(4));

        JPanel startWrap = new JPanel(new GridLayout(1, 1));
        startWrap.setOpaque(false);
        startWrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        startWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        startWrap.add(startButton);
        content.add(startWrap);
        content.add(vertical(7));

        JPanel pauseRow = new JPanel(new GridLayout(1, 2, 8, 0));
        pauseRow.setOpaque(false);
        pauseRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        pauseRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        pauseRow.add(pauseButton);
        pauseRow.add(resumeButton);
        content.add(pauseRow);
        content.add(vertical(7));

        content.add(sectionTitle("V4 亮点 · 簇式缺页"));
        content.add(vertical(5));
        clusterToggle.setOpaque(false);
        clusterToggle.setFont(UiKit.font(Font.BOLD, 12));
        clusterToggle.setForeground(UiKit.INK);
        clusterToggle.setFocusPainted(false);
        clusterToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(clusterToggle);
        content.add(vertical(3));
        addRow(content, "扫描上限 Bmax", clusterSizeSpinner);
        addRow(content, "额外页映射 ns", bulkMapSpinner);
        clusterAdaptiveBox.setOpaque(false);
        clusterAdaptiveBox.setFont(UiKit.font(Font.PLAIN, 12));
        clusterAdaptiveBox.setForeground(UiKit.INK);
        clusterAdaptiveBox.setFocusPainted(false);
        clusterAdaptiveBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(clusterAdaptiveBox);
        content.add(vertical(4));
        JLabel clusterHint = UiKit.label("打开 = 结果区直接多出五算法簇大小全扫描，并自动给出缺页中断最少的 B*；不单独开窗口。", Font.PLAIN, 11, UiKit.MUTED);
        clusterHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(clusterHint);
        content.add(vertical(8));

        JPanel utilityRow = new JPanel(new GridLayout(1, 2, 8, 0));
        utilityRow.setOpaque(false);
        utilityRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        utilityRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        utilityRow.add(randomButton);
        utilityRow.add(loadButton);
        content.add(utilityRow);
        content.add(vertical(7));

        addRow(content, "实验备注", noteField);

        JPanel exportWrap = new JPanel(new GridLayout(1, 1));
        exportWrap.setOpaque(false);
        exportWrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        exportWrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        exportWrap.add(exportButton);
        content.add(exportWrap);
        content.add(vertical(14));

        JLabel tip = new JLabel("<html><b>V4 簇式缺页版：</b>保留 V2 全部功能；打开上方<br>"
                + "“簇式缺页 / 批量映射”开关，结果区（对比与结论）将把<br>"
                + "FIFO/LRU/LFU/OPT/CLOCK 五算法做簇大小全扫描，<br>"
                + "并自动标出每种算法缺页中断最少的 B*；不弹独立窗口。<br>"
                + "还看装入页数、总耗时、预取有用率与浪费页。<br>"
                + "<b>V2 功能：</b>历史实验自动保存/查询/重放、批量实验与统计。</html>");
        tip.setFont(UiKit.font(Font.PLAIN, 11));
        tip.setForeground(UiKit.MUTED);
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);
        tip.setBorder(new EmptyBorder(2, 0, 0, 0));
        content.add(tip);

        JScrollPane scroll = new JScrollPane(content);
        scroll.setPreferredSize(new Dimension(360, 0));
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        scroll.getVerticalScrollBar().setUnitIncrement(12);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().setBackground(UiKit.SURFACE);
        return scroll;
    }

    private JPanel buildMain() {
        JPanel main = new JPanel(new BorderLayout(0, 12));
        main.setOpaque(false);
        main.add(buildProgressPanel(), BorderLayout.NORTH);
        tabs.setFont(UiKit.font(Font.BOLD, 14));
        tabs.setBackground(UiKit.SURFACE);
        tabs.setForeground(UiKit.INK);
        tabs.addTab("实时沙盘", buildDashboard());
        tabs.addTab("逐次明细", buildDetailPanel());
        tabs.addTab("对比与结论", buildReportPanel());
        historyPanel = new HistoryPanel(repository, this::openArchive, this::replayArchive);
        tabs.addTab("历史实验", historyPanel);
        tabs.addTab("批量实验", new BatchPanel());
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 0) {
                SwingUtilities.invokeLater(this::scrollDashboardToTop);
            }
        });
        main.add(tabs, BorderLayout.CENTER);
        return main;
    }

    private void scrollDashboardToTop() {
        if (dashboardScroll != null) {
            dashboardScroll.getViewport().setViewPosition(new java.awt.Point(0, 0));
        }
    }

    private JPanel buildProgressPanel() {
        JPanel panel = UiKit.borderedPanel(new BorderLayout(20, 0), UiKit.SURFACE, 18, UiKit.BORDER);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER), new EmptyBorder(11, 17, 11, 17)));
        JPanel labels = new JPanel();
        labels.setOpaque(false);
        labels.setLayout(new BoxLayout(labels, BoxLayout.Y_AXIS));
        labels.add(progressLabel);
        statusLabel.setBorder(new EmptyBorder(3, 0, 0, 0));
        labels.add(statusLabel);
        panel.add(labels, BorderLayout.WEST);

        JPanel barWrap = new JPanel(new BorderLayout());
        barWrap.setOpaque(false);
        barWrap.setBorder(new EmptyBorder(12, 40, 12, 18));
        progressBar.setStringPainted(false);
        progressBar.setForeground(UiKit.PRIMARY);
        progressBar.setBackground(new Color(226, 232, 240));
        progressBar.setBorderPainted(false);
        progressBar.setPreferredSize(new Dimension(0, 10));
        barWrap.add(progressBar, BorderLayout.CENTER);
        panel.add(barWrap, BorderLayout.CENTER);

        JLabel badge = UiKit.label("5 个策略同步", Font.BOLD, 12, UiKit.PRIMARY);
        badge.setOpaque(true);
        badge.setBackground(new Color(239, 246, 255));
        badge.setBorder(new EmptyBorder(6, 11, 6, 11));
        panel.add(badge, BorderLayout.EAST);
        return panel;
    }

    private JComponent buildDashboard() {
        JPanel grid = new ScrollablePanel(new GridLayout(0, 2, 14, 14));
        grid.setBackground(UiKit.BG);
        grid.setBorder(new EmptyBorder(12, 6, 12, 6));
        for (Policy policy : Policy.values()) {
            AlgorithmCard card = new AlgorithmCard(policy);
            cards.put(policy, card);
            grid.add(card);
        }
        grid.add(infoCard);
        dashboardScroll = new JScrollPane(grid);
        dashboardScroll.setBorder(null);
        dashboardScroll.getViewport().setBackground(UiKit.BG);
        dashboardScroll.getVerticalScrollBar().setUnitIncrement(14);
        return dashboardScroll;
    }

    private JComponent buildDetailPanel() {
        detailTable = new JTable(detailModel);
        styleTable(detailTable);
        detailTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = {64, 42, 76, 46, 68, 64, 46, 54, 46, 70, 66, 66, 90, 74, 62, 82, 82, 320};
        for (int i = 0; i < widths.length; i++) {
            detailTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        JScrollPane scroll = new JScrollPane(detailTable);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        scroll.getHorizontalScrollBar().setUnitIncrement(18);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBackground(UiKit.BG);
        panel.setBorder(new EmptyBorder(12, 6, 10, 6));
        JLabel hint = UiKit.label("每行对应一个算法的一次访问。每一列时间相加等于“本次(ns)”；“判定依据”说明为什么选中/淘汰了该页。",
                Font.PLAIN, 12, UiKit.MUTED);
        panel.add(hint, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    private JComponent buildReportPanel() {
        summaryTable = new JTable(summaryModel);
        styleTable(summaryTable);
        summaryTable.setRowHeight(28);
        JScrollPane summaryScroll = new JScrollPane(summaryTable);
        summaryScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        summaryScroll.setPreferredSize(new Dimension(0, 172));

        chartPanel.setPreferredSize(new Dimension(0, 195));
        extensionContent.setLayout(new BorderLayout(0, 2));
        extensionContent.setBackground(UiKit.SURFACE);
        extensionScroll = new JScrollPane(extensionContent);
        extensionScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        extensionScroll.setPreferredSize(new Dimension(0, 195));
        extensionScroll.getVerticalScrollBar().setUnitIncrement(14);
        extensionScroll.setVisible(false);
        resultCards.setOpaque(false);
        resultCards.add(chartPanel, "chart");
        resultCards.add(extensionScroll, "extension");
        JPanel top = new JPanel(new BorderLayout(0, 8));
        top.setOpaque(false);
        top.setBorder(new EmptyBorder(12, 6, 0, 6));
        top.add(summaryScroll, BorderLayout.NORTH);
        top.add(resultCards, BorderLayout.CENTER);

        insightArea.setEditable(false);
        insightArea.setFont(UiKit.font(Font.PLAIN, 13));
        insightArea.setForeground(UiKit.INK);
        insightArea.setBackground(UiKit.SURFACE);
        insightArea.setLineWrap(true);
        insightArea.setWrapStyleWord(true);
        insightArea.setBorder(new EmptyBorder(12, 14, 12, 14));
        JScrollPane insightScroll = new JScrollPane(insightArea);
        insightScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, insightScroll);
        split.setBorder(null);
        split.setResizeWeight(0.72);
        split.setDividerSize(7);
        split.setBackground(UiKit.BG);
        return split;
    }

    private static void styleTable(JTable table) {
        table.setFont(UiKit.font(Font.PLAIN, 12));
        table.setForeground(UiKit.INK);
        table.setBackground(UiKit.SURFACE);
        table.setGridColor(new Color(232, 238, 246));
        table.setRowHeight(26);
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
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer();
        renderer.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultRenderer(Object.class, renderer);
    }

    private void styleControls() {
        Font small = UiKit.font(Font.PLAIN, 12);
        for (Component c : new Component[]{addressModeBox, framesSpinner, speedBox, memorySpinner,
                tlbSpinner, faultSpinner, noteField, clusterSizeSpinner, bulkMapSpinner}) {
            c.setFont(small);
        }
        addressModeBox.setForeground(UiKit.INK);
        speedBox.setForeground(UiKit.INK);
        framesSpinner.setPreferredSize(new Dimension(92, 28));
        memorySpinner.setPreferredSize(new Dimension(110, 28));
        tlbSpinner.setPreferredSize(new Dimension(110, 28));
        faultSpinner.setPreferredSize(new Dimension(110, 28));
        clusterSizeSpinner.setPreferredSize(new Dimension(92, 28));
        bulkMapSpinner.setPreferredSize(new Dimension(110, 28));
        sequenceArea.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER), new EmptyBorder(8, 9, 8, 9)));
        sequenceArea.setBackground(new Color(248, 250, 252));
    }

    private void wireActions() {
        startButton.addActionListener(e -> startExperiment());
        pauseButton.addActionListener(e -> pauseExperiment());
        resumeButton.addActionListener(e -> resumeExperiment());
        randomButton.addActionListener(e -> showRandomDialog());
        loadButton.addActionListener(e -> loadSequenceFromFile());
        exportButton.addActionListener(e -> exportCsv());
        clusterToggle.addActionListener(e -> {
            updateControlState();
            refreshClusterSweepComparison();
        });
        clusterAdaptiveBox.addActionListener(e -> {
            if (!running) {
                refreshClusterSweepComparison();
            }
        });
        clusterSizeSpinner.addChangeListener(e -> {
            if (!running && clusterToggle.isSelected()) {
                refreshClusterSweepComparison();
            }
        });
        bulkMapSpinner.addChangeListener(e -> {
            if (!running && clusterToggle.isSelected()) {
                refreshClusterSweepComparison();
            }
        });
    }

    private void startExperiment() {
        if (running) {
            return;
        }
        AddressMode mode = (AddressMode) addressModeBox.getSelectedItem();
        try {
            int bits = mode == null ? 16 : mode.bits();
            List<Integer> sequence = AddressUtils.parseSequence(sequenceArea.getText(), bits);
            int frames = ((Number) framesSpinner.getValue()).intValue();
            long memoryNs = ((Number) memorySpinner.getValue()).longValue();
            long tlbNs = ((Number) tlbSpinner.getValue()).longValue();
            long faultNs = ((Number) faultSpinner.getValue()).longValue();
            SpeedOption speed = (SpeedOption) speedBox.getSelectedItem();
            int delay = speed == null ? 260 : speed.delayMs();
            SimulationConfig config = new SimulationConfig(sequence, bits, frames, tlbCheckBox.isSelected(),
                    memoryNs, tlbNs, faultNs, delay);

            clearResultViews();
            lastConfig = config;
            lastBundles = List.of();
            progressBar.setMaximum(sequence.size());
            progressBar.setValue(0);
            progressLabel.setText("第 0 / " + sequence.size() + " 次访问");
            statusLabel.setText("正在启动 " + Policy.values().length + " 个算法线程…");
            running = true;
            paused = false;
            tabs.setSelectedIndex(0);
            SwingUtilities.invokeLater(this::scrollDashboardToTop);
            updateControlState();

            runner = new SimulationRunner(config, List.of(Policy.values()), new SimulationRunner.Listener() {
                @Override
                public void onStarted() {
                    SwingUtilities.invokeLater(() -> {
                        if (running) {
                            statusLabel.setText("运行中 · 5 个算法线程以同一步号并行推进");
                        }
                    });
                }

                @Override
                public void onTick(SimulationRunner.Tick tick) {
                    SwingUtilities.invokeLater(() -> applyTick(tick));
                }

                @Override
                public void onFinished(List<SimulationRunner.Bundle> bundles) {
                    SwingUtilities.invokeLater(() -> applyFinished(bundles));
                }

                @Override
                public void onError(Throwable error) {
                    SwingUtilities.invokeLater(() -> {
                        running = false;
                        paused = false;
                        error.printStackTrace();
                        updateControlState();
                        JOptionPane.showMessageDialog(PageLabFrame.this,
                                "实验运行异常：\n" + error, "运行异常", JOptionPane.ERROR_MESSAGE);
                    });
                }
            });
            runner.start();
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "输入有误", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void pauseExperiment() {
        if (runner != null && running && !paused) {
            runner.pause();
            paused = true;
            statusLabel.setText("已暂停：当前步完成后停住，点击“继续”恢复");
            for (AlgorithmCard card : cards.values()) {
                card.setState("已暂停");
            }
            updateControlState();
        }
    }

    private void resumeExperiment() {
        if (runner != null && running && paused) {
            runner.resume();
            paused = false;
            statusLabel.setText("运行中 · 5 个算法线程以同一步号并行推进");
            for (AlgorithmCard card : cards.values()) {
                card.setState("运行中");
            }
            updateControlState();
        }
    }

    private void applyTick(SimulationRunner.Tick tick) {
        if (!running) {
            return;
        }
        progressBar.setValue(tick.stepNumber());
        progressLabel.setText("第 " + tick.stepNumber() + " / " + tick.totalSteps() + " 次访问");
        for (int i = 0; i < tick.lastRecords().size(); i++) {
            StepRecord record = tick.lastRecords().get(i);
            PageSimulator.LiveView view = tick.liveViews().get(i);
            AlgorithmCard card = cards.get(record.policy());
            card.update(view, record, paused ? "已暂停" : "运行中");
            detailModel.addRow(detailRow(record));
        }
        int last = detailModel.getRowCount() - 1;
        if (last >= 0 && detailTable != null) {
            SwingUtilities.invokeLater(() -> detailTable.scrollRectToVisible(
                    detailTable.getCellRect(last, 0, true)));
        }
    }

    private Object[] detailRow(StepRecord r) {
        int bits = lastConfig == null ? 16 : lastConfig.addressBits();
        String tlb;
        if (!r.tlbEnabled()) {
            tlb = "关闭";
        } else {
            tlb = r.tlbHit() ? "命中" : "未命中";
        }
        return new Object[]{
                r.policy().displayName(),
                Integer.toString(r.stepIndex() + 1),
                AddressUtils.formatAddress(r.virtualAddress(), bits),
                "P" + r.pageNumber(),
                AddressUtils.formatShortHex(r.offset()),
                tlb,
                r.pageFault() ? "是" : "否",
                r.evictedPage() < 0 ? "—" : "P" + r.evictedPage(),
                "F" + r.frameIndex(),
                String.format(Locale.ROOT, "%04XH", r.physicalAddress()),
                Long.toString(r.tlbAccessNs()),
                Long.toString(r.pageTableAccessNs()),
                Long.toString(r.faultHandlingNs()),
                Long.toString(r.restartAccessNs()),
                Long.toString(r.dataAccessNs()),
                Long.toString(r.accessTimeNs()),
                Long.toString(r.cumulativeNs()),
                r.decisionReason()
        };
    }

    private void applyFinished(List<SimulationRunner.Bundle> bundles) {
        running = false;
        paused = false;
        renderFinalResult(bundles, false);
        try {
            ExperimentArchive archived = repository.save(noteField.getText(), lastConfig, bundles);
            if (historyPanel != null) {
                historyPanel.refresh();
            }
            statusLabel.setText("实验完成 · 已自动保存到历史实验（" + archived.id() + "）");
        } catch (Exception ex) {
            ex.printStackTrace();
            statusLabel.setText("实验完成 · 自动保存历史失败：" + ex.getMessage() + "（仍可导出 CSV）");
        }
    }

    /**
     * 把一次已完成（或从历史载入）的结果统一渲染到界面。
     * applyFinished 时明细已由逐 tick 累积；载入历史时需要 fillDetails=true 整体重建。
     */
    private void renderFinalResult(List<SimulationRunner.Bundle> bundles, boolean fillDetails) {
        lastBundles = List.copyOf(bundles);
        progressBar.setValue(progressBar.getMaximum());
        if (fillDetails) {
            detailModel.setRowCount(0);
            for (SimulationRunner.Bundle bundle : bundles) {
                for (StepRecord record : bundle.records()) {
                    detailModel.addRow(detailRow(record));
                }
            }
        }
        for (BundleView view : bundleViews()) {
            AlgorithmCard card = cards.get(view.summary().policy());
            if (view.bundle().records().isEmpty()) {
                continue;
            }
            StepRecord last = view.bundle().records().get(view.bundle().records().size() - 1);
            PageSimulator.LiveView live = new PageSimulator.LiveView(
                    last.policy(), toList(view.bundle().finalFrames()), view.summary().faults(),
                    view.summary().hits(), view.summary().tlbHits(), view.summary().tlbMisses(),
                    last.cumulativeNs());
            card.update(live, last, "已完成");
        }

        List<SimulationSummary> summaries = new ArrayList<>();
        for (SimulationRunner.Bundle bundle : bundles) {
            summaries.add(bundle.summary());
        }
        int optFaults = summaries.stream().filter(s -> s.policy() == Policy.OPT)
                .mapToInt(SimulationSummary::faults).findFirst().orElse(-1);
        summaryModel.setRowCount(0);
        for (SimulationSummary s : summaries) {
            String gap = s.policy() == Policy.OPT || optFaults < 0 ? "—"
                    : Integer.toString(s.faults() - optFaults);
            summaryModel.addRow(new Object[]{
                    s.policy().title(),
                    s.faults(),
                    String.format(Locale.ROOT, "%.1f%%", s.faultRate() * 100),
                    s.tlbEnabled() ? String.format(Locale.ROOT, "%.1f%%", s.tlbHitRate() * 100) : "关闭",
                    String.format(Locale.ROOT, "%,d", s.totalNs()),
                    s.formattedAverageNs(),
                    gap
            });
        }
        chartPanel.setData(summaries);
        insightArea.setText(AnalysisUtils.buildInsights(summaries, lastConfig));
        insightArea.setCaretPosition(0);
        refreshClusterSweepComparison();
        updateControlState();
        tabs.setSelectedIndex(2);
    }

    /**
     * V4 亮点开关：不新开窗口，而是用当前主实验的同一序列/帧数/时间参数，
     * 在结果区（对比与结论的图表位置）直接追加普通 LRU 与簇式 LRU 的对照。
     */
    private void legacyLruClusterRefresh() {
        if (extensionScroll == null) {
            return;
        }
        if (lastConfig == null || lastBundles.isEmpty() || !clusterToggle.isSelected()) {
            extensionScroll.setVisible(false);
            chartPanel.setVisible(true);
            resultCardLayout.show(resultCards, "chart");
            extensionModel.setRowCount(0);
            extensionContent.removeAll();
            extensionContent.revalidate();
            extensionContent.repaint();
            return;
        }
        int requestedB = ((Number) clusterSizeSpinner.getValue()).intValue();
        int b = Math.min(requestedB, lastConfig.frames());
        long bulkMapNs = ((Number) bulkMapSpinner.getValue()).longValue();
        List<ClusterRow> rows = new ArrayList<>();
        String inputNote = "";
        try {
            ClusterSimulator.Result base1 = runCluster(lastConfig, bulkMapNs, 1, false);
            rows.add(new ClusterRow("普通LRU（B=1，逐页基准）", base1));
            if (b > 1) {
                ClusterSimulator.Result stat = runCluster(lastConfig, bulkMapNs, b, false);
                rows.add(new ClusterRow("簇式LRU（静态 B=" + b + "）", stat));
                if (clusterAdaptiveBox.isSelected()) {
                    ClusterSimulator.Result adaptive = runCluster(lastConfig, bulkMapNs, b, true);
                    rows.add(new ClusterRow("簇式LRU（自适应 maxB=" + b + "）", adaptive));
                }
            }
            if (requestedB > lastConfig.frames()) {
                inputNote = "（输入B=" + requestedB + "超过帧数，按B=" + b + "运行）";
            }
        } catch (RuntimeException ex) {
            extensionContent.removeAll();
            JLabel err = new JLabel("簇式缺页对照计算失败：" + ex.getMessage());
            err.setForeground(Color.RED.darker());
            extensionContent.add(err);
            extensionScroll.setViewportView(extensionContent);
            extensionScroll.setVisible(true);
            chartPanel.setVisible(false);
            resultCardLayout.show(resultCards, "extension");
            extensionContent.revalidate();
            extensionContent.repaint();
            return;
        }
        extensionModel.setRowCount(0);
        for (ClusterRow row : rows) {
            ClusterSimulator.Result r = row.result();
            double use = r.prefetchUseRate();
            extensionModel.addRow(new Object[]{
                    row.label(), r.faultEvents(), r.pagesInstalled(),
                    String.format(Locale.ROOT, "%,d", r.totalNs()),
                    String.format(Locale.ROOT, "%.2f", r.averageNs()),
                    Double.isNaN(use) ? "—" : String.format(Locale.ROOT, "%.1f%%", use * 100),
                    r.prefetchedWasted(),
                    lastConfig.tlbEnabled() ? String.format(Locale.ROOT, "%.1f%%", r.tlbHitRate() * 100) : "关闭"
            });
        }
        ClusterSimulator.Result base = rows.get(0).result();
        ClusterSimulator.Result maxStatic = rows.stream()
                .filter(row -> row.label().contains("静态") || row.label().contains("自适应"))
                .reduce((a, c) -> c).map(ClusterRow::result).orElse(base);
        String useful = Double.isNaN(maxStatic.prefetchUseRate()) ? "—"
                : String.format(Locale.ROOT, "%.1f%%", maxStatic.prefetchUseRate() * 100);
        StringBuilder note = new StringBuilder();
        note.append("V4 亮点对照 · 当前主实验配置（同一序列/帧数/TLB/时间参数）");
        if (!inputNote.isEmpty()) note.append(inputNote);
        note.append("\n普通LRU B=1：缺页中断 ").append(base.faultEvents()).append(" 次，装入 ")
                .append(base.pagesInstalled()).append(" 页，总耗时 ")
                .append(String.format(Locale.ROOT, "%,d", base.totalNs())).append("ns，平均 ")
                .append(String.format(Locale.ROOT, "%.2f", base.averageNs())).append("ns/次。\n");
        note.append("簇式LRU maxB=").append(b).append("：缺页中断 ").append(maxStatic.faultEvents())
                .append(" 次，装入 ").append(maxStatic.pagesInstalled()).append(" 页，总耗时 ")
                .append(String.format(Locale.ROOT, "%,d", maxStatic.totalNs())).append("ns，平均 ")
                .append(String.format(Locale.ROOT, "%.2f", maxStatic.averageNs()))
                .append("ns/次；预取有用率 ").append(useful).append("，浪费 ")
                .append(maxStatic.prefetchedWasted()).append(" 页。\n")
                .append("口径：一次缺页只付一次 ").append(lastConfig.faultNs()).append("ns；每多装1页加 bulkMapNs=")
                .append(bulkMapNs).append("ns（扩展实验假设，不是题目常数）。TLB只填当前访问页；")
                .append("被预取邻居首次访问是TLB未命中但页在主存的210ns，不是缺页，也不是110ns。")
                .append("若预取有用率低/浪费页多，说明该负载空间局部性不足，应回退B=1或检查bulkMapNs敏感性。");
        extensionNote.setText(note.toString());
        extensionNote.setEditable(false);
        extensionNote.setFont(UiKit.font(Font.PLAIN, 12));
        extensionNote.setForeground(UiKit.INK);
        extensionNote.setBackground(UiKit.SURFACE);
        extensionNote.setLineWrap(true);
        extensionNote.setWrapStyleWord(true);
        extensionNote.setRows(3);
        extensionNote.setBorder(new EmptyBorder(2, 8, 5, 8));

        extensionContent.removeAll();
        JLabel title = UiKit.label("V4 亮点扩展对照 · 簇式缺页/批量映射", Font.BOLD, 14, UiKit.INK);
        title.setBorder(new EmptyBorder(7, 8, 4, 8));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        extensionContent.add(title, BorderLayout.NORTH);
        extensionTable = new JTable(extensionModel);
        styleTable(extensionTable);
        extensionTable.setRowHeight(24);
        extensionTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        extensionTable.setFillsViewportHeight(false);
        int[] preferredWidths = {260, 75, 75, 105, 100, 95, 80, 100};
        for (int i = 0; i < preferredWidths.length && i < extensionTable.getColumnCount(); i++) {
            extensionTable.getColumnModel().getColumn(i).setPreferredWidth(preferredWidths[i]);
        }
        JScrollPane tableScroll = new JScrollPane(extensionTable);
        tableScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        int tableHeight = 30 + rows.size() * 24 + 4;
        tableScroll.setPreferredSize(new Dimension(0, tableHeight));
        extensionContent.add(tableScroll, BorderLayout.CENTER);
        extensionContent.add(extensionNote, BorderLayout.SOUTH);
        extensionScroll.setViewportView(extensionContent);
        extensionScroll.setVisible(true);
        chartPanel.setVisible(false);
        resultCardLayout.show(resultCards, "extension");
        extensionScroll.getVerticalScrollBar().setValue(0);
        extensionContent.revalidate();
        extensionContent.repaint();
        SwingUtilities.invokeLater(() -> extensionScroll.getVerticalScrollBar().setValue(0));
    }

    /**
     * V4 全算法自动扫描：开关打开后，对 FIFO/LRU/LFU/OPT/CLOCK 都扫描 B=1..Bmax，
     * 在“对比与结论”内嵌的表中展示每种算法各B的缺页中断，并自动标记缺页中断最少的B*。
     */
    private void refreshClusterSweepComparison() {
        if (extensionScroll == null) {
            return;
        }
        if (lastConfig == null || lastBundles.isEmpty() || !clusterToggle.isSelected()) {
            extensionScroll.setVisible(false);
            chartPanel.setVisible(true);
            resultCardLayout.show(resultCards, "chart");
            extensionModel.setRowCount(0);
            extensionContent.removeAll();
            extensionContent.revalidate();
            extensionContent.repaint();
            return;
        }
        int requestedMax = ((Number) clusterSizeSpinner.getValue()).intValue();
        int maxB = Math.min(requestedMax, lastConfig.frames());
        long bulkMapNs = ((Number) bulkMapSpinner.getValue()).longValue();
        boolean includeAdaptive = clusterAdaptiveBox.isSelected();
        try {
            ClusterSweep.Sweep sweep = ClusterSweep.run(lastConfig, bulkMapNs, maxB, includeAdaptive);
            List<String> columns = new ArrayList<>();
            columns.add("算法");
            for (int b = 1; b <= maxB; b++) {
                columns.add("B=" + b + "缺页");
            }
            if (includeAdaptive) {
                columns.add("自适应缺页");
            }
            columns.add("最少缺页");
            columns.add("最优B*");
            columns.add("B=1总耗时");
            columns.add("最优总耗时");
            columns.add("最优预取有用率");
            columns.add("最优浪费页");
            DefaultTableModel model = new DefaultTableModel(columns.toArray(), 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }
            };
            for (ClusterSweep.PolicyScan scan : sweep.policies()) {
                List<Object> row = new ArrayList<>();
                row.add(scan.policy().title());
                for (ClusterSimulator.Result r : scan.staticResults()) {
                    row.add(r.faultEvents());
                }
                if (includeAdaptive) {
                    row.add(scan.adaptiveResult().faultEvents());
                }
                row.add(scan.bestResult().faultEvents());
                row.add("B=" + scan.bestB());
                row.add(String.format(Locale.ROOT, "%,d", scan.baseline().totalNs()));
                row.add(String.format(Locale.ROOT, "%,d", scan.bestResult().totalNs()));
                double useful = scan.bestResult().prefetchUseRate();
                row.add(Double.isNaN(useful) ? "—" : String.format(Locale.ROOT, "%.1f%%", useful * 100));
                row.add(scan.bestResult().prefetchedWasted());
                model.addRow(row.toArray());
            }
            extensionTable = new JTable(model);
            styleTable(extensionTable);
            extensionTable.setRowHeight(24);
            extensionTable.setFillsViewportHeight(false);
            extensionTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            extensionTable.getColumnModel().getColumn(0).setPreferredWidth(150);
            int col = 1;
            for (int b = 1; b <= maxB; b++) {
                extensionTable.getColumnModel().getColumn(col++).setPreferredWidth(62);
            }
            if (includeAdaptive) {
                extensionTable.getColumnModel().getColumn(col++).setPreferredWidth(82);
            }
            int[] tailWidths = {70, 66, 96, 96, 104, 88};
            for (int w : tailWidths) {
                extensionTable.getColumnModel().getColumn(col++).setPreferredWidth(w);
            }
            JScrollPane tableScroll = new JScrollPane(extensionTable);
            tableScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
            tableScroll.getHorizontalScrollBar().setUnitIncrement(16);
            int tableHeight = 30 + sweep.policies().size() * 24 + 4;
            tableScroll.setPreferredSize(new Dimension(0, tableHeight));

            StringBuilder note = new StringBuilder();
            note.append("V4 五算法全扫描 · 打开当前主实验配置（序列/帧数/TLB/时间参数）");
            if (requestedMax > lastConfig.frames()) {
                note.append("；请求Bmax=").append(requestedMax).append("超过帧数，按Bmax=").append(maxB).append("扫描");
            }
            note.append("\n自动检测规则：每种算法在静态 B=1..").append(maxB)
                    .append(" 中取“缺页中断次数最少”的B为最优B*；并列时取较小的B（更保守、少预取）。这是缺页中断最少，不是总EAT最少。\n");
            for (ClusterSweep.PolicyScan scan : sweep.policies()) {
                note.append(scan.policy().name()).append("：最优B*=").append(scan.bestB())
                        .append("，缺页中断 ").append(scan.baseline().faultEvents()).append("→")
                        .append(scan.bestResult().faultEvents()).append("；");
                if (includeAdaptive) {
                    note.append("自适应缺页=").append(scan.adaptiveResult().faultEvents()).append("；");
                }
                note.append("B*总耗时=").append(String.format(Locale.ROOT, "%,d", scan.bestResult().totalNs()))
                        .append("ns。\n");
            }
            note.append("口径：一次缺页只付一次 ").append(lastConfig.faultNs())
                    .append("ns；每多装1页加 bulkMapNs=").append(bulkMapNs)
                    .append("ns（扩展实验假设）。TLB只填当前访问页，预取邻居首次访问是TLB miss但页在主存的210ns。")
                    .append("最优B取决于负载局部性和bulkMapNs；随机/无局部性时最优可能是B=1（不预取），预取浪费/污染大；")
                    .append("“缺页中断最少”可能不等于总EAT最小，报告应同时看总耗时、预取有用率、浪费页。")
                    .append("\nOPT（Belady）是带未来信息的离线理论参照，不是可实现算法；经典逐页中它最少缺页是正常结论。")
                    .append("簇式预取会改变缺页/预取状态，OPT不保证严格全局最优：100种子×3负载×B=1..10的3000组里，")
                    .append("它2997组并列最少，顺序扫描B=6/8有3组LFU少1次缺页。");
            extensionNote.setText(note.toString());
            extensionNote.setEditable(false);
            extensionNote.setFont(UiKit.font(Font.PLAIN, 12));
            extensionNote.setForeground(UiKit.INK);
            extensionNote.setBackground(UiKit.SURFACE);
            extensionNote.setLineWrap(true);
            extensionNote.setWrapStyleWord(true);
            extensionNote.setRows(4);
            extensionNote.setBorder(new EmptyBorder(2, 8, 5, 8));

            extensionContent.removeAll();
            extensionContent.setLayout(new BorderLayout(0, 2));
            JLabel title = UiKit.label("V4 亮点扩展对照 · 五种算法全扫描 + 自动检测缺页最少的簇大小 B*",
                    Font.BOLD, 13, UiKit.INK);
            title.setBorder(new EmptyBorder(6, 8, 3, 8));
            extensionContent.add(title, BorderLayout.NORTH);
            extensionContent.add(tableScroll, BorderLayout.CENTER);
            extensionContent.add(extensionNote, BorderLayout.SOUTH);
            extensionScroll.setViewportView(extensionContent);
            extensionScroll.setVisible(true);
            chartPanel.setVisible(false);
            resultCardLayout.show(resultCards, "extension");
            extensionScroll.getVerticalScrollBar().setValue(0);
            extensionContent.revalidate();
            extensionContent.repaint();
            SwingUtilities.invokeLater(() -> extensionScroll.getVerticalScrollBar().setValue(0));
        } catch (RuntimeException ex) {
            ex.printStackTrace();
            extensionContent.removeAll();
            extensionContent.setLayout(new BorderLayout());
            JLabel err = new JLabel("V4 五算法簇大小扫描失败：" + ex.getMessage());
            err.setForeground(Color.RED.darker());
            err.setBorder(new EmptyBorder(10, 10, 10, 10));
            extensionContent.add(err, BorderLayout.CENTER);
            extensionScroll.setViewportView(extensionContent);
            extensionScroll.setVisible(true);
            chartPanel.setVisible(false);
            resultCardLayout.show(resultCards, "extension");
            extensionContent.revalidate();
            extensionContent.repaint();
        }
    }

    private static ClusterSimulator.Result runCluster(SimulationConfig config, long bulkMapNs, int b, boolean adaptive) {
        ClusterConfig cc = new ClusterConfig(config.sequence(), config.addressBits(), config.frames(),
                config.tlbEnabled(), config.memoryNs(), config.tlbNs(), config.faultNs(),
                bulkMapNs, b, adaptive);
        return new ClusterSimulator(cc).run();
    }

    private record ClusterRow(String label, ClusterSimulator.Result result) {
    }

    private void openArchive(ExperimentArchive archive) {
        if (running) {
            JOptionPane.showMessageDialog(this, "正在运行实验，请稍后或等待完成。", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        applyArchiveToControls(archive);
        clearResultViews();
        lastConfig = archive.config();
        lastBundles = List.of();
        int n = archive.config().sequence().size();
        progressBar.setMaximum(n);
        progressBar.setValue(n);
        progressLabel.setText("第 " + n + " / " + n + " 次访问（历史档案）");
        renderFinalResult(archive.bundles(), true);
        statusLabel.setText("已载入历史实验 " + archive.id() + " · 可查看或重放");
    }

    private void replayArchive(ExperimentArchive archive) {
        if (running) {
            JOptionPane.showMessageDialog(this, "正在运行实验，请稍后或等待完成。", "提示",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        applyArchiveToControls(archive);
        if (archive.note() != null && !archive.note().isBlank()) {
            noteField.setText(archive.note());
        }
        startExperiment();
    }

    private void applyArchiveToControls(ExperimentArchive archive) {
        SimulationConfig c = archive.config();
        addressModeBox.setSelectedIndex(c.addressBits() == 20 ? 1 : 0);
        sequenceArea.setText(formatForEditor(c.sequence(), c.addressBits()));
        sequenceArea.setCaretPosition(0);
        framesSpinner.setValue(c.frames());
        tlbCheckBox.setSelected(c.tlbEnabled());
        memorySpinner.setValue(Math.toIntExact(Math.min(100000, c.memoryNs())));
        tlbSpinner.setValue(Math.toIntExact(Math.min(100000, c.tlbNs())));
        faultSpinner.setValue(Math.toIntExact(Math.min(1000000, c.faultNs())));
        noteField.setText(archive.note() == null ? "" : archive.note());
        int selectedSpeed = 3;
        for (int i = 0; i < speedBox.getItemCount(); i++) {
            SpeedOption option = speedBox.getItemAt(i);
            if (option.delayMs() == c.stepDelayMs()) {
                selectedSpeed = i;
                break;
            }
        }
        speedBox.setSelectedIndex(selectedSpeed);
    }

    private record BundleView(SimulationRunner.Bundle bundle, SimulationSummary summary) {
    }

    private List<BundleView> bundleViews() {
        List<BundleView> views = new ArrayList<>();
        for (SimulationRunner.Bundle bundle : lastBundles) {
            views.add(new BundleView(bundle, bundle.summary()));
        }
        return views;
    }

    private static List<Integer> toList(int[] values) {
        List<Integer> list = new ArrayList<>(values.length);
        for (int value : values) {
            list.add(value);
        }
        return list;
    }

    private void clearResultViews() {
        detailModel.setRowCount(0);
        summaryModel.setRowCount(0);
        chartPanel.setData(List.of());
        insightArea.setText("运行完成后生成自动结论。\n\n"
                + "实验同时运行 FIFO、LRU、LFU、OPT 和 CLOCK 五个线程；\n"
                + "在左侧可以修改地址序列、驻留帧数、TLB 开关、时间参数和播放速度。");
        int capacity = ((Number) framesSpinner.getValue()).intValue();
        for (AlgorithmCard card : cards.values()) {
            card.reset(capacity);
        }
        infoCard.refresh(memorySpinner, tlbSpinner, faultSpinner);
        extensionModel.setRowCount(0);
        extensionContent.removeAll();
        extensionContent.revalidate();
        extensionContent.repaint();
        if (extensionScroll != null) {
            extensionScroll.setVisible(false);
        }
        chartPanel.setVisible(true);
        resultCardLayout.show(resultCards, "chart");
    }

    private void updateControlState() {
        startButton.setEnabled(!running);
        pauseButton.setEnabled(running && !paused);
        resumeButton.setEnabled(running && paused);
        exportButton.setEnabled(!running && !lastBundles.isEmpty());
        randomButton.setEnabled(!running);
        loadButton.setEnabled(!running);
        addressModeBox.setEnabled(!running);
        framesSpinner.setEnabled(!running);
        tlbCheckBox.setEnabled(!running);
        memorySpinner.setEnabled(!running);
        tlbSpinner.setEnabled(!running);
        faultSpinner.setEnabled(!running);
        speedBox.setEnabled(!running);
        sequenceArea.setEditable(!running);
        clusterToggle.setEnabled(!running);
        clusterSizeSpinner.setEnabled(!running && clusterToggle.isSelected());
        bulkMapSpinner.setEnabled(!running && clusterToggle.isSelected());
        clusterAdaptiveBox.setEnabled(!running && clusterToggle.isSelected());
        for (Component c : new Component[]{startButton, pauseButton, resumeButton, exportButton,
                randomButton, loadButton, addressModeBox, framesSpinner, tlbCheckBox, memorySpinner,
                tlbSpinner, faultSpinner, speedBox, clusterToggle, clusterSizeSpinner,
                bulkMapSpinner, clusterAdaptiveBox}) {
            c.repaint();
        }
    }

    private void showRandomDialog() {
        AddressMode mode = (AddressMode) addressModeBox.getSelectedItem();
        int bits = mode == null ? 16 : mode.bits();
        int maxAllowed = bits == 16 ? 0xFFFF : 0xFFFFF;
        int defaultMax = bits == 16 ? 0x7FFF : 0x1FFFF;

        JDialog dialog = new JDialog(this, "生成随机访问序列", true);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(UiKit.SURFACE);
        content.setBorder(new EmptyBorder(18, 18, 14, 18));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(6, 6, 6, 6);
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.gridx = 0;
        gc.gridy = 0;
        gc.weightx = 0;

        JLabel intro = new JLabel("<html>可复现的随机序列生成器。地址值均为 0 到最大地址之间的十六进制数；"
                + "工作集模式会在一段时间内集中访问少数页面，用于观察 LRU 与 FIFO 的差异。</html>");
        intro.setFont(UiKit.font(Font.PLAIN, 12));
        intro.setForeground(UiKit.MUTED);
        gc.gridwidth = 2;
        gc.weightx = 1;
        gc.insets = new Insets(0, 6, 12, 6);
        content.add(intro, gc);

        gc.insets = new Insets(6, 6, 6, 6);
        gc.gridwidth = 1;
        gc.weightx = 0;
        JSpinner count = new JSpinner(new SpinnerNumberModel(24, 1, 500, 1));
        JSpinner maxAddr = new JSpinner(new SpinnerNumberModel(defaultMax, 0, maxAllowed, 1024));
        JComboBox<WorkloadGenerator.Mode> modeBox = new JComboBox<>(WorkloadGenerator.Mode.values());
        JTextField seed = new JTextField("20261226", 12);
        JSpinner offset = new JSpinner(new SpinnerNumberModel(0, 0, 0, 1));
        offset.setVisible(false);
        for (JSpinner sp : new JSpinner[]{count, maxAddr}) {
            sp.setFont(UiKit.font(Font.PLAIN, 13));
        }
        modeBox.setFont(UiKit.font(Font.PLAIN, 13));
        seed.setFont(UiKit.font(Font.PLAIN, 13));

        gc.gridx = 0;
        gc.gridy = 1;
        content.add(UiKit.label("访问次数", Font.PLAIN, 13, UiKit.INK), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        content.add(count, gc);
        gc.gridx = 0;
        gc.gridy = 2;
        gc.weightx = 0;
        content.add(UiKit.label("最大地址（十进制）", Font.PLAIN, 13, UiKit.INK), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        content.add(maxAddr, gc);
        gc.gridx = 0;
        gc.gridy = 3;
        gc.weightx = 0;
        content.add(UiKit.label("工作负载类型", Font.PLAIN, 13, UiKit.INK), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        content.add(modeBox, gc);
        gc.gridx = 0;
        gc.gridy = 4;
        gc.weightx = 0;
        content.add(UiKit.label("随机种子", Font.PLAIN, 13, UiKit.INK), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        content.add(seed, gc);

        gc.gridx = 0;
        gc.gridy = 5;
        gc.gridwidth = 2;
        gc.weightx = 1;
        gc.insets = new Insets(14, 6, 2, 6);
        JPanel buttons = new JPanel(new GridLayout(1, 2, 8, 0));
        buttons.setOpaque(false);
        UiKit.RoundedButton cancel = new UiKit.RoundedButton("取消", new Color(241, 245, 249), UiKit.INK);
        UiKit.RoundedButton make = new UiKit.RoundedButton("生成并填入", UiKit.PRIMARY, Color.WHITE);
        buttons.add(cancel);
        buttons.add(make);
        content.add(buttons, gc);
        cancel.addActionListener(e -> dialog.dispose());
        make.addActionListener(e -> {
            try {
                long seedValue = Long.parseLong(seed.getText().trim());
                int maxAddress = ((Number) maxAddr.getValue()).intValue();
                List<Integer> generated = WorkloadGenerator.generate(((Number) count.getValue()).intValue(),
                        maxAddress, (WorkloadGenerator.Mode) modeBox.getSelectedItem(), seedValue);
                sequenceArea.setText(formatForEditor(generated, bits));
                sequenceArea.setCaretPosition(0);
                dialog.dispose();
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(dialog, "随机种子应为十进制整数。", "输入有误",
                        JOptionPane.WARNING_MESSAGE);
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(dialog, ex.getMessage(), "无法生成", JOptionPane.WARNING_MESSAGE);
            }
        });
        dialog.setContentPane(content);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(480, dialog.getPreferredSize().height + 20));
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void loadSequenceFromFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择访问序列文本文件");
        chooser.setFileFilter(new FileNameExtensionFilter("文本/CSV 文件 (*.txt, *.csv)", "txt", "csv"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            String text = Files.readString(chooser.getSelectedFile().toPath(), StandardCharsets.UTF_8);
            List<Integer> parsed = AddressUtils.parseSequence(text,
                    addressModeBox.getSelectedIndex() == 0 ? 16 : 20);
            sequenceArea.setText(formatForEditor(parsed,
                    addressModeBox.getSelectedIndex() == 0 ? 16 : 20));
            sequenceArea.setCaretPosition(0);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "读取文件失败：" + ex.getMessage(), "文件错误",
                    JOptionPane.ERROR_MESSAGE);
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, "文件中的序列无法解析：\n" + ex.getMessage(), "地址格式错误",
                    JOptionPane.WARNING_MESSAGE);
        }
    }

    private void exportCsv() {
        if (lastBundles.isEmpty() || lastConfig == null) {
            JOptionPane.showMessageDialog(this, "请先完成一次实验，再保存实验记录。", "尚无结果",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("保存实验记录 CSV");
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        chooser.setSelectedFile(new java.io.File("页序实验_" + stamp + ".csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path path = chooser.getSelectedFile().toPath();
        if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            path = path.resolveSibling(path.getFileName() + ".csv");
        }
        try {
            ExperimentStore.exportCsv(path, lastConfig, lastBundles);
            JOptionPane.showMessageDialog(this,
                    "实验档案已保存：\n" + path.toAbsolutePath() + "\n\n包含配置、算法汇总和全部逐次访问明细。",
                    "保存成功", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage(), "文件错误",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private JLabel sectionTitle(String text) {
        JLabel label = UiKit.label(text, Font.BOLD, 15, UiKit.INK);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private static String formatForEditor(List<Integer> sequence, int bits) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sequence.size(); i++) {
            if (i > 0) {
                sb.append((i % 4 == 0) ? ",\n" : ", ");
            }
            sb.append(AddressUtils.formatAddress(sequence.get(i), bits));
        }
        return sb.toString();
    }

    private JLabel rowLabel(String text) {
        JLabel label = UiKit.label(text, Font.PLAIN, 12, UiKit.MUTED);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private Component vertical(int height) {
        return Box.createVerticalStrut(height);
    }

    private void addRow(JPanel parent, String label, Component component) {
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        JLabel l = UiKit.label(label, Font.PLAIN, 12, UiKit.MUTED);
        l.setPreferredSize(new Dimension(102, 28));
        row.add(l, BorderLayout.WEST);
        row.add(component, BorderLayout.CENTER);
        parent.add(row);
        parent.add(vertical(7));
    }

    private record AddressMode(int bits, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record SpeedOption(String label, int delayMs) {
        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * 实时算法卡片：显示驻留帧、缺页次数、TLB 状态和累计时间。
     */
    private static final class AlgorithmCard extends UiKit.RoundedPanel {
        private final Policy policy;
        private final Color accent;
        private final JLabel badge = new JLabel();
        private final JLabel stateLabel = new JLabel("待运行");
        private final JPanel framePanel = new JPanel(new GridLayout(1, 0, 5, 0));
        private final JLabel faults = new JLabel("—");
        private final JLabel tlb = new JLabel("—");
        private final JLabel total = new JLabel("—");
        private final JLabel average = new JLabel("—");
        private final List<JLabel> frameTiles = new ArrayList<>();
        private final JLabel subtitle = new JLabel();

        AlgorithmCard(Policy policy) {
            super(new BorderLayout(0, 8), new Color(253, 254, 255), 18, UiKit.BORDER);
            this.policy = policy;
            this.accent = UiKit.policyColor(policy);
            setBorder(new EmptyBorder(13, 15, 10, 15));
            setPreferredSize(new Dimension(470, 202));

            JPanel head = new JPanel(new BorderLayout());
            head.setOpaque(false);
            JPanel titleBox = new JPanel();
            titleBox.setOpaque(false);
            titleBox.setLayout(new BoxLayout(titleBox, BoxLayout.Y_AXIS));
            JLabel name = UiKit.label(policy.title(), Font.BOLD, 18, accent);
            subtitle.setText(policy.description());
            subtitle.setFont(UiKit.font(Font.PLAIN, 11));
            subtitle.setForeground(UiKit.MUTED);
            titleBox.add(name);
            titleBox.add(subtitle);
            head.add(titleBox, BorderLayout.CENTER);

            stateLabel.setFont(UiKit.font(Font.BOLD, 11));
            stateLabel.setHorizontalAlignment(SwingConstants.RIGHT);
            stateLabel.setBorder(new EmptyBorder(3, 8, 3, 0));
            head.add(stateLabel, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);

            framePanel.setOpaque(false);
            framePanel.setPreferredSize(new Dimension(0, 52));
            add(framePanel, BorderLayout.CENTER);

            JPanel stats = new JPanel(new GridLayout(1, 4, 4, 0));
            stats.setOpaque(false);
            stats.add(stat("缺页次数", faults, UiKit.BAD));
            stats.add(stat("TLB 命中", tlb, UiKit.GOOD));
            stats.add(stat("累计耗时(ns)", total, UiKit.INK));
            stats.add(stat("平均(ns/次)", average, UiKit.INK));
            add(stats, BorderLayout.SOUTH);
            reset(3);
        }

        private JPanel stat(String caption, JLabel value, Color color) {
            JPanel p = new JPanel();
            p.setOpaque(false);
            p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
            JLabel cap = UiKit.label(caption, Font.PLAIN, 10, UiKit.MUTED);
            value.setFont(UiKit.font(Font.BOLD, 15));
            value.setForeground(color);
            cap.setAlignmentX(Component.CENTER_ALIGNMENT);
            value.setAlignmentX(Component.CENTER_ALIGNMENT);
            p.add(cap);
            p.add(value);
            return p;
        }

        void reset(int capacity) {
            faults.setText("—");
            tlb.setText("—");
            total.setText("—");
            average.setText("—");
            stateLabel.setText("待运行");
            stateLabel.setForeground(UiKit.MUTED);
            framePanel.removeAll();
            frameTiles.clear();
            framesSpinnerCapacity = capacity;
            for (int i = 0; i < capacity; i++) {
                framePanel.add(emptyTile(i));
            }
            framePanel.revalidate();
            framePanel.repaint();
        }

        // 初始占位帧数；每次开始实验时按左侧帧数重置。
        private int framesSpinnerCapacity = 3;

        void setState(String state) {
            stateLabel.setText(state);
            stateLabel.setForeground(switch (state) {
                case "运行中" -> UiKit.PRIMARY;
                case "已暂停" -> UiKit.WARN;
                case "已完成" -> UiKit.GOOD;
                default -> UiKit.MUTED;
            });
        }

        void update(PageSimulator.LiveView view, StepRecord record, String state) {
            if (view == null) {
                return;
            }
            framesSpinnerCapacity = view.frames().size();
            faults.setText(Integer.toString(view.faults()));
            int eligible = view.faults() + view.hits();
            if (record != null && !record.tlbEnabled()) {
                tlb.setText("关闭");
            } else if (eligible == 0) {
                tlb.setText("—");
            } else {
                tlb.setText(String.format(Locale.ROOT, "%.0f%%", view.tlbHits() * 100.0 / eligible));
            }
            total.setText(String.format(Locale.ROOT, "%,d", view.cumulativeNs()));
            if (eligible == 0) {
                average.setText("—");
            } else {
                average.setText(String.format(Locale.ROOT, "%.1f", view.cumulativeNs() * 1.0 / eligible));
            }
            framePanel.removeAll();
            for (int i = 0; i < view.frames().size(); i++) {
                int page = view.frames().get(i);
                boolean justLoaded = record != null && record.pageFault() && record.frameIndex() == i;
                framePanel.add(frameTile(i, page, justLoaded));
            }
            framePanel.revalidate();
            framePanel.repaint();
            setState(state);
        }

        private JLabel emptyTile(int frame) {
            JLabel tile = new JLabel("<html><center><font color='#94A3B8' size='4'><b>—</b></font><br>"
                    + "<font color='#94A3B8' size='2'>帧 F" + frame + "</font></center></html>", SwingConstants.CENTER);
            tile.setOpaque(true);
            tile.setBackground(new Color(248, 250, 252));
            tile.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(226, 232, 240)), new EmptyBorder(3, 2, 3, 2)));
            return tile;
        }

        private JLabel frameTile(int frame, int page, boolean justLoaded) {
            if (page < 0) {
                return emptyTile(frame);
            }
            String pageColor = justLoaded ? "#C2410C" : "#1D4ED8";
            String background = justLoaded ? "#FFF7ED" : "#EFF6FF";
            String border = justLoaded ? "#FDBA74" : "#BFDBFE";
            JLabel tile = new JLabel("<html><center><font color='" + pageColor + "' size='4'><b>P" + page
                    + "</b></font><br><font color='#64748B' size='2'>帧 F" + frame + "</font></center></html>",
                    SwingConstants.CENTER);
            tile.setOpaque(true);
            tile.setBackground(Color.decode(background));
            tile.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Color.decode(border)), new EmptyBorder(3, 2, 3, 2)));
            return tile;
        }
    }

    /**
     * 最后一格：动态显示当前输入下的时间公式，帮助理解“时间账本”。
     */
    private static final class InfoCard extends UiKit.RoundedPanel {
        private final JTextArea text = new JTextArea();

        InfoCard() {
            super(new BorderLayout(), new Color(248, 250, 252), 18, UiKit.BORDER);
            setBorder(new EmptyBorder(14, 17, 12, 17));
            setPreferredSize(new Dimension(470, 202));
            JLabel title = UiKit.label("时间账本 · 公式随参数变化", Font.BOLD, 15, UiKit.INK);
            add(title, BorderLayout.NORTH);
            text.setEditable(false);
            text.setOpaque(false);
            text.setFont(UiKit.font(Font.PLAIN, 12));
            text.setForeground(UiKit.MUTED);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setBorder(new EmptyBorder(7, 0, 0, 0));
            add(text, BorderLayout.CENTER);
            refresh(null, null, null);
        }

        void refresh(JSpinner memory, JSpinner tlb, JSpinner fault) {
            long m = value(memory, 100);
            long t = value(tlb, 10);
            long f = value(fault, 2000);
            text.setText("页号 = 地址 >>> 10    偏移 = 地址 & 0x3FF\n\n"
                    + "TLB 命中 = TLB(" + t + ") + 数据(" + m + ") = " + (t + m) + " ns\n"
                    + "TLB 未命中但页在 = TLB(" + t + ") + 页表(" + m + ") + 数据(" + m + ") = "
                    + (t + 2 * m) + " ns\n"
                    + "缺页并重执行 = TLB(" + t + ") + 页表(" + m + ") + 缺页(" + f + ") + 重执行TLB("
                    + t + ") + 数据(" + m + ") = " + (2 * t + 2 * m + f) + " ns\n\n"
                    + "关闭 TLB 时不发生 TLB 访问，原 TLB 操作变为页表访问。");
        }

        private static long value(JSpinner spinner, long fallback) {
            return spinner == null ? fallback : ((Number) spinner.getValue()).longValue();
        }
    }

    /**
     * GridLayout 放在 JScrollPane 中时，默认会按卡片首选宽度撑出横向滚动。
     * 让内容宽度跟随视口，才能在小尺寸的教师机/笔记本屏幕上完整显示两列卡片；
     * 高度仍可滚动。
     */
    private static final class ScrollablePanel extends JPanel implements Scrollable {
        ScrollablePanel() {
            this(null);
        }

        ScrollablePanel(java.awt.LayoutManager layout) {
            super(layout);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return 18;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return 120;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /**
     * 汇总页的简单柱状图：按算法显示总访问时间。
     */
    private static final class BarChartPanel extends JPanel {
        private List<SimulationSummary> data = List.of();

        BarChartPanel() {
            setOpaque(true);
            setBackground(UiKit.SURFACE);
            setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        }

        void setData(List<SimulationSummary> data) {
            this.data = List.copyOf(data);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(UiKit.font(Font.BOLD, 13));
            g2.setColor(UiKit.INK);
            g2.drawString("总访问时间对比（ns，越短越好）", 16, 24);
            if (data.isEmpty()) {
                g2.setFont(UiKit.font(Font.PLAIN, 12));
                g2.setColor(UiKit.MUTED);
                g2.drawString("运行实验后显示柱状图。", 16, 58);
                g2.dispose();
                return;
            }
            int left = 64;
            int right = 22;
            int top = 46;
            int bottom = 28;
            int plotW = Math.max(100, getWidth() - left - right);
            int plotH = Math.max(60, getHeight() - top - bottom);
            long max = data.stream().mapToLong(SimulationSummary::totalNs).max().orElse(1L);
            max = Math.max(max, 1L);
            g2.setFont(UiKit.font(Font.PLAIN, 10));
            for (int i = 0; i <= 4; i++) {
                int y = top + plotH - (int) Math.round(plotH * i / 4.0);
                g2.setColor(new Color(232, 238, 246));
                g2.drawLine(left, y, left + plotW, y);
                g2.setColor(UiKit.MUTED);
                String tick = String.format(Locale.ROOT, "%,d", Math.round(max * i / 4.0));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(tick, left - fm.stringWidth(tick) - 7, y + 4);
            }
            int n = data.size();
            int slot = plotW / n;
            int barW = Math.min(64, Math.max(24, (int) (slot * 0.52)));
            g2.setFont(UiKit.font(Font.PLAIN, 12));
            for (int i = 0; i < n; i++) {
                SimulationSummary s = data.get(i);
                int x = left + slot * i + (slot - barW) / 2;
                int h = (int) Math.max(2, Math.round((double) s.totalNs() / max * plotH));
                int y = top + plotH - h;
                g2.setColor(UiKit.alpha(UiKit.policyColor(s.policy()), 220));
                g2.fillRoundRect(x, y, barW, h, 9, 9);
                g2.setColor(UiKit.INK);
                String val = String.format(Locale.ROOT, "%,d", s.totalNs());
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(val, x + (barW - fm.stringWidth(val)) / 2, y - 5);
                String name = s.policy().displayName();
                FontMetrics nfm = g2.getFontMetrics();
                g2.setColor(UiKit.MUTED);
                g2.drawString(name, x + (barW - nfm.stringWidth(name)) / 2,
                        top + plotH + 19);
            }
            g2.dispose();
        }
    }
}
