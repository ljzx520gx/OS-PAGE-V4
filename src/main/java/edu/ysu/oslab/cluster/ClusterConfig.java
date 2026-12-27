package edu.ysu.oslab.cluster;

import edu.ysu.oslab.core.Policy;

import java.util.List;

/**
 * V4：簇式缺页/批量映射配置。
 *
 * <p>B=1 且 adaptive=false 时退化为逐页按需调页；B&gt;1 时一次缺页会带上同一簇的相邻页。
 * bulkMapNs 是额外页建立页表/复制的扩展成本假设，必须作为实验参数公开并做敏感性分析。</p>
 */
public record ClusterConfig(
        List<Integer> sequence,
        int addressBits,
        int frames,
        boolean tlbEnabled,
        long memoryNs,
        long tlbNs,
        long faultNs,
        long bulkMapNs,
        int clusterSize,
        boolean adaptive,
        Policy policy
) {
    public ClusterConfig {
        sequence = List.copyOf(sequence);
        if (sequence.isEmpty()) {
            throw new IllegalArgumentException("访问序列不能为空");
        }
        if (addressBits != 16 && addressBits != 20) {
            throw new IllegalArgumentException("仅支持 16/20 位地址模式");
        }
        if (frames < 1 || frames > 64) {
            throw new IllegalArgumentException("帧数应为 1–64");
        }
        if (memoryNs <= 0 || tlbNs <= 0 || faultNs < 0 || bulkMapNs < 0) {
            throw new IllegalArgumentException("时间参数不合法");
        }
        if (clusterSize < 1 || clusterSize > frames) {
            throw new IllegalArgumentException("簇大小 B 应在 1 到物理帧数之间，否则一次批次装不下");
        }
        if (policy == null) {
            throw new IllegalArgumentException("请选择页面置换算法");
        }
        int maxAddress = (1 << addressBits) - 1;
        for (int a : sequence) {
            if (a < 0 || a > maxAddress) {
                throw new IllegalArgumentException("地址超出当前位宽");
            }
        }
    }

    /** 兼容旧调用：未指定算法时按 LRU 运行（V4 最初版只有一个LRU簇式对照）。 */
    public ClusterConfig(List<Integer> sequence, int addressBits, int frames, boolean tlbEnabled,
                         long memoryNs, long tlbNs, long faultNs, long bulkMapNs,
                         int clusterSize, boolean adaptive) {
        this(sequence, addressBits, frames, tlbEnabled, memoryNs, tlbNs, faultNs,
                bulkMapNs, clusterSize, adaptive, Policy.LRU);
    }

    public int maxPage() {
        return (1 << (addressBits - 10)) - 1;
    }
}
