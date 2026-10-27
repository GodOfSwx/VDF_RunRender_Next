package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;


import java.util.*;
import static dev.archetype.vfx.core.Model.*;

import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Owns emission accounting, integrated counts and rebasing when parameters or phases change. */
final class CoreEmissionPlayback {
    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;
    final double[] emissionOffsets;
    final double[] particleProcessedTotals;
    final double[] emissionResult=new double[2];
    CoreEmissionPlayback(CorePlaybackContext context,CoreComponentTiming timing) {
        this.context=context;this.timing=timing;
        Definition definition=context.definition;
        this.emissionOffsets=new double[definition.components().size()];
        this.particleProcessedTotals=new double[definition.components().size()];
    }

    double particleEmissionTotalAt(Component component, double atPhase, double atEffect) {
        double age = atPhase - component.activationSeconds();
        if (age < -CorePhaseMachine.EPSILON) return 0.0;
        double active = Math.min(Math.max(0.0, age), this.timing.componentLifetime(component));
        double continuous;
        var emission = component.emission();
        if (emission.rateProgram() != null) {
            double rate = ExpressionEvaluator.evaluate(emission.rateProgram(), this.context.parameters.parameterValues, this.context.parameters.exprStack);
            continuous = rate * active;
        } else continuous = emission.ratePerSecond() * active;
        for (int i = 0; i < component.drivers().size(); i++) {
            Driver driver = component.drivers().get(i);
            if (!driver.property().equals("emission.rate")) continue;
            double start = switch (driver.clock()) {
                case ELEMENT_AGE -> 0.0;
                case PHASE_TIME -> component.activationSeconds();
                case EFFECT_TIME -> atEffect - Math.max(0.0, age);
            };
            continuous = driver.integrate(start, start + active);
            break;
        }
        require(Double.isFinite(continuous) && continuous >= -CorePhaseMachine.EPSILON, "CORE_EMISSION_OVERFLOW", component.id(), "Integrated emission count is invalid");
        return component.emission().burstCount() + Math.max(0.0, continuous);
    }

    double particleBirthPhaseTime(Component component, long threshold, double fromPhase, double fromEffect,
                                          double toPhase, double toEffect) {
        double activation = component.activationSeconds();
        double targetContinuous = threshold - component.emission().burstCount() - this.emissionOffsets[this.context.componentIndices.get(component.id())];
        if (targetContinuous <= CorePhaseMachine.EPSILON) return activation;
        boolean hasRateDriver=false;
        for (int i=0;i<component.drivers().size();i++) if (component.drivers().get(i).property().equals("emission.rate")) { hasRateDriver=true; break; }
        if (!hasRateDriver) {
            double rate=ExpressionEvaluator.evaluate(component.emission().rateProgram(),this.context.parameters.parameterValues,this.context.parameters.exprStack);
            if (rate>0) return Math.clamp(activation+targetContinuous/rate,activation,toPhase);
        }
        double low = Math.max(fromPhase, activation), high = toPhase;
        for (int i = 0; i < 52; i++) {
            double mid = (low + high) * 0.5;
            double midEffect = fromEffect + (mid - fromPhase);
            double total = particleEmissionTotalAt(component, mid, midEffect) - component.emission().burstCount();
            if (total + CorePhaseMachine.EPSILON < targetContinuous) low = mid; else high = mid;
        }
        return Math.clamp(high, activation, toPhase);
    }

    void emissionInto(Component component,double age,double active,double[] out) {
        double rate = component.emission().rateProgram() != null
                ? ExpressionEvaluator.evaluate(component.emission().rateProgram(), this.context.parameters.parameterValues, this.context.parameters.exprStack)
                : component.emission().ratePerSecond();
        require(rate >= 0, "CORE_RANGE", component.id(), "Emission rate cannot be negative");
        double count=rate*active;
        var emDrivers = component.drivers();
        for(int i=0;i<emDrivers.size();i++) {
            var driver = emDrivers.get(i);
            if(driver.property().equals("emission.rate")) {
                double time=switch(driver.clock()) { case ELEMENT_AGE -> age; case PHASE_TIME -> this.context.phaseState.phaseTime; case EFFECT_TIME -> this.context.phaseState.effectTime; };
                rate=driver.scalar(time);
                require(rate >= 0, "CORE_RANGE", component.id(), "Emission rate cannot be negative");
                double start=switch(driver.clock()) { case ELEMENT_AGE -> 0; case PHASE_TIME -> component.activationSeconds(); case EFFECT_TIME -> this.context.phaseState.effectTime-this.context.phaseState.phaseTime+component.activationSeconds(); };
                count=driver.integrate(start,start+active);
            }
        }
        out[0]=rate;out[1]=count;
    }

    double rawEmissionTotal(Component component) {
        if(this.context.phaseState.phaseTime+CorePhaseMachine.EPSILON<component.activationSeconds())return 0;
        double age=Math.max(0,CorePlaybackMath.clean(this.context.phaseState.phaseTime-component.activationSeconds()));
        double lifetime = this.timing.componentLifetime(component);
        double active=Math.min(age,lifetime);
        emissionInto(component,age,active,this.emissionResult);
        return component.emission().burstCount()+this.emissionResult[1];
    }

    double[] captureEmissionTotals() {
        var totals=new double[this.emissionOffsets.length];
        for(var component:this.context.definition.components().values()) {
            int index=this.context.componentIndices.get(component.id());
            totals[index]=rawEmissionTotal(component)+this.emissionOffsets[index];
        }
        return totals;
    }

    void rebaseEmission(double[] previousTotals) {
        for(var component:this.context.definition.components().values()) {
            int index=this.context.componentIndices.get(component.id());
            this.emissionOffsets[index]=previousTotals[index]-rawEmissionTotal(component);
        }
    }

    void resetEmissionState() { Arrays.fill(this.emissionOffsets,0); Arrays.fill(this.particleProcessedTotals,0); }
}
