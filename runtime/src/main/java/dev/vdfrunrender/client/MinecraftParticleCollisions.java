package dev.vdfrunrender.client;

import dev.vdfrunrender.runtime.ParticleCollisionQuery;
import dev.vdfrunrender.runtime.ParticleCollisionQueryCache;
import dev.vdfrunrender.runtime.FluidDroplet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Client-world contact facts. Core remains the owner of bounce/slide and particle lifecycle. */
public final class MinecraftParticleCollisions implements ParticleCollisionQuery {
    private static final Vec3 N_DOWN = new Vec3(0, -1, 0);
    private static final Vec3 N_UP = new Vec3(0, 1, 0);
    private static final Vec3 N_NORTH = new Vec3(0, 0, -1);
    private static final Vec3 N_SOUTH = new Vec3(0, 0, 1);
    private static final Vec3 N_WEST = new Vec3(-1, 0, 0);
    private static final Vec3 N_EAST = new Vec3(1, 0, 0);
    private static final double MAX_EFFECTIVE_COLLISION_RADIUS = FluidDroplet.MAX_EFFECTIVE_RADIUS;
    private static final double BLOCK_SCAN_CHUNK_AXIS = 4.0;
    private static final int MAX_BLOCK_SCAN_CHUNKS = 4096;
    private static final int SHAPE_CACHE_CAPACITY = 256;

    private static final class ShapeBoxes {
        final double[] bounds;
        final int count;
        ShapeBoxes(double[] bounds,int count){this.bounds=bounds;this.count=count;}
    }

    private final ClientLevel level;
    // The legacy center-ray query uses a smaller, immutable-list cache. Keep it separate from the
    // reusable sphere broad phase, whose wider cell bounds and mutable candidate lists differ.
    private final ParticleCollisionQueryCache<Entity> legacyCache = new ParticleCollisionQueryCache<>();
    private final ParticleCollisionQueryCache<Entity> sphereCache = new ParticleCollisionQueryCache<>();
    private final VoxelShape[] cachedShapes = new VoxelShape[SHAPE_CACHE_CAPACITY];
    private final ShapeBoxes[] cachedShapeBoxes = new ShapeBoxes[SHAPE_CACHE_CAPACITY];
    private double[] shapeBoxBuilder = new double[48];
    private int shapeBoxBuilderCount, shapeCacheCursor;
    private final Iterable<Entity> liveEntities;
    private final ArrayList<Entity> livingEntities = new ArrayList<>();
    private final BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos();
    private final ParticleCollisionQuery.MutableHit bestHit = new ParticleCollisionQuery.MutableHit();
    private final ParticleCollisionQuery.MutableHit shapeHit = new ParticleCollisionQuery.MutableHit();
    private final ParticleCollisionQuery.MutableHit scratchHit = new ParticleCollisionQuery.MutableHit();
    private final ArrayList<Entity> fallbackEntities = new ArrayList<>(16);
    private final ParticleCollisionQueryCache.FillQuery<Entity> entityQuery = this::fillEntities;
    private final Consumer<Entity> entityCollector = this::collectEntity;
    private final Shapes.DoubleLineConsumer shapeBoxCollector = this::collectShapeBox;
    private UUID ignoredEntity;
    private double fromX, fromY, fromZ, toX, toY, toZ, deltaX, deltaY, deltaZ, radius;
    private double bestFraction;
    private double segmentFractionStart,segmentFractionScale=1;
    private int blockX, blockY, blockZ;
    private boolean foundBlock,sphereEntitiesRefreshed;

    public MinecraftParticleCollisions(ClientLevel level) {
        this.level = java.util.Objects.requireNonNull(level);
        this.liveEntities = level.entitiesForRendering();
        sphereCache.prepareReusableCandidates(16);
    }

    @Override public void begin() {
        legacyCache.clear();
        sphereCache.clear();
        livingEntities.clear();
        sphereEntitiesRefreshed=false;
    }

    public static Vec3 normalForDirection(Direction dir) {
        if (dir == null) return N_UP;
        return switch (dir) {
            case DOWN -> N_DOWN;
            case UP -> N_UP;
            case NORTH -> N_NORTH;
            case SOUTH -> N_SOUTH;
            case WEST -> N_WEST;
            case EAST -> N_EAST;
        };
    }

