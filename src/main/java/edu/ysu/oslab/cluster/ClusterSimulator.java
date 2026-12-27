package edu.ysu.oslab.cluster;

import edu.ysu.oslab.core.AddressUtils;
import edu.ysu.oslab.core.Policy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * V4 核心：带“簇式缺页/批量映射”的按需分页模拟器。
 *
 * <p>与 V1/V2 的 PageSimulator 保持相同时间口径；当 B=1 时结果应与普通 LRU 完全一致。
 * 当 B&gt;1 时：一次缺页把当前页及其后最多 B-1 个相邻页（同一簇）一起装入；
 * 只有当前访问页进入 TLB，预取页先留在页表，之后访问它们是 TLB miss 但页在内存的 210ns。</p>
 *
 * <p>支持 Policy 的五种置换算法（FIFO/LRU/LFU/OPT/CLOCK），并在一次批量装入/一次访问时
 * 按各算法自己的元数据规则更新；预取页按“刚装入、尚未访问”计入算法状态。</p>
 */
public final class ClusterSimulator {
    private final ClusterConfig config;
    private final Policy policy;
    private final int frameCount;
    private final int[] framePage;
    private final long[] lastUsed;
    private final Map<Integer, Integer> pageToFrame = new HashMap<>();
    private final ArrayDeque<Integer> fifoQueue = new ArrayDeque<>();
    private final Map<Integer, Integer> frequency = new HashMap<>();
    private final boolean[] clockReference;
    private int clockHand = 0;
    private final Set<Integer> tlb = new HashSet<>();
    private final Set<Integer> prefetchedUnused = new HashSet<>();
    private final List<ClusterStepRecord> records = new ArrayList<>();
    private int literalFaultEvents = 0;
    private int pagesInstalled = 0;
    private int prefetchedPages = 0;
    private int prefetchedUsed = 0;
    private int prefetchedWasted = 0;
    private int tlbHits = 0;
    private int tlbMisses = 0;
    private long cumulativeNs = 0;
    private int previousPage = -1;
    private int ascendingRun = 0;

    public ClusterSimulator(ClusterConfig config) {
        this.config = config;
        this.policy = config.policy();
        this.frameCount = config.frames();
        this.framePage = new int[frameCount];
        this.lastUsed = new long[frameCount];
        this.clockReference = new boolean[frameCount];
        Arrays.fill(framePage, -1);
        Arrays.fill(lastUsed, -1);
    }

    public Result run() {
        for (int i = 0; i < config.sequence().size(); i++) {
            access(i);
        }
        return new Result(config, List.copyOf(records), literalFaultEvents, pagesInstalled,
                tlbHits, tlbMisses, prefetchedPages, prefetchedUsed, prefetchedWasted,
                totalNs());
    }

