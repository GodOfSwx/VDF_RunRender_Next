package dev.archetype.vfx.core.wake;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * High-performance, lock-free Single-Producer Single-Consumer (SPSC) Triple-Buffering Mailbox.
 * Decouples the 20Hz discrete physics simulation loop from the high-framerate (>60-144 FPS)
 * rendering engine with zero heap allocations, zero locks, and guaranteed mutual exclusion.
 *
 * Implements:
 * 1. 32-bit atomic CAS state machine encoding 3 distinct buffer slots (WRITER, READY, READER),
 *    a DIRTY bit, and a monotonic revision counter.
 * 2. Mathematical mutual exclusion: WRITER and READER slots never equal each other at any time.
 * 3. Zero state tearing: writer writes to its private writer buffer; reader reads from its private reader buffer.
 * 4. Latest-frame priority: when simulation outpaces renderer, intermediate snapshots in READY are overwritten
 *    without blocking or tearing.
 * 5. Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 * 6. Zero heap allocations during steady-state exchange in hot paths (Iron Rule 3).
 */
public final class AerodynamicMailbox {

    // 32-bit state bit layout:
    // Bits [0..1]:  WRITER_SLOT (0, 1, 2)
    // Bits [2..3]:  READY_SLOT  (0, 1, 2)
    // Bits [4..5]:  READER_SLOT (0, 1, 2)
    // Bit  [6]:     DIRTY_FLAG  (1 = new snapshot published in READY, 0 = clean)
    // Bits [7..31]: REVISION COUNTER (monotonic 25-bit counter, up to 33.5M revisions)
    public static final int WRITER_SHIFT = 0;
    public static final int WRITER_MASK  = 0x03;
    public static final int READY_SHIFT  = 2;
    public static final int READY_MASK   = 0x03 << READY_SHIFT;
    public static final int READER_SHIFT = 4;
    public static final int READER_MASK  = 0x03 << READER_SHIFT;
    public static final int DIRTY_BIT    = 1 << 6;
    public static final int REV_SHIFT    = 7;
    public static final int REV_MASK     = 0x01FFFFFF; // 25 bits

    // Initial slot layout: writer=0, ready=1, reader=2, clean, rev=0
    private static final int INITIAL_STATE = (0 << WRITER_SHIFT) | (1 << READY_SHIFT) | (2 << READER_SHIFT);

    private final AerodynamicSnapshot[] slots;
    private final AtomicInteger stateMachine;

    // Thread-local cached slot references for SPSC callers
    private int currentWriterSlot = 0;
    private int currentReaderSlot = 2;
    private long lastAcquiredRevision = 0;

    public AerodynamicMailbox() {
        this(AerodynamicSnapshot.DEFAULT_MAX_PULSES, AerodynamicSnapshot.DEFAULT_POLYLINE_CAPACITY);
    }

    public AerodynamicMailbox(int maxPulses, int polylineCapacity) {
        this.slots = new AerodynamicSnapshot[3];
        for (int i = 0; i < 3; i++) {
            this.slots[i] = new AerodynamicSnapshot(maxPulses, polylineCapacity);
        }
        this.stateMachine = new AtomicInteger(INITIAL_STATE);
        this.currentWriterSlot = 0;
        this.currentReaderSlot = 2;
        this.lastAcquiredRevision = 0;
    }

    // =========================================================================
    // Producer (Simulation Thread) API
    // =========================================================================

    /**
     * Gets the private writer buffer currently owned exclusively by the producer.
     * The producer mutates this buffer directly with zero risk of concurrency tearing.
     *
     * @return current writer snapshot buffer
     */
    public AerodynamicSnapshot getWriterBuffer() {
        return slots[currentWriterSlot];
    }

    /**
     * Atomically publishes the current writer buffer into the READY slot.
     * Swaps the current WRITER and READY slots, marks the DIRTY bit, and increments the revision counter.
     *
     * Memory Barrier: CAS provides volatile store/release fence, publishing all prior writes.
     *
     * @return the monotonic revision number of the published snapshot
     */
    public long publish() {
        while (true) {
            int current = stateMachine.get();
            int curWriter = (current >> WRITER_SHIFT) & WRITER_MASK;
            int curReady = (current >> READY_SHIFT) & WRITER_MASK;
            int curReader = (current >> READER_SHIFT) & WRITER_MASK;
            int rev = (current >> REV_SHIFT) & REV_MASK;
            int nextRev = (rev + 1) & REV_MASK;

            // Swap writer and ready; reader remains untouched
            int newWriter = curReady;
            int newReady = curWriter;

            int nextState = (newWriter << WRITER_SHIFT)
                          | (newReady << READY_SHIFT)
                          | (curReader << READER_SHIFT)
                          | DIRTY_BIT
                          | (nextRev << REV_SHIFT);

            if (stateMachine.compareAndSet(current, nextState)) {
                this.currentWriterSlot = newWriter;
                return nextRev;
            }
        }
    }

