package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.definition.InstanceLayoutContract;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Stages and validates parameter changes before committing definition, buffers and playback policy. */
final class CoreParameterUpdates {
    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;
    private final CoreEmissionPlayback emission;
    private final CorePresentationEvaluator presentation;
    private final CoreParticlePlayback particles;

    CoreParameterUpdates(CorePlaybackContext context,CoreComponentTiming timing,CoreEmissionPlayback emission,
                         CorePresentationEvaluator presentation,CoreParticlePlayback particles) {
        this.context=context;this.timing=timing;this.emission=emission;
        this.presentation=presentation;this.particles=particles;
    }

    void updateParameters(Map<String,Double> parameters) {
        updateParameters(parameters, ParameterUpdatePolicy.PRESERVE_TIME);
    }

    void updateParameters(Map<String,Double> parameters, ParameterUpdatePolicy policy) {
        this.context.phaseState.running();
        Objects.requireNonNull(policy, "policy");
        if (parameters == null || parameters.isEmpty()) {
            if (policy == ParameterUpdatePolicy.RESTART_PHASE) {
                this.context.phaseState.phaseTime = 0;
                this.context.phaseState.phaseVisit++;
                this.emission.resetEmissionState();
            }
            return;
        }

        ParameterLayout layout = this.context.definition.parameterLayout();
        int paramCount = layout.size();

        // Step 1: Copy active parameter values to scratch buffer
        System.arraycopy(this.context.parameters.parameterValues, 0, this.context.parameters.parameterScratch, 0, paramCount);

        // Step 2: Validate and stage updates in parameterScratch
        boolean anyChanged = false;
        for (var entry : parameters.entrySet()) {
            String name = entry.getKey();
            Double supplied = entry.getValue();

            int slotIdx = layout.indexOf(name);
            require(slotIdx >= 0, "CORE_PARAMETER", "parameters", "Undeclared parameter: " + name);
            require(supplied != null && Double.isFinite(supplied), "CORE_PARAMETER", "parameters", "Finite parameter required");

            ParameterSlot slot = layout.slot(slotIdx);
            double clamped = slot.clamp(supplied);

            if (slot.mutability() == ParameterMutability.STRUCTURAL) {
                if (Double.compare(this.context.parameters.parameterValues[slotIdx], clamped) != 0) {
                    throw new CoreException("CORE_PARAMETER_REBUILD_REQUIRED", name,
                            "Structural parameter change requires definition rebuild: " + name);
                }
            }

            if (Double.compare(this.context.parameters.parameterScratch[slotIdx], clamped) != 0) {
                this.context.parameters.parameterScratch[slotIdx] = clamped;
                anyChanged = true;
            }
        }

        double oldDuration = this.timing.currentPhaseDuration(this.context.definition);
        double progress = (oldDuration > 0) ? Math.min(1.0, this.context.phaseState.phaseTime / oldDuration) : 0.0;
        double[] previousEmissionTotals = anyChanged ? this.emission.captureEmissionTotals() : null;
        Definition boundDefinition = this.context.definition;
        boolean hasStructuralDynamic = false;
        String dynamicParameterName = null;
        for (String paramName : parameters.keySet()) {
            if (this.context.definition.dynamicParameters().contains(paramName)) {
                hasStructuralDynamic = true;
                if (dynamicParameterName == null) dynamicParameterName = paramName;
            }
        }

        if (anyChanged) {
            // Validate staged parameters before committing
            validateStagedParameters(this.context.parameters.parameterScratch);

            // Rebuild only paths whose compiled control points reference a changed slot.
            var rebuiltPaths=new LinkedHashMap<String,Path>();
            for(var path:this.context.instancePaths.values()) {
                if(!path.hasDynamicControlPoints())continue;
                boolean affected=false;
                for(int slot=0;slot<paramCount&&!affected;slot++)
                    affected=Double.compare(this.context.parameters.parameterValues[slot],this.context.parameters.parameterScratch[slot])!=0&&path.dependsOnParameter(slot);
                if(affected)rebuiltPaths.put(path.id(),path.withParameters(this.context.parameters.parameterScratch,this.context.parameters.exprStack));
            }

            // Binding reparses structural VDF fields and can fail (for example, when
            // a runtime parameter supplies a fractional value for an integer field).
            // Keep that fallible work ahead of every mutation so failed updates roll back.
            if (hasStructuralDynamic) {
                boundDefinition = VdfLoader.bind(this.context.definition, parameters);
                requireCompatibleInstanceLayout(boundDefinition, dynamicParameterName);
            }

            if (boundDefinition != this.context.definition) {
                this.particles.rebaseChangedForceParticles(this.context.definition, boundDefinition,
                        this.context.phaseState.effectTime);
            }

            // Step 3: Atomic commit - copy scratch into active parameterValues
            System.arraycopy(this.context.parameters.parameterScratch, 0, this.context.parameters.parameterValues, 0, paramCount);
            this.context.instancePaths.putAll(rebuiltPaths);

            // Step 4: Keep activeParameters map in sync for reflection/inspection
            for (var entry : parameters.entrySet()) {
                int slotIdx = layout.indexOf(entry.getKey());
                if (slotIdx >= 0) {
                    this.context.parameters.activeParameters.put(entry.getKey(), this.context.parameters.parameterValues[slotIdx]);
                }
            }

            if (boundDefinition != this.context.definition) {
                this.context.definition = boundDefinition;
                this.context.rebuildOutgoing();
            }

            // Step 5: Advance parameterVersion
            this.context.parameters.parameterVersion++;
        }

        // Step 6: Apply update policy
        switch (policy) {
            case PRESERVE_PROGRESS -> {
                if (anyChanged) {
                    double newDuration = this.timing.currentPhaseDuration(this.context.definition);
                    if (newDuration > 0 && oldDuration > 0) {
                        this.context.phaseState.phaseTime = CorePlaybackMath.clean(progress * newDuration);
                    }
                }
            }
            case RESTART_PHASE -> {
                this.context.phaseState.phaseTime = 0;
                this.context.phaseState.phaseVisit++;
                this.emission.resetEmissionState();
            }
            case PRESERVE_TIME -> {}
        }
        if (anyChanged && policy != ParameterUpdatePolicy.RESTART_PHASE && previousEmissionTotals != null) {
            this.emission.rebaseEmission(previousEmissionTotals);
        }
    }

