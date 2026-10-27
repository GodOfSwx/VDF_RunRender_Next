package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;



import static dev.archetype.vfx.core.Model.*;

import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Evaluates component lifetimes, completion horizons and phase timing from live parameters. */
final class CoreComponentTiming {
    private final CorePlaybackContext context;
    CoreComponentTiming(CorePlaybackContext context) { this.context=context; }

    double componentLifetime(Component c) {
        if (c == null) return 0;
        double lifetime = c.emission().lifetimeProgram() != null
                ? ExpressionEvaluator.evaluate(c.emission().lifetimeProgram(), this.context.parameters.parameterValues, this.context.parameters.exprStack)
                : c.emission().elementLifetimeSeconds();
        require(lifetime >= 0, "CORE_RANGE", c.id(), "Element lifetime cannot be negative");
        return lifetime;
    }

    double componentParticleLifetime(Component c) {
        var spec=c.emission().particleSimulation();
        if(spec==null)return 0;
        double lifetime=spec.particleLifetimeSeconds()>=0?spec.particleLifetimeSeconds():componentLifetime(c);
        return lifetime*(1.0+spec.particleLifetimeVariation());
    }

    double componentCompletionHorizon(Component c) {
        if(c==null)return 0;
        var simulation=c.emission().particleSimulation();
        double trailTail=simulation==null||simulation.trail()==null?0.0:simulation.trail().lifetimeSeconds();
        return c.activationSeconds()+componentLifetime(c)+componentParticleLifetime(c)+trailTail;
    }

    double transitionSeconds(Transition t) {
        double seconds = t.secondsProgram() != null
                ? ExpressionEvaluator.evaluate(t.secondsProgram(), this.context.parameters.parameterValues, this.context.parameters.exprStack)
                : t.seconds();
        require(seconds >= 0, "CORE_RANGE", t.id(), "Transition duration cannot be negative");
        return seconds;
    }

    double currentPhaseDuration(Definition def) {
        Phase p = def.phases().get(this.context.phaseState.phaseId);
        if (p == null) return 0;
        double compDuration = 0;
        if ("COMPONENT".equals(p.completionKind()) && p.completionComponent() != null) {
            Component c = def.components().get(p.completionComponent());
            if (c != null) {
                compDuration = componentCompletionHorizon(c);
            }
        } else {
            for (String cid : p.components()) {
                Component c = def.components().get(cid);
                if (c != null) {
                    compDuration = Math.max(compDuration, componentCompletionHorizon(c));
                }
            }
        }
        double minTimeReached = Double.POSITIVE_INFINITY;
        boolean hasOutgoing = false;
        boolean hasPhaseComplete = false;
        for (Transition t : def.transitions()) {
            if (t.from().equals(this.context.phaseState.phaseId)) {
                hasOutgoing = true;
                if ("TIME_REACHED".equals(t.trigger())) minTimeReached = Math.min(minTimeReached, transitionSeconds(t));
                else if ("PHASE_COMPLETE".equals(t.trigger())) hasPhaseComplete = true;
            }
        }
        double duration = minTimeReached;
        if (!hasOutgoing || hasPhaseComplete) duration = Math.min(duration, compDuration);
        // Signal-driven phases have no deterministic exit time. Their component horizon is
        // still the only useful scale for preserving authored animation progress.
        return Double.isFinite(duration) ? duration : compDuration;
    }

    double componentProgress(Component component) {
        double age=Math.max(0,CorePlaybackMath.clean(this.context.phaseState.phaseTime-component.activationSeconds()));
        double duration=componentLifetime(component);
        return this.context.phaseState.phaseTime+CorePhaseMachine.EPSILON<component.activationSeconds()?0:duration==0?1:Math.min(1,age/duration);
    }
}
