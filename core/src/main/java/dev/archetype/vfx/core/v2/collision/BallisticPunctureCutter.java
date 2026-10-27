package dev.archetype.vfx.core.v2.collision;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;

/**
 * Ballistic Puncture & Radial Tearing for cloth, banners, and dynamic meshes.
 * Simulates high-speed projectile impact (arrows, bullets, fireballs, spears):
 * 1. Punctures a physical hole by deactivating intersected core geometry.
 * 2. Propagates radial tears outward along stress/kinetic angles.
 * 3. Imparts outward/backward kinetic impulse to torn flaps.
 */
public final class BallisticPunctureCutter {
    public double impactX, impactY, impactZ;
    public double dirX, dirY, dirZ;
    public double holeRadius;
    public double tearRadius;
    public int numRadialTears = 4;
    public double impulse = 5.0;
    private final double[] radialPolygon = new double[12];

    public BallisticPunctureCutter(double px, double py, double pz,
                                  double dx, double dy, double dz,
                                  double holeRadius, double tearRadius) {
        this.impactX = px;
        this.impactY = py;
        this.impactZ = pz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6) {
            this.dirX = dx / len; this.dirY = dy / len; this.dirZ = dz / len;
        } else {
            this.dirX = 0; this.dirY = 0; this.dirZ = 1;
        }
        this.holeRadius = Math.max(0.01, holeRadius);
        this.tearRadius = Math.max(this.holeRadius * 1.5, tearRadius);
    }

    /**
     * Executes the ballistic puncture and radial tearing on the mesh.
     * Returns total number of modified/created faces.
     */
    public int puncture(HalfEdgeMesh mesh) {
        int initialFaces = mesh.faceCount;

        // 1. Remove/deactivate faces entirely within the core hole radius
        int holeFacesDeactivated = 0;
        double holeRadius2 = holeRadius * holeRadius;
        for (int f = 0; f < initialFaces; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];

            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            double ax = mesh.posX[v0], ay = mesh.posY[v0], az = mesh.posZ[v0];
            double bx = mesh.posX[v1], by = mesh.posY[v1], bz = mesh.posZ[v1];
            double cx = mesh.posX[v2], cy = mesh.posY[v2], cz = mesh.posZ[v2];

            double midX = (ax + bx + cx) / 3.0;
            double midY = (ay + by + cy) / 3.0;
            double midZ = (az + bz + cz) / 3.0;
            double dCentroid2 = (midX - impactX) * (midX - impactX) + (midY - impactY) * (midY - impactY) + (midZ - impactZ) * (midZ - impactZ);

            // Also check if impact projects inside triangle within hole radius
            boolean hitsFace = dCentroid2 <= holeRadius2;
            if (!hitsFace) {
                double abx = bx - ax, aby = by - ay, abz = bz - az;
                double acx = cx - ax, acy = cy - ay, acz = cz - az;
                double fnx = aby * acz - abz * acy;
                double fny = abz * acx - abx * acz;
                double fnz = abx * acy - aby * acx;
                double fnLen2 = fnx * fnx + fny * fny + fnz * fnz;
                if (fnLen2 > 1e-12) {
                    double fnLen = Math.sqrt(fnLen2);
                    double distPlane = ((impactX - ax) * fnx + (impactY - ay) * fny + (impactZ - az) * fnz) / fnLen;
                    if (Math.abs(distPlane) <= holeRadius) {
                        double projX = impactX - distPlane * (fnx / fnLen);
                        double projY = impactY - distPlane * (fny / fnLen);
                        double projZ = impactZ - distPlane * (fnz / fnLen);

                        double v2x = projX - ax, v2y = projY - ay, v2z = projZ - az;
                        double d00 = abx * abx + aby * aby + abz * abz;
                        double d01 = abx * acx + aby * acy + abz * acz;
                        double d11 = acx * acx + acy * acy + acz * acz;
                        double d20 = v2x * abx + v2y * aby + v2z * abz;
                        double d21 = v2x * acx + v2y * acy + v2z * acz;
                        double denom = d00 * d11 - d01 * d01;
                        if (Math.abs(denom) > 1e-12) {
                            double v = (d11 * d20 - d01 * d21) / denom;
                            double w = (d00 * d21 - d01 * d20) / denom;
                            double u = 1.0 - v - w;
                            if (u >= -0.01 && v >= -0.01 && w >= -0.01) {
                                hitsFace = true;
                            }
                        }
                    }
                }
            }

            if (hitsFace) {
                mesh.faceActive[f] = false;
                mesh.edgeActive[e0] = false;
                mesh.edgeActive[e1] = false;
                mesh.edgeActive[e2] = false;
                if (mesh.edgeTwin[e0] != HalfEdgeMesh.NULL_INDEX) {
                    mesh.edgeTwin[mesh.edgeTwin[e0]] = HalfEdgeMesh.NULL_INDEX;
                    mesh.edgeTwin[e0] = HalfEdgeMesh.NULL_INDEX;
                }
                if (mesh.edgeTwin[e1] != HalfEdgeMesh.NULL_INDEX) {
                    mesh.edgeTwin[mesh.edgeTwin[e1]] = HalfEdgeMesh.NULL_INDEX;
                    mesh.edgeTwin[e1] = HalfEdgeMesh.NULL_INDEX;
                }
                if (mesh.edgeTwin[e2] != HalfEdgeMesh.NULL_INDEX) {
                    mesh.edgeTwin[mesh.edgeTwin[e2]] = HalfEdgeMesh.NULL_INDEX;
                    mesh.edgeTwin[e2] = HalfEdgeMesh.NULL_INDEX;
                }
                holeFacesDeactivated++;
            }
        }

        // 2. Generate radial tears radiating outward from hole
        // Compute tangent basis (U, V) perpendicular to impact direction
        double ux, uy, uz;
        if (Math.abs(dirY) < 0.9) {
            ux = -dirZ; uy = 0; uz = dirX;
        } else {
            ux = 1; uy = 0; uz = 0;
        }
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;

        double vx = dirY * uz - dirZ * uy;
        double vy = dirZ * ux - dirX * uz;
        double vz = dirX * uy - dirY * ux;

        int radialCuts = 0;
        for (int k = 0; k < numRadialTears; k++) {
            double angle = k * (2.0 * Math.PI / numRadialTears);
            double rx = Math.cos(angle) * ux + Math.sin(angle) * vx;
            double ry = Math.cos(angle) * uy + Math.sin(angle) * vy;
            double rz = Math.cos(angle) * uz + Math.sin(angle) * vz;

            // Cut plane normal perpendicular to radial direction and impact direction
            double nx = ry * dirZ - rz * dirY;
            double ny = rz * dirX - rx * dirZ;
            double nz = rx * dirY - ry * dirX;
            double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen < 1e-6) continue;
            nx /= nLen; ny /= nLen; nz /= nLen;

            // The AABB is only broad phase. Clip the seam to the radial segment
            // itself, so opposite rays cannot recut each other's lips near the
            // impact and no tear extends beyond the authored radius.
            double halfDepth = tearRadius * 0.7;
            double minX=Double.POSITIVE_INFINITY,minY=minX,minZ=minX;
            double maxX=Double.NEGATIVE_INFINITY,maxY=maxX,maxZ=maxX;
            for(int corner=0;corner<4;corner++) {
                double radial = corner==0 || corner==3 ? holeRadius : tearRadius;
                double depth = corner<2 ? -halfDepth : halfDepth;
                double x=impactX+radial*rx+depth*dirX;
                double y=impactY+radial*ry+depth*dirY;
                double z=impactZ+radial*rz+depth*dirZ;
                radialPolygon[3*corner]=x;
                radialPolygon[3*corner+1]=y;
                radialPolygon[3*corner+2]=z;
                minX=Math.min(minX,x);minY=Math.min(minY,y);minZ=Math.min(minZ,z);
                maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);maxZ=Math.max(maxZ,z);
            }

            radialCuts += mesh.slicePlanePolygon(
                    impactX, impactY, impactZ, nx, ny, nz,
                    minX,minY,minZ,maxX,maxY,maxZ,radialPolygon
            );
        }

        // 3. Impart kinetic impulse to surrounding vertices (blowing flaps outward/backward)
        double tearRadius2 = tearRadius * tearRadius;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.vertexActive[v] || mesh.isPinned[v] || mesh.invMass[v] <= 0) continue;

            double dx = mesh.posX[v] - impactX;
            double dy = mesh.posY[v] - impactY;
            double dz = mesh.posZ[v] - impactZ;
            double d2 = dx * dx + dy * dy + dz * dz;

            if (d2 <= tearRadius2) {
                double dist = Math.sqrt(d2);
                double alpha = 1.0 - (dist / tearRadius);

                // Backward impulse along projectile direction
                mesh.velX[v] += dirX * impulse * alpha;
                mesh.velY[v] += dirY * impulse * alpha;
                mesh.velZ[v] += dirZ * impulse * alpha;

                // Outward radial blast impulse
                if (dist > 1e-4) {
                    double radX = dx / dist, radY = dy / dist, radZ = dz / dist;
                    double blast = impulse * 0.4 * alpha;
                    mesh.velX[v] += radX * blast;
                    mesh.velY[v] += radY * blast;
                    mesh.velZ[v] += radZ * blast;
                }
            }
        }

        return holeFacesDeactivated + radialCuts;
    }
}
