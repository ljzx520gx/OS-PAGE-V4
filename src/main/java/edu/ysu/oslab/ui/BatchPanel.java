package edu.ysu.oslab.ui;

import edu.ysu.oslab.core.BatchExperiment;
import edu.ysu.oslab.core.WorkloadGenerator;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionListener;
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
 * V2：批量实验页。对负载模式 × 帧数 × 随机种子 × 算法做统计，支持结论和 CSV。
 */
public final class BatchPanel extends JPanel {
    private final JSpinner countSpinner = new JSpinner(new SpinnerNumberModel(240, 1, 5000, 20));
    private final JSpinner maxAddressSpinner = new JSpinner(new SpinnerNumberModel(32767, 0, 65535, 1024));
    private final JSpinner seedsSpinner = new JSpinner(new SpinnerNumberModel(5, 1, 50, 1));
    private final JTextField framesField = new JTextField("1,2,3,4,5");
    private final JSpinner memorySpinner = new JSpinner(new SpinnerNumberModel(100, 1, 100000, 10));
    private final JSpinner tlbSpinner = new JSpinner(new SpinnerNumberModel(10, 1, 100000, 1));
    private final JSpinner faultSpinner = new JSpinner(new SpinnerNumberModel(2000, 0, 1000000, 100));
    private final JCheckBox tlbCheckBox = new JCheckBox("启用 TLB");
    private final List<JCheckBox> modeBoxes = new ArrayList<>();
    private final UiKit.RoundedButton runButton =
            new UiKit.RoundedButton("运行批量实验", UiKit.PRIMARY, Color.WHITE);
    private final UiKit.RoundedButton exportButton =
            new UiKit.RoundedButton("导出批量 CSV", new Color(15, 23, 42), Color.WHITE);
    private final JLabel statusLabel = UiKit.label("设置参数后点击“运行批量实验”", Font.PLAIN, 12, UiKit.MUTED);
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"负载", "帧数", "算法", "样本数", "平均缺页", "缺页标准差",
                    "平均总耗时(ns)", "平均 TLB 命中率"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(model);
    private final JTextArea insightArea = new JTextArea("运行后显示按“负载×帧数”分组的对比结论。");
    private BatchExperiment.Request lastRequest;
    private List<BatchExperiment.Row> lastRows = List.of();

    public BatchPanel() {
        setOpaque(false);
        setLayout(new BorderLayout(0, 10));
        setBorder(new EmptyBorder(12, 6, 10, 6));
        add(buildControls(), BorderLayout.NORTH);
        add(buildResults(), BorderLayout.CENTER);

        for (JSpinner s : new JSpinner[]{countSpinner, maxAddressSpinner, seedsSpinner,
                memorySpinner, tlbSpinner, faultSpinner}) {
            s.setFont(UiKit.font(Font.PLAIN, 12));
        }
        framesField.setFont(UiKit.font(Font.PLAIN, 12));
        tlbCheckBox.setSelected(true);
        exportButton.setEnabled(false);
        wireActions();
    }

