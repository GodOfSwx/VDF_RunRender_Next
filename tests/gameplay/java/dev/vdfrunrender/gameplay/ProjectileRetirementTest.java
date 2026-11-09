package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Expiry and an unloaded boundary must only stop the flight; only a verified block or entity
 * contact may detonate. The stop call must also happen before the blast, so the flight visual cannot
 * continue through the contact, and a stop failure must not suppress the gameplay damage.
 */
class ProjectileRetirementTest {
    @Test
    void blockAndEntityContactsStopThenDetonateExactlyOnce() {
        for (ProjectileFlight.Terminal kind : new ProjectileFlight.Terminal[]{
                ProjectileFlight.Terminal.BLOCK, ProjectileFlight.Terminal.ENTITY}) {
            List<String> trace = new ArrayList<>();
            ProjectileRetirement.retire(event(kind), () -> trace.add("stop"), () -> trace.add("detonate"));
            assertEquals(List.of("stop", "detonate"), trace, kind.name());
        }
    }

    @Test
    void expiryAndUnloadedOnlyStop() {
        for (ProjectileFlight.Terminal kind : new ProjectileFlight.Terminal[]{
                ProjectileFlight.Terminal.EXPIRED, ProjectileFlight.Terminal.UNLOADED}) {
            List<String> trace = new ArrayList<>();
            ProjectileRetirement.retire(event(kind), () -> trace.add("stop"), () -> trace.add("detonate"));
            assertEquals(List.of("stop"), trace, kind.name());
        }
    }

    @Test
    void onlyContactKindsDetonate() {
        for (ProjectileFlight.Terminal kind : ProjectileFlight.Terminal.values()) {
            assertEquals(kind == ProjectileFlight.Terminal.BLOCK || kind == ProjectileFlight.Terminal.ENTITY,
                    ProjectileRetirement.detonates(kind), kind.name());
        }
    }

    @Test
    void aFailedFlightStopStillDetonatesAndRethrowsTheFirstFailure() {
        List<String> trace = new ArrayList<>();
        RuntimeException failure = assertThrows(IllegalStateException.class,
                () -> ProjectileRetirement.retire(event(ProjectileFlight.Terminal.BLOCK),
                        () -> { trace.add("stop"); throw new IllegalStateException("vfx stop failed"); },
                        () -> trace.add("detonate")));

        assertEquals(List.of("stop", "detonate"), trace, "damage is not lost because a visual failed");
        assertEquals("vfx stop failed", failure.getMessage());
    }

    @Test
    void aFailedBlastDoesNotHideTheStopFailure() {
        RuntimeException failure = assertThrows(IllegalStateException.class,
                () -> ProjectileRetirement.retire(event(ProjectileFlight.Terminal.ENTITY),
                        () -> { throw new IllegalStateException("stop"); },
                        () -> { throw new IllegalArgumentException("damage"); }));

        assertEquals("stop", failure.getMessage());
        assertEquals(1, failure.getSuppressed().length);
        assertEquals("damage", failure.getSuppressed()[0].getMessage());
    }

    @Test
    void aFailedBlastAlonePropagatesAndTheVisualWasAlreadyStopped() {
        List<String> trace = new ArrayList<>();
        RuntimeException failure = assertThrows(IllegalArgumentException.class,
                () -> ProjectileRetirement.retire(event(ProjectileFlight.Terminal.ENTITY),
                        () -> trace.add("stop"),
                        () -> { throw new IllegalArgumentException("damage"); }));

        assertEquals(List.of("stop"), trace);
        assertEquals("damage", failure.getMessage());
        assertTrue(failure.getSuppressed().length == 0);
    }

    private static ProjectileFlight.Event event(ProjectileFlight.Terminal kind) {
        return new ProjectileFlight.Event(kind, 1, 0, 0, 0, ProjectileFlight.NO_TARGET);
    }
}