    /**
     * Legacy center-ray path retained for projectiles and billboards. Its center-ray timing and
     * expanded-entity behavior remain separate from the radius-aware fluid sphere sweep.
     */
    @Override public Hit sweep(Vec3 from, Vec3 to, double radius, UUID owner) {
        double length = from.distanceToSqr(to);
        if (length < 1e-14) return null;
        Hit best = null;
        var block = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (block.getType() == HitResult.Type.BLOCK) {
            var norm = normalForDirection(block.getDirection());
            double centerFrac = fraction(from, to, block.getLocation(), length);
            best = new Hit(centerFrac, block.getLocation(), norm, true);
        }
        UUID excluded = excludedOwner(owner);
        for (var entity : legacyCache.candidates(from.x, from.y, from.z, to.x, to.y, to.z, radius,
                bounds -> level.getEntities((Entity) null, bounds,
                        e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator() && !e.getUUID().equals(excluded)))) {
            var box = entity.getBoundingBox().inflate(radius);
            var at = box.clip(from, to);
            if (at.isEmpty()) continue;
            double t = fraction(from, to, at.get(), length);
            var norm = normal(at.get(), box);
            if (best == null || t < best.fraction()) best = new Hit(t, at.get().add(norm.scale(1e-3)), norm, false);
        }
        return best;
    }

    /** Radius-aware sphere sweep used by fluid particles; output storage and the ordinary world path are reused. */
    @Override public boolean sweepSphereInto(double fromX, double fromY, double fromZ,
                                             double toX, double toY, double toZ,
                                             double radius, UUID owner, MutableHit out) {
        out.clear();
        if (!Double.isFinite(radius) || radius < 0 || !finiteCoordinates(fromX, fromY, fromZ, toX, toY, toZ)) return false;
        if(radius>MAX_EFFECTIVE_COLLISION_RADIUS)
            throw new IllegalArgumentException("Sphere collision radius exceeds supported maximum of "+MAX_EFFECTIVE_COLLISION_RADIUS);
        if(!sphereEntitiesRefreshed){
            // The live EntityLookup view avoids allocating per-cell EntitySectionStorage results.
            // Collect lazily so billboard/projectile-only passes keep their legacy query cost.
            liveEntities.forEach(entityCollector);
            sphereEntitiesRefreshed=true;
        }
        double dx = toX - fromX, dy = toY - fromY, dz = toZ - fromZ;

        this.fromX = fromX; this.fromY = fromY; this.fromZ = fromZ;
        this.toX = toX; this.toY = toY; this.toZ = toZ;
        this.deltaX = dx; this.deltaY = dy; this.deltaZ = dz;
        this.radius = radius;
        this.bestFraction = Double.POSITIVE_INFINITY;
        this.foundBlock = false;
        if (!scanBlockShapes()) return false;
        ignoredEntity = excludedOwner(owner);
        double minX = Math.min(fromX, toX) - radius, minY = Math.min(fromY, toY) - radius, minZ = Math.min(fromZ, toZ) - radius;
        double maxX = Math.max(fromX, toX) + radius, maxY = Math.max(fromY, toY) + radius, maxZ = Math.max(fromZ, toZ) + radius;
        List<Entity> entities;
        if (radius <= MAX_EFFECTIVE_COLLISION_RADIUS && Math.abs(fromX) < 3.0e10 && Math.abs(fromY) < 3.0e10 && Math.abs(fromZ) < 3.0e10
                && Math.abs(toX) < 3.0e10 && Math.abs(toY) < 3.0e10 && Math.abs(toZ) < 3.0e10
                && cell(fromX) == cell(toX) && cell(fromY) == cell(toY) && cell(fromZ) == cell(toZ)) {
            entities = sphereCache.candidatesInto(fromX, fromY, fromZ, toX, toY, toZ, radius, entityQuery);
        } else {
            fallbackEntities.clear();
            collectIntersectingEntities(minX, minY, minZ, maxX, maxY, maxZ, fallbackEntities);
            entities = fallbackEntities;
        }
        for (int i = 0; i < entities.size(); i++) {
            Entity entity = entities.get(i);
            AABB box = entity.getBoundingBox();
            if (!(entity instanceof LivingEntity) || !entity.isAlive() || entity.isSpectator()
                    || !matchesSphereEntityQuery(box, entity.getUUID(), ignoredEntity, minX, minY, minZ, maxX, maxY, maxZ)) continue;
            if (!sweepSphereAabb(fromX, fromY, fromZ, toX, toY, toZ,
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, radius, scratchHit)) continue;
            if (scratchHit.fraction < bestFraction) {
                bestFraction = scratchHit.fraction;
                bestHit.set(scratchHit.fraction, scratchHit.x, scratchHit.y, scratchHit.z,
                        scratchHit.normalX, scratchHit.normalY, scratchHit.normalZ, true);
            }
        }
        if (bestFraction == Double.POSITIVE_INFINITY && !foundBlock) return false;
        out.set(bestHit.fraction, bestHit.x, bestHit.y, bestHit.z,
                bestHit.normalX, bestHit.normalY, bestHit.normalZ, bestHit.surfacePoint);
        return true;
    }

