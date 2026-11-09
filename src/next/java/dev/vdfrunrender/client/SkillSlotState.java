package dev.vdfrunrender.client;

import java.util.List;

/**
 * Selection state for the five-slot skill hub. Client-side only: it decides which skill the
 * activation key drives, and nothing here is sent to the server as authority.
 *
 * <p>The list is a fixed five entries rather than a growable collection. A hub whose size can change
 * at runtime would need its HUD layout recomputed and its radial menu re-laid-out on every change,
 * for no benefit: the slots are a deliberate design budget, not a registry.
 *
 * <p>Selection is by index and every mutation wraps, so a stale index from a config reload cannot
 * point outside the list.
 *
 * <p>The radial selector is a <em>modal</em> interaction: while it is open, {@link #modal()} is true
 * and the caller must release the mouse. Server-authoritative skill selection cannot coexist with a
 * grabbed mouse, because a grabbed mouse turns every pointer movement into a camera rotation.
 */
final class SkillSlotState {
    /** One hub entry. {@code id} is the stable name used by config and the radial menu. */
    record Slot(String id, String label) {}

    /** The five slots. Order is left-to-right in the HUD and clockwise in the radial menu. */
    static final List<Slot> SLOTS = List.of(
            new Slot("charged_orb", "Orb"),
            new Slot("projectile", "Proj"),
            new Slot("laser", "Laser"),
            new Slot("sweep", "Sweep"),
            new Slot("gravity_orb", "Grav"));

    static final int COUNT = SLOTS.size();

    private static int selected;
    private static int radialOrigin = -1;

    private SkillSlotState() {}

    static int selected() {
        return selected;
    }

    static Slot selectedSlot() {
        return SLOTS.get(selected);
    }

    /** Selects a slot by index, wrapping in both directions. */
    static void select(int index) {
        selected = Math.floorMod(index, COUNT);
    }

    /** Advances to the next slot. */
    static void cycle() {
        selected = (selected + 1) % COUNT;
    }

    /** Opens the radial menu at the current selection so releasing without a hover keeps it. */
    static void openRadial() {
        radialOrigin = selected;
    }

    static boolean radialOpen() {
        return radialOrigin >= 0;
    }

    /** True while the selector owns the pointer; the caller must keep the mouse released. */
    static boolean modal() {
        return radialOrigin >= 0;
    }

    static int radialOrigin() {
        return radialOrigin;
    }

    /**
     * Closes the menu. When {@code commit} is false the selection returns to where it opened, so a
     * drag that ends in the dead zone changes nothing.
     */
    static void closeRadial(boolean commit) {
        if (!commit && radialOrigin >= 0) selected = radialOrigin;
        radialOrigin = -1;
    }

    /** Resets transient UI state on world change; the selection itself is intentionally kept. */
    static void resetTransient() {
        radialOrigin = -1;
    }

    /** True when the named skill is the one the activation key currently drives. */
    static boolean isSelected(String skillId) {
        return SLOTS.get(selected).id().equals(skillId);
    }

    /** The stable id of the selected skill, for key dispatch. */
    static String selectedId() {
        return SLOTS.get(selected).id();
    }
}
