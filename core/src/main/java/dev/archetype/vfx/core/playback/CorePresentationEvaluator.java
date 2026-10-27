package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;


import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Evaluates poses, transforms and appearance, then writes immutable snapshots or caller-owned presentation buffers. */
final class CorePresentationEvaluator {
    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;
    private final CoreEmissionPlayback emission;
    final FrameBuffer scratch=new FrameBuffer(1);
    private final double[] transformCache,positionCache;
    private final int[] positionCacheEpochs;
    private final int[] transformCacheEpochs;
    private int transformEpoch,transformScopeDepth;
    final double[] point;
    final double[] endpoint;
    final double[] scaleValue=new double[3];
    final double[] rotationValue=new double[3];
    final double[] rightValue=new double[3];
    final double[] upValue=new double[3];
    final double[] forwardValue=new double[3];
    final double[] posDriverValue=new double[3];
    final double[] colorValue=new double[3];
    final double[] resolveScratch=new double[3];
    final double[] vectorOrigin=new double[3];
    final double[] hierarchyTransform;
    final double[] vecOffsetScratch=new double[3];
    final double[] motionDimScratch=new double[3];
    final double[] presentationScratch=new double[PresentationChannels.COUNT];
    final double[] splineControlScratch=new double[SplineControlPoints.STRIDE];
    final double[] presentationPathScratch=new double[9];
    final double[] presentationDriverVector=new double[3];
    final double[] presentationDriverPrevious=new double[3];
    final double[] presentationDriverCurrent=new double[3];
    final double[] orientationConversionScratch=new double[9];
    final double[] orientationEvaluationScratch=new double[9];
    CorePresentationEvaluator(CorePlaybackContext context,CoreComponentTiming timing,CoreEmissionPlayback emission) {
        this.context=context;this.timing=timing;this.emission=emission;
        Definition definition=context.definition;
        this.transformCache=new double[definition.components().size()*15];
        this.positionCache=new double[definition.components().size()*6];
        this.positionCacheEpochs=new int[definition.components().size()*2];
        this.transformCacheEpochs=new int[definition.components().size()];
        int hierarchyCapacity=Math.max(1,definition.components().size()+1)*3;
        this.point=new double[hierarchyCapacity];
        this.endpoint=new double[hierarchyCapacity];
        this.hierarchyTransform=new double[(definition.components().size()+1)*15];
    }

    Vec3 anchorPose(Transition transition) {
        evaluate(context.definition.components().get(transition.anchorComponent()),scratch,0);
        require(!transition.anchorPose().equals("CURRENT")||scratch.states[0]!=ComponentStatus.CREATED,
                "CORE_HANDOFF_POSE",transition.id(),"Current pose is unavailable before activation");
        return transition.anchorPose().equals("TERMINAL")?new Vec3(scratch.endX[0],scratch.endY[0],scratch.endZ[0])
                :new Vec3(scratch.x[0],scratch.y[0],scratch.z[0]);
    }