    private boolean scanBlockShapes() {
        if (Math.max(Math.max(Math.abs(fromX), Math.abs(toX)), Math.max(Math.max(Math.abs(fromY), Math.abs(toY)), Math.max(Math.abs(fromZ), Math.abs(toZ)))) > 3.0e7) return true;
        int minX = floor(Math.min(fromX, toX) - radius), minY = floor(Math.min(fromY, toY) - radius), minZ = floor(Math.min(fromZ, toZ) - radius);
        int maxX = floor(Math.max(fromX, toX) + radius), maxY = floor(Math.max(fromY, toY) + radius), maxZ = floor(Math.max(fromZ, toZ) + radius);
        long xCount=(long)maxX-minX+1,yCount=(long)maxY-minY+1,zCount=(long)maxZ-minZ+1;
        if(xCount>32768L||yCount>32768L||zCount>32768L||xCount*yCount>32768L||xCount*yCount*zCount>32768L){
            return scanBlockPathInChunks();
        }
        return scanBlockRange(minX,minY,minZ,maxX,maxY,maxZ);
    }

    private boolean scanBlockRange(int minX,int minY,int minZ,int maxX,int maxY,int maxZ){
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    blockX = x; blockY = y; blockZ = z;
                    blockPos.set(x, y, z);
                    VoxelShape shape = level.getBlockState(blockPos).getCollisionShape(level, blockPos, CollisionContext.empty());
                    if (shape.isEmpty()) continue;
                    if (shape == Shapes.block()) {
                        visitShapeBox(0, 0, 0, 1, 1, 1);
                    } else {
                        ShapeBoxes boxes = shapeBoxes(shape);
                        for (int box = 0; box < boxes.count; box++) {
                            int offset = box * 6;
                            visitShapeBox(boxes.bounds[offset], boxes.bounds[offset + 1], boxes.bounds[offset + 2],
                                    boxes.bounds[offset + 3], boxes.bounds[offset + 4], boxes.bounds[offset + 5]);
                        }
                    }
                }
            }
        }
        return true;
    }

    private boolean scanBlockPathInChunks(){
        double startX=fromX,startY=fromY,startZ=fromZ,endX=toX,endY=toY,endZ=toZ;
        double dx=endX-startX,dy=endY-startY,dz=endZ-startZ;
        int chunks=(int)Math.ceil(Math.max(Math.max(Math.abs(dx),Math.abs(dy)),Math.abs(dz))/BLOCK_SCAN_CHUNK_AXIS);
        if(chunks<1)chunks=1;
        if(chunks>MAX_BLOCK_SCAN_CHUNKS){
            // Beyond 16,384 blocks, bound work with planar face rays; rounded edge CCD is not claimed at this extreme.
            segmentFractionStart=0;segmentFractionScale=1;sweepLargeBlockPath();
            return true;
        }
        for(int index=0;index<chunks;index++){
            double t0=index/(double)chunks,t1=(index+1)/(double)chunks;
            fromX=startX+dx*t0;fromY=startY+dy*t0;fromZ=startZ+dz*t0;
            toX=startX+dx*t1;toY=startY+dy*t1;toZ=startZ+dz*t1;
            deltaX=toX-fromX;deltaY=toY-fromY;deltaZ=toZ-fromZ;
            segmentFractionStart=t0;segmentFractionScale=t1-t0;
            int minX=floor(Math.min(fromX,toX)-radius),minY=floor(Math.min(fromY,toY)-radius),minZ=floor(Math.min(fromZ,toZ)-radius);
            int maxX=floor(Math.max(fromX,toX)+radius),maxY=floor(Math.max(fromY,toY)+radius),maxZ=floor(Math.max(fromZ,toZ)+radius);
            if(!scanBlockRange(minX,minY,minZ,maxX,maxY,maxZ))return false;
            if(foundBlock)break;
        }
        fromX=startX;fromY=startY;fromZ=startZ;toX=endX;toY=endY;toZ=endZ;
        deltaX=dx;deltaY=dy;deltaZ=dz;segmentFractionStart=0;segmentFractionScale=1;
        return true;
    }

    /** Rare long-path fallback: six axis-offset rays retain planar sphere contact without an unbounded voxel scan. */
    private void sweepLargeBlockPath(){
        double length=deltaX*deltaX+deltaY*deltaY+deltaZ*deltaZ;
        for(int axis=0;axis<7;axis++){
            double ox=0,oy=0,oz=0;
            if(axis==0)ox=radius;else if(axis==1)ox=-radius;
            else if(axis==2)oy=radius;else if(axis==3)oy=-radius;
            else if(axis==4)oz=radius;else if(axis==5)oz=-radius;
            Vec3 from=new Vec3(fromX+ox,fromY+oy,fromZ+oz),to=new Vec3(toX+ox,toY+oy,toZ+oz);
            var block=level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,CollisionContext.empty()));
            if(block.getType()!=HitResult.Type.BLOCK)continue;
            Vec3 normal=normalForDirection(block.getDirection());
            double closing=-(deltaX*normal.x+deltaY*normal.y+deltaZ*normal.z);
            if(closing<=1e-9)continue;
            double t=fraction(from,to,block.getLocation(),length);
            if(axis==6)t=Math.clamp(t-radius/closing,0,t);
            if(t>=bestFraction)continue;
            bestFraction=t;foundBlock=true;
            bestHit.set(t,block.getLocation().x,block.getLocation().y,block.getLocation().z,normal.x,normal.y,normal.z,true);
        }
    }

    private void visitShapeBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (!sweepSphereAabb(fromX, fromY, fromZ, toX, toY, toZ,
                blockX + minX, blockY + minY, blockZ + minZ, blockX + maxX, blockY + maxY, blockZ + maxZ,
                radius, scratchHit)) return;
        double fraction=segmentFractionStart+scratchHit.fraction*segmentFractionScale;
        if (fraction < bestFraction) {
            bestFraction = fraction;
            foundBlock = true;
            shapeHit.set(fraction, scratchHit.x, scratchHit.y, scratchHit.z,
                    scratchHit.normalX, scratchHit.normalY, scratchHit.normalZ, true);
            bestHit.set(shapeHit.fraction, shapeHit.x, shapeHit.y, shapeHit.z,
                    shapeHit.normalX, shapeHit.normalY, shapeHit.normalZ, true);
        }
    }

    private void fillEntities(double minX,double minY,double minZ,double maxX,double maxY,double maxZ,List<Entity> out) {
        out.clear();
        collectIntersectingEntities(minX,minY,minZ,maxX,maxY,maxZ,out);
    }

    private void collectEntity(Entity entity) {
        if (entity instanceof LivingEntity && entity.isAlive() && !entity.isSpectator()) livingEntities.add(entity);
    }

    private void collectIntersectingEntities(double minX, double minY, double minZ,
                                             double maxX, double maxY, double maxZ, List<Entity> out) {
        for (int i = 0; i < livingEntities.size(); i++) {
            Entity entity = livingEntities.get(i);
            if (entity.getBoundingBox().intersects(minX, minY, minZ, maxX, maxY, maxZ)) out.add(entity);
        }
    }

    private ShapeBoxes shapeBoxes(VoxelShape shape) {
        for (int i = 0; i < SHAPE_CACHE_CAPACITY; i++) {
            if (cachedShapes[i] == shape) return cachedShapeBoxes[i];
        }
        shapeBoxBuilderCount = 0;
        shape.forAllBoxes(shapeBoxCollector);
        ShapeBoxes boxes = new ShapeBoxes(Arrays.copyOf(shapeBoxBuilder, shapeBoxBuilderCount * 6), shapeBoxBuilderCount);
        int slot = shapeCacheCursor++;
        if (shapeCacheCursor == SHAPE_CACHE_CAPACITY) shapeCacheCursor = 0;
        cachedShapes[slot] = shape;
        cachedShapeBoxes[slot] = boxes;
        return boxes;
    }

    private void collectShapeBox(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        int offset = shapeBoxBuilderCount * 6;
        if (offset + 6 > shapeBoxBuilder.length) shapeBoxBuilder = Arrays.copyOf(shapeBoxBuilder, Math.max(offset + 6, shapeBoxBuilder.length * 2));
        shapeBoxBuilder[offset] = minX; shapeBoxBuilder[offset + 1] = minY; shapeBoxBuilder[offset + 2] = minZ;
        shapeBoxBuilder[offset + 3] = maxX; shapeBoxBuilder[offset + 4] = maxY; shapeBoxBuilder[offset + 5] = maxZ;
        shapeBoxBuilderCount++;
    }

    static boolean matchesSphereEntityQuery(AABB entityBounds, UUID entityId, UUID owner,
                                            double minX, double minY, double minZ,
                                            double maxX, double maxY, double maxZ) {
        return (owner == null || !owner.equals(entityId))
                && entityBounds.intersects(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private UUID excludedOwner(UUID owner) {
        if (owner != null) return owner;
        var player = Minecraft.getInstance().player;
        return player == null ? null : player.getUUID();
    }

    /** Exact swept sphere versus axis-aligned box, including rounded edge/corner rejection. */
    static boolean sweepSphereAabb(double ax, double ay, double az, double bx, double by, double bz,
                                   double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                                   double radius, MutableHit out) {
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double enter = 0, exit = 1;
        double t0, t1;
        if (Math.abs(dx) < 1e-15) { if (ax < minX - radius || ax > maxX + radius) return false; }
        else { t0 = (minX - radius - ax) / dx; t1 = (maxX + radius - ax) / dx; if (t0 > t1) { double swap=t0;t0=t1;t1=swap; } enter=Math.max(enter,t0);exit=Math.min(exit,t1); }
        if (Math.abs(dy) < 1e-15) { if (ay < minY - radius || ay > maxY + radius) return false; }
        else { t0 = (minY - radius - ay) / dy; t1 = (maxY + radius - ay) / dy; if (t0 > t1) { double swap=t0;t0=t1;t1=swap; } enter=Math.max(enter,t0);exit=Math.min(exit,t1); }
        if (Math.abs(dz) < 1e-15) { if (az < minZ - radius || az > maxZ + radius) return false; }
        else { t0 = (minZ - radius - az) / dz; t1 = (maxZ + radius - az) / dz; if (t0 > t1) { double swap=t0;t0=t1;t1=swap; } enter=Math.max(enter,t0);exit=Math.min(exit,t1); }
        if (enter > exit || exit < 0 || enter > 1) return false;
        enter = Math.max(0, enter); exit = Math.min(1, exit);

        double radiusSquared = radius * radius;
        double initialDistance = distanceSquared(ax, ay, az, minX, minY, minZ, maxX, maxY, maxZ);
        double hitTime;
        if (initialDistance <= radiusSquared) {
            // Do not repeatedly report a merely touching, departing particle; true penetration is corrected.
            if (initialDistance >= radiusSquared - 1e-12 && (dx * (ax - clamp(ax,minX,maxX))
                    + dy * (ay - clamp(ay,minY,maxY)) + dz * (az - clamp(az,minZ,maxZ))) >= 0) return false;
            hitTime = 0;
        } else {
            double low = enter, high = exit;
            for (int i = 0; i < 24; i++) {
                double oneThird = (2 * low + high) / 3;
                double twoThirds = (low + 2 * high) / 3;
                double d1 = distanceSquared(ax + dx * oneThird, ay + dy * oneThird, az + dz * oneThird,
                        minX, minY, minZ, maxX, maxY, maxZ);
                double d2 = distanceSquared(ax + dx * twoThirds, ay + dy * twoThirds, az + dz * twoThirds,
                        minX, minY, minZ, maxX, maxY, maxZ);
                if (d1 <= d2) high = twoThirds; else low = oneThird;
            }
            double closestTime = (low + high) * .5;
            if (distanceSquared(ax + dx * closestTime, ay + dy * closestTime, az + dz * closestTime,
                    minX, minY, minZ, maxX, maxY, maxZ) > radiusSquared + 1e-12) return false;
            if (distanceSquared(ax + dx * enter, ay + dy * enter, az + dz * enter,
                    minX, minY, minZ, maxX, maxY, maxZ) <= radiusSquared) hitTime = enter;
            else {
                double lo = enter, hi = closestTime;
                for (int i = 0; i < 32; i++) {
                    double mid = (lo + hi) * .5;
                    if (distanceSquared(ax + dx * mid, ay + dy * mid, az + dz * mid,
                            minX, minY, minZ, maxX, maxY, maxZ) <= radiusSquared) hi = mid; else lo = mid;
                }
                hitTime = hi;
            }
        }

        double cx=ax+dx*hitTime, cy=ay+dy*hitTime, cz=az+dz*hitTime;
        double px=clamp(cx,minX,maxX), py=clamp(cy,minY,maxY), pz=clamp(cz,minZ,maxZ);
        double nx=cx-px, ny=cy-py, nz=cz-pz;
        double normalLength=Math.sqrt(nx*nx+ny*ny+nz*nz);
        if (normalLength < 1e-12) {
            double left=cx-minX, right=maxX-cx, down=cy-minY, up=maxY-cy, north=cz-minZ, south=maxZ-cz;
            double nearest=left;nx=-1;ny=0;nz=0;px=minX;py=cy;pz=cz;
            if(right<nearest){nearest=right;nx=1;ny=0;nz=0;px=maxX;py=cy;pz=cz;}
            if(down<nearest){nearest=down;nx=0;ny=-1;nz=0;px=cx;py=minY;pz=cz;}
            if(up<nearest){nearest=up;nx=0;ny=1;nz=0;px=cx;py=maxY;pz=cz;}
            if(north<nearest){nearest=north;nx=0;ny=0;nz=-1;px=cx;py=cy;pz=minZ;}
            if(south<nearest){nx=0;ny=0;nz=1;px=cx;py=cy;pz=maxZ;}
        } else { nx/=normalLength; ny/=normalLength; nz/=normalLength; }
        out.set(hitTime,px,py,pz,nx,ny,nz,true);
        return true;
    }

    private static double distanceSquared(double x,double y,double z,double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        double dx=x-clamp(x,minX,maxX),dy=y-clamp(y,minY,maxY),dz=z-clamp(z,minZ,maxZ);
        return dx*dx+dy*dy+dz*dz;
    }
    private static double clamp(double value,double min,double max){return Math.max(min,Math.min(max,value));}
    private static boolean finiteCoordinates(double ax,double ay,double az,double bx,double by,double bz){
        return Double.isFinite(ax)&&Double.isFinite(ay)&&Double.isFinite(az)&&Double.isFinite(bx)&&Double.isFinite(by)&&Double.isFinite(bz);
    }
    private static int floor(double value){return (int)Math.floor(value);}
    private static int cell(double value){return (int)Math.floor(value/16.0);}
    private static double fraction(Vec3 a,Vec3 b,Vec3 p,double length){return Math.clamp(p.subtract(a).dot(b.subtract(a))/length,0,1);}
    static Vec3 normal(Vec3 p,AABB b){
        double[] d={Math.abs(p.x-b.minX),Math.abs(p.x-b.maxX),Math.abs(p.y-b.minY),Math.abs(p.y-b.maxY),Math.abs(p.z-b.minZ),Math.abs(p.z-b.maxZ)};
        int side=0;for(int i=1;i<6;i++)if(d[i]<d[side])side=i;
        return switch(side){case 0->N_WEST;case 1->N_EAST;case 2->N_DOWN;case 3->N_UP;case 4->N_NORTH;default->N_SOUTH;};
    }
}
