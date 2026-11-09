package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.ChargedOrbSpec;
import dev.vdfrunrender.gameplay.ProjectileTuning;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shared launch seam keeps J and K independent. Both use the same flight/retirement/blast code,
 * but each has its own volley gate, and the per-flight tuning lives on the attachment rather than in
 * a second runtime. This exercises the real {@link ProjectileRuntime.Attachment} shape and the K
 * spec's tuned output without constructing a Minecraft server.
 */
class ChargedOrbRuntimeSeamTest {
    @Test
    void theAttachmentCarriesTheChargedTuningForTheSharedRetirementPath() {
        ProjectileTuning early = ChargedOrbSpec.PROTOTYPE.tuningFor(6);
        ProjectileTuning full = ChargedOrbSpec.PROTOTYPE.tuningFor(30);
        var earlyAttachment = new ProjectileRuntime.Attachment(null, null, null, null, early);
        var fullAttachment = new ProjectileRuntime.Attachment(null, null, null, null, full);

        assertEquals(4.0, earlyAttachment.tuning().damage(), 1e-9);
        assertEquals(2.0, earlyAttachment.tuning().radiusBlocks(), 1e-9);
        assertEquals(10.0, fullAttachment.tuning().damage(), 1e-9);
        assertEquals(4.0, fullAttachment.tuning().radiusBlocks(), 1e-9);
        assertEquals(ProjectileTuning.PROTOTYPE.flight(), earlyAttachment.tuning().flight());
        assertNotEquals(earlyAttachment.tuning().damage(), fullAttachment.tuning().damage());
    }

    @Test
    void jPrototypeAndTheOrbKeepSeparateIndependentGates() {
        assertEquals(40, ProjectileTuning.PROTOTYPE.cooldownTicks());
        assertEquals(40, ChargedOrbSpec.PROTOTYPE.cooldownTicks());
        assertEquals(ProjectileTuning.PROTOTYPE.flight(), ChargedOrbSpec.PROTOTYPE.flight(),
                "the orb reuses J's flight numbers instead of copying new ones");
        // Separate volleys are what make the cooldowns independent even at the same tick count.
        assertNotEquals(ProjectileTuning.PROTOTYPE.maxActive(), 0);
        assertTrue(ChargedOrbSpec.PROTOTYPE.maxActive() > 0);
    }

    @Test
    void anInterruptedChargeProducesNoLaunchTuningToAttach() {
        var engine = new dev.vdfrunrender.gameplay.ChargedOrbEngine(ChargedOrbSpec.PROTOTYPE);
        var owner = java.util.UUID.randomUUID();
        assertTrue(engine.press(owner, 0, 1).accepted());
        assertTrue(engine.interrupt(owner).accepted());
        // There is no accepted release after an interrupt, so no attachment is ever built.
        assertEquals(dev.vdfrunrender.gameplay.ChargedOrbEngine.Outcome.NO_CHARGE,
                engine.release(owner, 40, 1).outcome());
    }
}