    private JComponent buildControls() {
        JPanel outer = UiKit.borderedPanel(new BorderLayout(), UiKit.SURFACE, 16, UiKit.BORDER);
        outer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER), new EmptyBorder(11, 13, 9, 13)));
        JPanel content = new JPanel();
        content.setOpaque(false);
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));

        JPanel row1 = new JPanel(new GridLayout(1, 4, 12, 0));
        row1.setOpaque(false);
        row1.add(column("访问次数", countSpinner));
        row1.add(column("最大地址（十进制，16位模式）", maxAddressSpinner));
        row1.add(column("每种负载的种子数（1…N）", seedsSpinner));
        row1.add(column("帧数列表（逗号分隔）", framesField));
        row1.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
        row1.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(row1);
        content.add(Box.createVerticalStrut(6));

        JPanel row2 = new JPanel(new GridLayout(1, 4, 12, 0));
        row2.setOpaque(false);
        row2.add(column("内存访问(ns)", memorySpinner));
        row2.add(column("TLB访问(ns)", tlbSpinner));
        row2.add(column("缺页处理(ns)", faultSpinner));
        JPanel tlbWrap = new JPanel();
        tlbWrap.setOpaque(false);
        tlbWrap.setLayout(new BoxLayout(tlbWrap, BoxLayout.Y_AXIS));
        tlbCheckBox.setOpaque(false);
        tlbCheckBox.setFont(UiKit.font(Font.PLAIN, 12));
        tlbCheckBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        tlbWrap.add(Box.createVerticalStrut(16));
        tlbWrap.add(tlbCheckBox);
        row2.add(tlbWrap);
        row2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
        row2.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(row2);
        content.add(Box.createVerticalStrut(8));

        JPanel modeRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 14, 0));
        modeRow.setOpaque(false);
        modeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        modeRow.add(UiKit.label("负载类型：", Font.PLAIN, 12, UiKit.MUTED));
        for (WorkloadGenerator.Mode mode : WorkloadGenerator.Mode.values()) {
            JCheckBox cb = new JCheckBox(mode.toString(), true);
            cb.setOpaque(false);
            cb.setFont(UiKit.font(Font.PLAIN, 12));
            cb.setForeground(UiKit.INK);
            cb.setFocusPainted(false);
            modeBoxes.add(cb);
            modeRow.add(cb);
        }
        modeRow.add(Box.createHorizontalStrut(12));
        runButton.setPreferredSize(new Dimension(150, 34));
        exportButton.setPreferredSize(new Dimension(140, 34));
        modeRow.add(runButton);
        modeRow.add(exportButton);
        modeRow.add(statusLabel);
        content.add(modeRow);
        outer.add(content, BorderLayout.CENTER);
        return outer;
    }

    private JPanel column(String label, JComponent input) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        JLabel l = UiKit.label(label, Font.PLAIN, 11, UiKit.MUTED);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        input.setFont(UiKit.font(Font.PLAIN, 12));
        input.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(l);
        p.add(Box.createVerticalStrut(4));
        p.add(input);
        return p;
    }

    private JComponent buildResults() {
        styleTable(table);
        table.setRowHeight(25);
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));

        insightArea.setEditable(false);
        insightArea.setFont(UiKit.font(Font.PLAIN, 12));
        insightArea.setForeground(UiKit.INK);
        insightArea.setBackground(UiKit.SURFACE);
        insightArea.setLineWrap(true);
        insightArea.setWrapStyleWord(true);
        insightArea.setBorder(new EmptyBorder(10, 13, 10, 13));
        JScrollPane insightScroll = new JScrollPane(insightArea);
        insightScroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        insightScroll.setPreferredSize(new Dimension(0, 150));

        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setOpaque(false);
        JLabel hint = UiKit.label("每个“负载×帧数”下由种子 1…N 独立运行；均值和标准差一起看，避免用单次截图下结论。",
                Font.PLAIN, 12, UiKit.MUTED);
        p.add(hint, BorderLayout.NORTH);
        p.add(tableScroll, BorderLayout.CENTER);
        p.add(insightScroll, BorderLayout.SOUTH);
        return p;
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
        DefaultTableCellRenderer r = new DefaultTableCellRenderer();
        r.setHorizontalAlignment(SwingConstants.CENTER);
        table.setDefaultRenderer(Object.class, r);
    }

    private void wireActions() {
        runButton.addActionListener(e -> runBatch());
        exportButton.addActionListener(e -> exportCsv());
    }

    private void runBatch() {
        final BatchExperiment.Request request;
        try {
            List<Integer> frames = parseFrames(framesField.getText());
            List<WorkloadGenerator.Mode> modes = new ArrayList<>();
            for (int i = 0; i < modeBoxes.size(); i++) {
                if (modeBoxes.get(i).isSelected()) {
                    modes.add(WorkloadGenerator.Mode.values()[i]);
                }
            }
            if (modes.isEmpty()) {
                throw new IllegalArgumentException("至少选择一种负载类型");
            }
            request = new BatchExperiment.Request(16,
                    ((Number) countSpinner.getValue()).intValue(),
                    ((Number) maxAddressSpinner.getValue()).intValue(),
                    frames, modes, ((Number) seedsSpinner.getValue()).intValue(),
                    tlbCheckBox.isSelected(),
                    ((Number) memorySpinner.getValue()).longValue(),
                    ((Number) tlbSpinner.getValue()).longValue(),
                    ((Number) faultSpinner.getValue()).longValue());
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "批量参数有误", JOptionPane.WARNING_MESSAGE);
            return;
        }
        runButton.setEnabled(false);
        exportButton.setEnabled(false);
        statusLabel.setText("批量实验中…");
        model.setRowCount(0);
        insightArea.setText("正在运行…");
        new SwingWorker<List<BatchExperiment.Row>, Void>() {
            @Override
            protected List<BatchExperiment.Row> doInBackground() {
                return BatchExperiment.run(request);
            }

            @Override
            protected void done() {
                try {
                    List<BatchExperiment.Row> rows = get();
                    lastRequest = request;
                    lastRows = List.copyOf(rows);
                    model.setRowCount(0);
                    for (BatchExperiment.Row r : rows) {
                        model.addRow(new Object[]{
                                r.mode().name(), r.frames(), r.policy().displayName(), r.samples(),
                                String.format(Locale.ROOT, "%.2f", r.meanFaults()),
                                String.format(Locale.ROOT, "%.2f", r.stdFaults()),
                                String.format(Locale.ROOT, "%,.1f", r.meanTotalNs()),
                                String.format(Locale.ROOT, "%.1f%%", r.meanTlbHitRate() * 100)
                        });
                    }
                    insightArea.setText(BatchExperiment.summarize(rows));
                    insightArea.setCaretPosition(0);
                    exportButton.setEnabled(true);
                    statusLabel.setText("完成：共 " + rows.size() + " 组");
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    insightArea.setText("批量实验失败：" + cause.getMessage());
                    JOptionPane.showMessageDialog(BatchPanel.this, "批量实验失败：\n" + cause,
                            "错误", JOptionPane.ERROR_MESSAGE);
                    statusLabel.setText("失败");
                } finally {
                    runButton.setEnabled(true);
                }
            }
        }.execute();
    }

    private static List<Integer> parseFrames(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("请输入帧数列表，例如 1,2,3,4,5");
        }
        List<Integer> result = new ArrayList<>();
        for (String token : text.trim().split("[,，\\s]+")) {
            if (token.isBlank()) {
                continue;
            }
            try {
                int value = Integer.parseInt(token);
                if (value < 1 || value > 64) {
                    throw new IllegalArgumentException("帧数 " + value + " 超出 1–64");
                }
                if (!result.contains(value)) {
                    result.add(value);
                }
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("帧数列表只接受整数：" + token);
            }
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("至少输入一个帧数");
        }
        return result;
    }

    private void exportCsv() {
        if (lastRows.isEmpty() || lastRequest == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("保存批量实验结果 CSV");
        chooser.setSelectedFile(new java.io.File("批量实验_"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path path = chooser.getSelectedFile().toPath();
        if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            path = path.resolveSibling(path.getFileName() + ".csv");
        }
        try {
            Files.writeString(path, "\uFEFF" + BatchExperiment.toCsv(lastRequest, lastRows),
                    StandardCharsets.UTF_8);
            JOptionPane.showMessageDialog(this, "批量实验结果已保存：\n" + path.toAbsolutePath(),
                    "保存成功", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage(), "文件错误",
                    JOptionPane.ERROR_MESSAGE);
        }
    }
}
