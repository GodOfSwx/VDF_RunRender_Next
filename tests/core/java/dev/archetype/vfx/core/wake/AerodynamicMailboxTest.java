package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 4 Test Suite: AerodynamicMailbox lock-free SPSC triple-buffering protocol.
 *
 * Enforces:
 * 1. 32-bit CAS state machine invariants (mutual exclusion, zero slot overlap).
 * 2. Producer-consumer contract (publish, poll, dirty flag, revision monotonicity).
 * 3. Latest-frame priority when consumer is slow.
 * 4. Idempotent reader retention when consumer is fast.
 * 5. Multi-threaded stress testing (100,000 iterations) verifying zero tearing and zero deadlock.
 * 6. Zero heap allocation in steady-state hot paths (Iron Rule 3).
 */
public class AerodynamicMailboxTest {

    @Nested
    @DisplayName("1. SPSC State Machine & Protocol Invariants")
    class StateMachineInvariantTests {

        @Test
        @DisplayName("Initial state: clean dirty flag, revision 0, distinct slot indices")
        void testInitialStateInvariants() {
            var mailbox = new AerodynamicMailbox(8, 16);
            assertFalse(mailbox.isDirty());
            assertEquals(0L, mailbox.getLatestPublishedRevision());
            assertEquals(0L, mailbox.getLastAcquiredRevision());

            int w = mailbox.getWriterSlotIndex();
            int rdy = mailbox.getReadySlotIndex();
            int r = mailbox.getReaderSlotIndex();

            assertNotEquals(w, rdy, "Writer and ready must be distinct");
            assertNotEquals(w, r, "Writer and reader must be distinct");
            assertNotEquals(rdy, r, "Ready and reader must be distinct");
        }

        @Test
        @DisplayName("Single-threaded publish and poll lifecycle")
        void testSingleThreadedPublishAndPoll() {
            var mailbox = new AerodynamicMailbox(8, 16);

            // 1. Writer prepares buffer
            AerodynamicSnapshot writer = mailbox.getWriterBuffer();
            writer.simulationTick = 100;
            writer.mach = 2.5;
            writer.speed = 857.5;

            // 2. Publish
            long rev = mailbox.publish();
            assertEquals(1L, rev);
            assertTrue(mailbox.isDirty());
            assertEquals(1L, mailbox.getLatestPublishedRevision());

            // 3. Consumer polls
            boolean acquired = mailbox.poll();
            assertTrue(acquired);
            assertFalse(mailbox.isDirty());
            assertEquals(1L, mailbox.getLastAcquiredRevision());

            AerodynamicSnapshot reader = mailbox.getReaderBuffer();
            assertEquals(100, reader.simulationTick);
            assertEquals(2.5, reader.mach, 1e-6);
            assertEquals(857.5, reader.speed, 1e-6);

            // 4. Repeated poll without new publish returns false and preserves reader
            assertFalse(mailbox.poll());
            assertEquals(100, mailbox.getReaderBuffer().simulationTick);
        }

        @Test
        @DisplayName("Fast Consumer: repeated polls when not dirty return false without corrupting state")
        void testFastConsumerIdempotence() {
            var mailbox = new AerodynamicMailbox(8, 16);

            mailbox.getWriterBuffer().simulationTick = 1;
            mailbox.publish();

            assertTrue(mailbox.poll());
            assertEquals(1, mailbox.getReaderBuffer().simulationTick);

            for (int i = 0; i < 20; i++) {
                assertFalse(mailbox.poll());
                assertEquals(1, mailbox.getReaderBuffer().simulationTick);
            }
        }

        @Test
        @DisplayName("Slow Consumer: writer overwrites READY multiple times; consumer receives latest revision")
        void testSlowConsumerLatestPriority() {
            var mailbox = new AerodynamicMailbox(8, 16);

            // Publish 5 consecutive frames before reader polls
            for (int i = 1; i <= 5; i++) {
                AerodynamicSnapshot w = mailbox.getWriterBuffer();
                w.simulationTick = i;
                w.mach = 1.0 + i * 0.5;
                long rev = mailbox.publish();
                assertEquals(i, rev);
            }

            assertTrue(mailbox.isDirty());
            assertEquals(5L, mailbox.getLatestPublishedRevision());

            // Reader polls: must acquire the latest published frame (tick 5)
            assertTrue(mailbox.poll());
            assertEquals(5, mailbox.getReaderBuffer().simulationTick);
            assertEquals(3.5, mailbox.getReaderBuffer().mach, 1e-6);
            assertEquals(5L, mailbox.getLastAcquiredRevision());
            assertFalse(mailbox.isDirty());

            // Slot permutation invariant still holds
            int w = mailbox.getWriterSlotIndex();
            int rdy = mailbox.getReadySlotIndex();
            int r = mailbox.getReaderSlotIndex();

            assertNotEquals(w, rdy);
            assertNotEquals(w, r);
            assertNotEquals(rdy, r);
        }

