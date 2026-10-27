package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

final class AcceptanceSuiteTest {
    @Test void compactAuthoringAndBufferContract() throws Exception { AuthoringUpgradeTest.main(new String[0]); }
    @Test void vdfPlaybackAndValidationContract() throws Exception {
        CoreAcceptanceTest.main(new String[0]);
    }
    @Test void coreUpgradeContract() throws Exception {
        var test = new CoreUpgradeTest();
        test.testArcLengthOnAllCurves();
        test.testSignalPayloadOrientationAndSurfaceNormal();
        test.testParameterUpdatePolicies();
        test.testExtendedDrivers();
        test.testStaticComponentTransform();
        test.testExtendedParameterExpressions();
    }
}
