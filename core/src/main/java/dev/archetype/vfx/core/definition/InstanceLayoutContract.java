package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.*;

import java.util.Objects;

import static dev.archetype.vfx.core.Model.*;

/** Checks fields that an active Core/RunRender instance has already used to size or bind renderer state. */
public final class InstanceLayoutContract {
    private InstanceLayoutContract() {}

    public static String firstMismatch(Definition current, Definition candidate) {
        if (!current.components().keySet().equals(candidate.components().keySet()))
            return "Changing component topology requires rebuilding the effect instance";
        if (!current.geometries().keySet().equals(candidate.geometries().keySet()))
            return "Changing geometry topology requires rebuilding the effect instance";
        if (!current.paths().keySet().equals(candidate.paths().keySet()))
            return "Changing path topology requires rebuilding the effect instance";

        for (var entry : current.components().entrySet()) {
            Component before = entry.getValue();
            Component after = candidate.components().get(entry.getKey());
            if (!Objects.equals(before.role(), after.role())
                    || !Objects.equals(before.geometry(), after.geometry())
                    || !Objects.equals(before.material(), after.material())
                    || !Objects.equals(before.path(), after.path())
                    || !Objects.equals(before.parentComponent(), after.parentComponent()))
                return "Changing component renderer references requires rebuilding the effect instance";
            if (particleAdapterLayoutChanged(current, before, candidate, after))
                return "Changing a retained particle flipbook layout requires rebuilding the effect instance";
        }

        for (var entry : current.paths().entrySet()) {
            Path before = entry.getValue();
            Path after = candidate.paths().get(entry.getKey());
            if (!Objects.equals(before.kind(), after.kind()) || before.space() != after.space()
                    || before.segments().size() != after.segments().size()
                    || before.arcLength() != after.arcLength())
                return "Changing path kind, segment count, space, or arc-length layout requires rebuilding the effect instance";
        }

        for (var entry : current.geometries().entrySet()) {
            Geometry before = entry.getValue();
            Geometry after = candidate.geometries().get(entry.getKey());
            if (!Objects.equals(before.kind(), after.kind())
                    || !geometryLayoutSignature(before).equals(geometryLayoutSignature(after)))
                return "Changing geometry topology or a renderer-captured geometry spec requires rebuilding the effect instance: "
                        + entry.getKey();
        }
        return null;
    }

