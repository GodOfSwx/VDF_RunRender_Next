package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;


import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Shared live definition, clocks and path/provider tables. Runtime modules read the same authoritative parameter state. */
final class CorePlaybackContext {
    Definition definition;
    final CorePhaseMachine phaseState;
    final SpaceResolver resolver;
    final Map<String, Integer> componentIndices=new HashMap<>();
    final Map<String, TriangleSurfaceSampler> surfaceProviders=new HashMap<>();
    final Map<String, Path> instancePaths=new LinkedHashMap<>();
    final Map<String, Path> componentTargetPaths=new HashMap<>();
    final double[] timeContext=new double[3];
    final SpaceResolver worldResolver;
    final CoreParameterState parameters;
    boolean computeForceIntegrationActive;

    CorePlaybackContext(Definition definition,Vec3 origin,SpaceResolver resolver,SpaceResolver worldResolver,
                        CorePhaseMachine.Runtime runtime) {
        this.worldResolver=worldResolver;
        this.definition=Objects.requireNonNull(definition);
        this.instancePaths.putAll(definition.paths());
        this.resolver=Objects.requireNonNull(resolver);
        if(resolver==worldResolver)for(var c:definition.components().values())
            require(c.orientationFrame()==null||c.orientationFrame().space()==null||c.orientationFrame().space()==Space.WORLD,
                    "CORE_SPACE_UNSUPPORTED",c.id(),"A resolver is required for local orientation frames");
        this.parameters=new CoreParameterState(this);
        for(var entry:new ArrayList<>(this.instancePaths.entrySet()))
            if(entry.getValue().hasDynamicControlPoints()) this.instancePaths.put(entry.getKey(),entry.getValue().withParameters(this.parameters.parameterValues,this.parameters.exprStack));
        this.phaseState=new CorePhaseMachine(definition,origin,runtime);
    }

    void rebuildOutgoing() { phaseState.rebind(definition); }

    Path pathFor(Component component) {
        Path targeted=this.componentTargetPaths.get(component.id());
        return targeted!=null?targeted:component.path()==null?null:this.instancePaths.get(component.path());
    }

    void setTimeContext(Component c) {
        this.timeContext[0] = this.phaseState.effectTime;
        this.timeContext[1] = this.phaseState.phaseTime;
        this.timeContext[2] = c == null ? 0.0 : Math.max(0, CorePlaybackMath.clean(this.phaseState.phaseTime - c.activationSeconds()));
    }
}
