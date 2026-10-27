package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.Model;

import java.util.ArrayList;
import java.util.List;

import static dev.archetype.vfx.core.validation.JsonValidation.*;

/**
 * Typed force-field decoder shared by every entrypoint (G5, G1-CONTRACT §4).
 * The two context policies are named here — no magic 8/64 scattered in callers:
 *
 * - PARTICLE: default radius 8.0, seed domain 0..2^31-1 (signed int range),
 *   used by GPU_PARTICLE geometry and emission.particle_simulation.
 * - MESH: default radius 64.0, seed domain 0..2^32-1 (unsigned 32-bit,
 *   stored as int bit-pattern), used by cloth and rod bodies.
 *
 * Every caller keeps its own JSON path in diagnostics. Invalid values are
 * rejected with the exact field path; they never silently become defaults.
 */
public final class ForceFieldDecoder {
    private ForceFieldDecoder() {}

    public enum Policy {
        /** Particle force fields: radius default 8, seed 0..2^31-1, no axis alias. */
        PARTICLE(8.0, 0L, (long) Integer.MAX_VALUE, "CORE_PARTICLE_FORCE", false),
        /** Mesh body (cloth/rod) force fields: radius default 64, seed 0..2^32-1; cloth keeps the legacy "direction" alias for "axis". */
        MESH(64.0, 0L, 0xFFFFFFFFL, "CORE_MESH_FORCE", true);

        final double defaultRadius;
        final long seedMin;
        final long seedMax;
        final String errorCode;
        final boolean allowsDirectionAlias;
        Policy(double defaultRadius, long seedMin, long seedMax, String errorCode, boolean allowsDirectionAlias) {
            this.defaultRadius = defaultRadius;
            this.seedMin = seedMin;
            this.seedMax = seedMax;
            this.errorCode = errorCode;
            this.allowsDirectionAlias = allowsDirectionAlias;
        }
    }

    /**
     * Parses one force-fields array. Keys and validation ranges are identical
     * across contexts; only the named policy (defaults/seed domain/axis alias)
     * differs.
     *
     * @param container JSON object holding the optional "force_fields" array
     * @param path      diagnostic path of the array, e.g. "geometries.force_fields"
     */
    public static List<Model.ParticleForceField> parse(com.google.gson.JsonObject container, String path, Policy policy) {
        if (!container.has("force_fields")) return List.of();
        var values = array(container, "force_fields");
        require(values.size() <= 32, policy.errorCode, path, "At most 32 force fields allowed");
        var fields = new ArrayList<Model.ParticleForceField>(Math.min(16, values.size()));
        for (var value : values) {
            var f = obj(value);
            if (policy.allowsDirectionAlias) {
                exact(f, path, "type", "position", "axis", "direction", "radius", "strength", "frequency", "temporal_speed", "seed");
            } else {
                exact(f, path, "type", "position", "axis", "radius", "strength", "frequency", "temporal_speed", "seed");
            }
            Model.Vec3 axis;
            if (f.has("axis")) axis = vec(f.get("axis"));
            else if (policy.allowsDirectionAlias && f.has("direction")) axis = vec(f.get("direction"));
            else axis = new Model.Vec3(0, 1, 0);
            fields.add(new Model.ParticleForceField(
                    Model.ParticleForceFieldType.valueOf(token(f, "type", "ATTRACT", "REPEL", "VORTEX", "WIND", "TURBULENCE", "RIFT_SUCTION", "SUPERSONIC_WAKE")),
                    f.has("position") ? vec(f.get("position")) : Model.Vec3.ZERO,
                    axis,
                    f.has("radius") ? number(f, "radius", .001, 4096) : policy.defaultRadius,
                    f.has("strength") ? number(f, "strength", 0, 4096) : 1,
                    f.has("frequency") ? number(f, "frequency", .01, 8) : .5,
                    f.has("temporal_speed") ? number(f, "temporal_speed", 0, 8) : 0,
                    f.has("seed") ? (int) integer(f, "seed", policy.seedMin, policy.seedMax) : 0));
        }
        return fields;
    }
}
