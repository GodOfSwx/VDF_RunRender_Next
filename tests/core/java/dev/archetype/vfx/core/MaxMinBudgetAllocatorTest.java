package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MaxMinBudgetAllocatorTest {
    @Test void distributesFairShareAndKeepsSmallRequestsFullySatisfied() {
        int[] demands = {5, 100, 100};
        int[] allocated = new int[3];
        boolean[] satisfied = new boolean[3];

        MaxMinBudgetAllocator.distribute(demands, demands.length, 100, allocated, satisfied);

        assertArrayEquals(new int[]{5, 48, 47}, allocated);
        assertEquals(100, allocated[0] + allocated[1] + allocated[2]);
    }

    @Test void sharesScarceRemainderInStableConsumerOrder() {
        int[] demands = {4, 4, 4};
        int[] allocated = new int[3];

        MaxMinBudgetAllocator.distribute(demands, demands.length, 2, allocated);

        assertArrayEquals(new int[]{1, 1, 0}, allocated);
    }

    @Test void tickLedgerClampsRequestsAndResetsOnNewTick() {
        var ledger = new MaxMinBudgetAllocator.TickLedger();

        assertEquals(6, ledger.allocate(10, 6, 10));
        assertEquals(4, ledger.allocate(10, 8, 10));
        assertEquals(0, ledger.allocate(10, -3, 10));
        assertEquals(3, ledger.allocate(11, 3, 10));
    }
}