    private void access(int stepIndex) {
        int stepNumber = stepIndex + 1;
        int address = config.sequence().get(stepIndex);
        int page = AddressUtils.pageOf(address);
        int offset = AddressUtils.offsetOf(address);

        // 自适应批大小：出现一次“上一页+1”的顺序关系就启用最大簇，随机/跳转回退到按页 B=1。
        if (previousPage >= 0 && page == previousPage + 1) {
            ascendingRun++;
        } else {
            ascendingRun = 0;
        }
        int effectiveBatch = config.adaptive()
                ? (ascendingRun >= 1 ? config.clusterSize() : 1)
                : config.clusterSize();
        previousPage = page;

        // 之前预取的邻居页被真正访问 → 记作“预取被使用”。
        if (prefetchedUnused.remove(page)) {
            prefetchedUsed++;
        }

        boolean tlbWasHit = config.tlbEnabled() && tlb.contains(page);
        Integer existingFrame = pageToFrame.get(page);
        boolean pagePresent = existingFrame != null;
        boolean pageFault = !pagePresent;
        int frameId;
        int pagesNow = 0;
        int evictedNow = 0;
        StringBuilder evicted = new StringBuilder();
        String reason;

        if (!pageFault) {
            frameId = existingFrame;
            lastUsed[frameId] = stepNumber;
            frequency.merge(page, 1, Integer::sum);
            if (policy == Policy.CLOCK) {
                clockReference[frameId] = true;
            }
            if (config.tlbEnabled()) {
                tlb.add(page);
            }
            reason = pageWasPreloaded(page, tlbWasHit)
                    ? "页在主存、TLB未命中：查页表后装入TLB（TLB冷页/页表命中，无缺页）"
                    : "TLB/页表命中，页已在帧 F" + frameId;
        } else {
            literalFaultEvents++;
            // 构造本簇要装入的页：从当前页开始连续最多 effectiveBatch 页，跳过已经 present 的页。
            List<Integer> toLoad = new ArrayList<>();
            for (int d = 0; d < effectiveBatch; d++) {
                int candidate = page + d;
                if (candidate > config.maxPage()) {
                    break;
                }
                if (!pageToFrame.containsKey(candidate)) {
                    toLoad.add(candidate);
                }
            }
            pagesNow = toLoad.size();
            // 需要 pagesNow 个空帧；用 LRU 腾出空间。victim 不可能是当前 toLoad 的页（它们尚未 present）。
            while (pageToFrame.size() + pagesNow > frameCount) {
                int victimFrame = chooseVictimFrame(stepIndex);
                int victimPage = framePage[victimFrame];
                evictedNow++;
                if (evicted.length() > 0) {
                    evicted.append("；");
                }
                evicted.append("P").append(victimPage).append("@F").append(victimFrame);
                removeMapping(victimPage, victimFrame);
            }
            // 先装当前页，再把预取邻居装进去。
            int currentFrame = -1;
            for (int p : toLoad) {
                int slot = firstFreeFrame();
                framePage[slot] = p;
                lastUsed[slot] = stepNumber;
                pageToFrame.put(p, slot);
                frequency.put(p, 1);
                if (policy == Policy.FIFO) {
                    fifoQueue.addLast(p);
                }
                if (policy == Policy.CLOCK) {
                    clockReference[slot] = true;
                }
                pagesInstalled++;
                if (p == page) {
                    currentFrame = slot;
                } else {
                    prefetchedPages++;
                    prefetchedUnused.add(p);
                }
            }
            if (currentFrame < 0) {
                currentFrame = pageToFrame.get(page);
            }
            frameId = currentFrame;
            if (config.tlbEnabled()) {
                tlb.add(page);
            }
            reason = String.format(Locale.ROOT,
                    "缺页：一次缺页装入 %d 页（当前 P%d" + (pagesNow > 1 ? " + %d 个预取邻居" : "") + "），装入 %s",
                    pagesNow, page, pagesNow - 1,
                    toLoad.stream().map(p -> "P" + p).reduce((a, b) -> a + "," + b).orElse(""))
                    + (evictedNow > 0 ? "；淘汰 " + evicted : "");
        }

        if (config.tlbEnabled()) {
            if (tlbWasHit) {
                tlbHits++;
            } else {
                tlbMisses++;
            }
        }

        long tlbAccess = 0;
        long pageTable = 0;
        long faultNs = 0;
        long bulkNs = 0;
        long restart = 0;
        long data = config.memoryNs();
        if (config.tlbEnabled()) {
            tlbAccess = config.tlbNs();
            if (!tlbWasHit) {
                pageTable = config.memoryNs();
            }
        } else {
            pageTable = config.memoryNs();
        }
        if (pageFault) {
            faultNs = config.faultNs();
            bulkNs = Math.max(0, pagesNow - 1) * config.bulkMapNs();
            restart = config.tlbEnabled() ? config.tlbNs() : config.memoryNs();
        }
        long accessNs = tlbAccess + pageTable + faultNs + bulkNs + restart + data;
        cumulativeNs += accessNs;
        int physical = frameId * 1024 + offset;
        records.add(new ClusterStepRecord(stepNumber, address, page, offset, frameId, physical,
                tlbWasHit, pageFault, pagePresent, effectiveBatch, pagesNow, evictedNow,
                tlbAccess, pageTable, faultNs, bulkNs, restart, data, accessNs, cumulativeNs,
                evicted.toString(), reason));
    }

    private boolean pageWasPreloaded(int page, boolean tlbWasHit) {
        // 仅用于解释：如果页已经在内存但 TLB 未命中，说明它是被之前批量预取或别的访问装入但还没热。
        return config.tlbEnabled() && !tlbWasHit && pageToFrame.containsKey(page);
    }