    FrameBuffer newFrameBuffer() {
        boolean controls=this.context.definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.hasDynamicControlPoints());
        return new FrameBuffer(Math.max(1,this.context.definition.components().size()),controls);
    }

    Snapshot snapshot() {
        var components=new ArrayList<ComponentSnapshot>();
        beginTransformEvaluation();
        try {
            for(var id:this.context.phaseState.phase().components()) components.add(component(this.context.definition.components().get(id)));
        } finally { endTransformEvaluation(); }
        return new Snapshot(this.context.definition.id(),this.context.phaseState.status,this.context.phaseState.effectTime,this.context.phaseState.phaseId,this.context.phaseState.phaseTime,this.context.phaseState.anchor,new ArrayList<>(this.context.phaseState.transitionsTaken),components);
    }

    ComponentSnapshot component(Component c) {
        evaluate(c,this.scratch,0);
        return new ComponentSnapshot(c.id(),this.scratch.states[0],this.scratch.age[0],this.scratch.progress[0],
                new Vec3(this.scratch.x[0],this.scratch.y[0],this.scratch.z[0]),new Vec3(this.scratch.endX[0],this.scratch.endY[0],this.scratch.endZ[0]),
                this.scratch.emitted[0],new Model.Properties(
                new Vec3(this.scratch.scaleX[0],this.scratch.scaleY[0],this.scratch.scaleZ[0]),
                new Vec3(this.scratch.rotationX[0],this.scratch.rotationY[0],this.scratch.rotationZ[0]),
                new Vec3(this.scratch.rightX[0],this.scratch.rightY[0],this.scratch.rightZ[0]),
                new Vec3(this.scratch.upX[0],this.scratch.upY[0],this.scratch.upZ[0]),
                new Vec3(this.scratch.forwardX[0],this.scratch.forwardY[0],this.scratch.forwardZ[0]),
                this.scratch.opacity[0],this.scratch.dissolve[0],this.scratch.rate[0],
                new Vec3(this.scratch.colorR[0],this.scratch.colorG[0],this.scratch.colorB[0]),this.scratch.emission[0],
                this.scratch.roughness[0],this.scratch.normalStrength[0],this.scratch.alphaCutoff[0],
                new Vec3(this.scratch.motionDimX[0],this.scratch.motionDimY[0],this.scratch.motionDimZ[0]),this.scratch.motionDrag[0],
                this.scratch.geomParam0[0],this.scratch.geomParam1[0],new PresentationValues(this.scratch.presentation,0),
                this.scratch.splineControlPointCounts[0]==0?SplineControlValues.EMPTY:new SplineControlValues(this.scratch.splineControlPoints,0,this.scratch.splineControlPointCounts[0])));
    }

    void snapshotInto(FrameBuffer out) {
        Objects.requireNonNull(out,"out");
        var ids=this.context.phaseState.phase().components();
        require(out.ids.length>=ids.size(),"CORE_BUFFER_SIZE","buffer","Insufficient component capacity");
        out.count=ids.size();out.status=this.context.phaseState.status;out.isPaused=(this.context.phaseState.status==EffectStatus.PAUSED);out.metadata=this.context.definition.metadata();
        out.phaseId=this.context.phaseState.phaseId;out.effectTime=this.context.phaseState.effectTime;out.phaseTime=this.context.phaseState.phaseTime;out.phaseVisit=this.context.phaseState.phaseVisit;out.transitionCount=this.context.phaseState.transitionCount;
        out.parameterVersion=this.context.parameters.parameterVersion;
        out.anchorX=this.context.phaseState.anchor.x();out.anchorY=this.context.phaseState.anchor.y();out.anchorZ=this.context.phaseState.anchor.z();
        out.anchorNormalX=this.context.phaseState.anchorNormal.x();out.anchorNormalY=this.context.phaseState.anchorNormal.y();out.anchorNormalZ=this.context.phaseState.anchorNormal.z();
        out.anchorDirX=this.context.phaseState.anchorDirection.x();out.anchorDirY=this.context.phaseState.anchorDirection.y();out.anchorDirZ=this.context.phaseState.anchorDirection.z();
        beginTransformEvaluation();
        try {
            for(int i=0;i<ids.size();i++)evaluate(this.context.definition.components().get(ids.get(i)),out,i);
        } catch(CoreException e){this.context.phaseState.status=EffectStatus.FAILED;out.status=this.context.phaseState.status;throw e;}
        finally { endTransformEvaluation(); }
    }

    private void beginTransformEvaluation() {
        if(transformScopeDepth++==0&&++transformEpoch==0) {
            java.util.Arrays.fill(transformCacheEpochs,0);java.util.Arrays.fill(positionCacheEpochs,0);transformEpoch=1;
        }
    }
    private void endTransformEvaluation() { transformScopeDepth--; }

    void invalidateTransformCache() {
        transformEpoch++;
        if (transformEpoch == 0) {
            java.util.Arrays.fill(transformCacheEpochs, 0);
            java.util.Arrays.fill(positionCacheEpochs, 0);
            transformEpoch = 1;
        }
    }

    void positionAt(Component component, double targetEffectTime, double[] out, int offset) {
        if (component == null) return;
        double savedEffect = this.context.phaseState.effectTime;
        double savedPhase = this.context.phaseState.phaseTime;
        double phaseStart = savedEffect - savedPhase;
        this.context.phaseState.effectTime = targetEffectTime;
        this.context.phaseState.phaseTime = Math.max(0.0, targetEffectTime - phaseStart);
        this.context.setTimeContext(component);
        invalidateTransformCache();
        try {
            positionInto(component, false, out, offset);
        } finally {
            this.context.phaseState.effectTime = savedEffect;
            this.context.phaseState.phaseTime = savedPhase;
            this.context.setTimeContext(component);
            invalidateTransformCache();
        }
    }

    void fullTransformAt(Component component, double targetEffectTime, double[] out, int offset) {
        if (component == null) return;
        double savedEffect = this.context.phaseState.effectTime;
        double savedPhase = this.context.phaseState.phaseTime;
        double phaseStart = savedEffect - savedPhase;
        this.context.phaseState.effectTime = targetEffectTime;
        this.context.phaseState.phaseTime = Math.max(0.0, targetEffectTime - phaseStart);
        this.context.setTimeContext(component);
        invalidateTransformCache();
        try {
            fullTransformInto(component, out, offset);
        } finally {
            this.context.phaseState.effectTime = savedEffect;
            this.context.phaseState.phaseTime = savedPhase;
            this.context.setTimeContext(component);
            invalidateTransformCache();
        }
    }

    void positionOnlyInto(Component component,double[] out) {
        beginTransformEvaluation();
        try {
            positionInto(component,false,this.point,0);
            System.arraycopy(this.point,0,out,0,3);
        } finally { endTransformEvaluation(); }
    }

    void evaluateEmitterInto(Component component,FrameBuffer out,int index) {
        beginTransformEvaluation();
        try {
            positionInto(component,false,this.point,0);
            out.x[index]=this.point[0];out.y[index]=this.point[1];out.z[index]=this.point[2];
            this.context.setTimeContext(component);
            evaluateMotionInto(component,out,index);
        } finally { endTransformEvaluation(); }
    }

    void evaluate(Component c,FrameBuffer out,int index) {
        beginTransformEvaluation();
        try { evaluateValues(c,out,index); }
        finally { endTransformEvaluation(); }
    }

    private void evaluateValues(Component c,FrameBuffer out,int index) {
        double age=Math.max(0,CorePlaybackMath.clean(this.context.phaseState.phaseTime-c.activationSeconds()));
        double duration = this.timing.componentLifetime(c);
        double active=Math.min(age,duration);
        var state=this.context.phaseState.phaseTime+CorePhaseMachine.EPSILON<c.activationSeconds()?ComponentStatus.CREATED
                : age+CorePhaseMachine.EPSILON>=duration?ComponentStatus.COMPLETED:ComponentStatus.ACTIVE;
        double progress=state==ComponentStatus.CREATED?0:duration==0?1:Math.min(1,age/duration);
        var path=this.context.pathFor(c);
        positionInto(c,false,this.point,0);positionInto(c,true,this.endpoint,0);
        this.context.setTimeContext(c);
        var material=this.context.definition.materials().get(c.material());
        if (c.scaleProgram() != null) {
            ExpressionEvaluator.evaluateVector(c.scaleProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, this.scaleValue);
        } else {
            this.scaleValue[0]=c.staticScale().x(); this.scaleValue[1]=c.staticScale().y(); this.scaleValue[2]=c.staticScale().z();
        }
        if (c.rotationProgram() != null) {
            ExpressionEvaluator.evaluateVector(c.rotationProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, this.rotationValue);
        } else {
            this.rotationValue[0]=c.staticRotation().x(); this.rotationValue[1]=c.staticRotation().y(); this.rotationValue[2]=c.staticRotation().z();
        }
        if (material.colorProgram() != null) {
            ExpressionEvaluator.evaluateVector(material.colorProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, this.colorValue);
        } else if (material.spec() != null && material.spec().color() != null) {
            this.colorValue[0] = material.spec().color().red();
            this.colorValue[1] = material.spec().color().green();
            this.colorValue[2] = material.spec().color().blue();
        } else {
            this.colorValue[0]=1; this.colorValue[1]=1; this.colorValue[2]=1;
        }
        double emissionValue=0.0;
        if (material.emissionProgram() != null) {
            emissionValue = ExpressionEvaluator.evaluate(material.emissionProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack);
        } else if (material.spec() != null && material.spec().surface() != null) {
            emissionValue = material.spec().surface().emission();
        }
        if(c.orientation()==OrientationMode.PATH_FRAME&&path!=null) {
            path.frameInto(progress,this.rightValue,this.upValue,this.forwardValue);
        } else if(c.orientation()==OrientationMode.PATH_TANGENT&&path!=null) {
            path.tangentInto(progress,this.forwardValue);CorePlaybackMath.basisFromForward(this.forwardValue,this.rightValue,this.upValue);
        } else if(c.orientation()==OrientationMode.SURFACE_NORMAL) {
            this.forwardValue[0]=this.context.phaseState.anchorNormal.x(); this.forwardValue[1]=this.context.phaseState.anchorNormal.y(); this.forwardValue[2]=this.context.phaseState.anchorNormal.z();
            CorePlaybackMath.normalizeForward(this.forwardValue);CorePlaybackMath.basisFromForward(this.forwardValue,this.rightValue,this.upValue);
        } else {
            this.forwardValue[0]=0;this.forwardValue[1]=0;this.forwardValue[2]=1;
            this.rightValue[0]=1;this.rightValue[1]=0;this.rightValue[2]=0;
            this.upValue[0]=0;this.upValue[1]=1;this.upValue[2]=0;
        }
        if(c.orientationFrame()!=null) {
            localBasisInto(c,this.orientationEvaluationScratch,0);
            System.arraycopy(this.orientationEvaluationScratch,0,this.rightValue,0,3);
            System.arraycopy(this.orientationEvaluationScratch,3,this.upValue,0,3);
            System.arraycopy(this.orientationEvaluationScratch,6,this.forwardValue,0,3);
        }
        double opacity = material.opacityProgram() != null
                ? ExpressionEvaluator.evaluate(material.opacityProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                : material.opacity();
        double dissolve = material.dissolveProgram() != null
                ? ExpressionEvaluator.evaluate(material.dissolveProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                : material.dissolve();
        this.emission.emissionInto(c,age,active,this.emission.emissionResult);
        double rate=this.emission.emissionResult[0],count=this.emission.emissionResult[1];
        var drivers=c.drivers();
        for(int i=0;i<drivers.size();i++) {
            var driver=drivers.get(i);
            double time=switch(driver.clock()) { case ELEMENT_AGE -> age; case PHASE_TIME -> this.context.phaseState.phaseTime; case EFFECT_TIME -> this.context.phaseState.effectTime; };
            switch(driver.property()) {
                case "transform.scale" -> driver.vectorInto(time,this.scaleValue);
                case "transform.rotation" -> driver.vectorInto(time,this.rotationValue);
                case "transform.position" -> { /* Applied once by positionInto, including for parents. */ }
                case "material.color" -> driver.vectorInto(time,this.colorValue);
                case "material.emission" -> emissionValue=driver.scalar(time);
                case "material.opacity" -> opacity=driver.scalar(time);
                case "material.dissolve" -> dissolve=driver.scalar(time);
                case "emission.rate" -> { /* Evaluated by emissionInto. */ }
            }
        }
        applyParentInheritance(c,this.rightValue,this.upValue,this.forwardValue,this.scaleValue);
        require(Double.isFinite(count)&&count>=0&&count<Long.MAX_VALUE-c.emission().burstCount(),"CORE_EMISSION_OVERFLOW",c.id(),"Emission count overflow");
        for(int i=0;i<3;i++) {
            require(Double.isFinite(this.scaleValue[i]),"CORE_VEC3",c.id(),"Scale overflow");
            require(this.scaleValue[i] >= 0, "CORE_RANGE", c.id(), "Scale cannot be negative");
            require(Double.isFinite(this.rotationValue[i])&&Double.isFinite(this.forwardValue[i]),"CORE_VEC3",c.id(),"Orientation overflow");
            require(Double.isFinite(this.rightValue[i])&&Double.isFinite(this.upValue[i]),"CORE_VEC3",c.id(),"Orientation basis overflow");
            require(Double.isFinite(this.colorValue[i]),"CORE_VEC3",c.id(),"Color overflow");
            require(this.colorValue[i] >= 0 && this.colorValue[i] <= 1, "CORE_RANGE", c.id(), "Color channel must be in [0, 1]");
        }
        require(Double.isFinite(opacity)&&Double.isFinite(dissolve)&&Double.isFinite(rate)&&Double.isFinite(emissionValue),"CORE_NUMBER",c.id(),"Property overflow");
        require(opacity >= 0 && opacity <= 1, "CORE_RANGE", c.id(), "Opacity must be in [0, 1]");
        require(dissolve >= 0 && dissolve <= 1, "CORE_RANGE", c.id(), "Dissolve must be in [0, 1]");
        require(rate >= 0, "CORE_RANGE", c.id(), "Emission rate cannot be negative");
        require(emissionValue >= 0, "CORE_RANGE", c.id(), "Emission intensity cannot be negative");

        double roughnessVal = 0.5;
        double normalStrengthVal = 1.0;
        double alphaCutoffVal = 0.0;
        if (material != null && material.spec() != null && material.spec().surface() != null) {
            var surf = material.spec().surface();
            roughnessVal = surf.roughnessProgram() != null
                    ? ExpressionEvaluator.evaluate(surf.roughnessProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                    : surf.roughness();
            normalStrengthVal = surf.normalStrengthProgram() != null
                    ? ExpressionEvaluator.evaluate(surf.normalStrengthProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                    : surf.normalStrength();
            alphaCutoffVal = surf.alphaCutoffProgram() != null
                    ? ExpressionEvaluator.evaluate(surf.alphaCutoffProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                    : surf.alphaCutoff();
        }
        require(Double.isFinite(roughnessVal), "CORE_NUMBER", c.id(), "Roughness overflow");
        require(roughnessVal >= 0 && roughnessVal <= 1, "CORE_RANGE", c.id(), "Roughness must be in [0, 1]");
        require(Double.isFinite(normalStrengthVal), "CORE_NUMBER", c.id(), "Normal strength overflow");
        require(normalStrengthVal >= 0 && normalStrengthVal <= 4, "CORE_RANGE", c.id(), "Normal strength must be in [0, 4]");
        require(Double.isFinite(alphaCutoffVal), "CORE_NUMBER", c.id(), "Alpha cutoff overflow");
        require(alphaCutoffVal >= 0 && alphaCutoffVal <= 1, "CORE_RANGE", c.id(), "Alpha cutoff must be in [0, 1]");

        evaluateMotionInto(c,out,index);

        double geom0 = 0.0, geom1 = 0.0;
        var geom = this.context.definition.geometries().get(c.geometry());
        if (geom != null && geom.spec() != null) {
            var spec = geom.spec();
            if (spec instanceof BillboardGeometry bg) {
                geom0 = bg.widthProgram() != null ? ExpressionEvaluator.evaluate(bg.widthProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : bg.width();
                geom1 = bg.heightProgram() != null ? ExpressionEvaluator.evaluate(bg.heightProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : bg.height();
                require(Double.isFinite(geom0) && geom0 >= 0, "CORE_RANGE", c.id(), "Billboard width must be non-negative");
                require(Double.isFinite(geom1) && geom1 >= 0, "CORE_RANGE", c.id(), "Billboard height must be non-negative");
            } else if (spec instanceof AnnulusGeometry ag) {
                geom0 = ag.innerRadiusProgram() != null ? ExpressionEvaluator.evaluate(ag.innerRadiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : ag.innerRadius();
                geom1 = ag.outerRadiusProgram() != null ? ExpressionEvaluator.evaluate(ag.outerRadiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : ag.outerRadius();
                require(Double.isFinite(geom0) && geom0 >= 0, "CORE_RANGE", c.id(), "Annulus inner radius must be non-negative");
                require(Double.isFinite(geom1) && geom1 >= 0, "CORE_RANGE", c.id(), "Annulus outer radius must be non-negative");
                require(geom0 <= geom1, "CORE_RANGE", c.id(), "Annulus inner radius must be <= outer radius");
            } else if (spec instanceof ArcBladeGeometry abg) {
                geom0 = abg.centerlineRadiusProgram() != null ? ExpressionEvaluator.evaluate(abg.centerlineRadiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : abg.centerlineRadius();
                geom1 = abg.widthProgram() != null ? ExpressionEvaluator.evaluate(abg.widthProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : abg.width();
                require(Double.isFinite(geom0) && geom0 > 0, "CORE_RANGE", c.id(), "Arc blade centerline radius must be positive");
                require(Double.isFinite(geom1) && geom1 > 0, "CORE_RANGE", c.id(), "Arc blade width must be positive");
                require(geom1 < 2.0 * geom0, "CORE_RANGE", c.id(), "Arc blade width must be strictly less than 2 * centerline_radius");
            } else if (spec instanceof RingShellGeometry rsg) {
                geom0 = rsg.centerlineRadiusProgram() != null ? ExpressionEvaluator.evaluate(rsg.centerlineRadiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : rsg.centerlineRadius();
                geom1 = rsg.widthProgram() != null ? ExpressionEvaluator.evaluate(rsg.widthProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : rsg.width();
                require(Double.isFinite(geom0) && geom0 > 0, "CORE_RANGE", c.id(), "Ring shell centerline radius must be positive");
                require(Double.isFinite(geom1) && geom1 > 0, "CORE_RANGE", c.id(), "Ring shell width must be positive");
                require(geom1 < 2.0 * geom0, "CORE_RANGE", c.id(), "Ring shell width must be strictly less than 2 * centerline_radius");
            } else if (spec instanceof DirectionalHullGeometry dhg) {
                geom0 = dhg.lengthProgram() != null ? ExpressionEvaluator.evaluate(dhg.lengthProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : dhg.length();
                geom1 = dhg.radialScaleProgram() != null ? ExpressionEvaluator.evaluate(dhg.radialScaleProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : dhg.radialScale();
                require(Double.isFinite(geom0) && geom0 >= 0, "CORE_RANGE", c.id(), "Directional hull length must be non-negative");
                require(Double.isFinite(geom1) && geom1 >= 0, "CORE_RANGE", c.id(), "Directional hull radial scale must be non-negative");
            } else if (spec instanceof SphereGeometry sg) {
                geom0 = sg.radiusProgram() != null ? ExpressionEvaluator.evaluate(sg.radiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : sg.radius();
                require(Double.isFinite(geom0) && geom0 >= 0, "CORE_RANGE", c.id(), "Sphere radius must be non-negative");
            } else if (spec instanceof ConeGeometry cg) {
                geom0 = cg.radiusProgram() != null ? ExpressionEvaluator.evaluate(cg.radiusProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : cg.radius();
                geom1 = cg.heightProgram() != null ? ExpressionEvaluator.evaluate(cg.heightProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack) : cg.height();
                require(Double.isFinite(geom0) && geom0 >= 0, "CORE_RANGE", c.id(), "Cone radius must be non-negative");
                require(Double.isFinite(geom1) && geom1 >= 0, "CORE_RANGE", c.id(), "Cone height must be non-negative");
            } else if (spec instanceof CubeGeometry cg) {
                geom0 = ExpressionEvaluator.evaluate(cg.sizeProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack);
                require(Double.isFinite(geom0) && geom0 > 0 && geom0 <= 100, "CORE_RANGE", c.id(), "Cube size must be within (0, 100]");
            } else if (spec instanceof PyramidGeometry pg) {
                geom0 = ExpressionEvaluator.evaluate(pg.baseSizeProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack);
                geom1 = ExpressionEvaluator.evaluate(pg.heightProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack);
                require(Double.isFinite(geom0) && geom0 > 0 && geom0 <= 100, "CORE_RANGE", c.id(), "Pyramid base size must be within (0, 100]");
                require(Double.isFinite(geom1) && geom1 > 0 && geom1 <= 100, "CORE_RANGE", c.id(), "Pyramid height must be within (0, 100]");
            }
        }

        out.ids[index]=c.id();out.states[index]=state;out.presentationRoles[index]=c.presentationRole();
        out.geometries[index]=c.geometry();out.materials[index]=c.material();
        out.age[index]=age;out.progress[index]=progress;
        out.x[index]=this.point[0];out.y[index]=this.point[1];out.z[index]=this.point[2];
        out.endX[index]=this.endpoint[0];out.endY[index]=this.endpoint[1];out.endZ[index]=this.endpoint[2];
        out.scaleX[index]=this.scaleValue[0];out.scaleY[index]=this.scaleValue[1];out.scaleZ[index]=this.scaleValue[2];
        out.rotationX[index]=this.rotationValue[0];out.rotationY[index]=this.rotationValue[1];out.rotationZ[index]=this.rotationValue[2];
        out.rightX[index]=this.rightValue[0];out.rightY[index]=this.rightValue[1];out.rightZ[index]=this.rightValue[2];
        out.upX[index]=this.upValue[0];out.upY[index]=this.upValue[1];out.upZ[index]=this.upValue[2];
        out.forwardX[index]=this.forwardValue[0];out.forwardY[index]=this.forwardValue[1];out.forwardZ[index]=this.forwardValue[2];
        out.colorR[index]=this.colorValue[0];out.colorG[index]=this.colorValue[1];out.colorB[index]=this.colorValue[2];
        out.emission[index]=emissionValue;
        out.opacity[index]=opacity;out.dissolve[index]=dissolve;out.rate[index]=rate;
        var presentationGeometry=this.context.definition.geometries().get(c.geometry());
        PresentationChannels.evaluate(presentationGeometry==null?null:presentationGeometry.spec(),
                material==null || material.spec()==null ? null : material.spec().surface(),
                this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,out.presentation,index*PresentationChannels.COUNT);
        out.splineControlPointCounts[index]=SplineControlPoints.evaluate(presentationGeometry==null?null:presentationGeometry.spec(),
                this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,out.splineControlPoints,index*SplineControlPoints.STRIDE);
        out.roughness[index]=roughnessVal;
        out.normalStrength[index]=normalStrengthVal;
        out.alphaCutoff[index]=alphaCutoffVal;
        out.geomParam0[index]=geom0;
        out.geomParam1[index]=geom1;
        int componentIndex=this.context.componentIndices.get(c.id());
        double emittedTotal=state==ComponentStatus.CREATED?this.emission.emissionOffsets[componentIndex]
                :c.emission().burstCount()+count+this.emission.emissionOffsets[componentIndex];
        require(Double.isFinite(emittedTotal)&&emittedTotal>=-CorePhaseMachine.EPSILON&&emittedTotal<Long.MAX_VALUE,
                "CORE_EMISSION_OVERFLOW",c.id(),"Emission total overflow");
        out.emitted[index]=(long)Math.floor(Math.max(0,emittedTotal)+CorePhaseMachine.EPSILON);
    }

    private void evaluateMotionInto(Component c,FrameBuffer out,int index) {
        double mDimX = 0.0, mDimY = 0.0, mDimZ = 0.0, mDrag = 0.0;
        if (c.emission() != null && c.emission().motion() != null) {
            var motion = c.emission().motion();
            if (motion.dimensionsProgram() != null) {
                ExpressionEvaluator.evaluateVector(motion.dimensionsProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, this.motionDimScratch);
                mDimX = this.motionDimScratch[0]; mDimY = this.motionDimScratch[1]; mDimZ = this.motionDimScratch[2];
            } else if (motion.dimensions() != null) {
                mDimX = motion.dimensions().x(); mDimY = motion.dimensions().y(); mDimZ = motion.dimensions().z();
            }
            require(Double.isFinite(mDimX) && Double.isFinite(mDimY) && Double.isFinite(mDimZ), "CORE_VEC3", c.id(), "Motion dimensions overflow");
            require(mDimX >= 0 && mDimY >= 0 && mDimZ >= 0, "CORE_RANGE", c.id(), "Motion dimensions cannot be negative");

            mDrag = motion.dragProgram() != null
                    ? ExpressionEvaluator.evaluate(motion.dragProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack)
                    : motion.drag();
            require(Double.isFinite(mDrag), "CORE_NUMBER", c.id(), "Motion drag overflow");
            require(mDrag >= 0 && mDrag <= 1, "CORE_RANGE", c.id(), "Motion drag must be in [0, 1]");
        }

        out.motionDimX[index]=mDimX;out.motionDimY[index]=mDimY;out.motionDimZ[index]=mDimZ;out.motionDrag[index]=mDrag;
    }

    boolean refinePresentationControls(FrameBuffer previous, FrameBuffer current, int row,
                                               CoreFrameInterpolator.ComponentSample sample) {
        Objects.requireNonNull(current,"current"); Objects.requireNonNull(sample,"sample");
        require(row>=0 && row<current.count && Objects.equals(sample.id,current.ids[row]),
                "CORE_BUFFER_SIZE","presentation.row","Sample must match the current row");
        if(current.parameterVersion!=this.context.parameters.parameterVersion || previous!=null &&
                (previous.parameterVersion!=current.parameterVersion || previous.phaseVisit!=current.phaseVisit))return false;
        var component=this.context.definition.components().get(sample.id);
        var geometry=this.context.definition.geometries().get(component.geometry());
        var material=this.context.definition.materials().get(component.material());
        double t0=this.context.timeContext[0],t1=this.context.timeContext[1],t2=this.context.timeContext[2];
        try {
            this.context.timeContext[0]=sample.effectTime; this.context.timeContext[1]=sample.phaseTime; this.context.timeContext[2]=sample.age;
            PresentationChannels.evaluate(geometry==null?null:geometry.spec(),
                    material==null || material.spec()==null?null:material.spec().surface(),
                    this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,sample.presentation,0);
            sample.splineControlPointCount=SplineControlPoints.evaluate(geometry==null?null:geometry.spec(),
                    this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack,sample.splineControlPoints,0);
            refineAppearance(component,material,geometry,sample);
            refinePresentationDrivers(component,previous,current,row,sample);
        } finally { this.context.timeContext[0]=t0;this.context.timeContext[1]=t1;this.context.timeContext[2]=t2; }
        return true;
    }

    void refinePresentationDrivers(Component c,FrameBuffer previous,FrameBuffer current,int row,
                                           CoreFrameInterpolator.ComponentSample sample) {
        for(int i=0;i<c.drivers().size();i++) {
            var driver=c.drivers().get(i);
            double time=switch(driver.clock()) {
                case ELEMENT_AGE -> sample.age;
                case PHASE_TIME -> sample.phaseTime;
                case EFFECT_TIME -> sample.effectTime;
            };
            switch(driver.property()) {
                case "material.opacity" -> sample.opacity=CorePresentationEvaluator.checkedPresentationScalar(driver.scalar(time),0,1,c.id());
                case "material.dissolve" -> sample.dissolve=CorePresentationEvaluator.checkedPresentationScalar(driver.scalar(time),0,1,c.id());
                case "material.emission" -> sample.emission=CorePresentationEvaluator.checkedPresentationScalar(driver.scalar(time),0,Double.MAX_VALUE,c.id());
                case "material.color" -> {
                    driver.vectorInto(time,this.presentationDriverVector);
                    sample.colorR=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[0],0,1,c.id());
                    sample.colorG=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[1],0,1,c.id());
                    sample.colorB=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[2],0,1,c.id());
                }
                case "transform.scale", "transform.rotation" -> {
                    // A child snapshot contains inherited transforms. Preserve those until
                    // the hierarchy can be sampled from the same pose history as the root.
                    if(c.parentComponent()!=null)continue;
                    driver.vectorInto(time,this.presentationDriverVector);
                    if(driver.property().equals("transform.scale")) {
                        sample.scaleX=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[0],0,Double.MAX_VALUE,c.id());
                        sample.scaleY=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[1],0,Double.MAX_VALUE,c.id());
                        sample.scaleZ=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[2],0,Double.MAX_VALUE,c.id());
                    } else {
                        sample.rotationX=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[0],-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                        sample.rotationY=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[1],-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                        sample.rotationZ=CorePresentationEvaluator.checkedPresentationScalar(this.presentationDriverVector[2],-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                    }
                }
                case "transform.position" -> {
                    if(c.parentComponent()!=null || previous==null || sample.previousRow<0)continue;
                    int prior=sample.previousRow;
                    double before=switch(driver.clock()) {
                        case ELEMENT_AGE -> previous.age[prior];
                        case PHASE_TIME -> previous.phaseTime;
                        case EFFECT_TIME -> previous.effectTime;
                    };
                    double after=switch(driver.clock()) {
                        case ELEMENT_AGE -> current.age[row];
                        case PHASE_TIME -> current.phaseTime;
                        case EFFECT_TIME -> current.effectTime;
                    };
                    double fraction=after>before?Math.clamp((time-before)/(after-before),0,1):1;
                    driver.vectorInto(before,this.presentationDriverPrevious);
                    driver.vectorInto(after,this.presentationDriverCurrent);
                    driver.vectorInto(time,this.presentationDriverVector);
                    sample.x+=this.presentationDriverVector[0]-(this.presentationDriverPrevious[0]+fraction*(this.presentationDriverCurrent[0]-this.presentationDriverPrevious[0]));
                    sample.y+=this.presentationDriverVector[1]-(this.presentationDriverPrevious[1]+fraction*(this.presentationDriverCurrent[1]-this.presentationDriverPrevious[1]));
                    sample.z+=this.presentationDriverVector[2]-(this.presentationDriverPrevious[2]+fraction*(this.presentationDriverCurrent[2]-this.presentationDriverPrevious[2]));
                    CorePresentationEvaluator.checkedPresentationScalar(sample.x,-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                    CorePresentationEvaluator.checkedPresentationScalar(sample.y,-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                    CorePresentationEvaluator.checkedPresentationScalar(sample.z,-Double.MAX_VALUE,Double.MAX_VALUE,c.id());
                }
                default -> { } // emission.rate is integrated exactly by the simulation.
            }
        }
    }

    static double checkedPresentationScalar(double value,double min,double max,String field) {
        require(Double.isFinite(value)&&value>=min&&value<=max,"CORE_RANGE",field,"Presentation driver outside its finite range");
        return value;
    }

    void refineAppearance(Component c,Material m,Geometry geometry,CoreFrameInterpolator.ComponentSample sample) {
        if(!CorePresentationEvaluator.hasDriver(c,"material.opacity"))sample.opacity=renderScalar(m.opacityProgram(),sample.opacity,0,1,c.id());
        if(!CorePresentationEvaluator.hasDriver(c,"material.emission"))sample.emission=renderScalar(m.emissionProgram(),sample.emission,0,Double.MAX_VALUE,c.id());
        if(!CorePresentationEvaluator.hasDriver(c,"material.dissolve"))sample.dissolve=renderScalar(m.dissolveProgram(),sample.dissolve,0,1,c.id());
        if(!CorePresentationEvaluator.hasDriver(c,"material.color")&&m.colorProgram()!=null) {
            sample.colorR=renderScalar(m.colorProgram().x(),sample.colorR,0,1,c.id());
            sample.colorG=renderScalar(m.colorProgram().y(),sample.colorG,0,1,c.id());
            sample.colorB=renderScalar(m.colorProgram().z(),sample.colorB,0,1,c.id());
        }
        if(m.spec()!=null&&m.spec().surface()!=null) {
            var surface=m.spec().surface();
            sample.roughness=renderScalar(surface.roughnessProgram(),sample.roughness,0,1,c.id());
            sample.normalStrength=renderScalar(surface.normalStrengthProgram(),sample.normalStrength,0,4,c.id());
            sample.alphaCutoff=renderScalar(surface.alphaCutoffProgram(),sample.alphaCutoff,0,1,c.id());
        }
        if(geometry==null)return;
        ScalarProgram p0=null,p1=null;boolean shell=false;
        switch(geometry.spec()) {
            case BillboardGeometry g -> {p0=g.widthProgram();p1=g.heightProgram();}
            case AnnulusGeometry g -> {p0=g.innerRadiusProgram();p1=g.outerRadiusProgram();}
            case ArcBladeGeometry g -> {p0=g.centerlineRadiusProgram();p1=g.widthProgram();shell=true;}
            case RingShellGeometry g -> {p0=g.centerlineRadiusProgram();p1=g.widthProgram();shell=true;}
            case SphereGeometry g -> p0=g.radiusProgram();
            case ConeGeometry g -> {p0=g.radiusProgram();p1=g.heightProgram();}
            case DirectionalHullGeometry g -> {p0=g.lengthProgram();p1=g.radialScaleProgram();}
            default -> { }
        }
        double v0=renderScalar(p0,sample.geomParam0,0,Double.MAX_VALUE,c.id());
        double v1=renderScalar(p1,sample.geomParam1,0,Double.MAX_VALUE,c.id());
        if(shell)require(v0>0&&v1>0&&v1<2*v0,"CORE_RANGE",c.id(),"Shell requires a positive inner radius at render time");
        if(geometry.spec() instanceof AnnulusGeometry)require(v0<=v1,"CORE_RANGE",c.id(),"Annulus radii are inverted at render time");
        sample.geomParam0=v0;sample.geomParam1=v1;
    }

    static boolean hasDriver(Component component,String property) {
        for(int i=0;i<component.drivers().size();i++)if(component.drivers().get(i).property().equals(property))return true;
        return false;
    }

    double renderScalar(ScalarProgram program,double interpolated,double min,double max,String field) {
        if(program==null||!program.hasTimeReference())return interpolated;
        double value=ExpressionEvaluator.evaluate(program,this.context.parameters.parameterValues,this.context.timeContext,this.context.parameters.exprStack);
        require(Double.isFinite(value)&&value>=min&&value<=max,"CORE_RANGE",field,"Temporal presentation value outside its finite range");
        return value;
    }

    boolean refinePresentationPath(FrameBuffer previous, FrameBuffer current, int row,
                                          double fraction, CoreFrameInterpolator.ComponentSample sample) {
        int prior=sample.previousRow;
        if(previous==null||prior<0||previous.phaseVisit!=current.phaseVisit||current.phaseVisit!=this.context.phaseState.phaseVisit) return false;
        Component c=this.context.definition.components().get(current.ids[row]);
        Path path=this.context.pathFor(c);
        if(path==null||path.kind().equals("LINEAR")||path.hasDynamicControlPoints()
                ||this.context.componentTargetPaths.containsKey(c.id())||c.parentComponent()!=null||!c.offsetProgram().isConstant()
                ||this.context.resolver!=this.context.worldResolver&&!(this.context.resolver instanceof BufferedSpaceResolver)) return false;
        for(int i=0;i<c.drivers().size();i++) if(c.drivers().get(i).property().equals("transform.position"))return false;
        double t=Math.clamp(fraction,0,1);
        if(!Double.isFinite(t))throw new IllegalArgumentException("Finite interpolation fraction required");
        path.evaluateInto(previous.progress[prior],this.presentationPathScratch,0);
        path.evaluateInto(current.progress[row],this.presentationPathScratch,3);
        path.evaluateInto(sample.progress,this.presentationPathScratch,6);
        var p=this.presentationPathScratch;
        resolveVector(path.space(),p[3]-p[0],p[4]-p[1],p[5]-p[2]);
        double dx=current.x[row]-previous.x[prior],dy=current.y[row]-previous.y[prior],dz=current.z[row]-previous.z[prior];
        double tolerance=1e-7*Math.max(1,Math.hypot(Math.hypot(dx,dy),dz));
        if(Math.hypot(Math.hypot(this.resolveScratch[0]-dx,this.resolveScratch[1]-dy),this.resolveScratch[2]-dz)>tolerance)return false;
        resolveVector(path.space(),p[6]-(p[0]+(p[3]-p[0])*t),p[7]-(p[1]+(p[4]-p[1])*t),p[8]-(p[2]+(p[5]-p[2])*t));
        sample.x+=this.resolveScratch[0];sample.y+=this.resolveScratch[1];sample.z+=this.resolveScratch[2];
        if(c.orientation()==OrientationMode.PATH_FRAME||c.orientation()==OrientationMode.PATH_TANGENT) {
            localBasisInto(c,sample.progress,this.orientationEvaluationScratch,0);
            sample.rightX=this.orientationEvaluationScratch[0];sample.rightY=this.orientationEvaluationScratch[1];sample.rightZ=this.orientationEvaluationScratch[2];
            sample.upX=this.orientationEvaluationScratch[3];sample.upY=this.orientationEvaluationScratch[4];sample.upZ=this.orientationEvaluationScratch[5];
            sample.forwardX=this.orientationEvaluationScratch[6];sample.forwardY=this.orientationEvaluationScratch[7];sample.forwardZ=this.orientationEvaluationScratch[8];
        }
        return true;
    }

    void positionInto(Component component,boolean terminal,double[] out,int offset) {
        beginTransformEvaluation();
        try {
            int index=this.context.componentIndices.get(component.id())*2+(terminal?1:0),base=index*3;
            if(positionCacheEpochs[index]!=transformEpoch) {
                computePositionInto(component,terminal,out,offset);
                System.arraycopy(out,offset,positionCache,base,3);positionCacheEpochs[index]=transformEpoch;
            } else System.arraycopy(positionCache,base,out,offset,3);
        } finally { endTransformEvaluation(); }
    }

    private void computePositionInto(Component component,boolean terminal,double[] out,int offset) {
        double baseX=this.context.phaseState.anchor.x(),baseY=this.context.phaseState.anchor.y(),baseZ=this.context.phaseState.anchor.z();
        if(component.parentComponent()!=null) {
            require(offset+6<=out.length,"CORE_PARENT_DEPTH",component.id(),"Component parent depth exceeds buffer");
            positionInto(this.context.definition.components().get(component.parentComponent()),terminal,out,offset+3);
            baseX=out[offset+3];baseY=out[offset+4];baseZ=out[offset+5];
        }
            var path=this.context.pathFor(component);
        if(path==null) {
            out[offset]=baseX;out[offset+1]=baseY;out[offset+2]=baseZ;
        } else {
            double progress=terminal?1:this.timing.componentProgress(component);
            path.evaluateInto(progress,out,offset);
            resolve(path.space(),out,offset,baseX,baseY,baseZ);
        }
        double dx, dy, dz;
        if (component.offsetProgram() != null) {
            this.context.setTimeContext(component);
            ExpressionEvaluator.evaluateVector(component.offsetProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, this.vecOffsetScratch);
            dx = this.vecOffsetScratch[0]; dy = this.vecOffsetScratch[1]; dz = this.vecOffsetScratch[2];
        } else {
            dx = component.staticOffset().x(); dy = component.staticOffset().y(); dz = component.staticOffset().z();
        }
        var posDrivers = component.drivers();
        for(int i=0;i<posDrivers.size();i++) {
            var driver = posDrivers.get(i);
            if(driver.property().equals("transform.position")) {
                double age=Math.max(0,CorePlaybackMath.clean(this.context.phaseState.phaseTime-component.activationSeconds()));
                double time=switch(driver.clock()) { case ELEMENT_AGE -> age; case PHASE_TIME -> this.context.phaseState.phaseTime; case EFFECT_TIME -> this.context.phaseState.effectTime; };
                driver.vectorInto(time,this.posDriverValue);
                dx+=this.posDriverValue[0];dy+=this.posDriverValue[1];dz+=this.posDriverValue[2];
            }
        }
        if(component.parentComponent()!=null&&component.offsetSpace()==OffsetSpace.PARENT) {
            Component parent=this.context.definition.components().get(component.parentComponent());
            fullTransformInto(parent,this.hierarchyTransform,0);
            dx*=this.hierarchyTransform[9];dy*=this.hierarchyTransform[10];dz*=this.hierarchyTransform[11];
            double tx=this.hierarchyTransform[0]*dx+this.hierarchyTransform[3]*dy+this.hierarchyTransform[6]*dz;
            double ty=this.hierarchyTransform[1]*dx+this.hierarchyTransform[4]*dy+this.hierarchyTransform[7]*dz;
            double tz=this.hierarchyTransform[2]*dx+this.hierarchyTransform[5]*dy+this.hierarchyTransform[8]*dz;
            dx=tx;dy=ty;dz=tz;
            if(orientationSpace(parent)!=Space.WORLD) {
                resolveVector(orientationSpace(parent),dx,dy,dz);
                dx=this.resolveScratch[0];dy=this.resolveScratch[1];dz=this.resolveScratch[2];
            }
        }
        out[offset]+=dx;out[offset+1]+=dy;out[offset+2]+=dz;
        for(int i=0;i<3;i++)require(Double.isFinite(out[offset+i]),"CORE_VEC3",component.id(),"Position overflow");
    }

    void applyParentInheritance(Component component,double[] right,double[] up,double[] forward,double[] scale) {
        if(component.parentComponent()==null)return;
        var parent=this.context.definition.components().get(component.parentComponent());
        fullTransformInto(parent,this.hierarchyTransform,0);
        convertBasisSpace(this.hierarchyTransform,0,orientationSpace(parent),orientationSpace(component));
        if(component.inheritTransform().contains(TransformChannel.ROTATION))
            CorePlaybackMath.prependBasis(this.hierarchyTransform,0,right,up,forward);
        if(component.inheritTransform().contains(TransformChannel.SCALE)) {
            scale[0]*=this.hierarchyTransform[9];scale[1]*=this.hierarchyTransform[10];scale[2]*=this.hierarchyTransform[11];
        }
    }

    void fullTransformInto(Component component,double[] out,int offset) {
        beginTransformEvaluation();
        double t0=this.context.timeContext[0],t1=this.context.timeContext[1],t2=this.context.timeContext[2];
        try {
            int index=this.context.componentIndices.get(component.id()),base=index*15;
            if(transformCacheEpochs[index]!=transformEpoch) {
                computeFullTransformInto(component,out,offset);
                System.arraycopy(out,offset,transformCache,base,15);
                transformCacheEpochs[index]=transformEpoch;
            } else System.arraycopy(transformCache,base,out,offset,15);
        } finally {
            this.context.timeContext[0]=t0;this.context.timeContext[1]=t1;this.context.timeContext[2]=t2;
            endTransformEvaluation();
        }
    }

    private void computeFullTransformInto(Component component,double[] out,int offset) {
        int parentOffset=offset+15;
        localBasisInto(component,out,offset);
        if (component.scaleProgram() != null) {
            this.context.setTimeContext(component);
            ExpressionEvaluator.evaluateVector(component.scaleProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, out, offset + 9);
        } else {
            out[offset+9]=component.staticScale().x();out[offset+10]=component.staticScale().y();out[offset+11]=component.staticScale().z();
        }
        if (component.rotationProgram() != null) {
            this.context.setTimeContext(component);
            ExpressionEvaluator.evaluateVector(component.rotationProgram(), this.context.parameters.parameterValues, this.context.timeContext, this.context.parameters.exprStack, out, offset + 12);
        } else {
            out[offset+12]=component.staticRotation().x();out[offset+13]=component.staticRotation().y();out[offset+14]=component.staticRotation().z();
        }
        double age=Math.max(0,CorePlaybackMath.clean(this.context.phaseState.phaseTime-component.activationSeconds()));
        var ftDrivers = component.drivers();
        for(int i=0;i<ftDrivers.size();i++) {
            var driver = ftDrivers.get(i);
            double time=switch(driver.clock()){case ELEMENT_AGE->age;case PHASE_TIME->this.context.phaseState.phaseTime;case EFFECT_TIME->this.context.phaseState.effectTime;};
            if(driver.property().equals("transform.scale"))driver.vectorInto(time,out,offset+9);
            else if(driver.property().equals("transform.rotation"))driver.vectorInto(time,out,offset+12);
        }
        require(out[offset+9]>=0 && out[offset+10]>=0 && out[offset+11]>=0, "CORE_RANGE", component.id(), "Scale cannot be negative");
        if(component.parentComponent()!=null) {
            require(parentOffset+15<=out.length,"CORE_PARENT_DEPTH",component.id(),"Component parent depth exceeds transform buffer");
            fullTransformInto(this.context.definition.components().get(component.parentComponent()),out,parentOffset);
            convertBasisSpace(out,parentOffset,orientationSpace(this.context.definition.components().get(component.parentComponent())),orientationSpace(component));
            if(component.inheritTransform().contains(TransformChannel.ROTATION))CorePlaybackMath.prependBasis(out,parentOffset,out,offset,offset+3,offset+6);
            if(component.inheritTransform().contains(TransformChannel.SCALE)) {
                out[offset+9]*=out[parentOffset+9];out[offset+10]*=out[parentOffset+10];out[offset+11]*=out[parentOffset+11];
            }
        }
        if(component.orientationFrame()!=null&&component.orientation()==OrientationMode.SURFACE_NORMAL) {
            var gSpec=this.context.definition.geometries().get(component.geometry()).spec();
            if(gSpec instanceof AnnulusGeometry ring) OrientationMath.alignAnnulusSurface(out,offset,ring.plane());
            else if(gSpec instanceof ArcBladeGeometry blade) OrientationMath.alignAnnulusSurface(out,offset,blade.plane());
            else if(gSpec instanceof RingShellGeometry shell) OrientationMath.alignAnnulusSurface(out,offset,shell.plane());
        }
        OrientationMath.constrainPlane(out,offset,component.orientationFrame());
        CorePlaybackMath.applyEuler(out,offset,out[offset+12],out[offset+13],out[offset+14]);
        OrientationMath.constrainPlane(out,offset,component.orientationFrame());
    }

    void localBasisInto(Component component,double[] out,int offset) {
        localBasisInto(component,this.timing.componentProgress(component),out,offset);
    }

    void localBasisInto(Component component,double progress,double[] out,int offset) {
        var path=this.context.pathFor(component);
        if(component.orientation()==OrientationMode.PATH_FRAME&&path!=null)
            path.frameInto(progress,out,offset,out,offset+3,out,offset+6);
        else if(component.orientation()==OrientationMode.PATH_TANGENT&&path!=null) {
            path.tangentInto(progress,out,offset+6);CorePlaybackMath.basisFromForward(out,offset+6,out,offset,out,offset+3);
        } else if(component.orientation()==OrientationMode.SURFACE_NORMAL) {
            out[offset+6]=this.context.phaseState.anchorNormal.x();out[offset+7]=this.context.phaseState.anchorNormal.y();out[offset+8]=this.context.phaseState.anchorNormal.z();
            CorePlaybackMath.normalizeForward(out,offset+6);CorePlaybackMath.basisFromForward(out,offset+6,out,offset,out,offset+3);
        } else {
            out[offset]=1;out[offset+1]=0;out[offset+2]=0;
            out[offset+3]=0;out[offset+4]=1;out[offset+5]=0;
            out[offset+6]=0;out[offset+7]=0;out[offset+8]=1;
        }
        if(component.orientationFrame()!=null) {
            Space source=component.orientation()==OrientationMode.SURFACE_NORMAL?Space.WORLD:
                    (component.orientation()==OrientationMode.PATH_FRAME||component.orientation()==OrientationMode.PATH_TANGENT)
                    &&path!=null?path.space():orientationSpace(component);
            convertBasisSpace(out,offset,source,orientationSpace(component));
        }
    }

    Space orientationSpace(Component component) {
        if(component.orientationFrame()!=null&&component.orientationFrame().space()!=null)return component.orientationFrame().space();
        var path=this.context.pathFor(component);return path==null?Space.WORLD:path.space();
    }

    void convertBasisSpace(double[] matrix,int offset,Space source,Space destination) {
        if(source==destination)return;
        for(int col=0;col<3;col++) {
            int p=offset+col*3;resolveVector(source,matrix[p],matrix[p+1],matrix[p+2]);
            matrix[p]=this.resolveScratch[0];matrix[p+1]=this.resolveScratch[1];matrix[p+2]=this.resolveScratch[2];
        }
        if(destination==Space.WORLD)return;
        for(int col=0;col<3;col++) {
            resolveVector(destination,col==0?1:0,col==1?1:0,col==2?1:0);
            System.arraycopy(this.resolveScratch,0,this.orientationConversionScratch,col*3,3);
        }
        var b=this.orientationConversionScratch;
        double a=b[0],d=b[1],g=b[2],c=b[6],f=b[7],i=b[8],e=b[4],h=b[5],v=b[3];
        double determinant=a*(e*i-f*h)-v*(d*i-f*g)+c*(d*h-e*g);
        require(Double.isFinite(determinant)&&Math.abs(determinant)>1e-12,"CORE_ORIENTATION_FRAME", "space","Orientation resolver must be invertible");
        for(int col=0;col<3;col++) {
            int p=offset+col*3;double x=matrix[p],y=matrix[p+1],z=matrix[p+2];
            matrix[p]=((e*i-f*h)*x+(c*h-v*i)*y+(v*f-c*e)*z)/determinant;
            matrix[p+1]=((f*g-d*i)*x+(a*i-c*g)*y+(c*d-a*f)*z)/determinant;
            matrix[p+2]=((d*h-e*g)*x+(v*g-a*h)*y+(a*e-v*d)*z)/determinant;
        }
    }

    void resolve(Space space,double[] out,int offset,double baseX,double baseY,double baseZ) {
        if(this.context.resolver==this.context.worldResolver) { out[offset]+=baseX;out[offset+1]+=baseY;out[offset+2]+=baseZ; }
        else if(this.context.resolver instanceof BufferedSpaceResolver buffered) {
            if(offset==0)buffered.toWorldInto(space,out,baseX,baseY,baseZ,this.context.phaseState.effectTime);
            else {
                this.resolveScratch[0]=out[offset];this.resolveScratch[1]=out[offset+1];this.resolveScratch[2]=out[offset+2];
                buffered.toWorldInto(space,this.resolveScratch,baseX,baseY,baseZ,this.context.phaseState.effectTime);
                out[offset]=this.resolveScratch[0];out[offset+1]=this.resolveScratch[1];out[offset+2]=this.resolveScratch[2];
            }
        } else {
            Vec3 result=this.context.resolver.toWorld(space,new Vec3(out[offset],out[offset+1],out[offset+2]),new Vec3(baseX,baseY,baseZ),this.context.phaseState.effectTime);
            require(result!=null,"CORE_SPACE_RESOLVER","path.space","Resolver returned null");
            out[offset]=result.x();out[offset+1]=result.y();out[offset+2]=result.z();
        }
        for(int i=0;i<3;i++)require(Double.isFinite(out[offset+i]),"CORE_VEC3","path.space","Position overflow");
    }

    void resolveVector(Space space,double x,double y,double z) {
        if(this.context.resolver==this.context.worldResolver){this.resolveScratch[0]=x;this.resolveScratch[1]=y;this.resolveScratch[2]=z;return;}
        if(this.context.resolver instanceof BufferedSpaceResolver buffered) {
            this.vectorOrigin[0]=0;this.vectorOrigin[1]=0;this.vectorOrigin[2]=0;
            buffered.toWorldInto(space,this.vectorOrigin,0,0,0,this.context.phaseState.effectTime);
            this.resolveScratch[0]=x;this.resolveScratch[1]=y;this.resolveScratch[2]=z;
            buffered.toWorldInto(space,this.resolveScratch,0,0,0,this.context.phaseState.effectTime);
            this.resolveScratch[0]-=this.vectorOrigin[0];this.resolveScratch[1]-=this.vectorOrigin[1];this.resolveScratch[2]-=this.vectorOrigin[2];
        } else {
            Vec3 origin=this.context.resolver.toWorld(space,Vec3.ZERO,Vec3.ZERO,this.context.phaseState.effectTime);
            Vec3 endpoint=this.context.resolver.toWorld(space,new Vec3(x,y,z),Vec3.ZERO,this.context.phaseState.effectTime);
            require(origin!=null&&endpoint!=null,"CORE_SPACE_RESOLVER","offset_space","Resolver returned null");
            this.resolveScratch[0]=endpoint.x()-origin.x();this.resolveScratch[1]=endpoint.y()-origin.y();this.resolveScratch[2]=endpoint.z()-origin.z();
        }
        for(int i=0;i<3;i++)require(Double.isFinite(this.resolveScratch[i]),"CORE_VEC3","offset_space","Offset transform overflow");
    }
}
