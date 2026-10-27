package dev.archetype.vfx.core;

/**
 * Geometric support, bounds, and ray intersection solver for volume fields.
 * Supports SPHERE and CYLINDER with optional hollow cavities.
 * Preserves world distance along rays with zero heap allocation.
 */
public final class VolumeSupport {

    private VolumeSupport() {}

    /**
     * Robust 3D vector length without intermediate overflow or underflow.
     */
    private static double hypot3(double x, double y, double z) {
        double ax = Math.abs(x);
        double ay = Math.abs(y);
        double az = Math.abs(z);
        double max = Math.max(ax, Math.max(ay, az));
        if (max == 0.0 || !Double.isFinite(max)) {
            return max;
        }
        double sx = ax / max;
        double sy = ay / max;
        double sz = az / max;
        return max * Math.sqrt(sx * sx + sy * sy + sz * sz);
    }

    /**
     * Intersects a local ray with SPHERE or CYLINDER support, optionally subtracting
     * the inner hollow cavity. Clips output to [minT, maxT].
     *
     * @param shape        volume shape (SPHERE or CYLINDER)
     * @param radius       local radius (> 0)
     * @param height       local height (> 0)
     * @param hollow       hollow cavity fraction in [0, 1)
     * @param ox           local ray origin X
     * @param oy           local ray origin Y
     * @param oz           local ray origin Z
     * @param dx           local ray direction X (not normalized if transformed)
     * @param dy           local ray direction Y
     * @param dz           local ray direction Z
     * @param minT         minimum ray parameter
     * @param maxT         maximum ray parameter
     * @param outIntervals receives up to 2 intervals [t0, t1, t2, t3]
     * @param outOffset    offset in outIntervals
     * @return number of valid intervals (0, 1, or 2)
     */
    public static int intersectRayLocal(
            Model.VolumeFieldShape shape,
            double radius, double height, double hollow,
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double minT, double maxT,
            double[] outIntervals, int outOffset
    ) {
        if (shape == null || shape == Model.VolumeFieldShape.CAPSULE
                || shape == Model.VolumeFieldShape.CONE
                || shape == Model.VolumeFieldShape.AURA_SHELL) {
            throw new IllegalArgumentException("Unsupported or null volume shape: " + shape);
        }
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException("radius must be positive and finite");
        }
        if (!Double.isFinite(height) || height <= 0.0) {
            throw new IllegalArgumentException("height must be positive and finite");
        }
        if (!Double.isFinite(hollow) || hollow < 0.0 || hollow >= 1.0) {
            throw new IllegalArgumentException("hollow must be in [0, 1)");
        }
        if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) {
            throw new IllegalArgumentException("Ray origin must be finite");
        }
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            throw new IllegalArgumentException("Ray direction must be finite");
        }
        // Element-wise check prevents underflow from summing squares
        if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
            throw new IllegalArgumentException("Ray direction must be non-zero");
        }
        if (!Double.isFinite(minT) || !Double.isFinite(maxT) || minT > maxT) {
            throw new IllegalArgumentException("Invalid minT/maxT range");
        }
        if (outIntervals == null || outOffset < 0 || outOffset + 4 > outIntervals.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }

        double oqx = ox / radius;
        double oqy = 2.0 * oy / height;
        double oqz = oz / radius;

        double dqx = dx / radius;
        double dqy = 2.0 * dy / height;
        double dqz = dz / radius;

        double outT0;
        double outT1;

        if (shape == Model.VolumeFieldShape.SPHERE) {
            double s = hypot3(dqx, dqy, dqz);
            if (s == 0.0) {
                return 0;
            }
            if (!Double.isFinite(s)) {
                throw new ArithmeticException("Ray direction magnitude overflowed finite range");
            }

            double invS = 1.0 / s;
            double hx = dqx * invS;
            double hy = dqy * invS;
            double hz = dqz * invS;

            double uMid = -(oqx * hx + oqy * hy + oqz * hz);

            // Perpendicular vector c = oq x h
            double cx = oqy * hz - oqz * hy;
            double cy = oqz * hx - oqx * hz;
            double cz = oqx * hy - oqy * hx;

            if (Math.abs(cx) > 1.0 || Math.abs(cy) > 1.0 || Math.abs(cz) > 1.0) {
                return 0; // Geometric miss: perpendicular distance exceeds sphere radius
            }
            double dPerpSq = cx * cx + cy * cy + cz * cz;
            if (dPerpSq > 1.0) {
                return 0; // Geometric miss
            }

            double deltaU = Math.sqrt(Math.max(0.0, 1.0 - dPerpSq));
            double u0 = uMid - deltaU;
            double u1 = uMid + deltaU;

            outT0 = u0 * invS;
            outT1 = u1 * invS;

            if (!Double.isFinite(outT0) || !Double.isFinite(outT1)) {
                throw new ArithmeticException("Sphere ray intersection parameter overflowed finite range");
            }
            if (outT1 < minT || outT0 > maxT) {
                return 0; // Geometric miss: sphere is entirely before minT or after maxT
            }
            if (outT0 >= outT1) {
                if (deltaU > 0.0) {
                    throw new ArithmeticException("Sphere ray intersection interval cannot be represented in finite double precision");
                }
                return 0; // Tangent ray has measure zero
            }
        } else {
            // CYLINDER along Y
            // 1. Check Y slab if ray is horizontal
            if (dqy == 0.0 && Math.abs(oqy) > 1.0) {
                return 0; // Geometric miss: horizontal ray is outside cylinder height [-1, 1]
            }

            double sRadial = Math.hypot(dqx, dqz);
            double tRad0;
            double tRad1;
            boolean radUnrep = false;

            if (sRadial == 0.0) {
                // Ray is strictly parallel to cylinder axis Y
                double rRadial = Math.hypot(oqx, oqz);
                if (rRadial >= 1.0) {
                    return 0; // Geometric miss (parallel ray outside radius)
                }
                tRad0 = Double.NEGATIVE_INFINITY;
                tRad1 = Double.POSITIVE_INFINITY;
            } else {
                if (!Double.isFinite(sRadial)) {
                    throw new ArithmeticException("Cylinder radial ray direction magnitude overflowed finite range");
                }
                double invSRad = 1.0 / sRadial;
                double hx = dqx * invSRad;
                double hz = dqz * invSRad;

                double uMidRad = -(oqx * hx + oqz * hz);
                double dPerpRad = Math.abs(oqx * hz - oqz * hx);

                if (dPerpRad >= 1.0) {
                    return 0; // Geometric miss
                }

                double deltaURad = Math.sqrt(Math.max(0.0, 1.0 - dPerpRad * dPerpRad));
                tRad0 = (uMidRad - deltaURad) * invSRad;
                tRad1 = (uMidRad + deltaURad) * invSRad;

                if (!Double.isFinite(tRad0) || !Double.isFinite(tRad1)) {
                    throw new ArithmeticException("Cylinder radial ray intersection parameter overflowed finite range");
                }
                if (deltaURad > 0.0 && tRad0 >= tRad1) {
                    radUnrep = true;
                }
            }

            // Y caps
            double tY0;
            double tY1;
            boolean yUnrep = false;
            if (dqy == 0.0) {
                tY0 = Double.NEGATIVE_INFINITY;
                tY1 = Double.POSITIVE_INFINITY;
            } else {
                double ta = (-1.0 - oqy) / dqy;
                double tb = (1.0 - oqy) / dqy;
                tY0 = Math.min(ta, tb);
                tY1 = Math.max(ta, tb);
                if (!Double.isFinite(tY0) || !Double.isFinite(tY1)) {
                    throw new ArithmeticException("Cylinder cap intersection parameter overflowed finite range");
                }
                if (tY0 >= tY1) {
                    yUnrep = true;
                }
            }

            outT0 = Math.max(tRad0, tY0);
            outT1 = Math.min(tRad1, tY1);

            // Geometric miss checks:
            // 1. Outside query range [minT, maxT]
            if (outT1 < minT || outT0 > maxT
                    || tRad1 < minT || tRad0 > maxT
                    || tY1 < minT || tY0 > maxT) {
                return 0; // Geometric miss
            }

            // 2. When precision is well-represented, outT0 >= outT1 means no volume intersection (disjoint or tangent contact)
            if (!radUnrep && !yUnrep) {
                if (outT0 >= outT1) {
                    return 0; // Geometric miss (empty intersection or tangent contact of measure zero)
                }
            } else {
                // Precision was lost on mantle or caps within [minT, maxT]
                if (outT0 > outT1) {
                    return 0; // Geometric miss: mantle and caps intervals do not overlap
                }
                throw new ArithmeticException("Cylinder ray intersection interval cannot be represented in finite double precision");
            }
        }

        // Clip outer to [minT, maxT]
        double t0 = Math.max(minT, outT0);
        double t1 = Math.min(maxT, outT1);
        if (t0 >= t1) {
            return 0; // Geometric miss (clipped outside range)
        }

        if (hollow <= 0.0) {
            outIntervals[outOffset] = t0;
            outIntervals[outOffset + 1] = t1;
            return 1;
        }

        // Calculate inner hollow intersection
        double inT0;
        double inT1;
        boolean hasInner;

        if (shape == Model.VolumeFieldShape.SPHERE) {
            double s = hypot3(dqx, dqy, dqz);
            double invS = 1.0 / s;
            double hx = dqx * invS;
            double hy = dqy * invS;
            double hz = dqz * invS;

            double uMid = -(oqx * hx + oqy * hy + oqz * hz);
            double cx = oqy * hz - oqz * hy;
            double cy = oqz * hx - oqx * hz;
            double cz = oqx * hy - oqy * hx;

            if (Math.abs(cx) < hollow && Math.abs(cy) < hollow && Math.abs(cz) < hollow) {
                double dPerpSq = cx * cx + cy * cy + cz * cz;
                if (dPerpSq < hollow * hollow) {
                    double deltaU = Math.sqrt(Math.max(0.0, hollow * hollow - dPerpSq));
                    inT0 = (uMid - deltaU) * invS;
                    inT1 = (uMid + deltaU) * invS;
                    if (!Double.isFinite(inT0) || !Double.isFinite(inT1)) {
                        throw new ArithmeticException("Sphere hollow ray intersection parameter overflowed finite range");
                    }
                    if (inT1 < minT || inT0 > maxT) {
                        hasInner = false;
                    } else if (deltaU > 0.0 && inT0 >= inT1) {
                        throw new ArithmeticException("Sphere hollow ray intersection interval cannot be represented in finite double precision");
                    } else {
                        hasInner = inT0 < inT1;
                    }
                } else {
                    inT0 = 0.0;
                    inT1 = 0.0;
                    hasInner = false;
                }
            } else {
                inT0 = 0.0;
                inT1 = 0.0;
                hasInner = false;
            }
        } else {
            // CYLINDER hollow
            double sRadial = Math.hypot(dqx, dqz);
            double inRadT0;
            double inRadT1;
            boolean hasRad;

            if (sRadial == 0.0) {
                double rRadial = Math.hypot(oqx, oqz);
                if (rRadial < hollow) {
                    inRadT0 = Double.NEGATIVE_INFINITY;
                    inRadT1 = Double.POSITIVE_INFINITY;
                    hasRad = true;
                } else {
                    inRadT0 = 0.0;
                    inRadT1 = 0.0;
                    hasRad = false;
                }
            } else {
                double invSRad = 1.0 / sRadial;
                double hx = dqx * invSRad;
                double hz = dqz * invSRad;

                double uMidRad = -(oqx * hx + oqz * hz);
                double dPerpRad = Math.abs(oqx * hz - oqz * hx);

                if (dPerpRad < hollow) {
                    double deltaURad = Math.sqrt(Math.max(0.0, hollow * hollow - dPerpRad * dPerpRad));
                    inRadT0 = (uMidRad - deltaURad) * invSRad;
                    inRadT1 = (uMidRad + deltaURad) * invSRad;
                    if (!Double.isFinite(inRadT0) || !Double.isFinite(inRadT1)) {
                        throw new ArithmeticException("Cylinder hollow ray intersection parameter overflowed finite range");
                    }
                    if (inRadT1 < minT || inRadT0 > maxT) {
                        hasRad = false;
                    } else if (deltaURad > 0.0 && inRadT0 >= inRadT1) {
                        throw new ArithmeticException("Cylinder hollow ray intersection interval cannot be represented in finite double precision");
                    } else {
                        hasRad = inRadT0 < inRadT1;
                    }
                } else {
                    inRadT0 = 0.0;
                    inRadT1 = 0.0;
                    hasRad = false;
                }
            }

            if (hasRad) {
                double tY0;
                double tY1;
                if (dqy == 0.0) {
                    if (Math.abs(oqy) <= 1.0) {
                        tY0 = Double.NEGATIVE_INFINITY;
                        tY1 = Double.POSITIVE_INFINITY;
                    } else {
                        tY0 = 0.0;
                        tY1 = 0.0;
                        hasRad = false;
                    }
                } else {
                    double ta = (-1.0 - oqy) / dqy;
                    double tb = (1.0 - oqy) / dqy;
                    tY0 = Math.min(ta, tb);
                    tY1 = Math.max(ta, tb);
                    if (!Double.isFinite(tY0) || !Double.isFinite(tY1)) {
                        throw new ArithmeticException("Cylinder hollow cap intersection parameter overflowed finite range");
                    }
                    if (tY1 < minT || tY0 > maxT) {
                        hasRad = false;
                    } else if (tY0 >= tY1) {
                        throw new ArithmeticException("Cylinder hollow cap intersection interval cannot be represented in finite double precision");
                    }
                }
                inT0 = Math.max(inRadT0, tY0);
                inT1 = Math.min(inRadT1, tY1);
                hasInner = hasRad && inT0 < inT1;
            } else {
                inT0 = 0.0;
                inT1 = 0.0;
                hasInner = false;
            }
        }

        if (!hasInner) {
            outIntervals[outOffset] = t0;
            outIntervals[outOffset + 1] = t1;
            return 1;
        }

        double h0 = Math.max(t0, inT0);
        double h1 = Math.min(t1, inT1);

        if (h0 >= h1) {
            outIntervals[outOffset] = t0;
            outIntervals[outOffset + 1] = t1;
            return 1;
        }

        boolean hasPart1 = h0 > t0;
        boolean hasPart2 = t1 > h1;

        if (hasPart1 && hasPart2) {
            outIntervals[outOffset] = t0;
            outIntervals[outOffset + 1] = h0;
            outIntervals[outOffset + 2] = h1;
            outIntervals[outOffset + 3] = t1;
            return 2;
        } else if (hasPart1) {
            outIntervals[outOffset] = t0;
            outIntervals[outOffset + 1] = h0;
            return 1;
        } else if (hasPart2) {
            outIntervals[outOffset] = h1;
            outIntervals[outOffset + 1] = t1;
            return 1;
        } else {
            return 0;
        }
    }

    /**
     * Intersects a world ray with a transformed volume support:
     * P_world = origin + basis * diag(scale) * P_local.
     * Inverse transforms origin and direction without normalizing direction,
     * conserving world distance along the ray.
     * Uses stable diag(1/scale) * inverse(basis) to eliminate determinant scale underflow/overflow.
     * Note: basis3x3 stores Right in [0..2], Up in [3..5], Forward in [6..8] (column-major columns).
     */
    public static int intersectRay(
            Model.VolumeFieldShape shape,
            double radius, double height, double hollow,
            double rayOx, double rayOy, double rayOz,
            double rayDx, double rayDy, double rayDz,
            double minT, double maxT,
            double originX, double originY, double originZ,
            double[] basis3x3,
            double scaleX, double scaleY, double scaleZ,
            double[] outIntervals, int outOffset
    ) {
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            throw new IllegalArgumentException("Transform origin must be finite");
        }
        if (!Double.isFinite(scaleX) || !Double.isFinite(scaleY) || !Double.isFinite(scaleZ)) {
            throw new IllegalArgumentException("Scale must be finite");
        }
        if (scaleX == 0.0 || scaleY == 0.0 || scaleZ == 0.0) {
            return 0; // Zero scale produces no geometry
        }
        if (!Double.isFinite(rayOx) || !Double.isFinite(rayOy) || !Double.isFinite(rayOz)) {
            throw new IllegalArgumentException("World ray origin must be finite");
        }
        if (!Double.isFinite(rayDx) || !Double.isFinite(rayDy) || !Double.isFinite(rayDz)) {
            throw new IllegalArgumentException("World ray direction must be finite");
        }
        if (rayDx == 0.0 && rayDy == 0.0 && rayDz == 0.0) {
            throw new IllegalArgumentException("World ray direction must be non-zero");
        }

        double rx = rayOx - originX;
        double ry = rayOy - originY;
        double rz = rayOz - originZ;

        double olx;
        double oly;
        double olz;
        double dlx;
        double dly;
        double dlz;

        if (basis3x3 == null) {
            olx = rx / scaleX;
            oly = ry / scaleY;
            olz = rz / scaleZ;
            dlx = rayDx / scaleX;
            dly = rayDy / scaleY;
            dlz = rayDz / scaleZ;
        } else {
            if (basis3x3.length < 9) {
                throw new IllegalArgumentException("basis3x3 must have at least 9 elements");
            }
            for (int i = 0; i < 9; i++) {
                if (!Double.isFinite(basis3x3[i])) {
                    throw new IllegalArgumentException("basis3x3 elements must be finite");
                }
            }

            // Invert the 3x3 orientation basis B alone (independent of scale)
            // TransformAssembler basis stores column vectors:
            // Col 0 (Right): basis3x3[0..2]
            // Col 1 (Up): basis3x3[3..5]
            // Col 2 (Forward): basis3x3[6..8]
            double b00 = basis3x3[0];
            double b10 = basis3x3[1];
            double b20 = basis3x3[2];

            double b01 = basis3x3[3];
            double b11 = basis3x3[4];
            double b21 = basis3x3[5];

            double b02 = basis3x3[6];
            double b12 = basis3x3[7];
            double b22 = basis3x3[8];

            double c00 = b11 * b22 - b12 * b21;
            double c01 = b12 * b20 - b10 * b22;
            double c02 = b10 * b21 - b11 * b20;

            double c10 = b02 * b21 - b01 * b22;
            double c11 = b00 * b22 - b02 * b20;
            double c12 = b01 * b20 - b00 * b21;

            double c20 = b01 * b12 - b02 * b11;
            double c21 = b02 * b10 - b00 * b12;
            double c22 = b00 * b11 - b01 * b10;

            double detB = b00 * c00 + b01 * c01 + b02 * c02;
            if (detB == 0.0) {
                return 0; // Singular basis
            }
            if (!Double.isFinite(detB)) {
                throw new IllegalArgumentException("Non-finite basis determinant");
            }

            double invDetB = 1.0 / detB;

            double bInv00 = c00 * invDetB;
            double bInv01 = c10 * invDetB;
            double bInv02 = c20 * invDetB;

            double bInv10 = c01 * invDetB;
            double bInv11 = c11 * invDetB;
            double bInv12 = c21 * invDetB;

            double bInv20 = c02 * invDetB;
            double bInv21 = c12 * invDetB;
            double bInv22 = c22 * invDetB;

            // v = B^{-1} * (P_world - origin)
            double vx = bInv00 * rx + bInv01 * ry + bInv02 * rz;
            double vy = bInv10 * rx + bInv11 * ry + bInv12 * rz;
            double vz = bInv20 * rx + bInv21 * ry + bInv22 * rz;

            // w = B^{-1} * rayD_world
            double wx = bInv00 * rayDx + bInv01 * rayDy + bInv02 * rayDz;
            double wy = bInv10 * rayDx + bInv11 * rayDy + bInv12 * rayDz;
            double wz = bInv20 * rayDx + bInv21 * rayDy + bInv22 * rayDz;

            // Apply diag(1/scale)
            olx = vx / scaleX;
            oly = vy / scaleY;
            olz = vz / scaleZ;

            dlx = wx / scaleX;
            dly = wy / scaleY;
            dlz = wz / scaleZ;
        }

        if (!Double.isFinite(olx) || !Double.isFinite(oly) || !Double.isFinite(olz)
                || !Double.isFinite(dlx) || !Double.isFinite(dly) || !Double.isFinite(dlz)) {
            throw new ArithmeticException("Transformed ray parameters overflowed finite range");
        }
        if (dlx == 0.0 && dly == 0.0 && dlz == 0.0) {
            throw new ArithmeticException("Transformed ray direction underflowed to zero");
        }

        return intersectRayLocal(
                shape, radius, height, hollow,
                olx, oly, olz,
                dlx, dly, dlz,
                minT, maxT,
                outIntervals, outOffset
        );
    }

    /**
     * Computes the world-space bounding box for a transformed volume support
     * by transforming all 8 local corners [-radius, -height/2, -radius] .. [radius, height/2, radius].
     * Writes [minX, minY, minZ, maxX, maxY, maxZ] into outAabb at outOffset.
     * Fail-before-write: validates all inputs and results before modifying outAabb.
     */
    public static void computeWorldAabb(
            double originX, double originY, double originZ,
            double[] basis3x3,
            double scaleX, double scaleY, double scaleZ,
            double radius, double height,
            double[] outAabb, int outOffset
    ) {
        if (!Double.isFinite(originX) || !Double.isFinite(originY) || !Double.isFinite(originZ)) {
            throw new IllegalArgumentException("Transform origin must be finite");
        }
        if (!Double.isFinite(scaleX) || !Double.isFinite(scaleY) || !Double.isFinite(scaleZ)) {
            throw new IllegalArgumentException("Scale must be finite");
        }
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException("radius must be positive and finite");
        }
        if (!Double.isFinite(height) || height <= 0.0) {
            throw new IllegalArgumentException("height must be positive and finite");
        }
        if (basis3x3 != null) {
            if (basis3x3.length < 9) {
                throw new IllegalArgumentException("basis3x3 must have at least 9 elements");
            }
            for (int i = 0; i < 9; i++) {
                if (!Double.isFinite(basis3x3[i])) {
                    throw new IllegalArgumentException("basis3x3 elements must be finite");
                }
            }
        }
        if (outAabb == null || outOffset < 0 || outOffset + 6 > outAabb.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }

        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;

        double halfH = 0.5 * height;

        for (int ix = -1; ix <= 1; ix += 2) {
            double cx = ix * radius;
            for (int iy = -1; iy <= 1; iy += 2) {
                double cy = iy * halfH;
                for (int iz = -1; iz <= 1; iz += 2) {
                    double cz = iz * radius;

                    double lx = cx * scaleX;
                    double ly = cy * scaleY;
                    double lz = cz * scaleZ;

                    double wx;
                    double wy;
                    double wz;

                    if (basis3x3 == null) {
                        wx = originX + lx;
                        wy = originY + ly;
                        wz = originZ + lz;
                    } else {
                        // Columns: Col 0 = basis[0..2], Col 1 = basis[3..5], Col 2 = basis[6..8]
                        wx = originX + basis3x3[0] * lx + basis3x3[3] * ly + basis3x3[6] * lz;
                        wy = originY + basis3x3[1] * lx + basis3x3[4] * ly + basis3x3[7] * lz;
                        wz = originZ + basis3x3[2] * lx + basis3x3[5] * ly + basis3x3[8] * lz;
                    }

                    if (wx < minX) minX = wx;
                    if (wy < minY) minY = wy;
                    if (wz < minZ) minZ = wz;
                    if (wx > maxX) maxX = wx;
                    if (wy > maxY) maxY = wy;
                    if (wz > maxZ) maxZ = wz;
                }
            }
        }

        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            throw new ArithmeticException("Calculated AABB coordinates overflowed finite range");
        }

        outAabb[outOffset] = minX;
        outAabb[outOffset + 1] = minY;
        outAabb[outOffset + 2] = minZ;
        outAabb[outOffset + 3] = maxX;
        outAabb[outOffset + 4] = maxY;
        outAabb[outOffset + 5] = maxZ;
    }
}