    /**
     * 在批量装入前，从“当前已在内存的旧页”里按算法选一个受害者。
     * 待装入的新页尚未进入候选，避免大簇在一次批次内互相淘汰（B≤帧数时逻辑上可行）。
     */
    private int chooseVictimFrame(int stepIndex) {
        if (pageToFrame.isEmpty()) {
            throw new IllegalStateException("需要淘汰但没有已占用的页");
        }
        return switch (policy) {
            case FIFO -> {
                Integer victim = fifoQueue.peekFirst();
                if (victim == null) {
                    throw new IllegalStateException("FIFO 队列为空但需要淘汰");
                }
                yield pageToFrame.get(victim);
            }
            case LRU -> {
                int victim = -1;
                for (int candidate : pageToFrame.keySet()) {
                    if (victim < 0) {
                        victim = candidate;
                        continue;
                    }
                    int c = Long.compare(lastUsed[pageToFrame.get(candidate)],
                            lastUsed[pageToFrame.get(victim)]);
                    if (c < 0 || (c == 0 && candidate < victim)) {
                        victim = candidate;
                    }
                }
                yield pageToFrame.get(victim);
            }
            case LFU -> {
                int victim = -1;
                for (int candidate : pageToFrame.keySet()) {
                    if (victim < 0) {
                        victim = candidate;
                        continue;
                    }
                    int c = Integer.compare(frequency.getOrDefault(candidate, 0),
                            frequency.getOrDefault(victim, 0));
                    if (c != 0) {
                        if (c < 0) victim = candidate;
                        continue;
                    }
                    c = Long.compare(lastUsed[pageToFrame.get(candidate)],
                            lastUsed[pageToFrame.get(victim)]);
                    if (c < 0 || (c == 0 && candidate < victim)) {
                        victim = candidate;
                    }
                }
                yield pageToFrame.get(victim);
            }
            case OPT -> pageToFrame.get(chooseOptPage(stepIndex));
            case CLOCK -> chooseClockFrame();
        };
    }

    private int chooseOptPage(int stepIndex) {
        int victim = -1;
        int farthestNext = -1;
        for (int resident : pageToFrame.keySet()) {
            int next = -1;
            for (int i = stepIndex + 1; i < config.sequence().size(); i++) {
                if (AddressUtils.pageOf(config.sequence().get(i)) == resident) {
                    next = i;
                    break;
                }
            }
            int effectiveNext = next < 0 ? Integer.MAX_VALUE : next;
            if (effectiveNext > farthestNext
                    || (effectiveNext == farthestNext && (victim < 0 || resident < victim))) {
                farthestNext = effectiveNext;
                victim = resident;
            }
        }
        if (victim < 0) {
            throw new IllegalStateException("OPT 找不到可淘汰页");
        }
        return victim;
    }

    private int chooseClockFrame() {
        // 与 V1/V2 的 CLOCK 相同：循环扫描访问位，0则淘汰；1则清0并给第二次机会。
        // 批量装入需要一次腾多帧时，空闲帧直接跳过；扫描仍以 clockHand 递增。
        for (int scan = 0; scan < frameCount * 3 + 1; scan++) {
            int hand = clockHand;
            clockHand = (clockHand + 1) % frameCount;
            if (framePage[hand] < 0) {
                continue;
            }
            if (clockReference[hand]) {
                clockReference[hand] = false;
            } else {
                return hand;
            }
        }
        throw new IllegalStateException("CLOCK 扫描找不到可淘汰帧");
    }

    private int firstFreeFrame() {
        for (int i = 0; i < frameCount; i++) {
            if (framePage[i] < 0) {
                return i;
            }
        }
        throw new IllegalStateException("没有空闲帧；批量装入前腾挪逻辑有误");
    }

    private void removeMapping(int page, int frame) {
        Integer mapped = pageToFrame.remove(page);
        if (mapped != null && mapped == frame) {
            // 已移除
        }
        tlb.remove(page);
        fifoQueue.remove(page);
        frequency.remove(page);
        clockReference[frame] = false;
        if (prefetchedUnused.remove(page)) {
            prefetchedWasted++;
        }
        framePage[frame] = -1;
        lastUsed[frame] = -1;
    }

    private long totalNs() {
        return records.isEmpty() ? 0 : records.get(records.size() - 1).cumulativeNs();
    }

    public record Result(
            ClusterConfig config,
            List<ClusterStepRecord> records,
            int faultEvents,
            int pagesInstalled,
            int tlbHits,
            int tlbMisses,
            int prefetchedPages,
            int prefetchedUsed,
            int prefetchedWasted,
            long totalNs
    ) {
        public double averageNs() {
            return records.isEmpty() ? 0 : (double) totalNs / records.size();
        }

        public double tlbHitRate() {
            return config.tlbEnabled() && !records.isEmpty()
                    ? (double) tlbHits / records.size() : 0;
        }

        public double prefetchUseRate() {
            return prefetchedPages == 0 ? Double.NaN : (double) prefetchedUsed / prefetchedPages;
        }
    }
}