    // =========================================================================
    // Consumer (Render Thread) API
    // =========================================================================

    /**
     * Checks if a new snapshot has been published and atomically acquires it into the READER slot.
     * If a new snapshot is available, swaps READY into READER (old reader becomes new ready)
     * and clears the DIRTY bit.
     *
     * <p><b>Lifecycle & Reference Ownership Contract:</b>
     * <ul>
     *   <li>When {@code poll() == false}: The consumer retains exclusive read ownership of the buffer returned
     *       by {@link #getReaderBuffer()}. The buffer data remains stable and unmodified across frames.</li>
     *   <li>When {@code poll() == true}: Ownership of the previous reader buffer is relinquished. The previous
     *       reader buffer transitions into the {@code READY} slot and may subsequently be recycled by the writer.
     *       The caller <b>must</b> call {@link #getReaderBuffer()} to access the newly acquired snapshot and
     *       <b>must never</b> retain or read from the stale reference from a previous poll.</li>
     * </ul>
     *
     * <p>Memory Barrier: CAS provides volatile load/acquire fence, synchronizing all published writes.
     *
     * @return true if a fresh snapshot was acquired; false if no new snapshot has been published
     */
    public boolean poll() {
        while (true) {
            int current = stateMachine.get();
            if ((current & DIRTY_BIT) == 0) {
                // No new snapshot published since last acquisition
                return false;
            }

            int curWriter = (current >> WRITER_SHIFT) & WRITER_MASK;
            int curReady = (current >> READY_SHIFT) & WRITER_MASK;
            int curReader = (current >> READER_SHIFT) & WRITER_MASK;
            int rev = (current >> REV_SHIFT) & REV_MASK;

            // Swap ready and reader; writer remains untouched
            int newReader = curReady;
            int newReady = curReader;

            int nextState = (curWriter << WRITER_SHIFT)
                          | (newReady << READY_SHIFT)
                          | (newReader << READER_SHIFT)
                          | (rev << REV_SHIFT); // DIRTY_BIT cleared

            if (stateMachine.compareAndSet(current, nextState)) {
                this.currentReaderSlot = newReader;
                this.lastAcquiredRevision = rev;
                return true;
            }
        }
    }

    /**
     * Gets the private reader buffer currently owned exclusively by the consumer.
     * Retains the most recently acquired snapshot even across frames when poll() returns false.
     *
     * @return current reader snapshot buffer
     */
    public AerodynamicSnapshot getReaderBuffer() {
        return slots[currentReaderSlot];
    }

    /**
     * Returns the revision number of the snapshot currently held in the reader buffer.
     * Wraps modulo 2^25 (33,554,432).
     */
    public long getLastAcquiredRevision() {
        return lastAcquiredRevision;
    }

    /**
     * Returns the most recent revision number published by the writer.
     * Wraps modulo 2^25 (33,554,432).
     */
    public long getLatestPublishedRevision() {
        return (stateMachine.get() >> REV_SHIFT) & REV_MASK;
    }

    /**
     * Checks if a new published snapshot is waiting in the READY slot.
     */
    public boolean isDirty() {
        return (stateMachine.get() & DIRTY_BIT) != 0;
    }

    /**
     * Resets mailbox state and clears all 3 snapshot buffers with zero heap allocations.
     *
     * <p><b>Concurrency Contract:</b> This method is strictly intended for quiescent lifecycle
     * transitions (e.g. effect creation, reset, or pool recycling) when producer and consumer
     * are not concurrently executing.
     */
    public void reset() {
        for (int i = 0; i < 3; i++) {
            slots[i].clear();
        }
        stateMachine.set(INITIAL_STATE);
        currentWriterSlot = 0;
        currentReaderSlot = 2;
        lastAcquiredRevision = 0;
    }

    // Package-private inspection methods for verification & unit tests
    int getWriterSlotIndex() {
        return (stateMachine.get() >> WRITER_SHIFT) & WRITER_MASK;
    }

    int getReadySlotIndex() {
        return (stateMachine.get() >> READY_SHIFT) & WRITER_MASK;
    }

    int getReaderSlotIndex() {
        return (stateMachine.get() >> READER_SHIFT) & WRITER_MASK;
    }
}
