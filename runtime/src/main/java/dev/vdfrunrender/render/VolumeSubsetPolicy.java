package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Blend;
import dev.archetype.vfx.core.Model.Lighting;
import dev.archetype.vfx.core.Model.VolumeFieldGeometry;
import dev.archetype.vfx.core.Model.VolumeFieldShape;

import java.util.Objects;

/** Runtime admission rules for the currently supported VOLUME_FIELD subset. */
public final class VolumeSubsetPolicy {
    private static final double S1_RADIUS_MIN = 1.0e-6;
    private static final double S1_RADIUS_MAX = 100.0;
    private static final double S1_HEIGHT_MIN = 1.0e-6;
    private static final double S1_HEIGHT_MAX = 200.0;
    private static final double S1_NOISE_SCALE_MIN = 1.0e-6;

    private VolumeSubsetPolicy() {}

    /**
     * Validates each volume component and its linked material against S1.
     * Core's V2 capability analysis remains a separate gate.
     */
    public static void validate(Model.Definition definition) {
        Objects.requireNonNull(definition, "definition");
        for (var component : definition.components().values()) {
            var geometry = definition.geometries().get(component.geometry());
            if (geometry == null) continue;

            boolean volumeKind = "VOLUME_FIELD".equals(geometry.kind());
            boolean volumeSpec = geometry.spec() instanceof VolumeFieldGeometry;
            if (!volumeKind && !volumeSpec) continue;
            if (!(geometry.spec() instanceof VolumeFieldGeometry volume)) {
                throw reject("geometry", "VOLUME_FIELD component must reference VolumeFieldGeometry", component.id());
            }

            validateGeometry(volume, component.id());

            if (!"CORE".equals(component.role())) {
                throw reject("role", "VOLUME_FIELD requires component role CORE", component.id());
            }
            if (component.emission() == null || component.emission().particleSimulation() != null) {
                throw reject("particle_simulation", "VOLUME_FIELD does not support particle_simulation", component.id());
            }

            var material = definition.materials().get(component.material());
            if (material == null || material.spec() == null) {
                throw reject("material", "VOLUME_FIELD requires a material with a decoded MaterialSpec", component.id());
            }
            var materialSpec = material.spec();

            // Omitted warp/curl use the -1 API sentinel and resolve to zero only
            // after ensuring this component cannot inherit smoke material state.
            if (materialSpec.smoke() != null) {
                throw reject("smoke", "VOLUME_FIELD does not support smoke materials; omitted warp/curl resolve to zero only without smoke", component.id());
            }
            if (materialSpec.lighting() != Lighting.FULLBRIGHT) {
                throw reject("lighting", "VOLUME_FIELD requires FULLBRIGHT material lighting", component.id());
            }
            if (materialSpec.blend() != Blend.ALPHA) {
                throw reject("blend", "VOLUME_FIELD S1 requires ALPHA blending", component.id());
            }
            var surface = materialSpec.surface();
            if (materialSpec.texture() != null || surface != null && (surface.flipbook() != null
                    || hasTextures(surface.textures()))) {
                throw reject("texture", "VOLUME_FIELD does not support material textures", component.id());
            }
            var dissolve = material.dissolveProgram();
            if (material.dissolve() != 0.0 || dissolve == null || !dissolve.isConstant()
                    || dissolve.constantValue() != 0.0) {
                throw reject("dissolve", "VOLUME_FIELD does not support material dissolve", component.id());
            }
        }
    }

    /** Validates VOLUME_FIELD scalar settings without narrowing Core's schema. */
    public static void validateGeometry(VolumeFieldGeometry geometry) {
        validateGeometry(geometry, null);
    }

    private static void validateGeometry(VolumeFieldGeometry geometry, String componentId) {
        if (geometry == null) throw reject("geometry", "VolumeFieldGeometry is required", componentId);
        if (geometry.shape() != VolumeFieldShape.SPHERE && geometry.shape() != VolumeFieldShape.CYLINDER) {
            throw reject("shape", "S1 supports only SPHERE and CYLINDER", componentId);
        }
        requireRange(geometry.radius(), S1_RADIUS_MIN, S1_RADIUS_MAX, "radius", componentId);
        requireRange(geometry.height(), S1_HEIGHT_MIN, S1_HEIGHT_MAX, "height", componentId);
        requireRange(geometry.noiseScale(), S1_NOISE_SCALE_MIN, 16.0, "noise_scale", componentId);
        if (geometry.facets() < 8 || geometry.facets() > 64) {
            throw reject("facets", "S1 facets must be within [8, 64]", componentId);
        }
        if (geometry.steps() < 8 || geometry.steps() > 64) {
            throw reject("steps", "S1 steps must be within [8, 64]", componentId);
        }
        if (geometry.scattering() != 0.0) {
            throw reject("scattering", "S1 requires scattering=0", componentId);
        }
        if (geometry.anisotropy() != 0.0) {
            throw reject("anisotropy", "S1 requires anisotropy=0", componentId);
        }
        if (!isZeroOrUnset(geometry.warp(), VolumeFieldGeometry.WARP_UNSET)) {
            throw reject("warp", "S1 requires warp=0 or the omitted-field sentinel -1", componentId);
        }
        if (!isZeroOrUnset(geometry.curl(), VolumeFieldGeometry.CURL_UNSET)) {
            throw reject("curl", "S1 requires curl=0 or the omitted-field sentinel -1", componentId);
        }
        if (geometry.shellThickness() != VolumeFieldGeometry.DEFAULT_SHELL_THICKNESS) {
            throw reject("shell_thickness", "S1 requires the default shell_thickness", componentId);
        }
        if (geometry.baseFalloff() != VolumeFieldGeometry.DEFAULT_BASE_FALLOFF) {
            throw reject("base_falloff", "S1 requires the default base_falloff", componentId);
        }
        if (geometry.topFalloff() != VolumeFieldGeometry.DEFAULT_TOP_FALLOFF) {
            throw reject("top_falloff", "S1 requires the default top_falloff", componentId);
        }
        if (geometry.envelopeWarp() != VolumeFieldGeometry.DEFAULT_ENVELOPE_WARP) {
            throw reject("envelope_warp", "S1 requires envelope_warp=0", componentId);
        }
    }

    private static boolean isZeroOrUnset(double value, double unset) {
        return value == 0.0 || value == unset;
    }

    private static boolean hasTextures(Model.TextureSet textures) {
        return textures != null && (textures.color() != null || textures.normal() != null
                || textures.mask() != null || textures.flow() != null || textures.distortion() != null);
    }

    private static void requireRange(double value, double min, double max, String field, String componentId) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw reject(field, "S1 " + field + " must be within [" + min + ", " + max + "]", componentId);
        }
    }

    private static IllegalArgumentException reject(String field, String message, String componentId) {
        return new IllegalArgumentException("VOLUME_FIELD " + field + ": " + message
                + (componentId == null ? "" : " (component " + componentId + ")"));
    }
}
