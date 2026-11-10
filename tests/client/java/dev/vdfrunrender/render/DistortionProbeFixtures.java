package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import java.util.List;

/** Fixed content for the opt-in client probe; no global capability or simulation mutation. */
public final class DistortionProbeFixtures {
    public static final long SEED = 499L;
    public static final List<String> CASES = List.of("ring", "rift", "mach", "multi", "resize", "reset");
    private DistortionProbeFixtures() {}

    public static List<String> kinds(String name) {
        return switch (name) {
            case "ring", "reset" -> List.of("ring");
            case "rift" -> List.of("rift");
            case "mach" -> List.of("mach");
            case "multi", "resize" -> List.of("ring", "rift", "mach");
            default -> throw new IllegalArgumentException("Unknown distortion probe case: " + name);
        };
    }

    public static Model.Definition definition(String kind) {
        String solver = switch (kind) {
            case "ring" -> "";
            case "rift" -> """
                ,"solver":{"kind":"RIFT","path":"line","samples":16,"blade_normal":[0,1,0],
                "half_width":1.2,"open_seconds":0.2,"hold_until_seconds":0.8,"close_seconds":1.2,
                "radius":5,"suction":12,"swirl":1,"blast":12}
                """;
            // The thinner diagnostic shell produces a measurable shift with nearest sampling.
            case "mach" -> """
                ,"solver":{"kind":"MACH","sound_speed":343,"length":4,"thickness":0.01,"facets":24,"rings":8}
                """;
            default -> throw new IllegalArgumentException("Unknown distortion solver: " + kind);
        };
        return VdfLoader.load("""
            {"vdf_version":1,"id":"probe:distortion_%s","parameters":{},
             "paths":[{"id":"line","kind":"LINEAR","space":"LOCAL","start":[-3,0,0],"end":[3,0,0]}],
             "geometries":[{"id":"g","kind":"DISTORTION_WAVE","period":2,"min_radius":0.6,
               "max_radius":5,"max_alpha":1,"plane":"CAMERA_FACING"%s}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","scale":[1.1,0.9,1],
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30,
                 "motion":{"dimensions":[0,0,0],"velocity":[0,0,600],"acceleration":[0,0,0]}},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """.formatted(kind, solver));
    }
}
