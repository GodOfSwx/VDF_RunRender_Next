package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import dev.archetype.vfx.core.CoreEffectInstance.SignalPayload;
import static dev.archetype.vfx.core.playback.CorePlaybackMath.clean;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Owns phase clocks, lifecycle state, queued signals and transition scheduling. Particle work enters through a narrow runtime port. */
final class CorePhaseMachine {
    static final double EPSILON=1e-10;
    static final int TRANSITION_LIMIT=1024;
    static final int TRANSITION_HISTORY_LIMIT=256;

    interface Runtime {
        double componentLifetime(Component component);
        double componentCompletionHorizon(Component component);
        double transitionSeconds(Transition transition);
        Vec3 anchorPose(Transition transition);
        void resetEmissionState();
        void processParticleEvents(double fromPhase,double fromEffect,double toPhase,double toEffect);
        boolean preValidateSimulation(double targetEffectTime);
        boolean integrateForceParticlesTo(double targetEffectTime);
        double nextParticleForceBoundary();
    }

    private Definition definition;
    private final Runtime runtime;
    private final Map<String,List<Transition>> outgoing=new HashMap<>();
    final Deque<String> transitionsTaken=new ArrayDeque<>(TRANSITION_HISTORY_LIMIT);
    EffectStatus status=EffectStatus.RUNNING;
    String phaseId;
    Vec3 anchor,anchorNormal=Vec3.UP,anchorDirection=new Vec3(0,0,1);
    SignalPayload lastSignal;
    double effectTime,phaseTime;
    long phaseVisit,transitionCount;
    final String[] pendingSignals=new String[16];
    final SignalPayload[] pendingPayloads=new SignalPayload[16];
    int pendingSignalHead,pendingSignalTail,pendingSignalCount;

    CorePhaseMachine(Definition definition,Vec3 origin,Runtime runtime) {
        this.definition=Objects.requireNonNull(definition);
        this.anchor=Objects.requireNonNull(origin);
        this.runtime=Objects.requireNonNull(runtime);
        this.phaseId=definition.initialPhase();
        rebuildOutgoing();
    }

    void rebind(Definition definition) {
        this.definition=Objects.requireNonNull(definition);
        rebuildOutgoing();
    }

    void advance(double deltaSeconds) {
        advance(deltaSeconds,false);
    }

    /** A factual external signal may win over an automatic transition at the final clock. */
    void advance(double deltaSeconds,boolean deferFinalTransitions) {
        running();
        if (status == EffectStatus.PAUSED || status == EffectStatus.CREATED) return;
        require(Double.isFinite(deltaSeconds)&&deltaSeconds>=0,"CORE_DELTA","deltaSeconds","Finite nonnegative time required");
        require(Double.isFinite(effectTime+deltaSeconds),"CORE_DELTA","deltaSeconds","Clock overflow");
        double remaining=deltaSeconds; int budget=TRANSITION_LIMIT;
        try {
            runtime.processParticleEvents(phaseTime, effectTime, phaseTime, effectTime);
            while(status==EffectStatus.RUNNING) {
                if(deferFinalTransitions&&remaining<=0)break;
                Transition immediate=selectTransition();
                if(immediate!=null) {
                    require(budget-->0,"CORE_TRANSITION_LOOP","composition","Too many transitions in one update");
                    enter(immediate,(SignalPayload)null); continue;
                }
                // selectTransition may complete the effect. Never advance clocks after completion.
                if(status!=EffectStatus.RUNNING || remaining<=0) break;
                double next=nextBoundary();
                double step=Math.min(remaining, next==Double.POSITIVE_INFINITY ? remaining : next-phaseTime);
                double forceBoundary=runtime.nextParticleForceBoundary();
                if(Double.isFinite(forceBoundary))step=Math.min(step,forceBoundary-effectTime);
                require(step>0,"CORE_CLOCK_STALL","phaseTime","Clock cannot advance");
                double targetEffect=clean(effectTime+step);
                if (!runtime.preValidateSimulation(targetEffect)) {
                    break;
                }
                double previousPhaseTime=phaseTime, previousEffectTime=effectTime;
                phaseTime=clean(phaseTime+step); effectTime=targetEffect;
                runtime.processParticleEvents(previousPhaseTime, previousEffectTime, phaseTime, effectTime);
                if (!runtime.integrateForceParticlesTo(effectTime)) {
                    phaseTime = previousPhaseTime;
                    effectTime = previousEffectTime;
                    break;
                }
                remaining=Math.max(0,clean(remaining-step));
            }
        } catch(CoreException e) { status=EffectStatus.FAILED; clearPendingSignals(); throw e; }
    }

