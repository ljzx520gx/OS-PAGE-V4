package edu.ysu.oslab;

import edu.ysu.oslab.cluster.ClusterSweep;
import edu.ysu.oslab.core.SimulationConfig;
import edu.ysu.oslab.core.Policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class V4ClusterSweepReport {
    public static void main(String[] args) {
        List<Integer> seq = new ArrayList<>();
        for (int round = 0; round < 2; round++) {
            for (int p = 0; p < 16; p++) seq.add(p * 1024 + 0x28);
        }
        SimulationConfig cfg = new SimulationConfig(seq, 16, 6, true, 100, 10, 2000, 0);
        ClusterSweep.Sweep sweep = ClusterSweep.run(cfg, 20, 4, true);
        System.out.println("顺序16x2, 6帧, bulk20");
        for (ClusterSweep.PolicyScan ps : sweep.policies()) {
            System.out.print(ps.policy() + " faults:");
            for (var r : ps.staticResults()) System.out.print(" B" + r.config().clusterSize() + "=" + r.faultEvents());
            if (ps.adaptiveResult() != null) System.out.print(" adaptive=" + ps.adaptiveResult().faultEvents());
            System.out.println(" => bestB=" + ps.bestB() + " faults=" + ps.bestResult().faultEvents()
                    + " totalNs=" + ps.bestResult().totalNs());
        }
        // more varied workload for algorithm B=1 comparison
        List<Integer> rand = edu.ysu.oslab.core.WorkloadGenerator.generate(80, 0x1FFF,
                edu.ysu.oslab.core.WorkloadGenerator.Mode.WORKING_SET, 7);
        SimulationConfig rc = new SimulationConfig(rand, 16, 3, true, 100, 10, 2000, 0);
        ClusterSweep.Sweep rs = ClusterSweep.run(rc, 20, 3, true);
        System.out.println("\nrandom-ish ws 80, 3frames, B1 comparisons:");
        for (ClusterSweep.PolicyScan ps : rs.policies()) {
            System.out.println(ps.policy() + " B1 faults=" + ps.baseline().faultEvents()
                    + " total=" + ps.baseline().totalNs() + " bestB=" + ps.bestB()
                    + " bestFaults=" + ps.bestResult().faultEvents());
        }
    }
}