        @Test
        @DisplayName("Active reader buffer stability: producer publishes repeatedly while consumer holds reader slot without poll")
        void testConsumerRetainsReaderBufferWhileProducerPublishesRepeatedly() {
            var mailbox = new AerodynamicMailbox(8, 16);

            // Step 1: Writer publishes frame 1
            mailbox.getWriterBuffer().simulationTick = 1;
            mailbox.getWriterBuffer().mach = 2.0;
            mailbox.publish();

            // Step 2: Consumer polls and acquires frame 1
            assertTrue(mailbox.poll());
            AerodynamicSnapshot readerSnapshot = mailbox.getReaderBuffer();
            assertEquals(1, readerSnapshot.simulationTick);
            assertEquals(2.0, readerSnapshot.mach, 1e-6);

            // Step 3: Producer publishes 50 consecutive new frames (frames 2 to 51)
            // without the consumer polling again
            for (int tick = 2; tick <= 51; tick++) {
                AerodynamicSnapshot w = mailbox.getWriterBuffer();
                w.simulationTick = tick;
                w.mach = 2.0 + tick * 0.1;
                mailbox.publish();

                // INVARIANT: The reader buffer held by consumer MUST NOT be modified or torn!
                assertEquals(1, readerSnapshot.simulationTick, "Reader snapshot must remain completely immutable at tick 1");
                assertEquals(2.0, readerSnapshot.mach, 1e-6, "Reader snapshot Mach must remain unchanged at 2.0");
                assertEquals(1, mailbox.getReaderBuffer().simulationTick);
            }

            // Step 4: Consumer finally polls: must transition from frame 1 to the newest frame (frame 51)
            assertTrue(mailbox.poll());
            AerodynamicSnapshot newReaderSnapshot = mailbox.getReaderBuffer();
            assertEquals(51, newReaderSnapshot.simulationTick);
            assertEquals(2.0 + 51 * 0.1, newReaderSnapshot.mach, 1e-6);
            assertEquals(51L, mailbox.getLastAcquiredRevision());
        }

        @Test
        @DisplayName("Reset restores clean initial state across all buffers and slot indexes")
        void testResetRestoresInitialState() {
            var mailbox = new AerodynamicMailbox(8, 16);
            mailbox.getWriterBuffer().simulationTick = 999;
            mailbox.publish();
            mailbox.poll();

            mailbox.reset();
            assertFalse(mailbox.isDirty());
            assertEquals(0L, mailbox.getLatestPublishedRevision());
            assertEquals(0L, mailbox.getLastAcquiredRevision());
            assertEquals(0, mailbox.getReaderBuffer().simulationTick);
            assertEquals(0, mailbox.getWriterBuffer().simulationTick);
        }
    }

    @Nested
    @DisplayName("2. Multi-Threaded Concurrency Stress & Zero Tearing")
    class ConcurrencyStressTests {