    void requireCompatibleInstanceLayout(Definition candidate, String parameterName) {
        String[] candidateComponentIds = candidate.components().keySet().toArray(String[]::new);
        if (!Arrays.equals(this.particles.store.particleComponentIds, candidateComponentIds)) {
            throw new CoreException("CORE_PARAMETER_REBUILD_REQUIRED", parameterName,
                    "Changing component topology requires rebuilding the effect instance");
        }
        for (int i = 0; i < this.particles.store.particleComponentIds.length; i++) {
            Component component = candidate.components().get(this.particles.store.particleComponentIds[i]);
            ParticleSimulationSpec simulation = component.emission().particleSimulation();
            int capacity = simulation == null ? 0 : simulation.capacity();
            int trailPoints = simulation == null || simulation.trail() == null ? 0 : simulation.trail().maxPoints();
            if (capacity != this.particles.store.particlePoolCapacities[i] || trailPoints != this.particles.store.particleTrailMaxPoints[i]) {
                throw new CoreException("CORE_PARAMETER_REBUILD_REQUIRED", parameterName,
                        "Changing particle or trail capacity requires rebuilding the effect instance");
            }
        }
        String layoutMismatch = InstanceLayoutContract.firstMismatch(this.context.definition, candidate);
        if (layoutMismatch != null) {
            throw new CoreException("CORE_PARAMETER_REBUILD_REQUIRED", parameterName, layoutMismatch);
        }
    }

