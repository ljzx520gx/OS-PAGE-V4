package edu.ysu.oslab.ui;

import javax.imageio.ImageIO;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Method;

/**
 * V4 冒烟：真实创建簇式缺页窗口，执行默认顺序扫描对照并抓图。
 */
public final class V4SnapshotTool {
    public static void main(String[] args) throws Exception {
        File outDir = new File(args.length > 0 ? args[0] : "docs");
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IllegalStateException("无法创建输出目录：" + outDir);
        }
        final ClusterPagingFrame[] holder = new ClusterPagingFrame[1];
        SwingUtilities.invokeAndWait(() -> {
            ClusterPagingFrame f = new ClusterPagingFrame();
            f.setVisible(true);
            f.toFront();
            holder[0] = f;
        });
        Thread.sleep(500);
        Method runAll = ClusterPagingFrame.class.getDeclaredMethod("runAll");
        runAll.setAccessible(true);
        SwingUtilities.invokeAndWait(() -> {
            try {
                runAll.invoke(holder[0]);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(700);
        capture(holder[0], new File(outDir, "ui-v4-cluster.png"));
        JTabbedPane tabs = findTabs(holder[0].getContentPane());
        if (tabs != null) {
            SwingUtilities.invokeAndWait(() -> tabs.setSelectedIndex(1));
            Thread.sleep(300);
            capture(holder[0], new File(outDir, "ui-v4-cluster-detail.png"));
        }
        System.out.println("V4 snapshots saved to " + outDir.getAbsolutePath());
        SwingUtilities.invokeAndWait(holder[0]::dispose);
        System.exit(0);
    }

    private static JTabbedPane findTabs(Component c) {
        if (c instanceof JTabbedPane t) return t;
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                JTabbedPane found = findTabs(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void capture(ClusterPagingFrame frame, File file) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                BufferedImage image = new BufferedImage(frame.getWidth(), frame.getHeight(),
                        BufferedImage.TYPE_INT_RGB);
                Graphics2D g = image.createGraphics();
                frame.paintAll(g);
                g.dispose();
                ImageIO.write(image, "png", file);
                System.out.println("captured " + frame.getWidth() + "x" + frame.getHeight() + " -> " + file);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }
}
