package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model.*;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class PathRetargetTest {
    private Definition loadExample() throws Exception {
        try(var input=getClass().getResourceAsStream("/examples/parameterized_path.vdf.json")) {
            if(input!=null)return VdfLoader.load(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
        Path file=Path.of("core/examples/parameterized_path.vdf.json");
        if(!Files.exists(file))file=Path.of("examples/parameterized_path.vdf.json");
        return VdfLoader.load(Files.readString(file));
    }

    @Test void retargetKeepsPositionAndFrameAndMovesTerminalPose() throws Exception {
        var instance=CoreEffectInstance.start(loadExample());
        instance.advance(0.5);
        var before=instance.snapshot().components().getFirst();
        instance.updatePathTarget("bolt",new Vec3(10,1,0));
        var atRetarget=instance.snapshot().components().getFirst();
        assertEquals(before.worldPosition(),atRetarget.worldPosition());
        assertEquals(before.properties().forward(),atRetarget.properties().forward());
        assertEquals(new Vec3(10,1,0),atRetarget.terminalPosition());

        instance.advance(0.1);
        assertTrue(instance.snapshot().components().getFirst().worldPosition().x()>before.worldPosition().x());
    }

    @Test void repeatedTargetChangesAndFrameSteppingStayContinuous() throws Exception {
        var oneStep=CoreEffectInstance.start(loadExample());
        var smallSteps=CoreEffectInstance.start(loadExample());
        oneStep.advance(0.4);smallSteps.advance(0.4);
        oneStep.updatePathTarget("bolt",new Vec3(9,2,0));
        smallSteps.updatePathTarget("bolt",new Vec3(9,2,0));
        oneStep.advance(0.25);
        for(int i=0;i<5;i++)smallSteps.advance(0.05);
        var a=oneStep.snapshot().components().getFirst();
        var b=smallSteps.snapshot().components().getFirst();
        assertEquals(a.worldPosition().x(),b.worldPosition().x(),1e-8);
        assertEquals(a.worldPosition().y(),b.worldPosition().y(),1e-8);

        oneStep.updatePathTarget("bolt",new Vec3(12,3,0));
        assertEquals(a.worldPosition(),oneStep.snapshot().components().getFirst().worldPosition());
        assertEquals(new Vec3(12,3,0),oneStep.snapshot().components().getFirst().terminalPosition());
    }

    @Test void zeroLengthRetargetPreservesTheCurrentPoseAndInvalidTargetsAreRejected() throws Exception {
        var instance=CoreEffectInstance.start(loadExample());
        instance.advance(0.3);
        var before=instance.snapshot().components().getFirst();
        instance.updatePathTarget("bolt",before.worldPosition());
        var after=instance.snapshot().components().getFirst();
        assertEquals(before.worldPosition(),after.worldPosition());
        assertEquals(before.properties().forward(),after.properties().forward());
        var missing=assertThrows(CoreException.class,()->instance.updatePathTarget("missing",Vec3.ZERO));
        assertEquals("CORE_COMPONENT_UNKNOWN",missing.code());
    }

    @Test void durableCheckpointRestoresRetargetedPathAndFrame() throws Exception {
        var definition=loadExample();
        var original=CoreEffectInstance.start(definition);
        original.updateParameters(java.util.Map.of("destination_x",6.0));
        original.advance(0.5);
        original.updatePathTarget("bolt",new Vec3(10,1,0));
        String checkpoint=original.exportCheckpointJson();

        var restored=CoreEffectInstance.start(definition);
        restored.restoreCheckpointJson(checkpoint);
        assertEquals(checkpoint,restored.exportCheckpointJson());
        var originalPose=original.snapshot().components().getFirst();
        var restoredPose=restored.snapshot().components().getFirst();
        assertEquals(originalPose.worldPosition(),restoredPose.worldPosition());
        assertEquals(originalPose.properties().forward(),restoredPose.properties().forward());
        assertEquals(originalPose.terminalPosition(),restoredPose.terminalPosition());

        original.advance(0.1); restored.advance(0.1);
        originalPose=original.snapshot().components().getFirst();
        restoredPose=restored.snapshot().components().getFirst();
        assertEquals(originalPose.worldPosition().x(),restoredPose.worldPosition().x(),1e-12);
        assertEquals(originalPose.worldPosition().y(),restoredPose.worldPosition().y(),1e-12);
        assertEquals(originalPose.properties().forward(),restoredPose.properties().forward());
    }
}