    void validateStagedParameters(double[] stagedParams) {
        for (var t : this.context.definition.transitions()) {
            if (t.secondsProgram() != null) {
                double sec = ExpressionEvaluator.evaluate(t.secondsProgram(), stagedParams, this.context.parameters.exprStack);
                require(Double.isFinite(sec) && sec >= 0, "CORE_RANGE", t.id(), "Transition duration cannot be negative");
            }
        }
        for (var c : this.context.definition.components().values()) {
            if (c.emission() != null) {
                if (c.emission().lifetimeProgram() != null) {
                    double lt = ExpressionEvaluator.evaluate(c.emission().lifetimeProgram(), stagedParams, this.context.parameters.exprStack);
                    require(Double.isFinite(lt) && lt >= 0, "CORE_RANGE", c.id(), "Element lifetime cannot be negative");
                    double tail=c.emission().particleSimulation()==null?0.0
                            :c.emission().particleSimulation().particleLifetimeSeconds()>=0
                            ?c.emission().particleSimulation().particleLifetimeSeconds():lt;
                    require(Double.isFinite(c.activationSeconds()+lt+tail),"CORE_RANGE",c.id(),"Particle completion horizon overflow");
                }
                if (c.emission().rateProgram() != null) {
                    double r = ExpressionEvaluator.evaluate(c.emission().rateProgram(), stagedParams, this.context.parameters.exprStack);
                    require(Double.isFinite(r) && r >= 0, "CORE_RANGE", c.id(), "Emission rate cannot be negative");
                }
                if (c.emission().motion() != null) {
                    var motion = c.emission().motion();
                    if (motion.dimensionsProgram() != null) {
                        ExpressionEvaluator.evaluateVector(motion.dimensionsProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack, this.presentation.motionDimScratch);
                        require(Double.isFinite(this.presentation.motionDimScratch[0]) && this.presentation.motionDimScratch[0] >= 0
                                && Double.isFinite(this.presentation.motionDimScratch[1]) && this.presentation.motionDimScratch[1] >= 0
                                && Double.isFinite(this.presentation.motionDimScratch[2]) && this.presentation.motionDimScratch[2] >= 0,
                                "CORE_RANGE", c.id(), "Motion dimensions cannot be negative");
                    }
                    if (motion.dragProgram() != null) {
                        double drag = ExpressionEvaluator.evaluate(motion.dragProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                        require(Double.isFinite(drag) && drag >= 0.0 && drag <= 1.0, "CORE_RANGE", c.id(), "Motion drag must be within [0, 1]");
                    }
                }
            }
            this.context.setTimeContext(c);
            if(c.emission().motion()!=null && c.emission().motion().spline()!=null) {
                var spawn=c.emission().motion().spline();
                var geometry=(SplineMeshGeometry)this.context.definition.geometries().get(spawn.geometry()).spec();
                if(geometry.hasDynamicControlPoints())SplineControlPoints.evaluate(geometry,stagedParams,this.context.timeContext,this.context.parameters.exprStack,this.presentation.splineControlScratch,0);
                else for(int i=0;i<geometry.controlPoints().size();i++) {
                    var p=geometry.controlPoints().get(i);this.presentation.splineControlScratch[i*3]=p.x();this.presentation.splineControlScratch[i*3+1]=p.y();this.presentation.splineControlScratch[i*3+2]=p.z();
                }
                if(spawn.requiresFrame()) {
                    SplineFrameBuffer.validateTangents(this.presentation.splineControlScratch,geometry.controlPoints().size(),geometry.subdivisions());
                }
            }
            if (c.offsetProgram() != null) {
                ExpressionEvaluator.evaluateVector(c.offsetProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack, this.presentation.vecOffsetScratch);
                for (double value : this.presentation.vecOffsetScratch) require(Double.isFinite(value), "CORE_VEC3", c.id(), "Offset overflow");
            }
            if (c.scaleProgram() != null) {
                ExpressionEvaluator.evaluateVector(c.scaleProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack, this.presentation.scaleValue);
                for (double value : this.presentation.scaleValue) require(Double.isFinite(value) && value >= 0, "CORE_RANGE", c.id(), "Scale must be finite and non-negative");
            }
            if (c.rotationProgram() != null) {
                ExpressionEvaluator.evaluateVector(c.rotationProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack, this.presentation.rotationValue);
                for (double value : this.presentation.rotationValue) require(Double.isFinite(value), "CORE_VEC3", c.id(), "Rotation overflow");
            }
            var material = this.context.definition.materials().get(c.material());
            var presentationGeometry=this.context.definition.geometries().get(c.geometry());
            PresentationChannels.evaluate(presentationGeometry==null?null:presentationGeometry.spec(),
                    material==null || material.spec()==null ? null : material.spec().surface(),
                    stagedParams,this.context.timeContext,this.context.parameters.exprStack,this.presentation.presentationScratch,0);
            SplineControlPoints.evaluate(presentationGeometry==null?null:presentationGeometry.spec(),stagedParams,this.context.timeContext,this.context.parameters.exprStack,this.presentation.splineControlScratch,0);
            if (material != null) validateStagedMaterial(material, stagedParams, c.id());
        }
        for (var m : this.context.definition.materials().values()) {
            if (m.spec() != null && m.spec().surface() != null) {
                var surf = m.spec().surface();
                if (surf.roughnessProgram() != null) {
                    double r = ExpressionEvaluator.evaluate(surf.roughnessProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(r) && r >= 0.0 && r <= 1.0, "CORE_RANGE", m.id(), "Roughness must be within [0, 1]");
                }
                if (surf.normalStrengthProgram() != null) {
                    double ns = ExpressionEvaluator.evaluate(surf.normalStrengthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(ns) && ns >= 0.0 && ns <= 4.0, "CORE_RANGE", m.id(), "Normal strength must be within [0, 4]");
                }
                if (surf.alphaCutoffProgram() != null) {
                    double ac = ExpressionEvaluator.evaluate(surf.alphaCutoffProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(ac) && ac >= 0.0 && ac <= 1.0, "CORE_RANGE", m.id(), "Alpha cutoff must be within [0, 1]");
                }
            }
        }
        for (var g : this.context.definition.geometries().values()) {
            if (g.spec() != null) {
                var spec = g.spec();
                if (spec instanceof BillboardGeometry bg) {
                    double w = ExpressionEvaluator.evaluate(bg.widthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double h = ExpressionEvaluator.evaluate(bg.heightProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(w) && w >= 0.0, "CORE_RANGE", g.id(), "Billboard width must be non-negative");
                    require(Double.isFinite(h) && h >= 0.0, "CORE_RANGE", g.id(), "Billboard height must be non-negative");
                } else if (spec instanceof AnnulusGeometry ag) {
                    double inR = ExpressionEvaluator.evaluate(ag.innerRadiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double outR = ExpressionEvaluator.evaluate(ag.outerRadiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(inR) && inR >= 0.0, "CORE_RANGE", g.id(), "Annulus inner radius must be non-negative");
                    require(Double.isFinite(outR) && outR >= 0.0, "CORE_RANGE", g.id(), "Annulus outer radius must be non-negative");
                    require(inR <= outR, "CORE_RANGE", g.id(), "Annulus inner radius must be <= outer radius");
                } else if (spec instanceof ArcBladeGeometry abg) {
                    double r = ExpressionEvaluator.evaluate(abg.centerlineRadiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double w = ExpressionEvaluator.evaluate(abg.widthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(r) && r > 0.0, "CORE_RANGE", g.id(), "Arc blade centerline radius must be positive");
                    require(Double.isFinite(w) && w > 0.0, "CORE_RANGE", g.id(), "Arc blade width must be positive");
                    require(w < 2.0 * r, "CORE_RANGE", g.id(), "Arc blade width must be strictly less than 2 * centerline_radius");
                } else if (spec instanceof RingShellGeometry rsg) {
                    double r = ExpressionEvaluator.evaluate(rsg.centerlineRadiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double w = ExpressionEvaluator.evaluate(rsg.widthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(r) && r > 0.0, "CORE_RANGE", g.id(), "Ring shell centerline radius must be positive");
                    require(Double.isFinite(w) && w > 0.0, "CORE_RANGE", g.id(), "Ring shell width must be positive");
                    require(w < 2.0 * r, "CORE_RANGE", g.id(), "Ring shell width must be strictly less than 2 * centerline_radius");
                } else if (spec instanceof DirectionalHullGeometry dhg) {
                    double len = ExpressionEvaluator.evaluate(dhg.lengthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double rad = ExpressionEvaluator.evaluate(dhg.radialScaleProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(len) && len >= 0.0, "CORE_RANGE", g.id(), "Directional hull length must be non-negative");
                    require(Double.isFinite(rad) && rad >= 0.0, "CORE_RANGE", g.id(), "Directional hull radial scale must be non-negative");
                } else if (spec instanceof SphereGeometry sg) {
                    double rad = ExpressionEvaluator.evaluate(sg.radiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(rad) && rad >= 0.0, "CORE_RANGE", g.id(), "Sphere radius must be non-negative");
                } else if (spec instanceof CubeGeometry cg) {
                    double size = ExpressionEvaluator.evaluate(cg.sizeProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(size) && size >= 0.000001 && size <= 100.0,
                            "CORE_RANGE", g.id(), "Cube size must be within [0.000001, 100]");
                } else if (spec instanceof PyramidGeometry pg) {
                    double base = ExpressionEvaluator.evaluate(pg.baseSizeProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double height = ExpressionEvaluator.evaluate(pg.heightProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(base) && base >= 0.000001 && base <= 100.0,
                            "CORE_RANGE", g.id(), "Pyramid base size must be within [0.000001, 100]");
                    require(Double.isFinite(height) && height >= 0.000001 && height <= 100.0,
                            "CORE_RANGE", g.id(), "Pyramid height must be within [0.000001, 100]");
                } else if (spec instanceof ConeGeometry cg) {
                    double rad = ExpressionEvaluator.evaluate(cg.radiusProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    double h = ExpressionEvaluator.evaluate(cg.heightProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
                    require(Double.isFinite(rad) && rad >= 0.0, "CORE_RANGE", g.id(), "Cone radius must be non-negative");
                    require(Double.isFinite(h) && h >= 0.0, "CORE_RANGE", g.id(), "Cone height must be non-negative");
                }
            }
        }
    }

    void validateStagedMaterial(Material material, double[] stagedParams, String componentId) {
        if (material.colorProgram() != null) {
            ExpressionEvaluator.evaluateVector(material.colorProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack, this.presentation.colorValue);
            for (double value : this.presentation.colorValue) require(Double.isFinite(value) && value >= 0 && value <= 1,
                    "CORE_RANGE", componentId, "Color channel must be finite and in [0, 1]");
        }
        if (material.opacityProgram() != null) {
            double opacity = ExpressionEvaluator.evaluate(material.opacityProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(opacity) && opacity >= 0 && opacity <= 1,
                    "CORE_RANGE", componentId, "Opacity must be finite and in [0, 1]");
        }
        if (material.dissolveProgram() != null) {
            double dissolve = ExpressionEvaluator.evaluate(material.dissolveProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(dissolve) && dissolve >= 0 && dissolve <= 1,
                    "CORE_RANGE", componentId, "Dissolve must be finite and in [0, 1]");
        }
        if (material.emissionProgram() != null) {
            double emission = ExpressionEvaluator.evaluate(material.emissionProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(emission) && emission >= 0,
                    "CORE_RANGE", componentId, "Emission intensity must be finite and non-negative");
        }
        if (material.spec() == null || material.spec().surface() == null) return;
        var surface = material.spec().surface();
        if (surface.roughnessProgram() != null) {
            double value = ExpressionEvaluator.evaluate(surface.roughnessProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(value) && value >= 0 && value <= 1,
                    "CORE_RANGE", componentId, "Roughness must be within [0, 1]");
        }
        if (surface.normalStrengthProgram() != null) {
            double value = ExpressionEvaluator.evaluate(surface.normalStrengthProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(value) && value >= 0 && value <= 4,
                    "CORE_RANGE", componentId, "Normal strength must be within [0, 4]");
        }
        if (surface.alphaCutoffProgram() != null) {
            double value = ExpressionEvaluator.evaluate(surface.alphaCutoffProgram(), stagedParams, this.context.timeContext, this.context.parameters.exprStack);
            require(Double.isFinite(value) && value >= 0 && value <= 1,
                    "CORE_RANGE", componentId, "Alpha cutoff must be within [0, 1]");
        }
    }
}
