package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Bounds3;
import dev.archetype.vfx.core.FluidSurfaceMesh;
import dev.archetype.vfx.core.FluidSurfaceSpec;
import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.ParticleRenderBuffer;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.vdfrunrender.runtime.VdfInstance;

/** Reusable, interpolated presentation mesh for one sphere-fluid component. */
public final class FluidSurfacePresentation {
    private final GpuParticleBuffer carriers;
    private final FluidSurfaceMesh mesh;
    private final double[] position = new double[3];
    private final Bounds3 worldBounds = new Bounds3();
    private ParticleRenderBuffer cachedPrevious, cachedCurrent;
    private long cachedRevision = Long.MIN_VALUE;
    private float cachedFraction = Float.NaN;
    private String cachedComponent;
    private SphFluidSpec cachedFluid;
    private double renderOriginX, renderOriginY, renderOriginZ;
    private float red, green, blue, alpha;

    public FluidSurfacePresentation(int capacity, FluidSurfaceSpec spec) {
        if (capacity < 1 || capacity > 128) throw new IllegalArgumentException("Fluid surface capacity must be within [1, 128]");
        carriers = new GpuParticleBuffer(capacity);
        mesh = new FluidSurfaceMesh(capacity, spec);
    }

    /** Reconstructs the surface from double-precision, subtick-interpolated particle positions. */
    public void prepare(VdfInstance effect, String componentId, SphFluidSpec fluid, float fraction) {
        if (effect == null || componentId == null || fluid == null || fluid.surface() == null) {
            throw new IllegalArgumentException("A sphere fluid surface component and specification are required");
        }
        fraction = effect.renderFraction(fraction);
        ParticleRenderBuffer previous = effect.previousParticles;
        ParticleRenderBuffer current = effect.currentParticles;
        if (!effect.isAttached() && cachedPrevious == previous && cachedCurrent == current
                && cachedRevision == effect.presentationRevision() && cachedFraction == fraction
                && componentId.equals(cachedComponent) && fluid.equals(cachedFluid)) return;
        double renderTime = previous.effectTime + (current.effectTime - previous.effectTime) * fraction;
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        double sumR = 0, sumG = 0, sumB = 0, sumA = 0;
        int count = 0;

        for (int row = 0; row < current.count; row++) {
            if (!componentId.equals(current.componentIds[row])
                    || renderTime + 1e-12 < current.effectTime - current.age[row]) continue;
            int before = effect.sampleParticlePosition(row, fraction, position);
            minX = Math.min(minX, position[0]); maxX = Math.max(maxX, position[0]);
            minY = Math.min(minY, position[1]); maxY = Math.max(maxY, position[1]);
            minZ = Math.min(minZ, position[2]); maxZ = Math.max(maxZ, position[2]);
            if (before < 0) {
                sumR += current.colorR[row];sumG += current.colorG[row];sumB += current.colorB[row];
                sumA += current.opacity[row] * current.colorA[row];
            } else {
                sumR += mix(previous.colorR[before], current.colorR[row], fraction);
                sumG += mix(previous.colorG[before], current.colorG[row], fraction);
                sumB += mix(previous.colorB[before], current.colorB[row], fraction);
                sumA += mix(previous.opacity[before], current.opacity[row], fraction)
                        * mix(previous.colorA[before], current.colorA[row], fraction);
            }
            count++;
        }

        carriers.aliveCount = count;
        worldBounds.clear();
        if (count == 0) {
            renderOriginX = renderOriginY = renderOriginZ = 0;
            red = green = blue = alpha = 0;
            mesh.rebuild(carriers, fluid);
            remember(effect,componentId,fluid,fraction,previous,current);
            return;
        }

        renderOriginX = midpoint(minX, maxX);
        renderOriginY = midpoint(minY, maxY);
        renderOriginZ = midpoint(minZ, maxZ);
        red = (float) (sumR / count);
        green = (float) (sumG / count);
        blue = (float) (sumB / count);
        alpha = (float) (sumA / count);

        int carrier = 0;
        for (int row = 0; row < current.count; row++) {
            if (!componentId.equals(current.componentIds[row])
                    || renderTime + 1e-12 < current.effectTime - current.age[row]) continue;
            effect.sampleParticlePosition(row, fraction, position);
            carriers.posX[carrier] = (float) (position[0] - renderOriginX);
            carriers.posY[carrier] = (float) (position[1] - renderOriginY);
            carriers.posZ[carrier] = (float) (position[2] - renderOriginZ);
            carrier++;
        }
        mesh.rebuild(carriers, fluid);
        if (mesh.vertexCount > 0) {
            worldBounds.include(mesh.bounds.minX + renderOriginX,
                    mesh.bounds.minY + renderOriginY, mesh.bounds.minZ + renderOriginZ);
            worldBounds.include(mesh.bounds.maxX + renderOriginX,
                    mesh.bounds.maxY + renderOriginY, mesh.bounds.maxZ + renderOriginZ);
        }
        remember(effect,componentId,fluid,fraction,previous,current);
    }

    private void remember(VdfInstance effect,String componentId,SphFluidSpec fluid,float fraction,
                          ParticleRenderBuffer previous,ParticleRenderBuffer current){
        if(effect.isAttached())return;
        cachedPrevious=previous;cachedCurrent=current;cachedRevision=effect.presentationRevision();
        cachedComponent=componentId;cachedFluid=fluid;cachedFraction=fraction;
    }

    private static double midpoint(double min, double max) { return min + (max - min) * 0.5; }
    private static double mix(double a, double b, float t) { return a + (b - a) * t; }

    public FluidSurfaceMesh mesh() { return mesh; }
    /** World-space origin added to each local XYZ mesh vertex. */
    public double renderOriginX() { return renderOriginX + mesh.originX; }
    public double renderOriginY() { return renderOriginY + mesh.originY; }
    public double renderOriginZ() { return renderOriginZ + mesh.originZ; }
    public Bounds3 worldBounds() { return worldBounds; }
    public float red() { return red; }
    public float green() { return green; }
    public float blue() { return blue; }
    public float alpha() { return alpha; }
}
