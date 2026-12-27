package edu.ysu.oslab.ui;

import edu.ysu.oslab.storage.ExperimentArchive;
import edu.ysu.oslab.storage.ExperimentRepository;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * V2：历史实验页，支持关键字筛选、载入查看、一键重放、删除。
 */
public final class HistoryPanel extends JPanel {
    private final ExperimentRepository repository;
    private final Consumer<ExperimentArchive> onOpen;
    private final Consumer<ExperimentArchive> onReplay;
    private final JTextField searchField = new JTextField(22);
    private final JLabel countLabel = UiKit.label("", Font.PLAIN, 12, UiKit.MUTED);
    private final UiKit.RoundedButton refreshButton =
            new UiKit.RoundedButton("刷新", new Color(241, 245, 249), UiKit.INK);
    private final UiKit.RoundedButton openButton =
            new UiKit.RoundedButton("载入查看", UiKit.PRIMARY, Color.WHITE);
    private final UiKit.RoundedButton replayButton =
            new UiKit.RoundedButton("一键重放", new Color(5, 150, 105), Color.WHITE);
    private final UiKit.RoundedButton deleteButton =
            new UiKit.RoundedButton("删除选中", new Color(220, 38, 38), Color.WHITE);
    private final UiKit.RoundedButton dirButton =
            new UiKit.RoundedButton("打开档案目录", new Color(241, 245, 249), UiKit.INK);
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"编号", "创建时间", "备注", "配置摘要", "缺页摘要"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(model);
    private List<ExperimentArchive> all = List.of();
    private List<ExperimentArchive> filtered = List.of();

    public HistoryPanel(ExperimentRepository repository, Consumer<ExperimentArchive> onOpen,
                        Consumer<ExperimentArchive> onReplay) {
        this.repository = repository;
        this.onOpen = onOpen;
        this.onReplay = onReplay;
        setOpaque(false);
        setLayout(new BorderLayout(0, 10));
        setBorder(new EmptyBorder(12, 6, 10, 6));
        add(buildTop(), BorderLayout.NORTH);
        add(buildTable(), BorderLayout.CENTER);
        wireActions();
        refresh();
    }

    private JComponent buildTop() {
        JPanel outer = UiKit.borderedPanel(new BorderLayout(0, 7), UiKit.SURFACE, 16, UiKit.BORDER);
        outer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(UiKit.BORDER), new EmptyBorder(10, 13, 10, 13)));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.setOpaque(false);
        top.add(UiKit.label("搜索：", Font.PLAIN, 12, UiKit.MUTED));
        searchField.setFont(UiKit.font(Font.PLAIN, 12));
        searchField.setToolTipText("按备注、日期、编号、算法摘要筛选");
        top.add(searchField);
        top.add(refreshButton);
        top.add(countLabel);
        outer.add(top, BorderLayout.NORTH);

        JPanel buttons = new JPanel(new GridLayout(1, 4, 8, 0));
        buttons.setOpaque(false);
        buttons.add(openButton);
        buttons.add(replayButton);
        buttons.add(deleteButton);
        buttons.add(dirButton);
        outer.add(buttons, BorderLayout.CENTER);
        JLabel path = UiKit.label("档案目录：" + repository.directory(), Font.PLAIN, 11, UiKit.MUTED);
        path.setBorder(new EmptyBorder(3, 0, 0, 0));
        outer.add(path, BorderLayout.SOUTH);
        return outer;
    }

    private JComponent buildTable() {
        styleTable(table);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(UiKit.BORDER));
        JPanel p = new JPanel(new BorderLayout(0, 7));
        p.setOpaque(false);
        JLabel hint = UiKit.label("每次实验完成后自动保存；双击一行也可载入查看。重放使用原配置（含原随机种子与播放速度）。",
                Font.PLAIN, 12, UiKit.MUTED);
        p.add(hint, BorderLayout.NORTH);
        p.add(scroll, BorderLayout.CENTER);
        return p;
    }

    private static void styleTable(JTable table) {
        table.setFont(UiKit.font(Font.PLAIN, 12));
        table.setForeground(UiKit.INK);
        table.setBackground(UiKit.SURFACE);
        table.setGridColor(new Color(232, 238, 246));
        table.setRowHeight(28);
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
        r.setHorizontalAlignment(SwingConstants.LEFT);
        table.setDefaultRenderer(Object.class, r);
        table.getColumnModel().getColumn(0).setPreferredWidth(145);
        table.getColumnModel().getColumn(1).setPreferredWidth(170);
        table.getColumnModel().getColumn(2).setPreferredWidth(180);
        table.getColumnModel().getColumn(3).setPreferredWidth(260);
        table.getColumnModel().getColumn(4).setPreferredWidth(360);
    }

    private void wireActions() {
        refreshButton.addActionListener(e -> refresh());
        openButton.addActionListener(e -> openSelected(false));
        replayButton.addActionListener(e -> openSelected(true));
        deleteButton.addActionListener(e -> deleteSelected());
        dirButton.addActionListener(e -> openDirectory());
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openSelected(false);
                }
            }
        });
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });
    }

    public void refresh() {
        all = repository.listAll();
        applyFilter();
    }

    private void applyFilter() {
        String term = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        filtered = new ArrayList<>();
        model.setRowCount(0);
        for (ExperimentArchive a : all) {
            ExperimentRepository.HistoryRow row = ExperimentRepository.historyRow(a);
            String haystack = (row.id() + " " + row.createdAt() + " " + row.note() + " "
                    + row.configBrief() + " " + row.faultBrief()).toLowerCase(Locale.ROOT);
            if (term.isEmpty() || haystack.contains(term)) {
                filtered.add(a);
                model.addRow(new Object[]{row.id(), row.createdAt().replace('T', ' '), row.note(),
                        row.configBrief(), row.faultBrief()});
            }
        }
        countLabel.setText("显示 " + filtered.size() + " / " + all.size() + " 条");
    }

    private ExperimentArchive selected() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= filtered.size()) {
            JOptionPane.showMessageDialog(this, "先在列表中选择一条实验记录。", "未选择实验",
                    JOptionPane.INFORMATION_MESSAGE);
            return null;
        }
        return filtered.get(row);
    }

    private void openSelected(boolean replay) {
        ExperimentArchive selected = selected();
        if (selected == null) {
            return;
        }
        try {
            ExperimentArchive loaded = repository.load(selected.id());
            if (replay) {
                onReplay.accept(loaded);
            } else {
                onOpen.accept(loaded);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "加载历史实验失败：\n" + ex.getMessage(), "档案错误",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        ExperimentArchive selected = selected();
        if (selected == null) {
            return;
        }
        int ans = JOptionPane.showConfirmDialog(this, "删除历史实验 " + selected.id() + "？\n此操作不可恢复。",
                "确认删除", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ans != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            repository.delete(selected.id());
            refresh();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "删除失败：" + ex.getMessage(), "文件错误",
                    JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openDirectory() {
        try {
            java.nio.file.Files.createDirectories(repository.directory());
            java.awt.Desktop.getDesktop().open(repository.directory().toFile());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "无法打开目录：\n" + repository.directory()
                    + "\n" + ex.getMessage(), "提示", JOptionPane.INFORMATION_MESSAGE);
        }
    }
}
