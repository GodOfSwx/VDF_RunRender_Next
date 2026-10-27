package dev.vdfrunrender.runtime;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ParticleCollisionQueryCacheTest {
    @Test
    void sphereCandidatesRefreshOncePerPassAndReuseTheWidenedCellBounds() {
        var cache = new ParticleCollisionQueryCache<String>();
        var calls = new AtomicInteger();
        double[] boundsSeen = new double[6];
        ParticleCollisionQueryCache.FillQuery<String> query = (minX,minY,minZ,maxX,maxY,maxZ,destination) -> {
            calls.incrementAndGet();
            boundsSeen[0] = minX;
            boundsSeen[1] = minY;
            boundsSeen[2] = minZ;
            boundsSeen[3] = maxX;
            boundsSeen[4] = maxY;
            boundsSeen[5] = maxZ;
            destination.clear();
            destination.add("entity-a");
            destination.add("entity-b");
        };

        var first = cache.candidatesInto(1, 2, 3, 1.5, 2.5, 3.5, .5, query);
        assertSame(first, cache.candidatesInto(2, 3, 4, 2.5, 3.5, 4.5, .5, query));
        assertEquals(1, calls.get(), "A collision pass should build candidates once per cell");
        assertEquals(-8, boundsSeen[0]);
        assertEquals(-8, boundsSeen[1]);
        assertEquals(-8, boundsSeen[2]);
        assertEquals(24, boundsSeen[3]);
        assertEquals(24, boundsSeen[4]);
        assertEquals(24, boundsSeen[5]);
        assertEquals(2, first.size());

        cache.clear();
        var refreshed = cache.candidatesInto(1, 2, 3, 1.5, 2.5, 3.5, .5, query);
        assertSame(first, refreshed, "The same cell retains its reusable list across passes");
        assertEquals(2, calls.get(), "Candidates must be refreshed after begin/clear");
        assertEquals(2, refreshed.size());
    }
}
