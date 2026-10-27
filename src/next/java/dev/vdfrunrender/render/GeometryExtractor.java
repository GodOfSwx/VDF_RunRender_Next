package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;

/**
 * 3-Tier Aerodynamic Geometry Extractor for supersonic projectiles.
 *
 * Tiers:
 * 1. Tier 1 (Known Primitives / Templates): Arrow, Fireball, Trident, Piercing Bullet, etc.
 * 2. Tier 2 (Analyzed Mesh): SphereGeometry, DirectionalHullGeometry, CustomMeshGeometry.
 * 3. Tier 3 (AABB Fallback): Equivalent radius Rb = 0.5 * sqrt(w * h) marked with isFallback = true.
 *
 * Zero-allocation in steady-state extraction hot paths (Iron Rule 3).
 */
public final class GeometryExtractor {

    public enum Tier {
        TIER1_PRIMITIVE,
        TIER2_ANALYZED_MESH,
        TIER3_AABB_FALLBACK
    }

    public static final class ExtractedGeometry {
        public Tier tier = Tier.TIER3_AABB_FALLBACK;
        public boolean isFallback = true;
        public double baseRadius = 0.2;
        public double noseRadius = 0.05;
        public double bluntness = 0.25;
        public double coneHalfAngleRad = Math.toRadians(20.0);
        public double length = 1.0;

        public void reset() {
            tier = Tier.TIER3_AABB_FALLBACK;
            isFallback = true;
            baseRadius = 0.2;
            noseRadius = 0.05;
            bluntness = 0.25;
            coneHalfAngleRad = Math.toRadians(20.0);
            length = 1.0;
        }

        public void set(Tier tier, boolean isFallback, double baseRadius, double noseRadius,
                        double bluntness, double coneHalfAngleRad, double length) {
            this.tier = tier;
            this.isFallback = isFallback;
            this.baseRadius = baseRadius;
            this.noseRadius = noseRadius;
            this.bluntness = bluntness;
            this.coneHalfAngleRad = coneHalfAngleRad;
            this.length = length;
        }
    }

    public GeometryExtractor() {}

    /**
     * Extracts aerodynamic geometry from known named templates (Tier 1).
     * Zero-allocation string inspection via regionMatches.
     *
     * @param templateName name of projectile template (case-insensitive)
     * @param out destination container
     * @return true if template was recognized, false otherwise
     */
    public boolean extractFromTemplate(String templateName, ExtractedGeometry out) {
        if (templateName == null || out == null) {
            return false;
        }

        if (containsIgnoreCase(templateName, "arrow")) {
            // Arrow: slender sharp tip
            out.set(Tier.TIER1_PRIMITIVE, false, 0.05, 0.005, 0.10, Math.toRadians(12.0), 0.7);
            return true;
        }
        if (containsIgnoreCase(templateName, "fireball") || containsIgnoreCase(templateName, "meteor") || containsIgnoreCase(templateName, "orb")) {
            // Fireball / Meteor: blunt sphere
            out.set(Tier.TIER1_PRIMITIVE, false, 0.50, 0.50, 1.0, Math.PI * 0.5, 1.0);
            return true;
        }
        if (containsIgnoreCase(templateName, "trident")) {
            // Trident: slender prongs
            out.set(Tier.TIER1_PRIMITIVE, false, 0.12, 0.015, 0.125, Math.toRadians(15.0), 1.8);
            return true;
        }
        if (containsIgnoreCase(templateName, "bullet") || containsIgnoreCase(templateName, "piercing") || containsIgnoreCase(templateName, "dart")) {
            // Sharp dart/bullet
            out.set(Tier.TIER1_PRIMITIVE, false, 0.04, 0.004, 0.10, Math.toRadians(10.0), 0.5);
            return true;
        }

        return false;
    }