    void clearPendingSignals() {
        for (int i = 0; i < pendingSignals.length; i++) {
            pendingSignals[i] = null;
            pendingPayloads[i] = null;
        }
        pendingSignalHead = 0;
        pendingSignalTail = 0;
        pendingSignalCount = 0;
    }

    private static final List<Transition> EMPTY_TRANSITIONS = List.of();

    boolean complete(Component c) {
        if (c == null) return true;
        return phaseTime+EPSILON>=runtime.componentCompletionHorizon(c);
    }

    boolean phaseComplete() {
        var p=phase();
        if("COMPONENT".equals(p.completionKind())) {
            var comp = p.completionComponent() == null ? null : definition.components().get(p.completionComponent());
            return complete(comp);
        }
        var ids=p.components();
        int idsSize = ids.size();
        if (idsSize == 0) return true;
        for(int i=0;i<idsSize;i++)if(!complete(definition.components().get(ids.get(i))))return false;
        return true;
    }

    Transition selectTransition() {
        var out = outgoing();
        int outSize = out.size();
        for(int i=0;i<outSize;i++) { var t=out.get(i); if(t.trigger().equals("TIME_REACHED")&&phaseTime+EPSILON>=runtime.transitionSeconds(t)) return t; }
        if(phaseComplete()) {
            for(int i=0;i<outSize;i++) {var t=out.get(i);if(t.trigger().equals("PHASE_COMPLETE"))return t;}
            if(outSize==0) { status=EffectStatus.COMPLETED; clearPendingSignals(); }
        }
        return null;
    }

    void enter(Transition t, SignalPayload payload) {
        Vec3 nextAnchor=anchor;
        if(payload!=null&&payload.position()!=null) nextAnchor=payload.position();
        else if(t.anchorComponent()!=null) nextAnchor=runtime.anchorPose(t);
        anchor=nextAnchor;
        if(payload!=null&&payload.normal()!=null) {
            anchorNormal=payload.normal();
        }
        if(payload!=null&&payload.direction()!=null) {
            anchorDirection=payload.direction();
        }
        phaseId=t.to(); phaseTime=0; phaseVisit++;transitionCount++;runtime.resetEmissionState();
        if(transitionsTaken.size()==TRANSITION_HISTORY_LIMIT)transitionsTaken.removeFirst();
        transitionsTaken.addLast(t.id());
    }

    double nextBoundary() {
        double next=Double.POSITIVE_INFINITY;
        var pComps = phase().components();
        int compCount = pComps.size();
        for(int i=0;i<compCount;i++) {
            var c=definition.components().get(pComps.get(i));
            if(c.activationSeconds()>phaseTime+EPSILON) next=Math.min(next,c.activationSeconds());
            double end=c.activationSeconds()+runtime.componentLifetime(c);
            if(end>phaseTime+EPSILON) next=Math.min(next,end);
            double completionEnd=runtime.componentCompletionHorizon(c);
            if(completionEnd>phaseTime+EPSILON) next=Math.min(next,completionEnd);
        }
        var out = outgoing();
        int outSize = out.size();
        for(int i=0;i<outSize;i++) { var t=out.get(i); if(t.trigger().equals("TIME_REACHED")&&runtime.transitionSeconds(t)>phaseTime+EPSILON)next=Math.min(next,runtime.transitionSeconds(t)); }
        return next;
    }

    Phase phase() { return definition.phases().get(phaseId); }

    List<Transition> outgoing() {
        var list = outgoing.get(phaseId);
        return list != null ? list : EMPTY_TRANSITIONS;
    }

    void running() { require(!status.isTerminal(),"CORE_TERMINAL","instance","Effect is already terminal"); }

    void rebuildOutgoing() {
        outgoing.clear();
        for(var transition:definition.transitions())outgoing.computeIfAbsent(transition.from(),ignored->new ArrayList<>()).add(transition);
    }
}
