package dev.archetype.vfx.core;

import java.util.Arrays;

/** Platform-neutral max-min fair allocation for bounded integer requests. */
public final class MaxMinBudgetAllocator {
    private MaxMinBudgetAllocator() {}

    public static void distribute(int[] demands, int count, int totalBudget, int[] outAllocated) {
        distribute(demands, count, totalBudget, outAllocated, new boolean[Math.max(0, count)]);
    }

    /** Reuses caller-owned scratch storage so runtime allocation can remain allocation-free. */
    public static void distribute(int[] demands, int count, int totalBudget,
                                  int[] outAllocated, boolean[] satisfied) {
        if (demands == null || outAllocated == null || count <= 0) return;
        if (count > demands.length || count > outAllocated.length)
            throw new IllegalArgumentException("Demand or allocation buffer is smaller than count");
        if (satisfied == null || satisfied.length < count)
            throw new IllegalArgumentException("Satisfied scratch buffer is smaller than count");
        if (totalBudget <= 0) {
            Arrays.fill(outAllocated, 0, count, 0);
            return;
        }

        long sumDemands = 0;
        for (int i = 0; i < count; i++) {
            demands[i] = Math.max(0, demands[i]);
            sumDemands += demands[i];
            outAllocated[i] = 0;
        }
        if (sumDemands <= totalBudget) {
            System.arraycopy(demands, 0, outAllocated, 0, count);
            return;
        }

        Arrays.fill(satisfied, 0, count, false);
        int remainingCandidates = count;
        int remainingBudget = totalBudget;
        while (remainingCandidates > 0 && remainingBudget > 0) {
            int fairShare = remainingBudget / remainingCandidates;
            if (fairShare == 0) {
                for (int i = 0; i < count && remainingBudget > 0; i++) {
                    if (!satisfied[i] && demands[i] > outAllocated[i]) {
                        outAllocated[i]++;
                        remainingBudget--;
                    }
                }
                break;
            }

            boolean foundSatisfiedInThisPass = false;
            for (int i = 0; i < count; i++) {
                if (!satisfied[i] && demands[i] <= fairShare) {
                    outAllocated[i] = demands[i];
                    satisfied[i] = true;
                    remainingCandidates--;
                    remainingBudget -= demands[i];
                    foundSatisfiedInThisPass = true;
                }
            }
            if (!foundSatisfiedInThisPass) {
                for (int i = 0; i < count; i++) {
                    if (!satisfied[i]) {
                        outAllocated[i] = fairShare;
                        remainingBudget -= fairShare;
                    }
                }
                for (int i = 0; i < count && remainingBudget > 0; i++) {
                    if (!satisfied[i] && demands[i] > outAllocated[i]) {
                        outAllocated[i]++;
                        remainingBudget--;
                    }
                }
                break;
            }
        }
    }

    /** Tracks one caller-defined budget and resets its spend when the tick key changes. */
    public static final class TickLedger {
        private long currentTick = -1L;
        private int spent;

        public synchronized int allocate(long tick, int requested, int maxBudget) {
            if (tick != currentTick) {
                currentTick = tick;
                spent = 0;
            }
            int available = Math.max(0, maxBudget - spent);
            int granted = Math.min(Math.max(0, requested), available);
            spent += granted;
            return granted;
        }
    }
}