    /**
     * Extracts aerodynamic geometry from a Model Definition and specific Component (Tier 2 with Tier 1/3 fallbacks).
     *
     * @param definition effect definition
     * @param componentId component identifier (e.g. "head" or projectile core)
     * @param out destination container
     */
    public void extractFromDefinition(Model.Definition definition, String componentId, ExtractedGeometry out) {
        if (out == null) return;
        if (definition == null) {
            extractFromAabb(0.5, 0.5, 0.5, out);
            return;
        }

        var params = definition.defaultParameters();

        // Find primary component
        Model.Component comp = null;
        if (componentId != null && definition.components().containsKey(componentId)) {
            comp = definition.components().get(componentId);
        } else {
            for (var c : definition.components().values()) {
                if ("head".equalsIgnoreCase(c.id()) || "CORE".equalsIgnoreCase(c.role())) {
                    comp = c;
                    break;
                }
            }
            if (comp == null && !definition.components().isEmpty()) {
                comp = definition.components().values().iterator().next();
            }
        }

        if (comp != null) {
            var geom = definition.geometries().get(comp.geometry());
            double sx = comp.staticScale() != null ? comp.staticScale().x() : 1.0;
            double sy = comp.staticScale() != null ? comp.staticScale().y() : 1.0;
            double sz = comp.staticScale() != null ? comp.staticScale().z() : 1.0;

            if (geom != null && geom.spec() instanceof Model.SphereGeometry sphere) {
                double r = sphere.radius();
                double rb = params.containsKey("aerodynamic_base_radius") ? params.get("aerodynamic_base_radius")
                        : (params.containsKey("wake_radius") ? params.get("wake_radius") : r);
                out.set(Tier.TIER2_ANALYZED_MESH, false, rb, rb, 1.0, Math.PI * 0.5, rb * 2.0);
                return;
            }

            if (geom != null && geom.spec() instanceof Model.DirectionalHullGeometry hull) {
                double radialScale = hull.radialScale();
                double len = hull.length();
                double maxVal = 0.0;
                double minTime = Double.MAX_VALUE;
                double maxTime = -Double.MAX_VALUE;
                double vMinTime = 0.0;
                double vMaxTime = 0.0;
                if (hull.profile() != null && !hull.profile().isEmpty()) {
                    for (var key : hull.profile()) {
                        if (key.value() > maxVal) {
                            maxVal = key.value();
                        }
                        if (key.time() < minTime) {
                            minTime = key.time();
                            vMinTime = key.value();
                        }
                        if (key.time() > maxTime) {
                            maxTime = key.time();
                            vMaxTime = key.value();
                        }
                    }
                }
                if (maxVal <= 0.0) maxVal = 1.0;

                // Determine if component orientation inverts local forward axis into world -Z
                boolean inverted = false;
                if (comp.staticRotation() != null) {
                    double rx = comp.staticRotation().x();
                    double ry = comp.staticRotation().y();
                    // In Euler rotation: forward Z projection is cos(rx) * cos(ry)
                    inverted = (Math.cos(rx) * Math.cos(ry) < 0.0);
                }

                // In BasicMeshes, coordinate along hull axis is z = time - pivot.
                // Under standard un-inverted orientation, maximum time represents the forward-facing (+Z) leading nose edge.
                double noseVal = inverted ? vMinTime : vMaxTime;
                double meshBluntness = maxVal > 1e-9 ? Math.clamp(noseVal / maxVal, 0.0, 1.0) : 0.0;
                double rb = params.containsKey("aerodynamic_base_radius") ? params.get("aerodynamic_base_radius")
                        : (params.containsKey("wake_radius") ? params.get("wake_radius") : (maxVal * radialScale));
                double rn;
                if (params.containsKey("wake_nose_radius")) {
                    rn = params.get("wake_nose_radius");
                } else if (params.containsKey("wake_radius")) {
                    rn = rb * meshBluntness;
                } else {
                    rn = noseVal * radialScale;
                }
                double bluntness = rb > 1e-9 ? Math.clamp(rn / rb, 0.0, 1.0) : 0.0;
                double defaultAngle = Math.toDegrees(Math.atan2(Math.max(0.0, rb - rn), Math.max(1e-4, len)));
                double angleDeg = params.getOrDefault("cone_half_angle", params.getOrDefault("wake_cone_angle", Math.clamp(defaultAngle, 5.0, 85.0)));
                double projLen = params.getOrDefault("projectile_length", params.getOrDefault("wake_length", len));
                out.set(Tier.TIER2_ANALYZED_MESH, false, rb, rn, bluntness, Math.toRadians(angleDeg), projLen);
                return;
            }

            if (geom != null && geom.spec() instanceof Model.ConeGeometry cone) {
                double r = cone.radius();
                double h = cone.height();
                double rb = params.containsKey("aerodynamic_base_radius") ? params.get("aerodynamic_base_radius")
                        : (params.containsKey("wake_radius") ? params.get("wake_radius") : r);
                double rn = params.getOrDefault("wake_nose_radius", 0.0);
                double bluntness = rb > 1e-9 ? Math.clamp(rn / rb, 0.0, 1.0) : 0.0;
                double defaultAngle = Math.toDegrees(Math.atan2(Math.max(0.0, rb - rn), Math.max(1e-4, h)));
                double angleDeg = params.getOrDefault("cone_half_angle", params.getOrDefault("wake_cone_angle", Math.clamp(defaultAngle, 5.0, 85.0)));
                double projLen = params.getOrDefault("projectile_length", params.getOrDefault("wake_length", h));
                out.set(Tier.TIER2_ANALYZED_MESH, false, rb, rn, bluntness, Math.toRadians(angleDeg), projLen);
                return;
            }

            if (geom != null && geom.spec() instanceof Model.CustomMeshGeometry custom) {
                if (extractFromTemplate(custom.resource(), out)) {
                    return;
                }
            }
        }

        // Check explicit authored wake parameters in definition
        if (params.containsKey("aerodynamic_base_radius") || params.containsKey("wake_radius") || params.containsKey("projectile_radius")) {
            double rb = params.getOrDefault("aerodynamic_base_radius", params.getOrDefault("wake_radius", params.getOrDefault("projectile_radius", 0.3)));
            double rn = params.getOrDefault("wake_nose_radius", params.getOrDefault("nose_radius", rb * 0.2));
            double angleDeg = params.getOrDefault("cone_half_angle", params.getOrDefault("wake_cone_angle", 20.0));
            double len = params.getOrDefault("projectile_length", params.getOrDefault("wake_length", rb * 3.0));
            double blunt = rb > 1e-9 ? Math.clamp(rn / rb, 0.0, 1.0) : 0.0;
            out.set(Tier.TIER2_ANALYZED_MESH, false, rb, rn, blunt, Math.toRadians(angleDeg), len);
            return;
        }

        // Fallback Tier 3: Intrinsic Unscaled Geometry
        // Scope limitation: strictly eliminates double scaling against static scale.
        // Procedural dynamic size programs over time are tracked in future updates.
        if (comp != null) {
            var geom = definition.geometries().get(comp.geometry());
            if (geom != null && geom.spec() instanceof Model.BillboardGeometry billboard) {
                extractFromAabb(billboard.width(), billboard.height(), Math.max(billboard.width(), billboard.height()), out);
                return;
            } else if (geom != null && geom.spec() instanceof Model.CubeGeometry cube) {
                extractFromAabb(cube.size(), cube.size(), cube.size(), out);
                return;
            } else if (geom != null && geom.spec() instanceof Model.ConeGeometry cone) {
                double r = Math.max(1e-4, cone.radius());
                double h = Math.max(1e-4, cone.height());
                out.set(Tier.TIER2_ANALYZED_MESH, false, r, r * 0.1, 0.1, Math.atan2(r, h), h);
                return;
            }
        }
        extractFromAabb(1.0, 1.0, 1.0, out);
    }

    /**
     * Extracts aerodynamic geometry from Axis-Aligned Bounding Box (Tier 3 Fallback).
     *
     * @param width width (m)
     * @param height height (m)
     * @param depth depth / length (m)
     * @param out destination container
     */
    public void extractFromAabb(double width, double height, double depth, ExtractedGeometry out) {
        if (out == null) return;
        double w = Math.max(1e-4, width);
        double h = Math.max(1e-4, height);
        double d = Math.max(1e-4, depth);

        double rb = 0.5 * Math.sqrt(w * h);
        double rn = rb * 0.5;
        double blunt = 0.5;
        double coneAngle = Math.toRadians(45.0);

        out.set(Tier.TIER3_AABB_FALLBACK, true, rb, rn, blunt, coneAngle, d);
    }

    private static boolean containsIgnoreCase(String src, String target) {
        if (src == null || target == null) return false;
        int targetLen = target.length();
        int max = src.length() - targetLen;
        for (int i = 0; i <= max; i++) {
            if (src.regionMatches(true, i, target, 0, targetLen)) {
                return true;
            }
        }
        return false;
    }
}
