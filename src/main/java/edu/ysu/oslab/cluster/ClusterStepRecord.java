package edu.ysu.oslab.cluster;

/**
 * V4 一步访问的完整快照（stepNumber 从 1 开始）。
 */
public record ClusterStepRecord(
        int stepNumber,
        int virtualAddress,
        int pageNumber,
        int offset,
        int frameId,
        int physicalAddress,
        boolean tlbHit,
        boolean pageFault,
        boolean pageWasPresent,
        int effectiveBatch,
        int pagesInstalled,
        int evictedCount,
        long tlbAccessNs,
        long pageTableAccessNs,
        long faultNs,
        long bulkMapNs,
        long restartNs,
        long dataNs,
        long accessTimeNs,
        long cumulativeNs,
        String evictedDetail,
        String decisionReason
) {
}
