package dev.archetype.vfx.core.v2;

import com.sun.management.ThreadMXBean;
import dev.archetype.vfx.core.v2.benchmark.SelfCollisionBenchmark;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Prevent a separated or immobile fixture from being reported as contact stress. */
class SelfCollisionBenchmarkTest {
    @Test void dualSheetWorkloadMeasuresRealContactsInTheSameCounterWindow() {
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported());
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        var result=SelfCollisionBenchmark.runWorkload("contact regression",6,6,.04,.2,
                SelfCollisionBenchmark.WorkloadType.DUAL_SHEETS,bean);
        assertTrue(result.fullCcdCalls()>0);
        assertTrue(result.contacts()>0);
        assertTrue(result.corrections()>0);
        assertEquals(100,result.bvhRebuilds()+result.bvhRefits(),"Warmup must not leak into measured counters");
        assertEquals(result.queries(),result.cacheProbes());
        assertEquals(0,result.steadyStateAllocBytes());
    }
}