    private static String geometryLayoutSignature(Geometry geometry) {
        GeometrySpec spec = geometry.spec();
        StringBuilder signature = new StringBuilder(spec.getClass().getName());
        if (spec instanceof DirectionalHullGeometry hull) {
            add(signature, hull.facets(), hull.profile().size());
        } else if (spec instanceof ArcBladeGeometry blade) {
            add(signature, blade.arcSegments(), blade.widthSegments(), blade.plane(), blade.thickness() > 0);
        } else if (spec instanceof RingShellGeometry ring) {
            add(signature, ring.topology(), ring.ringSegments(), ring.profileSegments(), ring.plane(), ring.closedBottom());
        } else if (spec instanceof SplineMeshGeometry spline) {
            add(signature, spline.section(), spline.sectionSides(), spline.controlPoints().size(),
                    spline.sectionPoints().size(), spline.sectionMorph().stream().map(SplineSectionKey::section).toList(),
                    spline.subdivisions(), spline.widthProfile().size(), spline.depthProfile().size(), spline.capped());
        } else if (spec instanceof MetaballMeshGeometry metaball) {
            add(signature, metaball.balls().size(), metaball.resolution());
        } else if (spec instanceof SdfMeshGeometry sdf) {
            add(signature, sdf.resolution(), sdf.normalMode(), sdf.primitives().size(),
                    sdf.operations().stream().map(SdfOperation::kind).toList());
            for (SdfPrimitive primitive : sdf.primitives()) appendPrimitiveLayout(signature, primitive);
            if (sdf.expression() != null) appendSdfNodeLayout(signature, sdf.expression());
        } else if (spec instanceof SphereGeometry sphere) {
            add(signature, sphere.facets());
        } else if (spec instanceof ConeGeometry cone) {
            add(signature, cone.facets());
        } else if (spec instanceof ParticleFieldGeometry particles) {
            add(signature, particles.numParticles(), particles.shape(), particles.tiers().size());
        } else if (spec instanceof VolumeFieldGeometry volume) {
            add(signature, volume.shape(), volume.facets(), volume.steps());
        } else if (spec instanceof ElectricArcFieldGeometry arc) {
            add(signature, arc.distribution(), arc.arcCount(), arc.segments(), arc.surfaceFollow());
        } else if (spec instanceof CustomMeshGeometry customMesh) {
            add(signature, customMesh.resource());
        } else if (spec instanceof GpuParticleGeometry particles) {
            add(signature, particles.capacity(), particles.fluid() != null,particles.boids()!=null,
                    particles.flowField()!=null,particles.flowField()==null?0:particles.flowField().samples(),!particles.forceFields().isEmpty());
        } else if(spec instanceof DistortionWaveGeometry wave && wave.solver()!=null) {
            if(wave.solver() instanceof DistortionSolverSpec.Rift r) add(signature,"RIFT",r.samples(),r.path());
            else if(wave.solver() instanceof DistortionSolverSpec.Mach m) add(signature,"MACH",m.facets(),m.rings());
        } else if (spec instanceof RibbonGeometry ribbon) {
            add(signature, ribbon.maxPoints(), ribbon.smooth());
        } else if (spec instanceof ClothGeometry cloth) {
            add(signature, cloth.cloth().gridWidth(), cloth.cloth().gridHeight(), cloth.cloth().v2());
        } else if (spec instanceof RodGeometry rod) {
            add(signature, rod.rod().nodes(), rod.rod().v2(), rod.rod().branchDepth(), rod.rod().branchFactor());
        }
        return signature.toString();
    }

    private static void appendPrimitiveLayout(StringBuilder signature, SdfPrimitive primitive) {
        add(signature, primitive.getClass().getName());
        if (primitive instanceof SdfStarPrism star) {
            add(signature, star.points());
        } else if (primitive instanceof SdfBezierTube tube) {
            add(signature, tube.segments(), tube.controlPoints().size(), tube.radiusControlPoints().size(),
                    tube.crossSectionRatioKeys().size(), tube.twistProfileDegrees().size(),
                    tube.crossSectionProfile().size(), tube.crossSectionExponentProfile().size(),
                    tube.crossSectionLobeCount(), tube.crossSectionLobeProfile().size());
        }
    }

