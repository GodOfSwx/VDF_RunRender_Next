package dev.archetype.vfx.core;

import java.util.*;

/** Shared platform-neutral sampler for the complete VDF SDF tree. Prepared once per progress. */
public final class SdfSampler {
    public record SdfPrimitiveFrame(Model.SdfPrimitive primitive,double[] rotationMatrix,double[] starVertices,double[] bezierPoints) { }
    private static final int BEZIER_SAMPLE_STRIDE=13;
    private static final double MIN_SDF_TAPER_SCALE=.1,MAX_SDF_TAPER_SCALE=10,MAX_SDF_BEND_OFFSET=64;
    private final Model.SdfNode expression;
    private final Map<Model.SdfNode,SdfPrimitiveFrame> primitives=new IdentityHashMap<>();
    private final Map<Model.SdfNode,double[]> transforms=new IdentityHashMap<>();
    private double progress=Double.NaN;
    public SdfSampler(Model.SdfNode expression){this.expression=Objects.requireNonNull(expression);setProgress(0);}
    public void setProgress(double value){if(!Double.isFinite(value)||value<0||value>1)throw new IllegalArgumentException("SDF progress in [0,1]");if(value==progress)return;primitives.clear();transforms.clear();prepareSdfPrimitives(expression,primitives,transforms,value);progress=value;}
    public double distance(double x,double y,double z){return sdfDistance(expression,primitives,transforms,x,y,z,progress);}
    /** Central-difference gradient of the sampled field, without normalization. */
    public void gradientInto(double x,double y,double z,double epsilon,double[] out){if(!(epsilon>0)||!Double.isFinite(epsilon))throw new IllegalArgumentException("Positive gradient step");double f=.5/epsilon;out[0]=(distance(x+epsilon,y,z)-distance(x-epsilon,y,z))*f;out[1]=(distance(x,y+epsilon,z)-distance(x,y-epsilon,z))*f;out[2]=(distance(x,y,z+epsilon)-distance(x,y,z-epsilon))*f;}
    public static void prepareSdfPrimitives(Model.SdfNode node, Map<Model.SdfNode, SdfPrimitiveFrame> primitives,
                                             Map<Model.SdfNode, double[]> transforms, double progress) {
        if (node instanceof Model.SdfPrimitive primitive) {
            primitives.computeIfAbsent(primitive,
                    ignored -> new SdfPrimitiveFrame(primitive, sdfRotationMatrix(primitive.rotationDegrees()),
                            primitive instanceof Model.SdfStarPrism star ? sdfStarVertices(star) : null,
                            primitive instanceof Model.SdfBezierTube tube ? sdfBezierPolyline(tube) : null));
        } else if (node instanceof Model.SdfPrimitiveAnimationNode animation) {
            Model.SdfPrimitive sampled = animation.primitiveAt(progress);
            primitives.put(animation, new SdfPrimitiveFrame(sampled, sdfRotationMatrix(sampled.rotationDegrees()),
                    sampled instanceof Model.SdfStarPrism star ? sdfStarVertices(star) : null,
                    sampled instanceof Model.SdfBezierTube tube ? sdfBezierPolyline(tube) : null));
        } else if (node instanceof Model.SdfCsgNode operation) {
            prepareSdfPrimitives(operation.left(), primitives, transforms, progress);
            prepareSdfPrimitives(operation.right(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfFieldMorphNode morph) {
            prepareSdfPrimitives(morph.from(), primitives, transforms, progress);
            prepareSdfPrimitives(morph.to(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfShellNode shell) {
            prepareSdfPrimitives(shell.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfRadialRepeatYNode repeat) {
            prepareSdfPrimitives(repeat.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfRadialRepeatNode repeat) {
            transforms.computeIfAbsent(repeat, ignored -> sdfRadialRepeatFrame(repeat));
            prepareSdfPrimitives(repeat.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfMirrorNode mirror) {
            prepareSdfPrimitives(mirror.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfPlaneMirrorNode mirror) {
            prepareSdfPrimitives(mirror.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfPlaneCutNode cut) {
            prepareSdfPrimitives(cut.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfTranslateNode translate) {
            Model.Vec3 value=translate.translationAt(progress);
            transforms.put(translate,new double[]{value.x(),value.y(),value.z()});
            prepareSdfPrimitives(translate.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfRotateNode rotate) {
            transforms.computeIfAbsent(rotate, value -> sdfRotationMatrix(rotate.rotationAt(progress)));
            prepareSdfPrimitives(rotate.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfShearNode shear) {
            transforms.computeIfAbsent(shear, ignored -> sdfShearFrame(shear.shearAt(progress)));
            prepareSdfPrimitives(shear.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfScaleNode scale) {
            Model.Vec3 value=scale.scaleAt(progress);
            transforms.put(scale,new double[]{value.x(),value.y(),value.z()});
            prepareSdfPrimitives(scale.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfTwistNode twist) {
            transforms.computeIfAbsent(twist, ignored -> {
                Model.Vec3 axis = twist.axisAt(progress);
                return new double[]{axis.x(), axis.y(), axis.z()};
            });
            prepareSdfPrimitives(twist.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfTwistYNode twist) {
            prepareSdfPrimitives(twist.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfTaperYNode taper) {
            prepareSdfPrimitives(taper.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfBendYNode bend) {
            prepareSdfPrimitives(bend.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfBendNode bend) {
            prepareSdfPrimitives(bend.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfSplineBendNode bend) {
            transforms.computeIfAbsent(bend, ignored -> sdfSplineBendFrame(bend));
            prepareSdfPrimitives(bend.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfSplineRepeatNode repeat) {
            transforms.computeIfAbsent(repeat, ignored -> sdfSplineRepeatFrame(repeat));
            prepareSdfPrimitives(repeat.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfNoiseDisplaceNode noise) {
            prepareSdfPrimitives(noise.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfOffsetNode offset) {
            prepareSdfPrimitives(offset.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfGyroidCutNode gyroid) {
            prepareSdfPrimitives(gyroid.child(), primitives, transforms, progress);
        } else if (node instanceof Model.SdfVoronoiCutNode voronoi) {
            prepareSdfPrimitives(voronoi.child(), primitives, transforms, progress);
        }
    }

    public static double sdfDistance(Model.SdfNode node, Map<Model.SdfNode, SdfPrimitiveFrame> primitives,
            Map<Model.SdfNode, double[]> transforms, double x, double y, double z, double progress) {
        if (node instanceof Model.SdfPrimitive primitive)
            return sdfPrimitiveDistance(primitives.get(primitive), x, y, z, progress);
        if (node instanceof Model.SdfPrimitiveAnimationNode animation)
            return sdfPrimitiveDistance(primitives.get(animation), x, y, z, progress);
        if (node instanceof Model.SdfFieldMorphNode morph) {
            double amount = morph.amountAt(progress);
            if (amount <= 0.0) return sdfDistance(morph.from(), primitives, transforms, x, y, z, progress);
            if (amount >= 1.0) return sdfDistance(morph.to(), primitives, transforms, x, y, z, progress);
            double fromDistance = sdfDistance(morph.from(), primitives, transforms, x, y, z, progress);
            double toDistance = sdfDistance(morph.to(), primitives, transforms, x, y, z, progress);
            return fromDistance + (toDistance - fromDistance) * amount;
        }
        if (node instanceof Model.SdfShellNode shell)
            return Math.abs(sdfDistance(shell.child(), primitives, transforms, x, y, z, progress)) - shell.thicknessAt(progress);
        if (node instanceof Model.SdfRadialRepeatYNode repeat) {
            double sectorAngle = Math.PI * 2.0 / repeat.count();
            double nearestSector = Math.floor(Math.atan2(z, x) / sectorAngle + 0.5);
            double angle = nearestSector * sectorAngle;
            double cosine = Math.cos(angle), sine = Math.sin(angle);
            double repeatedX = cosine * x + sine * z;
            double repeatedZ = -sine * x + cosine * z;
            return sdfDistance(repeat.child(), primitives, transforms, repeatedX, y, repeatedZ, progress);
        }
        if (node instanceof Model.SdfRadialRepeatNode repeat) {
            double[] frame = transforms.get(repeat);
            Model.Vec3 pivot = repeat.pivot();
            double dx = x - pivot.x(), dy = y - pivot.y(), dz = z - pivot.z();
            double ax = frame[0], ay = frame[1], az = frame[2];
            double along = dx * ax + dy * ay + dz * az;
            double radialX = dx - ax * along, radialY = dy - ay * along, radialZ = dz - az * along;
            double localX = radialX * frame[3] + radialY * frame[4] + radialZ * frame[5];
            double localY = radialX * frame[6] + radialY * frame[7] + radialZ * frame[8];
            double sector = Math.PI * 2.0 / repeat.count();
            double angle = Math.floor(Math.atan2(localY, localX) / sector + 0.5) * sector;
            double cosine = Math.cos(angle), sine = Math.sin(angle);
            double foldedX = cosine * localX + sine * localY;
            double foldedY = -sine * localX + cosine * localY;
            double mappedX = pivot.x() + ax * along + frame[3] * foldedX + frame[6] * foldedY;
            double mappedY = pivot.y() + ay * along + frame[4] * foldedX + frame[7] * foldedY;
            double mappedZ = pivot.z() + az * along + frame[5] * foldedX + frame[8] * foldedY;
            return sdfDistance(repeat.child(), primitives, transforms, mappedX, mappedY, mappedZ, progress);
        }
        if (node instanceof Model.SdfMirrorNode mirror)
            return sdfDistance(mirror.child(), primitives, transforms, mirror.x() ? Math.abs(x) : x,
                    mirror.y() ? Math.abs(y) : y, mirror.z() ? Math.abs(z) : z, progress);
        if (node instanceof Model.SdfPlaneMirrorNode mirror) {
            Model.Vec3 normal = mirror.normal();
            double signedDistance = x * normal.x() + y * normal.y() + z * normal.z() - mirror.offset();
            if (signedDistance < 0.0) {
                x -= 2.0 * signedDistance * normal.x();
                y -= 2.0 * signedDistance * normal.y();
                z -= 2.0 * signedDistance * normal.z();
            }
            return sdfDistance(mirror.child(), primitives, transforms, x, y, z, progress);
        }
        if (node instanceof Model.SdfPlaneCutNode cut) {
            double childDistance = sdfDistance(cut.child(), primitives, transforms, x, y, z, progress);
            Model.Vec3 normal = cut.normal();
            double planeDistance = x * normal.x() + y * normal.y() + z * normal.z() - cut.offsetAt(progress);
            return Math.max(childDistance, planeDistance);
        }
        if (node instanceof Model.SdfTranslateNode translate) {
            double[] offset = transforms.get(translate);
            return sdfDistance(translate.child(), primitives, transforms,
                    x - offset[0], y - offset[1], z - offset[2], progress);
        }
        if (node instanceof Model.SdfRotateNode rotate) {
            double[] matrix = transforms.get(rotate);
            Model.Vec3 pivot = rotate.pivot();
            double dx = x - pivot.x(), dy = y - pivot.y(), dz = z - pivot.z();
            double localX = pivot.x() + matrix[0] * dx + matrix[3] * dy + matrix[6] * dz;
            double localY = pivot.y() + matrix[1] * dx + matrix[4] * dy + matrix[7] * dz;
            double localZ = pivot.z() + matrix[2] * dx + matrix[5] * dy + matrix[8] * dz;
            return sdfDistance(rotate.child(), primitives, transforms, localX, localY, localZ, progress);
        }
        if (node instanceof Model.SdfShearNode shear) {
            double[] frame = transforms.get(shear);
            Model.Vec3 pivot = shear.pivot();
            double dx = x - pivot.x(), dy = y - pivot.y(), dz = z - pivot.z();
            double localX = pivot.x() + frame[0] * dx + frame[1] * dy + frame[2] * dz;
            double localY = pivot.y() + frame[3] * dx + frame[4] * dy + frame[5] * dz;
            double localZ = pivot.z() + frame[6] * dx + frame[7] * dy + frame[8] * dz;
            return sdfDistance(shear.child(), primitives, transforms, localX, localY, localZ, progress) * frame[9];
        }
        if (node instanceof Model.SdfScaleNode scale) {
            double[] factor = transforms.get(scale);Model.Vec3 pivot=scale.pivot();
            double localX = pivot.x() + (x - pivot.x()) / factor[0];
            double localY = pivot.y() + (y - pivot.y()) / factor[1];
            double localZ = pivot.z() + (z - pivot.z()) / factor[2];
            double conservativeDistanceScale = Math.min(factor[0], Math.min(factor[1], factor[2]));
            return sdfDistance(scale.child(), primitives, transforms, localX, localY, localZ, progress)
                    * conservativeDistanceScale;
        }
        if (node instanceof Model.SdfTwistNode twist) {
            double[] axisFrame = transforms.get(twist);
            double axisX = axisFrame[0], axisY = axisFrame[1], axisZ = axisFrame[2];
            Model.Vec3 pivot = twist.pivot();
            double relativeX = x - pivot.x(), relativeY = y - pivot.y(), relativeZ = z - pivot.z();
            double axial = relativeX * axisX + relativeY * axisY + relativeZ * axisZ;
            double radialX = relativeX - axial * axisX;
            double radialY = relativeY - axial * axisY;
            double radialZ = relativeZ - axial * axisZ;
            double angle = twist.strengthAt(progress) * axial;
            double cosine = Math.cos(angle), sine = Math.sin(angle);
            double crossX = axisY * radialZ - axisZ * radialY;
            double crossY = axisZ * radialX - axisX * radialZ;
            double crossZ = axisX * radialY - axisY * radialX;
            double twistedX = pivot.x() + axial * axisX + cosine * radialX - sine * crossX;
            double twistedY = pivot.y() + axial * axisY + cosine * radialY - sine * crossY;
            double twistedZ = pivot.z() + axial * axisZ + cosine * radialZ - sine * crossZ;
            return sdfDistance(twist.child(), primitives, transforms, twistedX, twistedY, twistedZ, progress);
        }
        if (node instanceof Model.SdfTwistYNode twist) {
            double angle = twist.strengthAt(progress) * y;
            double cosine = Math.cos(angle), sine = Math.sin(angle);
            double twistedX = cosine * x - sine * z;
            double twistedZ = sine * x + cosine * z;
            return sdfDistance(twist.child(), primitives, transforms, twistedX, y, twistedZ, progress);
        }
        if (node instanceof Model.SdfTaperYNode taper) {
            double scale = Math.exp(Math.clamp(taper.strengthAt(progress) * y,
                    Math.log(MIN_SDF_TAPER_SCALE), Math.log(MAX_SDF_TAPER_SCALE)));
            return sdfDistance(taper.child(), primitives, transforms, x / scale, y, z / scale, progress) * scale;
        }
        if (node instanceof Model.SdfBendYNode bend) {
            double offset = Math.clamp(bend.strengthAt(progress) * y * y,
                    -MAX_SDF_BEND_OFFSET, MAX_SDF_BEND_OFFSET);
            return sdfDistance(bend.child(), primitives, transforms, x - offset, y, z, progress);
        }
        if (node instanceof Model.SdfBendNode bend) {
            Model.Vec3 axis = bend.axis(), direction = bend.direction(), pivot = bend.pivot();
            double axial = (x - pivot.x()) * axis.x() + (y - pivot.y()) * axis.y()
                    + (z - pivot.z()) * axis.z();
            double offset = Math.clamp(bend.strengthAt(progress) * axial * axial,
                    -MAX_SDF_BEND_OFFSET, MAX_SDF_BEND_OFFSET);
            return sdfDistance(bend.child(), primitives, transforms,
                    x - direction.x() * offset, y - direction.y() * offset, z - direction.z() * offset, progress);
        }
        if (node instanceof Model.SdfSplineBendNode bend) {
            double[] frame = transforms.get(bend);
            double bestDistanceSquared = Double.POSITIVE_INFINITY;
            int bestSegment = 0;
            double bestT = 0.0, closestX = 0.0, closestY = 0.0, closestZ = 0.0;
            for (int segment = 0; segment < bend.segments(); segment++) {
                int offset = 7 + segment * 10;
                double startX = frame[offset], startY = frame[offset + 1], startZ = frame[offset + 2];
                double deltaX = frame[offset + 10] - startX;
                double deltaY = frame[offset + 11] - startY;
                double deltaZ = frame[offset + 12] - startZ;
                double lengthSquared = deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ;
                double t = lengthSquared < 1.0e-12 ? 0.0 : Math.clamp(
                        ((x - startX) * deltaX + (y - startY) * deltaY + (z - startZ) * deltaZ) / lengthSquared,
                        0.0, 1.0);
                double candidateX = startX + deltaX * t;
                double candidateY = startY + deltaY * t;
                double candidateZ = startZ + deltaZ * t;
                double dx = x - candidateX, dy = y - candidateY, dz = z - candidateZ;
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared;
                    bestSegment = segment;
                    bestT = t;
                    closestX = candidateX; closestY = candidateY; closestZ = candidateZ;
                }
            }
            int offset = 7 + bestSegment * 10;
            double tangentX = frame[offset + 10] - frame[offset];
            double tangentY = frame[offset + 11] - frame[offset + 1];
            double tangentZ = frame[offset + 12] - frame[offset + 2];
            double tangentLength = Math.sqrt(tangentX * tangentX + tangentY * tangentY + tangentZ * tangentZ);
            if (tangentLength < 1.0e-9) {
                tangentX = frame[offset + 3] * (1.0 - bestT) + frame[offset + 13] * bestT;
                tangentY = frame[offset + 4] * (1.0 - bestT) + frame[offset + 14] * bestT;
                tangentZ = frame[offset + 5] * (1.0 - bestT) + frame[offset + 15] * bestT;
                tangentLength = Math.sqrt(tangentX * tangentX + tangentY * tangentY + tangentZ * tangentZ);
            }
            tangentX /= tangentLength; tangentY /= tangentLength; tangentZ /= tangentLength;
            double normalX = frame[offset + 6] * (1.0 - bestT) + frame[offset + 16] * bestT;
            double normalY = frame[offset + 7] * (1.0 - bestT) + frame[offset + 17] * bestT;
            double normalZ = frame[offset + 8] * (1.0 - bestT) + frame[offset + 18] * bestT;
            double normalProjection = normalX * tangentX + normalY * tangentY + normalZ * tangentZ;
            normalX -= tangentX * normalProjection; normalY -= tangentY * normalProjection; normalZ -= tangentZ * normalProjection;
            double normalLength = Math.sqrt(normalX * normalX + normalY * normalY + normalZ * normalZ);
            normalX /= normalLength; normalY /= normalLength; normalZ /= normalLength;
            double binormalX = tangentY * normalZ - tangentZ * normalY;
            double binormalY = tangentZ * normalX - tangentX * normalZ;
            double binormalZ = tangentX * normalY - tangentY * normalX;
            double offsetX = x - closestX, offsetY = y - closestY, offsetZ = z - closestZ;
            double crossSectionX = offsetX * normalX + offsetY * normalY + offsetZ * normalZ;
            double crossSectionY = offsetX * binormalX + offsetY * binormalY + offsetZ * binormalZ;
            double arcLength = frame[offset + 9] + bestT * (frame[offset + 19] - frame[offset + 9]);
            double childAlong = arcLength - frame[6] * 0.5;
            Model.Vec3 pivot = bend.pivot(), axis = bend.axis();
            double localX = pivot.x() + axis.x() * childAlong + frame[0] * crossSectionX + frame[3] * crossSectionY;
            double localY = pivot.y() + axis.y() * childAlong + frame[1] * crossSectionX + frame[4] * crossSectionY;
            double localZ = pivot.z() + axis.z() * childAlong + frame[2] * crossSectionX + frame[5] * crossSectionY;
            return sdfDistance(bend.child(), primitives, transforms, localX, localY, localZ, progress);
        }
        if (node instanceof Model.SdfSplineRepeatNode repeat) {
            double[] frame = transforms.get(repeat);
            Model.Vec3 axis = repeat.axis();
            double bestDistance = Double.POSITIVE_INFINITY;
            for (int i = 0; i < repeat.count(); i++) {
                int offset = 6 + i * 9;
                double deltaX = x - frame[offset], deltaY = y - frame[offset + 1], deltaZ = z - frame[offset + 2];
                double tangentX = frame[offset + 3], tangentY = frame[offset + 4], tangentZ = frame[offset + 5];
                double normalX = frame[offset + 6], normalY = frame[offset + 7], normalZ = frame[offset + 8];
                double binormalX = tangentY * normalZ - tangentZ * normalY;
                double binormalY = tangentZ * normalX - tangentX * normalZ;
                double binormalZ = tangentX * normalY - tangentY * normalX;
                double along = deltaX * tangentX + deltaY * tangentY + deltaZ * tangentZ;
                double acrossU = deltaX * normalX + deltaY * normalY + deltaZ * normalZ;
                double acrossV = deltaX * binormalX + deltaY * binormalY + deltaZ * binormalZ;
                double localX = axis.x() * along + frame[0] * acrossU + frame[3] * acrossV;
                double localY = axis.y() * along + frame[1] * acrossU + frame[4] * acrossV;
                double localZ = axis.z() * along + frame[2] * acrossU + frame[5] * acrossV;
                bestDistance = Math.min(bestDistance,
                        sdfDistance(repeat.child(), primitives, transforms, localX, localY, localZ, progress));
            }
            return bestDistance;
        }
        if (node instanceof Model.SdfNoiseDisplaceNode noise) {
            int seed = (int) noise.seed();
            int lowSeed = seed & 255;
            int highSeed = seed >>> 8;
            // The scalar noise lattice repeats every 256 integer units. Keep the old offsets for
            // seeds 0..255, and use a seed-derived sub-cell offset so upper seed bits still matter.
            float shiftX = lowSeed + sdfNoiseSeedFraction(highSeed, 0);
            float shiftY = ((lowSeed * 73 + 19) & 255) + sdfNoiseSeedFraction(highSeed, 1);
            float shiftZ = ((lowSeed * 151 + 47) & 255) + sdfNoiseSeedFraction(highSeed, 2);
            float frequency = (float) noise.frequency();
            double displacement = ParticleCurlNoise.sampleScalar((float) x * frequency + shiftX,
                    (float) y * frequency + shiftY, (float) z * frequency + shiftZ);
            displacement = Math.clamp(displacement, -1.0, 1.0) * noise.amplitudeAt(progress);
            return sdfDistance(noise.child(), primitives, transforms, x, y, z, progress) + displacement;
        }
        if (node instanceof Model.SdfOffsetNode offset)
            return sdfDistance(offset.child(), primitives, transforms, x, y, z, progress) - offset.offsetAt(progress);
        if (node instanceof Model.SdfGyroidCutNode gyroid) {
            double frequency = gyroid.frequency();
            double px = x * frequency, py = y * frequency, pz = z * frequency;
            double field = Math.sin(px) * Math.cos(py)
                    + Math.sin(py) * Math.cos(pz)
                    + Math.sin(pz) * Math.cos(px);
            double gyroidDistance = Math.abs(field) / (2.0 * Math.sqrt(3.0) * frequency) - gyroid.thickness();
            return Math.max(sdfDistance(gyroid.child(), primitives, transforms, x, y, z, progress), gyroidDistance);
        }
        if (node instanceof Model.SdfVoronoiCutNode voronoi) {
            double frequency = voronoi.frequency();
            double cellX = x * frequency, cellY = y * frequency, cellZ = z * frequency;
            int baseX = (int) Math.floor(cellX), baseY = (int) Math.floor(cellY), baseZ = (int) Math.floor(cellZ);
            double nearestSquared = Double.POSITIVE_INFINITY;
            double secondNearestSquared = Double.POSITIVE_INFINITY;
            double jitter = voronoi.jitter();
            long seed = voronoi.seed();
            for (int dz = -1; dz <= 1; dz++) {
                int siteCellZ = baseZ + dz;
                for (int dy = -1; dy <= 1; dy++) {
                    int siteCellY = baseY + dy;
                    for (int dx = -1; dx <= 1; dx++) {
                        int siteCellX = baseX + dx;
                        long hash = seed
                                ^ (long) siteCellX * 0x9E3779B97F4A7C15L
                                ^ (long) siteCellY * 0xC2B2AE3D27D4EB4FL
                                ^ (long) siteCellZ * 0x165667B19E3779F9L;
                        hash = (hash ^ (hash >>> 30)) * 0xBF58476D1CE4E5B9L;
                        hash = (hash ^ (hash >>> 27)) * 0x94D049BB133111EBL;
                        hash ^= hash >>> 31;
                        double randomX = ((hash >>> 43) & 0x1FFFFFL) * (1.0 / 2_097_152.0);
                        double randomY = ((hash >>> 22) & 0x1FFFFFL) * (1.0 / 2_097_152.0);
                        double randomZ = (hash & 0x1FFFFFL) * (1.0 / 2_097_152.0);
                        double siteX = siteCellX + 0.5 + (randomX - 0.5) * jitter;
                        double siteY = siteCellY + 0.5 + (randomY - 0.5) * jitter;
                        double siteZ = siteCellZ + 0.5 + (randomZ - 0.5) * jitter;
                        double offsetX = cellX - siteX, offsetY = cellY - siteY, offsetZ = cellZ - siteZ;
                        double distanceSquared = offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ;
                        if (distanceSquared < nearestSquared) {
                            secondNearestSquared = nearestSquared;
                            nearestSquared = distanceSquared;
                        } else if (distanceSquared < secondNearestSquared) {
                            secondNearestSquared = distanceSquared;
                        }
                    }
                }
            }
            double boundaryDistance = 0.5 * (Math.sqrt(secondNearestSquared) - Math.sqrt(nearestSquared)) / frequency;
            double cutDistance = voronoi.thickness() - boundaryDistance;
            return Math.max(sdfDistance(voronoi.child(), primitives, transforms, x, y, z, progress), cutDistance);
        }
        Model.SdfCsgNode expression = (Model.SdfCsgNode) node;
        double left = sdfDistance(expression.left(), primitives, transforms, x, y, z, progress);
        double right = sdfDistance(expression.right(), primitives, transforms, x, y, z, progress);
        return switch (expression.operation().kind()) {
            case UNION -> Math.min(left, right);
            case SMOOTH_UNION -> smoothMinimum(left, right, expression.operation().smoothnessAt(progress));
            case SUBTRACT -> Math.max(left, -right);
            case SMOOTH_SUBTRACT -> smoothMaximum(left, -right, expression.operation().smoothnessAt(progress));
            case INTERSECT -> Math.max(left, right);
            case SMOOTH_INTERSECT -> smoothMaximum(left, right, expression.operation().smoothnessAt(progress));
        };
    }

    private static double[] sdfRotationMatrix(Model.Vec3 degrees) {
        double rx = Math.toRadians(degrees.x()), ry = Math.toRadians(degrees.y()), rz = Math.toRadians(degrees.z());
        double cx = Math.cos(rx), sx = Math.sin(rx), cy = Math.cos(ry), sy = Math.sin(ry), cz = Math.cos(rz), sz = Math.sin(rz);
        return new double[]{
                cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx,
                sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx,
                -sy, cy * sx, cy * cx
        };
    }

    private static double[] sdfStarVertices(Model.SdfStarPrism star) {
        int vertexCount = star.points() * 2;
        double[] vertices = new double[vertexCount * 2];
        for (int index = 0; index < vertexCount; index++) {
            double angle = -Math.PI * 0.5 + Math.PI * index / star.points();
            double radius = index % 2 == 0 ? star.outerRadius() : star.innerRadius();
            vertices[index * 2] = Math.cos(angle) * radius;
            vertices[index * 2 + 1] = Math.sin(angle) * radius;
        }
        return vertices;
    }

    private static double[] sdfBezierPolyline(Model.SdfBezierTube tube) {
        List<Model.Vec3> control = tube.controlPoints();
        List<Double> radiusControl = tube.radiusControlPoints();
        Model.Vec3 p0 = control.get(0), p1 = control.get(1), p2 = control.get(2), p3 = control.get(3);
        int sampleCount = tube.segments() + 1;
        double[] points = new double[sampleCount * BEZIER_SAMPLE_STRIDE];
        for (int index = 0; index < sampleCount; index++) {
            double t = index / (double) tube.segments(), u = 1.0 - t;
            double w0 = u * u * u, w1 = 3.0 * u * u * t, w2 = 3.0 * u * t * t, w3 = t * t * t;
            int offset = index * BEZIER_SAMPLE_STRIDE;
            points[offset] = w0 * p0.x() + w1 * p1.x() + w2 * p2.x() + w3 * p3.x();
            points[offset + 1] = w0 * p0.y() + w1 * p1.y() + w2 * p2.y() + w3 * p3.y();
            points[offset + 2] = w0 * p0.z() + w1 * p1.z() + w2 * p2.z() + w3 * p3.z();
            points[offset + 3] = w0 * radiusControl.get(0) + w1 * radiusControl.get(1)
                    + w2 * radiusControl.get(2) + w3 * radiusControl.get(3);
            points[offset + 10] = tube.crossSectionProfileAt(t);
            points[offset + 11] = tube.crossSectionExponentAt(t);
            points[offset + 12] = tube.crossSectionLobeAmplitudeAt(t);
        }
        double[] tangents = new double[sampleCount * 3];
        for (int index = 0; index < sampleCount; index++) {
            int previous = Math.max(0, index - 1) * BEZIER_SAMPLE_STRIDE;
            int next = Math.min(sampleCount - 1, index + 1) * BEZIER_SAMPLE_STRIDE;
            double tx = points[next] - points[previous];
            double ty = points[next + 1] - points[previous + 1];
            double tz = points[next + 2] - points[previous + 2];
            double length = Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (length < 1.0e-9) {
                tx = p3.x() - p0.x(); ty = p3.y() - p0.y(); tz = p3.z() - p0.z();
                length = Math.sqrt(tx * tx + ty * ty + tz * tz);
            }
            if (length < 1.0e-9) { tx = 0.0; ty = 1.0; tz = 0.0; length = 1.0; }
            int offset = index * 3;
            tangents[offset] = tx / length;
            tangents[offset + 1] = ty / length;
            tangents[offset + 2] = tz / length;
        }

        double tx = tangents[0], ty = tangents[1], tz = tangents[2];
        double referenceX = 0.0, referenceY = 0.0, referenceZ = 1.0;
        double projection = referenceX * tx + referenceY * ty + referenceZ * tz;
        double bx = referenceX - projection * tx;
        double by = referenceY - projection * ty;
        double bz = referenceZ - projection * tz;
        double length = Math.sqrt(bx * bx + by * by + bz * bz);
        if (length < 1.0e-6) {
            referenceX = Math.abs(ty) < 0.8 ? 0.0 : 1.0;
            referenceY = Math.abs(ty) < 0.8 ? 1.0 : 0.0;
            referenceZ = 0.0;
            projection = referenceX * tx + referenceY * ty;
            bx = referenceX - projection * tx;
            by = referenceY - projection * ty;
            bz = -projection * tz;
            length = Math.sqrt(bx * bx + by * by + bz * bz);
        }
        bx /= length; by /= length; bz /= length;
        double nx = by * tz - bz * ty;
        double ny = bz * tx - bx * tz;
        double nz = bx * ty - by * tx;

        for (int index = 0; index < sampleCount; index++) {
            int frameOffset = index * BEZIER_SAMPLE_STRIDE;
            tx = tangents[index * 3]; ty = tangents[index * 3 + 1]; tz = tangents[index * 3 + 2];
            double frameLength = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (frameLength < 1.0e-9) { nx = 1.0; ny = 0.0; nz = 0.0; frameLength = 1.0; }
            nx /= frameLength; ny /= frameLength; nz /= frameLength;
            bx = ty * nz - tz * ny;
            by = tz * nx - tx * nz;
            bz = tx * ny - ty * nx;
            double frameNx = nx, frameNy = ny, frameNz = nz;
            double frameBx = bx, frameBy = by, frameBz = bz;
            if (!tube.twistProfileDegrees().isEmpty()) {
                double t = index / (double) tube.segments(), u = 1.0 - t;
                List<Double> twist = tube.twistProfileDegrees();
                double twistDegrees = u * u * u * twist.get(0) + 3.0 * u * u * t * twist.get(1)
                        + 3.0 * u * t * t * twist.get(2) + t * t * t * twist.get(3);
                double angle = Math.toRadians(twistDegrees), cosine = Math.cos(angle), sine = Math.sin(angle);
                frameNx = nx * cosine + bx * sine;
                frameNy = ny * cosine + by * sine;
                frameNz = nz * cosine + bz * sine;
                frameBx = bx * cosine - nx * sine;
                frameBy = by * cosine - ny * sine;
                frameBz = bz * cosine - nz * sine;
            }
            points[frameOffset + 4] = frameNx; points[frameOffset + 5] = frameNy; points[frameOffset + 6] = frameNz;
            points[frameOffset + 7] = frameBx; points[frameOffset + 8] = frameBy; points[frameOffset + 9] = frameBz;
            if (index + 1 >= sampleCount) continue;

            double nextTx = tangents[(index + 1) * 3];
            double nextTy = tangents[(index + 1) * 3 + 1];
            double nextTz = tangents[(index + 1) * 3 + 2];
            double axisX = ty * nextTz - tz * nextTy;
            double axisY = tz * nextTx - tx * nextTz;
            double axisZ = tx * nextTy - ty * nextTx;
            double sine = Math.sqrt(axisX * axisX + axisY * axisY + axisZ * axisZ);
            double cosine = Math.clamp(tx * nextTx + ty * nextTy + tz * nextTz, -1.0, 1.0);
            if (sine > 1.0e-9) {
                axisX /= sine; axisY /= sine; axisZ /= sine;
                double crossX = axisY * nz - axisZ * ny;
                double crossY = axisZ * nx - axisX * nz;
                double crossZ = axisX * ny - axisY * nx;
                double axisDot = axisX * nx + axisY * ny + axisZ * nz;
                double oneMinusCosine = 1.0 - cosine;
                double transportedX = nx * cosine + crossX * sine + axisX * axisDot * oneMinusCosine;
                double transportedY = ny * cosine + crossY * sine + axisY * axisDot * oneMinusCosine;
                double transportedZ = nz * cosine + crossZ * sine + axisZ * axisDot * oneMinusCosine;
                nx = transportedX; ny = transportedY; nz = transportedZ;
            }
            double normalProjection = nx * nextTx + ny * nextTy + nz * nextTz;
            nx -= normalProjection * nextTx; ny -= normalProjection * nextTy; nz -= normalProjection * nextTz;
            frameLength = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (frameLength > 1.0e-9) { nx /= frameLength; ny /= frameLength; nz /= frameLength; }
        }
        return points;
    }

    private static double[] sdfRadialRepeatFrame(Model.SdfRadialRepeatNode repeat) {
        Model.Vec3 axis = repeat.axis();
        double ax = Math.abs(axis.x()), ay = Math.abs(axis.y()), az = Math.abs(axis.z());
        double refX = ax <= ay && ax <= az ? 1.0 : 0.0;
        double refY = refX == 0.0 && ay <= az ? 1.0 : 0.0;
        double refZ = refX == 0.0 && refY == 0.0 ? 1.0 : 0.0;
        double bx = axis.y() * refZ - axis.z() * refY;
        double by = axis.z() * refX - axis.x() * refZ;
        double bz = axis.x() * refY - axis.y() * refX;
        double length = Math.sqrt(bx * bx + by * by + bz * bz);
        bx /= length; by /= length; bz /= length;
        double tx = axis.y() * bz - axis.z() * by;
        double ty = axis.z() * bx - axis.x() * bz;
        double tz = axis.x() * by - axis.y() * bx;
        return new double[]{axis.x(), axis.y(), axis.z(), bx, by, bz, tx, ty, tz};
    }

    private static double[] sdfShearFrame(Model.SdfShearCoefficients shear) {
        double[] matrix = sdfShearMatrix(shear);
        double determinant = matrix[0] * (matrix[4] * matrix[8] - matrix[5] * matrix[7])
                - matrix[1] * (matrix[3] * matrix[8] - matrix[5] * matrix[6])
                + matrix[2] * (matrix[3] * matrix[7] - matrix[4] * matrix[6]);
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1.0e-9)
            throw new IllegalStateException("Validated SDF shear matrix became singular");
        double inverseDeterminant = 1.0 / determinant;
        double[] frame = new double[10];
        frame[0] = (matrix[4] * matrix[8] - matrix[5] * matrix[7]) * inverseDeterminant;
        frame[1] = (matrix[2] * matrix[7] - matrix[1] * matrix[8]) * inverseDeterminant;
        frame[2] = (matrix[1] * matrix[5] - matrix[2] * matrix[4]) * inverseDeterminant;
        frame[3] = (matrix[5] * matrix[6] - matrix[3] * matrix[8]) * inverseDeterminant;
        frame[4] = (matrix[0] * matrix[8] - matrix[2] * matrix[6]) * inverseDeterminant;
        frame[5] = (matrix[2] * matrix[3] - matrix[0] * matrix[5]) * inverseDeterminant;
        frame[6] = (matrix[3] * matrix[7] - matrix[4] * matrix[6]) * inverseDeterminant;
        frame[7] = (matrix[1] * matrix[6] - matrix[0] * matrix[7]) * inverseDeterminant;
        frame[8] = (matrix[0] * matrix[4] - matrix[1] * matrix[3]) * inverseDeterminant;
        frame[9] = smallestSdfSingularValue(matrix);
        return frame;
    }

    private static double[] sdfSplineBendFrame(Model.SdfSplineBendNode bend) {
        return sdfSplinePathFrame(bend.axis(), bend.pivot(), bend.controlPoints(), bend.segments());
    }

    private static double[] sdfSplineRepeatFrame(Model.SdfSplineRepeatNode repeat) {
        double[] path = sdfSplinePathFrame(repeat.axis(), repeat.pivot(), repeat.controlPoints(), repeat.segments());
        int segments = repeat.segments();
        int count = repeat.count();
        double[] frame = new double[6 + count * 9];
        System.arraycopy(path, 0, frame, 0, 6);
        double totalLength = path[6];
        for (int i = 0; i < count; i++) {
            double targetLength = totalLength * i / (count - 1.0);
            int segment = 0;
            while (segment < segments - 1 && path[7 + (segment + 1) * 10 + 9] < targetLength) segment++;
            int start = 7 + segment * 10;
            int end = start + 10;
            double startLength = path[start + 9], endLength = path[end + 9];
            double t = endLength - startLength < 1.0e-12 ? 0.0
                    : Math.clamp((targetLength - startLength) / (endLength - startLength), 0.0, 1.0);
            int offset = 6 + i * 9;
            for (int component = 0; component < 3; component++) {
                frame[offset + component] = path[start + component] * (1.0 - t) + path[end + component] * t;
                frame[offset + 3 + component] = path[start + 3 + component] * (1.0 - t) + path[end + 3 + component] * t;
                frame[offset + 6 + component] = path[start + 6 + component] * (1.0 - t) + path[end + 6 + component] * t;
            }
            double tangentLength = Math.sqrt(frame[offset + 3] * frame[offset + 3]
                    + frame[offset + 4] * frame[offset + 4] + frame[offset + 5] * frame[offset + 5]);
            if (tangentLength < 1.0e-9) {
                frame[offset + 3] = repeat.axis().x();
                frame[offset + 4] = repeat.axis().y();
                frame[offset + 5] = repeat.axis().z();
                tangentLength = 1.0;
            }
            frame[offset + 3] /= tangentLength;
            frame[offset + 4] /= tangentLength;
            frame[offset + 5] /= tangentLength;
            double normalProjection = frame[offset + 6] * frame[offset + 3]
                    + frame[offset + 7] * frame[offset + 4] + frame[offset + 8] * frame[offset + 5];
            frame[offset + 6] -= frame[offset + 3] * normalProjection;
            frame[offset + 7] -= frame[offset + 4] * normalProjection;
            frame[offset + 8] -= frame[offset + 5] * normalProjection;
            double normalLength = Math.sqrt(frame[offset + 6] * frame[offset + 6]
                    + frame[offset + 7] * frame[offset + 7] + frame[offset + 8] * frame[offset + 8]);
            if (normalLength < 1.0e-9) {
                frame[offset + 6] = path[0]; frame[offset + 7] = path[1]; frame[offset + 8] = path[2];
                normalProjection = frame[offset + 6] * frame[offset + 3]
                        + frame[offset + 7] * frame[offset + 4] + frame[offset + 8] * frame[offset + 5];
                frame[offset + 6] -= frame[offset + 3] * normalProjection;
                frame[offset + 7] -= frame[offset + 4] * normalProjection;
                frame[offset + 8] -= frame[offset + 5] * normalProjection;
                normalLength = Math.sqrt(frame[offset + 6] * frame[offset + 6]
                        + frame[offset + 7] * frame[offset + 7] + frame[offset + 8] * frame[offset + 8]);
            }
            frame[offset + 6] /= normalLength;
            frame[offset + 7] /= normalLength;
            frame[offset + 8] /= normalLength;
        }
        return frame;
    }

    private static double sdfPrimitiveDistance(SdfPrimitiveFrame frame, double x, double y, double z,
                                              double progress) {
        Model.SdfPrimitive primitive = frame.primitive();
        Model.Vec3 center = primitive.center();
        double dx = x - center.x(), dy = y - center.y(), dz = z - center.z();
        double[] matrix = frame.rotationMatrix();
        double px = matrix[0] * dx + matrix[3] * dy + matrix[6] * dz;
        double py = matrix[1] * dx + matrix[4] * dy + matrix[7] * dz;
        double pz = matrix[2] * dx + matrix[5] * dy + matrix[8] * dz;
        if (primitive instanceof Model.SdfSphere sphere) {
            return Math.sqrt(px * px + py * py + pz * pz) - sphere.radius();
        }
        if (primitive instanceof Model.SdfRoundedBox box) {
            double radius = box.cornerRadius();
            double qx = Math.abs(px) - (box.halfExtents().x() - radius);
            double qy = Math.abs(py) - (box.halfExtents().y() - radius);
            double qz = Math.abs(pz) - (box.halfExtents().z() - radius);
            double outside = Math.sqrt(Math.max(qx, 0) * Math.max(qx, 0)
                    + Math.max(qy, 0) * Math.max(qy, 0) + Math.max(qz, 0) * Math.max(qz, 0));
            return outside + Math.min(Math.max(qx, Math.max(qy, qz)), 0) - radius;
        }
        if (primitive instanceof Model.SdfCapsule capsule) {
            double segmentY = Math.clamp(py, -capsule.halfHeight(), capsule.halfHeight());
            double capsuleDy = py - segmentY;
            return Math.sqrt(px * px + capsuleDy * capsuleDy + pz * pz) - capsule.radius();
        }
        if (primitive instanceof Model.SdfTorus torus) {
            double ringDistance = Math.hypot(px, pz) - torus.majorRadius();
            return Math.hypot(ringDistance, py) - torus.minorRadius();
        }
        if (primitive instanceof Model.SdfCylinder cylinder) {
            double radial = Math.hypot(px, pz) - cylinder.radius();
            double vertical = Math.abs(py) - cylinder.halfHeight();
            return Math.hypot(Math.max(radial, 0), Math.max(vertical, 0))
                    + Math.min(Math.max(radial, vertical), 0);
        }
        if (primitive instanceof Model.SdfCone cone) {
            double radial = Math.hypot(px, pz);
            double height = cone.halfHeight();
            double baseRadius = cone.radius();
            double distance = Math.min(
                    pointSegmentDistance(radial, py, 0, -height, baseRadius, -height),
                    pointSegmentDistance(radial, py, baseRadius, -height, 0, height));
            boolean inside = py >= -height && py <= height
                    && radial <= baseRadius * ((height - py) / (2 * height));
            return inside ? -distance : distance;
        }
        if (primitive instanceof Model.SdfHexPrism hexPrism) {
            double radialX = Math.abs(px), radialZ = Math.abs(pz);
            double inRadius = hexPrism.radius() * 0.8660254037844386;
            double hexDistance = Math.max(0.8660254037844386 * radialX + 0.5 * radialZ, radialZ) - inRadius;
            double vertical = Math.abs(py) - hexPrism.halfHeight();
            return Math.hypot(Math.max(hexDistance, 0), Math.max(vertical, 0))
                    + Math.min(Math.max(hexDistance, vertical), 0);
        }
        if (primitive instanceof Model.SdfOctahedron octahedron)
            return sdfOctahedronDistance(px, py, pz, octahedron.radius());
        if (primitive instanceof Model.SdfStarPrism starPrism)
            return sdfStarPrismDistance(starPrism, frame.starVertices(), px, py, pz);
        if (primitive instanceof Model.SdfBezierTube tube)
            return sdfBezierTubeDistance(tube, frame.bezierPoints(), px, py, pz, progress);
        throw new IllegalArgumentException("Unsupported SDF primitive: " + primitive.getClass().getName());
    }

    private static float sdfNoiseSeedFraction(int highSeed, int channel) {
        if (highSeed == 0) return 0.0f;
        int value = highSeed + 0x9E3779B9 * (channel + 1);
        value ^= value >>> 16;
        value *= 0x7FEB352D;
        value ^= value >>> 15;
        value *= 0x846CA68B;
        value ^= value >>> 16;
        return (value & 0x00FFFFFF) * (1.0f / 16777216.0f);
    }

    private static double smoothMinimum(double a, double b, double smoothness) {
        if (smoothness <= 1.0e-9) return Math.min(a, b);
        double h = Math.clamp(0.5 + 0.5 * (b - a) / smoothness, 0.0, 1.0);
        return b + (a - b) * h - smoothness * h * (1.0 - h);
    }

    private static double smoothMaximum(double a, double b, double smoothness) {
        return -smoothMinimum(-a, -b, smoothness);
    }

    private static double[] sdfShearMatrix(Model.SdfShearCoefficients shear) {
        return new double[]{
                1.0, shear.xFromY(), shear.xFromZ(),
                shear.yFromX(), 1.0, shear.yFromZ(),
                shear.zFromX(), shear.zFromY(), 1.0
        };
    }

    private static double smallestSdfSingularValue(double[] matrix) {
        double[][] eigen = new double[3][3];
        for (int row = 0; row < 3; row++) {
            for (int column = row; column < 3; column++) {
                double dot = matrix[row] * matrix[column]
                        + matrix[3 + row] * matrix[3 + column]
                        + matrix[6 + row] * matrix[6 + column];
                eigen[row][column] = eigen[column][row] = dot;
            }
        }
        for (int iteration = 0; iteration < 12; iteration++) {
            int p = 0, q = 1;
            double largest = Math.abs(eigen[p][q]);
            if (Math.abs(eigen[0][2]) > largest) { p = 0; q = 2; largest = Math.abs(eigen[p][q]); }
            if (Math.abs(eigen[1][2]) > largest) { p = 1; q = 2; largest = Math.abs(eigen[p][q]); }
            if (largest < 1.0e-14) break;
            double offDiagonal = eigen[p][q];
            double tau = (eigen[q][q] - eigen[p][p]) / (2.0 * offDiagonal);
            double tangent = Math.copySign(1.0, tau)
                    / (Math.abs(tau) + Math.sqrt(1.0 + tau * tau));
            double cosine = 1.0 / Math.sqrt(1.0 + tangent * tangent);
            double sine = tangent * cosine;
            double diagonalP = eigen[p][p], diagonalQ = eigen[q][q];
            eigen[p][p] = diagonalP - tangent * offDiagonal;
            eigen[q][q] = diagonalQ + tangent * offDiagonal;
            eigen[p][q] = eigen[q][p] = 0.0;
            for (int index = 0; index < 3; index++) {
                if (index == p || index == q) continue;
                double valueP = eigen[index][p], valueQ = eigen[index][q];
                eigen[index][p] = eigen[p][index] = cosine * valueP - sine * valueQ;
                eigen[index][q] = eigen[q][index] = sine * valueP + cosine * valueQ;
            }
        }
        return Math.sqrt(Math.max(1.0e-12, Math.min(eigen[0][0], Math.min(eigen[1][1], eigen[2][2]))));
    }

    private static double[] sdfSplinePathFrame(Model.Vec3 axis, Model.Vec3 pivot,
                                                List<Model.Vec3> controlPoints, int segments) {
        int samples = segments + 1;
        double[] frame = new double[7 + samples * 10];
        double ax = Math.abs(axis.x()), ay = Math.abs(axis.y()), az = Math.abs(axis.z());
        double refX = ax <= ay && ax <= az ? 1.0 : 0.0;
        double refY = refX == 0.0 && ay <= az ? 1.0 : 0.0;
        double refZ = refX == 0.0 && refY == 0.0 ? 1.0 : 0.0;
        double ux = axis.y() * refZ - axis.z() * refY;
        double uy = axis.z() * refX - axis.x() * refZ;
        double uz = axis.x() * refY - axis.y() * refX;
        double uLength = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLength; uy /= uLength; uz /= uLength;
        double vx = axis.y() * uz - axis.z() * uy;
        double vy = axis.z() * ux - axis.x() * uz;
        double vz = axis.x() * uy - axis.y() * ux;
        frame[0] = ux; frame[1] = uy; frame[2] = uz;
        frame[3] = vx; frame[4] = vy; frame[5] = vz;

        double[] points = new double[samples * 3];
        double[] tangents = new double[samples * 3];
        double[] normals = new double[samples * 3];
        double totalLength = 0.0;
        for (int i = 0; i < samples; i++) {
            double t = (double) i / segments;
            double[] point = sdfCubicPoint(controlPoints, t);
            int offset = i * 3;
            points[offset] = pivot.x() + point[0];
            points[offset + 1] = pivot.y() + point[1];
            points[offset + 2] = pivot.z() + point[2];
            double[] tangent = sdfCubicTangent(controlPoints, t);
            double tangentLength = Math.sqrt(tangent[0] * tangent[0] + tangent[1] * tangent[1] + tangent[2] * tangent[2]);
            if (tangentLength < 1.0e-9) {
                int previous = Math.max(0, i - 1) * 3, next = Math.min(samples - 1, i + 1) * 3;
                tangent[0] = points[next] - points[previous];
                tangent[1] = points[next + 1] - points[previous + 1];
                tangent[2] = points[next + 2] - points[previous + 2];
                tangentLength = Math.sqrt(tangent[0] * tangent[0] + tangent[1] * tangent[1] + tangent[2] * tangent[2]);
            }
            if (tangentLength < 1.0e-9) {
                tangent[0] = axis.x(); tangent[1] = axis.y(); tangent[2] = axis.z();
                tangentLength = 1.0;
            }
            tangents[offset] = tangent[0] / tangentLength;
            tangents[offset + 1] = tangent[1] / tangentLength;
            tangents[offset + 2] = tangent[2] / tangentLength;
            if (i > 0) {
                int previous = offset - 3;
                double dx = points[offset] - points[previous];
                double dy = points[offset + 1] - points[previous + 1];
                double dz = points[offset + 2] - points[previous + 2];
                totalLength += Math.sqrt(dx * dx + dy * dy + dz * dz);
            }
            int frameOffset = 7 + i * 10;
            frame[frameOffset] = points[offset];
            frame[frameOffset + 1] = points[offset + 1];
            frame[frameOffset + 2] = points[offset + 2];
            frame[frameOffset + 3] = tangents[offset];
            frame[frameOffset + 4] = tangents[offset + 1];
            frame[frameOffset + 5] = tangents[offset + 2];
            frame[frameOffset + 9] = totalLength;
        }

        double tx = tangents[0], ty = tangents[1], tz = tangents[2];
        double crossX = axis.y() * tz - axis.z() * ty;
        double crossY = axis.z() * tx - axis.x() * tz;
        double crossZ = axis.x() * ty - axis.y() * tx;
        double cosine = Math.clamp(axis.x() * tx + axis.y() * ty + axis.z() * tz, -1.0, 1.0);
        double normalX, normalY, normalZ;
        if (cosine < -0.999999) {
            normalX = -ux; normalY = -uy; normalZ = -uz;
        } else {
            double crossUx = crossY * uz - crossZ * uy;
            double crossUy = crossZ * ux - crossX * uz;
            double crossUz = crossX * uy - crossY * ux;
            double secondX = crossY * crossUz - crossZ * crossUy;
            double secondY = crossZ * crossUx - crossX * crossUz;
            double secondZ = crossX * crossUy - crossY * crossUx;
            double inverse = 1.0 / (1.0 + cosine);
            normalX = ux + crossUx + secondX * inverse;
            normalY = uy + crossUy + secondY * inverse;
            normalZ = uz + crossUz + secondZ * inverse;
        }
        for (int i = 0; i < samples; i++) {
            int offset = i * 3;
            tx = tangents[offset]; ty = tangents[offset + 1]; tz = tangents[offset + 2];
            if (i > 0) {
                int previous = offset - 3;
                double px = tangents[previous], py = tangents[previous + 1], pz = tangents[previous + 2];
                double kx = py * tz - pz * ty, ky = pz * tx - px * tz, kz = px * ty - py * tx;
                double sine = Math.sqrt(kx * kx + ky * ky + kz * kz);
                cosine = Math.clamp(px * tx + py * ty + pz * tz, -1.0, 1.0);
                if (sine > 1.0e-9) {
                    kx /= sine; ky /= sine; kz /= sine;
                    double cx = ky * normalZ - kz * normalY;
                    double cy = kz * normalX - kx * normalZ;
                    double cz = kx * normalY - ky * normalX;
                    double along = kx * normalX + ky * normalY + kz * normalZ;
                    double oneMinusCosine = 1.0 - cosine;
                    double nextX = normalX * cosine + cx * sine + kx * along * oneMinusCosine;
                    double nextY = normalY * cosine + cy * sine + ky * along * oneMinusCosine;
                    double nextZ = normalZ * cosine + cz * sine + kz * along * oneMinusCosine;
                    normalX = nextX; normalY = nextY; normalZ = nextZ;
                }
            }
            double projection = normalX * tx + normalY * ty + normalZ * tz;
            normalX -= tx * projection; normalY -= ty * projection; normalZ -= tz * projection;
            double normalLength = Math.sqrt(normalX * normalX + normalY * normalY + normalZ * normalZ);
            if (normalLength < 1.0e-9) {
                normalX = ux; normalY = uy; normalZ = uz;
                projection = normalX * tx + normalY * ty + normalZ * tz;
                normalX -= tx * projection; normalY -= ty * projection; normalZ -= tz * projection;
                normalLength = Math.sqrt(normalX * normalX + normalY * normalY + normalZ * normalZ);
            }
            normalX /= normalLength; normalY /= normalLength; normalZ /= normalLength;
            int frameOffset = 7 + i * 10;
            frame[frameOffset + 6] = normalX;
            frame[frameOffset + 7] = normalY;
            frame[frameOffset + 8] = normalZ;
        }
        frame[6] = totalLength;
        return frame;
    }

    private static double pointSegmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared <= 1.0e-12 ? 0 : Math.clamp(((px - ax) * dx + (py - ay) * dy) / lengthSquared, 0, 1);
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    private static double sdfOctahedronDistance(double x, double y, double z, double radius) {
        double qx = Math.abs(x), qy = Math.abs(y), qz = Math.abs(z);
        double planeDistance = qx + qy + qz - radius;
        if (3.0 * qx < planeDistance) {
            // Keep x/y/z order.
        } else if (3.0 * qy < planeDistance) {
            double swap = qx; qx = qy; qy = qz; qz = swap;
        } else if (3.0 * qz < planeDistance) {
            double swap = qx; qx = qz; qz = qy; qy = swap;
        } else {
            return planeDistance * 0.5773502691896258;
        }
        double k = Math.clamp(0.5 * (qz - qy + radius), 0.0, radius);
        double edgeX = qx;
        double edgeY = qy - radius + k;
        double edgeZ = qz - k;
        return Math.sqrt(edgeX * edgeX + edgeY * edgeY + edgeZ * edgeZ);
    }

    private static double sdfStarPrismDistance(Model.SdfStarPrism star, double[] vertices,
                                               double x, double y, double z) {
        double planarDistance = Double.POSITIVE_INFINITY;
        boolean inside = false;
        int vertexCount = star.points() * 2;
        for (int index = 0; index < vertexCount; index++) {
            int next = (index + 1) % vertexCount;
            double ax = vertices[index * 2], az = vertices[index * 2 + 1];
            double bx = vertices[next * 2], bz = vertices[next * 2 + 1];
            planarDistance = Math.min(planarDistance, pointSegmentDistance(x, z, ax, az, bx, bz));
            if ((az > z) != (bz > z) && x < (bx - ax) * (z - az) / (bz - az) + ax)
                inside = !inside;
        }
        if (inside) planarDistance = -planarDistance;
        double verticalDistance = Math.abs(y) - star.halfHeight();
        return Math.hypot(Math.max(planarDistance, 0.0), Math.max(verticalDistance, 0.0))
                + Math.min(Math.max(planarDistance, verticalDistance), 0.0);
    }

    private static double sdfBezierTubeDistance(Model.SdfBezierTube tube, double[] points,
                                                double x, double y, double z, double progress) {
        double distance = Double.POSITIVE_INFINITY;
        double crossSectionRatio = tube.crossSectionRatioAt(progress);
        boolean circular = crossSectionRatio >= 0.999999 && tube.crossSectionProfile().isEmpty()
                && tube.crossSectionExponentProfile().isEmpty() && tube.crossSectionLobeProfile().isEmpty();
        for (int index = 0; index < tube.segments(); index++) {
            int offset = index * BEZIER_SAMPLE_STRIDE, nextOffset = offset + BEZIER_SAMPLE_STRIDE;
            if (circular) {
                distance = Math.min(distance, pointSegmentDistance3dWithTaper(x, y, z,
                        points[offset], points[offset + 1], points[offset + 2],
                        points[nextOffset], points[nextOffset + 1], points[nextOffset + 2],
                        points[offset + 3], points[nextOffset + 3]));
            } else {
                distance = Math.min(distance, pointSegmentEllipseDistance(x, y, z, points, offset,
                        nextOffset, crossSectionRatio, tube.crossSectionLobeCount()));
            }
        }
        return distance;
    }

    private static double[] sdfCubicPoint(List<Model.Vec3> points, double t) {
        double u = 1.0 - t, uu = u * u, tt = t * t;
        double a = uu * u, b = 3.0 * uu * t, c = 3.0 * u * tt, d = tt * t;
        return new double[]{a * points.get(0).x() + b * points.get(1).x() + c * points.get(2).x() + d * points.get(3).x(),
                a * points.get(0).y() + b * points.get(1).y() + c * points.get(2).y() + d * points.get(3).y(),
                a * points.get(0).z() + b * points.get(1).z() + c * points.get(2).z() + d * points.get(3).z()};
    }

    private static double[] sdfCubicTangent(List<Model.Vec3> points, double t) {
        double u = 1.0 - t, a = 3.0 * u * u, b = 6.0 * u * t, c = 3.0 * t * t;
        return new double[]{a * (points.get(1).x() - points.get(0).x()) + b * (points.get(2).x() - points.get(1).x()) + c * (points.get(3).x() - points.get(2).x()),
                a * (points.get(1).y() - points.get(0).y()) + b * (points.get(2).y() - points.get(1).y()) + c * (points.get(3).y() - points.get(2).y()),
                a * (points.get(1).z() - points.get(0).z()) + b * (points.get(2).z() - points.get(1).z()) + c * (points.get(3).z() - points.get(2).z())};
    }

    private static double pointSegmentDistance3dWithTaper(double px, double py, double pz,
                                                           double ax, double ay, double az,
                                                           double bx, double by, double bz,
                                                           double radiusA, double radiusB) {
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        double t = lengthSquared <= 1.0e-12 ? 0.0 : Math.clamp(
                ((px - ax) * dx + (py - ay) * dy + (pz - az) * dz) / lengthSquared, 0.0, 1.0);
        double qx = px - (ax + dx * t), qy = py - (ay + dy * t), qz = pz - (az + dz * t);
        double radius = radiusA + (radiusB - radiusA) * t;
        return Math.sqrt(qx * qx + qy * qy + qz * qz) - radius;
    }

    private static double pointSegmentEllipseDistance(double px, double py, double pz,
                                                      double[] samples, int offset,
                                                      int nextOffset, double crossSectionRatio,
                                                      int crossSectionLobeCount) {
        double ax = samples[offset], ay = samples[offset + 1], az = samples[offset + 2];
        double bx = samples[nextOffset], by = samples[nextOffset + 1], bz = samples[nextOffset + 2];
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        double rawT = lengthSquared <= 1.0e-12 ? 0.0 :
                ((px - ax) * dx + (py - ay) * dy + (pz - az) * dz) / lengthSquared;
        double t = Math.clamp(rawT, 0.0, 1.0);
        double qx = px - (ax + dx * t), qy = py - (ay + dy * t), qz = pz - (az + dz * t);
        double radius = samples[offset + 3] + (samples[nextOffset + 3] - samples[offset + 3]) * t;
        if (radius <= 1.0e-9) return Math.sqrt(qx * qx + qy * qy + qz * qz);
        double nx = samples[offset + 4], ny = samples[offset + 5], nz = samples[offset + 6];
        double bxAxis = samples[offset + 7], byAxis = samples[offset + 8], bzAxis = samples[offset + 9];
        double major = qx * nx + qy * ny + qz * nz;
        double minor = qx * bxAxis + qy * byAxis + qz * bzAxis;
        double spatialRatio = samples[offset + 10]
                + (samples[nextOffset + 10] - samples[offset + 10]) * t;
        double minorRadius = radius * crossSectionRatio * spatialRatio;
        double exponent = samples[offset + 11] + (samples[nextOffset + 11] - samples[offset + 11]) * t;
        double lobeAmplitude = samples[offset + 12]
                + (samples[nextOffset + 12] - samples[offset + 12]) * t;
        double majorNormalized = Math.abs(major) / radius;
        double minorNormalized = Math.abs(minor) / minorRadius;
        double axialNormalized = 0.0;
        if (rawT < 0.0 || rawT > 1.0) {
            double segmentLength = Math.sqrt(lengthSquared);
            double tangentX, tangentY, tangentZ;
            if (segmentLength > 1.0e-9) {
                tangentX = dx / segmentLength; tangentY = dy / segmentLength; tangentZ = dz / segmentLength;
            } else {
                tangentX = ny * bzAxis - nz * byAxis;
                tangentY = nz * bxAxis - nx * bzAxis;
                tangentZ = nx * byAxis - ny * bxAxis;
            }
            double axial = qx * tangentX + qy * tangentY + qz * tangentZ;
            axialNormalized = Math.abs(axial) / minorRadius;
        }
        double normalized;
        if (crossSectionLobeCount > 0 && Math.abs(lobeAmplitude) > 1.0e-9) {
            double sectionNorm = Math.pow(Math.pow(majorNormalized, exponent)
                    + Math.pow(minorNormalized, exponent), 1.0 / exponent);
            double angle = Math.atan2(minorNormalized, majorNormalized);
            double boundary = Math.max(0.55,
                    1.0 + lobeAmplitude * Math.cos(crossSectionLobeCount * angle));
            normalized = Math.pow(Math.pow(sectionNorm / boundary, exponent)
                    + Math.pow(axialNormalized, exponent), 1.0 / exponent);
        } else if (Math.abs(exponent - 2.0) < 1.0e-9) {
            normalized = Math.sqrt(majorNormalized * majorNormalized + minorNormalized * minorNormalized
                    + axialNormalized * axialNormalized);
        } else {
            normalized = Math.pow(Math.pow(majorNormalized, exponent) + Math.pow(minorNormalized, exponent)
                    + Math.pow(axialNormalized, exponent), 1.0 / exponent);
        }
        return (normalized - 1.0) * minorRadius;
    }
}
