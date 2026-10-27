package dev.archetype.vfx.core;

import java.util.*;

/**
 * Immutable parameter layout mapping slot indices to parameter specifications.
 * Provides O(1) indexed access and structural fingerprinting.
 */
public final class ParameterLayout {
    public static final ParameterLayout EMPTY = new ParameterLayout(List.of());

    private final ParameterSlot[] slots;
    private final Map<String, Integer> nameToIndex;
    private final double[] defaultValues;
    private final long structuralFingerprint;

    public ParameterLayout(List<ParameterSlot> slotList) {
        Objects.requireNonNull(slotList, "slotList");
        this.slots = new ParameterSlot[slotList.size()];
        var map = new LinkedHashMap<String, Integer>(slotList.size());
        this.defaultValues = new double[slotList.size()];

        long hash = 0xcbf29ce484222325L; // FNV-1a 64-bit basis
        for (int i = 0; i < slotList.size(); i++) {
            ParameterSlot slot = slotList.get(i);
            Objects.requireNonNull(slot, "slot[" + i + "]");
            if (slot.index() != i) {
                throw new CoreException("CORE_PARAM_LAYOUT", slot.name(), "Slot index must match position in layout: " + slot.index() + " != " + i);
            }
            if (map.put(slot.name(), i) != null) {
                throw new CoreException("CORE_DUPLICATE", slot.name(), "Duplicate parameter name in layout: " + slot.name());
            }
            this.slots[i] = slot;
            this.defaultValues[i] = slot.defaultValue();

            if (slot.mutability() == ParameterMutability.STRUCTURAL) {
                hash ^= slot.name().hashCode();
                hash *= 0x100000001b3L;
                hash ^= Double.doubleToLongBits(slot.defaultValue());
                hash *= 0x100000001b3L;
                hash ^= Double.doubleToLongBits(slot.min());
                hash *= 0x100000001b3L;
                hash ^= Double.doubleToLongBits(slot.max());
                hash *= 0x100000001b3L;
            }
        }
        this.nameToIndex = Collections.unmodifiableMap(map);
        this.structuralFingerprint = hash;
    }

    public static ParameterLayout of(Map<String, Model.ParameterSpec> specs,
                                    Map<String, ParameterMutability> mutabilities,
                                    Map<String, Double> defaults) {
        if (specs == null || specs.isEmpty()) {
            return EMPTY;
        }
        var list = new ArrayList<ParameterSlot>(specs.size());
        var sortedNames = new ArrayList<>(specs.keySet());
        Collections.sort(sortedNames);
        int index = 0;
        for (String name : sortedNames) {
            Model.ParameterSpec spec = specs.get(name);
            double defVal = defaults != null && defaults.containsKey(name) ? defaults.get(name) : spec.defaultValue();
            ParameterMutability mut = mutabilities != null && mutabilities.containsKey(name)
                    ? mutabilities.get(name)
                    : (spec.mutability() != null ? spec.mutability() : ParameterMutability.RUNTIME);
            list.add(new ParameterSlot(name, index++, defVal, spec.min(), spec.max(), mut));
        }
        return new ParameterLayout(list);
    }

    public int size() {
        return slots.length;
    }

    public ParameterSlot slot(int index) {
        if (index < 0 || index >= slots.length) {
            throw new CoreException("CORE_PARAM_INDEX", String.valueOf(index), "Parameter slot index out of bounds: " + index);
        }
        return slots[index];
    }

    public ParameterSlot slot(String name) {
        Integer idx = nameToIndex.get(name);
        return idx != null ? slots[idx] : null;
    }

    public int indexOf(String name) {
        Integer idx = nameToIndex.get(name);
        return idx != null ? idx : -1;
    }

    public boolean has(String name) {
        return nameToIndex.containsKey(name);
    }

    public boolean isStructural(int index) {
        return slot(index).mutability() == ParameterMutability.STRUCTURAL;
    }

    public boolean isStructural(String name) {
        Integer idx = nameToIndex.get(name);
        return idx != null && slots[idx].mutability() == ParameterMutability.STRUCTURAL;
    }

    public List<ParameterSlot> slots() {
        return List.of(slots);
    }

    public Map<String, Integer> nameToIndex() {
        return nameToIndex;
    }

    public double[] defaultValues() {
        return defaultValues.clone();
    }

    public double[] createValuesBuffer() {
        return defaultValues.clone();
    }

    public long structuralFingerprint() {
        return structuralFingerprint;
    }
}