        @Test
        @DisplayName("High-concurrency SPSC stress (100,000 iterations): zero tearing, monotonic revisions, zero deadlock")
        void testConcurrentProducerConsumerStress() throws InterruptedException {
            var mailbox = new AerodynamicMailbox(16, 32);
            int totalIterations = 100_000;

            AtomicBoolean running = new AtomicBoolean(true);
            AtomicInteger tornReadsDetected = new AtomicInteger(0);
            AtomicInteger slotCollisions = new AtomicInteger(0);
            AtomicLong maxObservedRevision = new AtomicLong(0);
            AtomicInteger successfulReads = new AtomicInteger(0);

            // Producer Thread (Simulation at high frequency)
            Thread producerThread = new Thread(() -> {
                for (int i = 1; i <= totalIterations; i++) {
                    AerodynamicSnapshot w = mailbox.getWriterBuffer();
                    w.simulationTick = i;
                    w.mach = 1.0 + (i % 10);
                    w.speed = 100.0 * (i % 10);
                    // Checksum: speed must equal 100.0 * (mach - 1.0)
                    w.shockApexX = i * 2.0;

                    // Publish
                    mailbox.publish();
                }
                running.set(false);
            }, "Producer-Sim-Thread");

            // Consumer Thread (Renderer polling continuously)
            Thread consumerThread = new Thread(() -> {
                long lastRev = 0;
                while (running.get() || mailbox.isDirty()) {
                    if (mailbox.poll()) {
                        successfulReads.incrementAndGet();
                        AerodynamicSnapshot r = mailbox.getReaderBuffer();

                        long tick = r.simulationTick;
                        double m = r.mach;
                        double s = r.speed;
                        double apexX = r.shockApexX;

                        // Verify Data Integrity & Zero Tearing:
                        double expectedSpeed = 100.0 * (m - 1.0);
                        if (Math.abs(s - expectedSpeed) > 1e-4) {
                            tornReadsDetected.incrementAndGet();
                        }
                        if (Math.abs(apexX - (tick * 2.0)) > 1e-4) {
                            tornReadsDetected.incrementAndGet();
                        }

                        // Verify Monotonic Revisions:
                        long curRev = mailbox.getLastAcquiredRevision();
                        if (curRev < lastRev) {
                            tornReadsDetected.incrementAndGet();
                        }
                        lastRev = curRev;
                        maxObservedRevision.set(curRev);

                        // Verify Slot Mutual Exclusion:
                        int wSlot = mailbox.getWriterSlotIndex();
                        int rSlot = mailbox.getReaderSlotIndex();
                        if (wSlot == rSlot) {
                            slotCollisions.incrementAndGet();
                        }
                    }
                    Thread.onSpinWait();
                }
            }, "Consumer-Render-Thread");

            producerThread.start();
            consumerThread.start();

            producerThread.join(10_000);
            consumerThread.join(10_000);

            assertFalse(producerThread.isAlive(), "Producer thread must terminate");
            assertFalse(consumerThread.isAlive(), "Consumer thread must terminate");

            assertEquals(0, tornReadsDetected.get(), "Zero torn reads permitted across 100,000 cycles");
            assertEquals(0, slotCollisions.get(), "Writer slot must never equal reader slot");
            assertTrue(successfulReads.get() > 0, "Consumer must have successfully read snapshots");
            assertEquals(totalIterations, mailbox.getLatestPublishedRevision(), "All iterations published");
        }
    }

    @Nested
    @DisplayName("3. Zero Heap Allocation in Steady State (Iron Rule 3)")
    class ZeroAllocationTests {

        @Test
        @DisplayName("publish and poll allocate strictly 0 bytes on heap in steady state")
        void testZeroAllocationHotPath() {
            var mailbox = new AerodynamicMailbox(16, 32);

            // JIT Warmup: 30,000 publish-poll iterations
            for (int i = 0; i < 30_000; i++) {
                AerodynamicSnapshot w = mailbox.getWriterBuffer();
                w.simulationTick = i;
                w.mach = 2.0;
                mailbox.publish();
                mailbox.poll();
            }

            ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
            assertTrue(mxBean instanceof com.sun.management.ThreadMXBean);
            com.sun.management.ThreadMXBean sunBean = (com.sun.management.ThreadMXBean) mxBean;
            assertTrue(sunBean.isThreadAllocatedMemorySupported());
            sunBean.setThreadAllocatedMemoryEnabled(true);

            // Steady-state audit: 2,000 iterations
            long before = sunBean.getCurrentThreadAllocatedBytes();
            for (int i = 30_000; i < 32_000; i++) {
                AerodynamicSnapshot w = mailbox.getWriterBuffer();
                w.simulationTick = i;
                w.mach = 2.0;
                mailbox.publish();
                mailbox.poll();
            }
            long after = sunBean.getCurrentThreadAllocatedBytes();
            long allocated = after - before;

            assertEquals(0L, allocated, "SPSC Mailbox publish and poll must allocate strictly 0 bytes on heap (Iron Rule 3)");
        }
    }
}