    private static void appendSdfNodeLayout(StringBuilder signature, SdfNode node) {
        add(signature, node.getClass().getName());
        if (node instanceof SdfPrimitive primitive) {
            appendPrimitiveLayout(signature, primitive);
        } else if (node instanceof SdfPrimitiveAnimationNode animation) {
            appendPrimitiveLayout(signature, animation.primitive());
            add(signature, animation.scalarCurves().keySet(), animation.vectorCurves().keySet());
        } else if (node instanceof SdfCsgNode csg) {
            add(signature, csg.operation().kind());
            appendSdfNodeLayout(signature, csg.left());
            appendSdfNodeLayout(signature, csg.right());
        } else if (node instanceof SdfFieldMorphNode morph) {
            add(signature, morph.amountKeys().size());
            appendSdfNodeLayout(signature, morph.from());
            appendSdfNodeLayout(signature, morph.to());
        } else if (node instanceof SdfShellNode shell) {
            add(signature, shell.thicknessKeys().size());
            appendSdfNodeLayout(signature, shell.child());
        } else if (node instanceof SdfRadialRepeatYNode repeat) {
            add(signature, repeat.count());
            appendSdfNodeLayout(signature, repeat.child());
        } else if (node instanceof SdfRadialRepeatNode repeat) {
            add(signature, repeat.count());
            appendSdfNodeLayout(signature, repeat.child());
        } else if (node instanceof SdfMirrorNode mirror) {
            add(signature, mirror.x(), mirror.y(), mirror.z());
            appendSdfNodeLayout(signature, mirror.child());
        } else if (node instanceof SdfPlaneMirrorNode mirror) {
            appendSdfNodeLayout(signature, mirror.child());
        } else if (node instanceof SdfPlaneCutNode cut) {
            add(signature, cut.offsetKeys().size());
            appendSdfNodeLayout(signature, cut.child());
        } else if (node instanceof SdfTranslateNode transform) {
            add(signature, transform.translationKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfRotateNode transform) {
            add(signature, transform.rotationKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfShearNode transform) {
            add(signature, transform.shearKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfScaleNode transform) {
            add(signature, transform.scaleKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfTwistYNode transform) {
            add(signature, transform.strengthKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfTwistNode transform) {
            add(signature, transform.axisKeys().size(), transform.strengthKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfTaperYNode transform) {
            add(signature, transform.strengthKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfBendYNode transform) {
            add(signature, transform.strengthKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfBendNode transform) {
            add(signature, transform.strengthKeys().size());
            appendSdfNodeLayout(signature, transform.child());
        } else if (node instanceof SdfSplineBendNode bend) {
            add(signature, bend.controlPoints().size(), bend.segments());
            appendSdfNodeLayout(signature, bend.child());
        } else if (node instanceof SdfSplineRepeatNode repeat) {
            add(signature, repeat.controlPoints().size(), repeat.count(), repeat.segments());
            appendSdfNodeLayout(signature, repeat.child());
        } else if (node instanceof SdfNoiseDisplaceNode noise) {
            add(signature, noise.amplitudeKeys().size());
            appendSdfNodeLayout(signature, noise.child());
        } else if (node instanceof SdfGyroidCutNode cut) {
            appendSdfNodeLayout(signature, cut.child());
        } else if (node instanceof SdfVoronoiCutNode cut) {
            appendSdfNodeLayout(signature, cut.child());
        } else if (node instanceof SdfOffsetNode offset) {
            add(signature, offset.offsetKeys().size());
            appendSdfNodeLayout(signature, offset.child());
        }
    }

    private static void add(StringBuilder signature, Object... values) {
        for (Object value : values) signature.append('|').append(value);
    }

    private static boolean particleAdapterLayoutChanged(Definition beforeDefinition, Component before,
                                                        Definition afterDefinition, Component after) {
        ParticleSimulationSpec beforeSimulation = before.emission() == null
                ? null : before.emission().particleSimulation();
        ParticleSimulationSpec afterSimulation = after.emission() == null
                ? null : after.emission().particleSimulation();
        if (beforeSimulation == null && afterSimulation == null) return false;
        if (beforeSimulation == null || afterSimulation == null) return true;

        ParticleFlipbookSpec beforeFlipbook = beforeSimulation.flipbook();
        ParticleFlipbookSpec afterFlipbook = afterSimulation.flipbook();
        if ((beforeFlipbook != null) != (afterFlipbook != null)
                || (beforeFlipbook != null && afterFlipbook != null
                && beforeFlipbook.mode() != afterFlipbook.mode())) return true;
        boolean adapterLoops = beforeFlipbook != null && afterFlipbook != null
                && beforeFlipbook.mode() == ParticleFlipbookMode.LOOP
                && afterFlipbook.mode() == ParticleFlipbookMode.LOOP;
        return adapterLoops && materialFlipbookFrameCount(beforeDefinition, before)
                != materialFlipbookFrameCount(afterDefinition, after);
    }

    private static int materialFlipbookFrameCount(Definition definition, Component component) {
        Material material = component.material() == null ? null : definition.materials().get(component.material());
        SurfaceMaterial surface = material == null || material.spec() == null ? null : material.spec().surface();
        FlipbookSpec flipbook = surface == null ? null : surface.flipbook();
        return flipbook == null ? 0 : flipbook.frameCount();
    }
}
