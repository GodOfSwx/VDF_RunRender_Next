package dev.archetype.vfx.core;

import com.google.gson.JsonObject;
import static dev.archetype.vfx.core.VdfLoader.*;

/**
 * Analytical colliders: infinite plane, sphere, and capsule.
 * Evaluates collision penetration and applies position/velocity corrections with friction and restitution.
 * Zero heap allocation during simulation ticks.
 */
public record AnalyticalCollider(
        Type type,
        Model.Vec3 point,
        Model.Vec3 normalOrEnd,
        double radius,
        double friction,
        double restitution
) {
    public enum Type { PLANE, SPHERE, CAPSULE }

    public AnalyticalCollider {
        require(type != null, "CORE_COLLIDER", "type", "Collider type required");
        require(point != null && normalOrEnd != null, "CORE_COLLIDER", "geometry", "Nonzero coordinates required");
        for (double v : new double[]{point.x(), point.y(), point.z(), normalOrEnd.x(), normalOrEnd.y(), normalOrEnd.z()})
            require(Double.isFinite(v) && Math.abs(v) <= 4096, "CORE_COLLIDER", "coordinates", "Coordinates must be finite within [-4096, 4096]");
        if (type == Type.PLANE) {
            double len = normalOrEnd.length();
            require(len > 1e-6, "CORE_COLLIDER", "normal", "Plane requires nonzero normal vector");
            normalOrEnd = normalOrEnd.scale(1.0 / len);
        } else if (type == Type.SPHERE) {
            require(Double.isFinite(radius) && radius >= 1e-4 && radius <= 4096, "CORE_COLLIDER", "radius", "Sphere requires radius in [0.0001, 4096]");
        } else if (type == Type.CAPSULE) {
            require(Double.isFinite(radius) && radius >= 1e-4 && radius <= 4096,
                    "CORE_COLLIDER", "radius", "Capsule requires radius in [0.0001, 4096]");
            double dx = normalOrEnd.x() - point.x(), dy = normalOrEnd.y() - point.y(), dz = normalOrEnd.z() - point.z();
            double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);
            require(segLen > 1e-6, "CORE_COLLIDER", "segment", "Capsule requires distinct start and end points");
        }
        require(Double.isFinite(friction) && friction >= 0 && friction <= 1.0, "CORE_COLLIDER", "friction", "Friction must be within [0, 1]");
        require(Double.isFinite(restitution) && restitution >= 0 && restitution <= 1.0, "CORE_COLLIDER", "restitution", "Restitution must be within [0, 1]");
    }

    public static AnalyticalCollider plane(Model.Vec3 point, Model.Vec3 normal, double friction, double restitution) {
        return new AnalyticalCollider(Type.PLANE, point, normal, 0.0, friction, restitution);
    }

    public static AnalyticalCollider sphere(Model.Vec3 center, double radius, double friction, double restitution) {
        return new AnalyticalCollider(Type.SPHERE, center, Model.Vec3.UP, radius, friction, restitution);
    }

    public static AnalyticalCollider capsule(Model.Vec3 start, Model.Vec3 end, double radius, double friction, double restitution) {
        return new AnalyticalCollider(Type.CAPSULE, start, end, radius, friction, restitution);
    }

    public static AnalyticalCollider parse(JsonObject o, String location) {
        exact(o, location, "type", "point", "center", "start", "end", "normal", "radius", "friction", "restitution");
        String typeStr = token(o, "type", "PLANE", "SPHERE", "CAPSULE");
        Type type = Type.valueOf(typeStr);
        Model.Vec3 pt = Model.Vec3.ZERO;
        Model.Vec3 normOrEnd = Model.Vec3.UP;
        double radius = 0;
        if (type == Type.PLANE) {
            pt = o.has("point") ? vec(o.get("point")) : Model.Vec3.ZERO;
            normOrEnd = o.has("normal") ? vec(o.get("normal")) : Model.Vec3.UP;
        } else if (type == Type.SPHERE) {
            pt = o.has("center") ? vec(o.get("center")) : (o.has("point") ? vec(o.get("point")) : Model.Vec3.ZERO);
            radius = number(o, "radius", 1e-4, 4096);
        } else if (type == Type.CAPSULE) {
            pt = o.has("start") ? vec(o.get("start")) : Model.Vec3.ZERO;
            normOrEnd = o.has("end") ? vec(o.get("end")) : Model.Vec3.UP;
            radius = number(o, "radius", 1e-4, 4096);
        }
        double friction = o.has("friction") ? number(o, "friction", 0, 1) : 0.2;
        double restitution = o.has("restitution") ? number(o, "restitution", 0, 1) : 0.0;
        return new AnalyticalCollider(type, pt, normOrEnd, radius, friction, restitution);
    }

    /**
     * Resolves an XPBD position constraint on a point particle with Coulomb friction.
     */
    public void resolveXpbd(double[] positions, double[] previous, int offset) {
        double px = positions[offset], py = positions[offset + 1], pz = positions[offset + 2];
        double nx = 0, ny = 0, nz = 0;
        double depth = 0;

        if (type == Type.PLANE) {
            double dot = (px - point.x()) * normalOrEnd.x() + (py - point.y()) * normalOrEnd.y() + (pz - point.z()) * normalOrEnd.z();
            if (dot < 0) {
                depth = -dot;
                nx = normalOrEnd.x(); ny = normalOrEnd.y(); nz = normalOrEnd.z();
            }
        } else if (type == Type.SPHERE) {
            double rx = px - point.x(), ry = py - point.y(), rz = pz - point.z();
            double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (r < radius) {
                depth = radius - r;
                if (r > 1e-12) {
                    nx = rx / r; ny = ry / r; nz = rz / r;
                } else {
                    nx = 0; ny = 1; nz = 0;
                }
            }
        } else if (type == Type.CAPSULE) {
            double vx = normalOrEnd.x() - point.x(), vy = normalOrEnd.y() - point.y(), vz = normalOrEnd.z() - point.z();
            double vLenSq = vx * vx + vy * vy + vz * vz;
            double t = vLenSq > 1e-12 ? Math.clamp(((px - point.x()) * vx + (py - point.y()) * vy + (pz - point.z()) * vz) / vLenSq, 0.0, 1.0) : 0.0;
            double cx = point.x() + t * vx, cy = point.y() + t * vy, cz = point.z() + t * vz;
            double rx = px - cx, ry = py - cy, rz = pz - cz;
            double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (r < radius) {
                depth = radius - r;
                if (r > 1e-12) {
                    nx = rx / r; ny = ry / r; nz = rz / r;
                } else {
                    // A radial direction must be perpendicular to the segment, including on its axis.
                    if (Math.abs(vx) <= Math.abs(vy) && Math.abs(vx) <= Math.abs(vz)) {
                        nx = 0; ny = vz; nz = -vy;
                    } else if (Math.abs(vy) <= Math.abs(vz)) {
                        nx = -vz; ny = 0; nz = vx;
                    } else {
                        nx = vy; ny = -vx; nz = 0;
                    }
                    double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    nx /= length; ny /= length; nz /= length;
                }
            }
        }

        if (depth > 0) {
            px += depth * nx;
            py += depth * ny;
            pz += depth * nz;

            if (friction > 0) {
                double prevX = previous[offset], prevY = previous[offset + 1], prevZ = previous[offset + 2];
                double dx = px - prevX, dy = py - prevY, dz = pz - prevZ;
                double normalDist = dx * nx + dy * ny + dz * nz;
                double tx = dx - normalDist * nx, ty = dy - normalDist * ny, tz = dz - normalDist * nz;
                double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tLen > 1e-12) {
                    double maxFriction = friction * depth;
                    if (tLen <= maxFriction) {
                        px -= tx; py -= ty; pz -= tz;
                    } else {
                        double scale = maxFriction / tLen;
                        px -= tx * scale; py -= ty * scale; pz -= tz * scale;
                    }
                }
            }

            positions[offset] = px;
            positions[offset + 1] = py;
            positions[offset + 2] = pz;
        }
    }

    /**
     * Resolves collision for a single particle in GpuParticleBuffer.
     * Updates position and reflects/damps velocity according to restitution and friction.
     */
    public boolean resolveParticle(GpuParticleBuffer pool, int i, float dt) {
        double px = pool.posX[i], py = pool.posY[i], pz = pool.posZ[i];
        double nx = 0, ny = 0, nz = 0;
        double depth = 0;

        if (type == Type.PLANE) {
            double dot = (px - point.x()) * normalOrEnd.x() + (py - point.y()) * normalOrEnd.y() + (pz - point.z()) * normalOrEnd.z();
            if (dot < 0) {
                depth = -dot;
                nx = normalOrEnd.x(); ny = normalOrEnd.y(); nz = normalOrEnd.z();
            }
        } else if (type == Type.SPHERE) {
            double rx = px - point.x(), ry = py - point.y(), rz = pz - point.z();
            double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (r < radius) {
                depth = radius - r;
                if (r > 1e-12) {
                    nx = rx / r; ny = ry / r; nz = rz / r;
                } else {
                    nx = 0; ny = 1; nz = 0;
                }
            }
        } else if (type == Type.CAPSULE) {
            double vx = normalOrEnd.x() - point.x(), vy = normalOrEnd.y() - point.y(), vz = normalOrEnd.z() - point.z();
            double vLenSq = vx * vx + vy * vy + vz * vz;
            double t = vLenSq > 1e-12 ? Math.clamp(((px - point.x()) * vx + (py - point.y()) * vy + (pz - point.z()) * vz) / vLenSq, 0.0, 1.0) : 0.0;
            double cx = point.x() + t * vx, cy = point.y() + t * vy, cz = point.z() + t * vz;
            double rx = px - cx, ry = py - cy, rz = pz - cz;
            double r = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (r < radius) {
                depth = radius - r;
                if (r > 1e-12) {
                    nx = rx / r; ny = ry / r; nz = rz / r;
                } else {
                    if (Math.abs(vx) <= Math.abs(vy) && Math.abs(vx) <= Math.abs(vz)) {
                        nx = 0; ny = vz; nz = -vy;
                    } else if (Math.abs(vy) <= Math.abs(vz)) {
                        nx = -vz; ny = 0; nz = vx;
                    } else {
                        nx = vy; ny = -vx; nz = 0;
                    }
                    double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    nx /= length; ny /= length; nz /= length;
                }
            }
        }

        if (depth > 0) {
            pool.posX[i] = (float)(px + depth * nx);
            pool.posY[i] = (float)(py + depth * ny);
            pool.posZ[i] = (float)(pz + depth * nz);

            double vx = pool.velX[i], vy = pool.velY[i], vz = pool.velZ[i];
            double vn = vx * nx + vy * ny + vz * nz;
            if (vn < 0) {
                double vtx = vx - vn * nx, vty = vy - vn * ny, vtz = vz - vn * nz;
                double vtLen = Math.sqrt(vtx * vtx + vty * vty + vtz * vtz);
                double frictionDamp = 1.0;
                if (friction > 0 && vtLen > 1e-6) {
                    double impulse = (1.0 + restitution) * Math.abs(vn);
                    frictionDamp = Math.max(0.0, 1.0 - friction * impulse / vtLen);
                }
                double newVn = -restitution * vn;
                pool.velX[i] = (float)(newVn * nx + vtx * frictionDamp);
                pool.velY[i] = (float)(newVn * ny + vty * frictionDamp);
                pool.velZ[i] = (float)(newVn * nz + vtz * frictionDamp);
            }
            return true;
        }
        return false;
    }
}
