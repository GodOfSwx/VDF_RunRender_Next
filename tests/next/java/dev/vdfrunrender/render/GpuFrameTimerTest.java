package dev.vdfrunrender.render;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GpuFrameTimerTest {
    @Test void controllerRejectsInvalidSamplesAndReducesSlowlyWithCooldown(){
        var timer=new GpuFrameTimer();for(double x:new double[]{0,-1,Double.NaN,Double.POSITIVE_INFINITY})timer.acceptGpuTimeMillis(x);assertEquals(0,timer.completedSampleCount());
        timer.acceptGpuTimeMillis(10);assertEquals(1,timer.qualityScale());timer.acceptGpuTimeMillis(10);assertEquals(.95F,timer.qualityScale(),1e-6);for(int i=0;i<30;i++)timer.acceptGpuTimeMillis(10);assertEquals(.95F,timer.qualityScale(),1e-6);
        for(int i=0;i<1000;i++)timer.acceptGpuTimeMillis(10);assertEquals(.5F,timer.qualityScale(),1e-6);
        for(int i=0;i<2000;i++)timer.acceptGpuTimeMillis(.1);assertEquals(1,timer.qualityScale(),1e-6);assertTrue(timer.describe().contains("samples="));
    }
}
