package dev.archetype.vfx.core;

import java.util.Arrays;
import java.util.Objects;

/**
 * Compact bytecode instruction program for compiled scalar parameter expressions.
 */
public record ScalarProgram(
        byte[] opcodes,
        int[] operands,
        double[] constants,
        int maxStack
) {
    public static final byte OP_PROCEDURAL = 29;
    public static final byte OP_CONST = 1;
    public static final byte OP_PARAM = 2;
    public static final byte OP_ADD = 3;
    public static final byte OP_SUB = 4;
    public static final byte OP_MUL = 5;
    public static final byte OP_DIV = 6;
    public static final byte OP_NEG = 7;
    public static final byte OP_ABS = 8;
    public static final byte OP_MIN = 9;
    public static final byte OP_MAX = 10;
    public static final byte OP_CLAMP = 11;
    public static final byte OP_REMAP = 12;
    public static final byte OP_REMAP_UNCLAMPED = 13;
    public static final byte OP_LERP = 14;
    public static final byte OP_SMOOTHSTEP = 15;
    public static final byte OP_SIN = 16;
    public static final byte OP_COS = 17;
    public static final byte OP_POW = 18;
    public static final byte OP_SQRT = 19;
    public static final byte OP_MOD = 20;
    public static final byte OP_TIME = 21;
    public static final byte OP_LT = 22, OP_LE = 23, OP_GT = 24, OP_GE = 25, OP_EQ = 26;
    public static final byte OP_JUMP_IF_FALSE = 27, OP_JUMP = 28;

    public ScalarProgram {
        Objects.requireNonNull(opcodes, "opcodes");
        Objects.requireNonNull(operands, "operands");
        Objects.requireNonNull(constants, "constants");
        opcodes = opcodes.clone();
        operands = operands.clone();
        constants = constants.clone();
        if (opcodes.length != operands.length) {
            throw new CoreException("CORE_PROGRAM_CORRUPT", "opcodes", "Opcodes and operands length mismatch");
        }
        if (maxStack < 0) {
            throw new CoreException("CORE_PROGRAM_CORRUPT", "maxStack", "Max stack cannot be negative");
        }
    }

    @Override
    public byte[] opcodes() {
        return opcodes.clone();
    }

    @Override
    public int[] operands() {
        return operands.clone();
    }

    @Override
    public double[] constants() {
        return constants.clone();
    }

    byte[] opcodesInternal() {
        return opcodes;
    }

    int[] operandsInternal() {
        return operands;
    }

    double[] constantsInternal() {
        return constants;
    }

    public static ScalarProgram constant(double value) {
        return new ScalarProgram(
                new byte[]{OP_CONST},
                new int[]{0},
                new double[]{value},
                1
        );
    }

    public static ScalarProgram parameter(int slotIndex) {
        return new ScalarProgram(
                new byte[]{OP_PARAM},
                new int[]{slotIndex},
                new double[0],
                1
        );
    }

    public static ScalarProgram time(Model.Clock clock) {
        Objects.requireNonNull(clock, "clock");
        return new ScalarProgram(
                new byte[]{OP_TIME},
                new int[]{clock.ordinal()},
                new double[0],
                1
        );
    }

    public boolean hasTimeReference() {
        for (byte op : opcodes) {
            if (op == OP_TIME) return true;
        }
        return false;
    }

    public boolean hasExtendedMath() {
        for (byte op : opcodes) {
            if (op == OP_PROCEDURAL || op == OP_SIN || op == OP_COS || op == OP_POW || op == OP_SQRT || op == OP_MOD
                    || op == OP_LT || op == OP_LE || op == OP_GT || op == OP_GE || op == OP_EQ || op == OP_JUMP) return true;
        }
        return false;
    }

    private static final class WeakIdentityCache {
        private static final class Entry extends java.lang.ref.WeakReference<ScalarProgram> {
            final int hash;
            final boolean value;
            Entry next;

            Entry(ScalarProgram referent, boolean value, int hash, Entry next, java.lang.ref.ReferenceQueue<ScalarProgram> queue) {
                super(referent, queue);
                this.value = value;
                this.hash = hash;
                this.next = next;
            }
        }

        private static final int INITIAL_CAPACITY = 256;
        private Entry[] table = new Entry[INITIAL_CAPACITY];
        private final java.lang.ref.ReferenceQueue<ScalarProgram> queue = new java.lang.ref.ReferenceQueue<>();
        private int count = 0;

        private void expungeStale() {
            java.lang.ref.Reference<? extends ScalarProgram> ref;
            while ((ref = queue.poll()) != null) {
                if (ref instanceof Entry entry) {
                    int idx = (entry.hash & 0x7fffffff) % table.length;
                    Entry prev = null;
                    Entry e = table[idx];
                    while (e != null) {
                        if (e == entry) {
                            if (prev == null) table[idx] = e.next;
                            else prev.next = e.next;
                            count--;
                            break;
                        }
                        prev = e;
                        e = e.next;
                    }
                }
            }
        }

        synchronized boolean getOrCompute(ScalarProgram program) {
            expungeStale();
            int h = System.identityHashCode(program);
            int idx = (h & 0x7fffffff) % table.length;
            for (Entry e = table[idx]; e != null; e = e.next) {
                if (e.hash == h && e.get() == program) {
                    return e.value;
                }
            }
            boolean compat = dev.archetype.vfx.core.expression.ExpressionBatches.isBatchCompatible(program.opcodesInternal());
            if (count >= table.length * 3 / 4) {
                resize();
                idx = (h & 0x7fffffff) % table.length;
            }
            table[idx] = new Entry(program, compat, h, table[idx], queue);
            count++;
            return compat;
        }

        private void resize() {
            Entry[] newTable = new Entry[table.length * 2];
            for (int i = 0; i < table.length; i++) {
                Entry e = table[i];
                while (e != null) {
                    Entry next = e.next;
                    ScalarProgram p = e.get();
                    if (p != null) {
                        int idx = (e.hash & 0x7fffffff) % newTable.length;
                        e.next = newTable[idx];
                        newTable[idx] = e;
                    } else {
                        count--;
                    }
                    e = next;
                }
            }
            table = newTable;
        }

        synchronized int size() {
            expungeStale();
            return count;
        }
    }

    private static final WeakIdentityCache BATCH_COMPAT_CACHE = new WeakIdentityCache();

    public boolean isBatchCompatible() {
        return BATCH_COMPAT_CACHE.getOrCompute(this);
    }

    public static int batchCompatCacheSize() {
        return BATCH_COMPAT_CACHE.size();
    }

    public boolean isConstant() {
        return opcodes.length == 1 && opcodes[0] == OP_CONST;
    }

    public double constantValue() {
        if (!isConstant()) {
            throw new IllegalStateException("Program is not a constant");
        }
        return constants[operands[0]];
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ScalarProgram other)) return false;
        return maxStack == other.maxStack
                && Arrays.equals(opcodes, other.opcodes)
                && Arrays.equals(operands, other.operands)
                && Arrays.equals(constants, other.constants);
    }

    @Override
    public int hashCode() {
        int result = Arrays.hashCode(opcodes);
        result = 31 * result + Arrays.hashCode(operands);
        result = 31 * result + Arrays.hashCode(constants);
        result = 31 * result + maxStack;
        return result;
    }

    @Override
    public String toString() {
        return "ScalarProgram[instructions=" + opcodes.length + ", maxStack=" + maxStack + "]";
    }
}
