package dev.vdfrunrender.runtime;



import dev.archetype.vfx.core.*;

import dev.archetype.vfx.core.Model.*;

import net.minecraft.world.phys.Vec3;

import org.joml.Quaterniond;

import org.joml.Vector3d;

import java.util.*;



/** Bounded event/contact adapter. Children are ticked by their parent, including network replay. */

public final class ParticleFeatures {

    public static final int MAX_DEPTH=4,MAX_CHILDREN_PER_STEP=32;

    static final class Family {int remaining=MAX_CHILDREN_PER_STEP;}

    interface Host {

        ParticleCollisionQuery query();

        VdfInstance child(VdfInstance parent,Definition definition,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,Family family,int depth);

        Definition resolve(String route);

        void dropped();

    }

    private record Identity(String component,long spawn,long phase){}

    private final VdfInstance effect;

    private final CoreEffectInstance.ParticleEventBuffer events,contacts;

    private final CoreEffectInstance.FrameBuffer projectileStart,projectileEnd;

    private final List<VdfInstance> children=new ArrayList<>();

    private final Map<Identity,double[]> birthPoses=new HashMap<>();

    private final Set<Identity> retained=new HashSet<>();

    private final Set<String> collisionComponents=new HashSet<>();

    private final Map<String, Double> componentSphereRadius=new HashMap<>();

    private final Map<String, Model.Transition> impactTransitions=new HashMap<>();

    private final ParticleCollisionQuery.MutableHit collisionHit=new ParticleCollisionQuery.MutableHit(),supportHit=new ParticleCollisionQuery.MutableHit();

    private final String[] contactComponents;
    private final long[] contactSpawns,contactPhases;

    private final double[] contactX,contactY,contactZ,contactNormalX,contactNormalY,contactNormalZ,contactRadius;

    private final boolean[] contactSurface;

    private final double[] pose=new double[7],point=new double[3],wakeCurSample=new double[3];

    private final Quaterniond rotation=new Quaterniond();private final Vector3d vector=new Vector3d();

    private final RibbonTrails.TrailFrame trailFrame=new RibbonTrails.TrailFrame(129);

    private final CoreEffectInstance.FrameBuffer wakeScratch;

    private Host host;private Family family;private int depth;private boolean busy;

    private long collisions,eventDrops,supportQueries,supportCorrections;

    static boolean enabled(Definition d){

        if(d.metadata().effectKind()==EffectKind.PROJECTILE)return true;

        for(var t:d.transitions())if("SIGNAL".equals(t.trigger())&&"impact".equals(t.signal()))return true;

        for(var c:d.components().values()){var s=c.emission().particleSimulation();if(s!=null&&(s.trail()!=null||s.collisionResponse().enabled()||s.subEmitters().enabled()))return true;}

        return false;

    }

    ParticleFeatures(VdfInstance e){

        effect=e;projectileStart=e.core().newFrameBuffer();projectileEnd=e.core().newFrameBuffer();wakeScratch=e.core().newFrameBuffer();events=e.core().newParticleEventBuffer();contacts=new CoreEffectInstance.ParticleEventBuffer(events.types.length);

        for(var c:e.definition().components().values()){var geom=e.definition().geometries().get(c.geometry());if(geom!=null&&geom.spec() instanceof SphereGeometry sg)componentSphereRadius.put(c.id(),sg.radius());var s=c.emission().particleSimulation();if(s!=null&&(s.collisionResponse().enabled()||s.subEmitters().onCollision()!=null))collisionComponents.add(c.id());}

        for(var t:e.definition().transitions()){if("SIGNAL".equals(t.trigger())&&"impact".equals(t.signal()))impactTransitions.put(t.from(),t);}

        int capacity=collisionComponents.isEmpty()?0:e.currentParticles.age.length;

        contactComponents=new String[capacity];contactSpawns=new long[capacity];contactPhases=new long[capacity];
        contactX=new double[capacity];contactY=new double[capacity];contactZ=new double[capacity];
        contactNormalX=new double[capacity];contactNormalY=new double[capacity];contactNormalZ=new double[capacity];contactRadius=new double[capacity];
        contactSurface=new boolean[capacity];

    }

    void configure(Host host,Family family,int depth){this.host=host;this.family=family;this.depth=depth;busy=true;try{effect.core().drainParticleEventsInto(events);capturePoses(events);route(events,0,0);}finally{busy=false;}prunePoses();}

    void childrenTick(double dt){if(depth==0&&family!=null)family.remaining=MAX_CHILDREN_PER_STEP;for(int i=children.size()-1;i>=0;i--){var child=children.get(i);child.tick(dt);if(child.isFinished())children.remove(i);}}

    void step(double before,double after){

        busy=true;try{

            effect.core().drainParticleEventsInto(events);eventDrops+=events.droppedCount;capturePoses(events);

            collide(events,before,after);

            effect.core().drainParticleEventsInto(contacts);eventDrops+=contacts.droppedCount;

            // Core events are ordered independently; merge collision facts into the same chronological stream.

            int a=0,b=0;while(a<events.count||b<contacts.count){if(b>=contacts.count||a<events.count&&events.effectTimes[a]<=contacts.effectTimes[b])routeOne(events,a++,before,after);else routeOne(contacts,b++,before,after);}

        }finally{busy=false;}prunePoses();

    }

    /** Samples before committing so an endpoint collision has priority over phase completion. */

    boolean advanceProjectile(double dt){

        if(host==null||impactTransitions.isEmpty()||effect.core().status()!=EffectStatus.RUNNING||host.query()==ParticleCollisionQuery.NONE)return false;

        if(!Double.isFinite(dt)||dt<0)throw new IllegalArgumentException("Finite nonnegative time required");

        if(dt==0){effect.core().advance(0);return true;}

        var core=effect.core();var query=host.query();query.begin();

        double elapsed=0,remaining=dt;int boundaries=0;

        while(remaining>1e-12&&core.status()==EffectStatus.RUNNING){

            if(++boundaries>2048)throw new IllegalStateException("Too many projectile phase boundaries");

            double step=Math.min(remaining,core.secondsUntilNextBoundary());

            if(step<=1e-12){core.advance(0);if(core.status()!=EffectStatus.RUNNING)break;step=Math.min(remaining,core.secondsUntilNextBoundary());if(step<=1e-12)throw new IllegalStateException("Projectile clock cannot advance");}

            core.sampleCurrentPhaseInto(core.effectTimeSeconds(),projectileStart);

            core.sampleCurrentPhaseInto(core.effectTimeSeconds()+step,projectileEnd);

            var transition=impactTransitions.get(projectileStart.phaseId);

            String headId=transition==null?null:transition.anchorComponent();

            if(transition!=null&&headId==null){var phase=effect.definition().phases().get(projectileStart.phaseId);headId=phase.completionComponent()==null?"head":phase.completionComponent();}

            if(headId==null){var phase=effect.definition().phases().get(projectileStart.phaseId);headId=phase!=null&&phase.completionComponent()!=null?phase.completionComponent():"head";}

            int collisionRow=-1;if(headId!=null)for(int i=0;i<projectileStart.count;i++)if(headId.equals(projectileStart.ids[i])){collisionRow=i;break;}

            if(collisionRow<0)for(int i=0;i<projectileStart.count;i++){var comp=effect.definition().components().get(projectileStart.ids[i]);if(comp!=null&&"CORE".equals(comp.role())){collisionRow=i;break;}}

            if(collisionRow<0&&projectileStart.count>0)collisionRow=0;

            Vec3 collisionFrom=null,collisionTo=null;

            ParticleCollisionQuery.Hit hit=null;

            if(collisionRow>=0&&projectileStart.states[collisionRow]==ComponentStatus.ACTIVE){

                collisionFrom=world(null,new Vec3(projectileStart.x[collisionRow],projectileStart.y[collisionRow],projectileStart.z[collisionRow]),elapsed/dt,false,false);

                collisionTo=world(null,new Vec3(projectileEnd.x[collisionRow],projectileEnd.y[collisionRow],projectileEnd.z[collisionRow]),(elapsed+step)/dt,false,false);

                double radius=.25;var comp=effect.definition().components().get(headId);var geom=comp!=null?effect.definition().geometries().get(comp.geometry()):null;

                if(geom!=null&&geom.spec() instanceof SphereGeometry sg)radius=Math.clamp(sg.radius()*projectileEnd.scaleX[collisionRow],.05,1);

                else if(geom!=null&&geom.spec() instanceof BillboardGeometry bg)radius=Math.clamp(Math.max(bg.width(),bg.height())*.5*projectileEnd.scaleX[collisionRow],.05,1);

                if(collisionFrom.distanceToSqr(collisionTo)>=1e-10)hit=query.sweep(collisionFrom,collisionTo,radius,effect.collisionOwner());

            }



            // Aerodynamic binding resolution: strictly decoupled from collision sweep anchor

            int aeroRow=effect.findBoundOrHeadRow(projectileStart);

            boolean aeroActive=aeroRow>=0&&effect.isBoundComponentAlive(projectileStart);

            Vec3 aeroFrom=null,aeroTo=null;

            if(aeroActive){

                aeroFrom=world(null,new Vec3(projectileStart.x[aeroRow],projectileStart.y[aeroRow],projectileStart.z[aeroRow]),elapsed/dt,false,false);

                aeroTo=world(null,new Vec3(projectileEnd.x[aeroRow],projectileEnd.y[aeroRow],projectileEnd.z[aeroRow]),(elapsed+step)/dt,false,false);

            }



            if(hit==null){

                if((effect.wakePlayback!=null||effect.trajectoryHistory!=null)&&aeroActive&&aeroFrom!=null&&aeroTo!=null){

                    feedWake(aeroRow,projectileStart,projectileEnd,aeroFrom,aeroTo,step,elapsed,dt);

                }

                core.advance(step);elapsed+=step;remaining=Math.max(0,dt-elapsed);continue;

            }

            double hitDelta=step*Math.clamp(hit.fraction(),0,1),fraction=(elapsed+hitDelta)/dt;

            // The contact belongs to the world, even if the launch attachment keeps moving.

            if(effect.attachment()!=null)effect.attachment().freezeAt(fraction);

            Vec3 position=world(null,hit.position(),fraction,true,false),normal=world(null,hit.normal(),fraction,true,true);

            if((effect.wakePlayback!=null||effect.trajectoryHistory!=null)&&aeroActive&&aeroFrom!=null&&aeroTo!=null){

                Vec3 aeroHitPos=aeroFrom.lerp(aeroTo,Math.clamp(hit.fraction(),0,1));

                feedWakeHit(aeroRow,projectileStart,aeroFrom,aeroHitPos,hitDelta,elapsed,dt);

            }

            var payload=new CoreEffectInstance.SignalPayload(new Model.Vec3(position.x,position.y,position.z),new Model.Vec3(normal.x,normal.y,normal.z),null,Map.of());

            core.advanceAndSignalInto(hitDelta,"impact",payload,effect.current);

            collisions++;elapsed+=hitDelta;remaining=Math.max(0,dt-elapsed);

        }

        if(core.status()==EffectStatus.COMPLETED&&remaining>0)core.advanceParticleSimulation(remaining);

        return true;

    }

    private void feedWake(int row,CoreEffectInstance.FrameBuffer start,CoreEffectInstance.FrameBuffer end,

                          Vec3 from,Vec3 to,double step,double elapsed,double dt){

        if((effect.wakePlayback==null&&effect.trajectoryHistory==null)||step<=1e-12)return;

        double tStart=effect.core().effectTimeSeconds();

        if(effect.trajectoryHistory!=null&&effect.trajectoryHistory.getSampleCount()>0){

            tStart=Math.max(tStart,effect.trajectoryHistory.getHeadTime());

        }

        String compId=start.ids[row];

        var comp=effect.definition().components().get(compId);

        var path=comp!=null&&comp.path()!=null?effect.definition().paths().get(comp.path()):null;

        boolean curved=(path!=null&&!"LINEAR".equals(path.kind()))||effect.attachment()!=null;

        if(!curved){

            double segEnd=Math.max(tStart,tStart+step);

            if(effect.trajectoryHistory!=null){

                effect.trajectoryHistory.recordSegment(from.x,from.y,from.z,to.x,to.y,to.z,tStart,segEnd);

            }

            if(effect.wakePlayback!=null){

                if(effect.aerodynamicMailbox!=null){

                    int endRow=effect.findBoundOrHeadRow(end);

                    if(endRow<0)endRow=row;

                    double sx=endRow>=0&&endRow<end.count?end.scaleX[endRow]:1.0;

                    double sy=endRow>=0&&endRow<end.count?end.scaleY[endRow]:1.0;

                    double sz=endRow>=0&&endRow<end.count?end.scaleZ[endRow]:1.0;

                    double baseRadius;

                    double noseBluntness;

                    double coneHalfAngleRad;

                    if(effect.boundGeometry!=null){

                        effect.assembleBoundComponentBasis(end, endRow, (float)((elapsed + step) / dt), effect.aerodynamicBasisScratch);

                        effect.boundGeometry.setScale(sx, sy, sz);

                        effect.boundGeometry.setOrientationBasis(effect.aerodynamicBasisScratch);

                        baseRadius=effect.boundGeometry.computeEffectiveRadius(to.x-from.x,to.y-from.y,to.z-from.z);

                        noseBluntness=effect.boundGeometry.getNoseBluntness();

                        coneHalfAngleRad=effect.boundGeometry.getConeHalfAngleRad();

                    }else{

                        double sPerp=VdfInstance.computeTransverseScale(sx,sy,sz,to.x-from.x,to.y-from.y,to.z-from.z);

                        double localRb=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.baseRadius:0.1;

                        baseRadius=localRb*sPerp;

                        noseBluntness=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.bluntness:0.1;

                        coneHalfAngleRad=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.coneHalfAngleRad:Math.toRadians(15.0);

                    }

                    Double soundSpeedParam=effect.definition().defaultParameters().get("sound_speed");

                    double defaultSoundSpeed=soundSpeedParam!=null?soundSpeedParam.doubleValue():343.0;

                    double soundSpeed=effect.resolvedAeroSpec!=null?effect.resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed):defaultSoundSpeed;

                    double angleOfAttackRad=0.0;

                    effect.wakePlayback.addSegmentWithDynamics(from.x,from.y,from.z,to.x,to.y,to.z,tStart,segEnd,

                            baseRadius,soundSpeed,noseBluntness,coneHalfAngleRad,angleOfAttackRad);

                }else{

                    effect.wakePlayback.addSegment(from.x,from.y,from.z,to.x,to.y,to.z,tStart,segEnd);

                }

            }

            return;

        }

        double spacing=effect.definition().defaultParameters().getOrDefault("wake_spacing",effect.definition().defaultParameters().getOrDefault("spacing",1.0));

        double chord=Math.hypot(Math.hypot(to.x-from.x,to.y-from.y),to.z-from.z);

        int subSteps=WakeSequencePlayback.computeSubSteps(comp,path,step,spacing,chord,effect.attachment()!=null);

        double prevX=from.x,prevY=from.y,prevZ=from.z;double prevTime=tStart;

        for(int s=1;s<=subSteps;s++){

            double subFrac=s/(double)subSteps;

            double curTime=Math.max(prevTime,tStart+step*subFrac);

            double curX,curY,curZ;

            int fRow;

            var frame = (s == subSteps) ? end : wakeScratch;

            if(s==subSteps){curX=to.x;curY=to.y;curZ=to.z;fRow=effect.findBoundOrHeadRow(end);if(fRow<0)fRow=row;}

            else{

                effect.core().sampleCurrentPhaseInto(curTime,wakeScratch);

                int sampleRow=effect.findBoundOrHeadRow(wakeScratch);

                if(sampleRow<0)sampleRow=row;

                fRow=sampleRow;

                transformWorld(wakeScratch.x[sampleRow],wakeScratch.y[sampleRow],wakeScratch.z[sampleRow],(elapsed+step*subFrac)/dt,wakeCurSample);

                curX=wakeCurSample[0];curY=wakeCurSample[1];curZ=wakeCurSample[2];

            }

            if(effect.trajectoryHistory!=null){

                effect.trajectoryHistory.recordSegment(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime);

            }

            if(effect.wakePlayback!=null){

                if(effect.aerodynamicMailbox!=null){

                    double sx=fRow>=0&&fRow<frame.count?frame.scaleX[fRow]:1.0;

                    double sy=fRow>=0&&fRow<frame.count?frame.scaleY[fRow]:1.0;

                    double sz=fRow>=0&&fRow<frame.count?frame.scaleZ[fRow]:1.0;

                    double baseRadius;

                    double noseBluntness;

                    double coneHalfAngleRad;

                    if(effect.boundGeometry!=null){

                        effect.assembleBoundComponentBasis(frame, fRow, (float)((elapsed + step * subFrac) / dt), effect.aerodynamicBasisScratch);

                        effect.boundGeometry.setScale(sx, sy, sz);

                        effect.boundGeometry.setOrientationBasis(effect.aerodynamicBasisScratch);

                        baseRadius=effect.boundGeometry.computeEffectiveRadius(curX-prevX,curY-prevY,curZ-prevZ);

                        noseBluntness=effect.boundGeometry.getNoseBluntness();

                        coneHalfAngleRad=effect.boundGeometry.getConeHalfAngleRad();

                    }else{

                        double sPerp=VdfInstance.computeTransverseScale(sx,sy,sz,curX-prevX,curY-prevY,curZ-prevZ);

                        double localRb=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.baseRadius:0.1;

                        baseRadius=localRb*sPerp;

                        noseBluntness=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.bluntness:0.1;

                        coneHalfAngleRad=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.coneHalfAngleRad:Math.toRadians(15.0);

                    }

                    Double soundSpeedParam=effect.definition().defaultParameters().get("sound_speed");

                    double defaultSoundSpeed=soundSpeedParam!=null?soundSpeedParam.doubleValue():343.0;

                    double soundSpeed=effect.resolvedAeroSpec!=null?effect.resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed):defaultSoundSpeed;

                    double angleOfAttackRad=0.0;

                    effect.wakePlayback.addSegmentWithDynamics(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime,

                            baseRadius,soundSpeed,noseBluntness,coneHalfAngleRad,angleOfAttackRad);

                }else{

                    effect.wakePlayback.addSegment(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime);

                }

            }

            prevX=curX;prevY=curY;prevZ=curZ;prevTime=curTime;

        }

    }

    private void feedWakeHit(int row,CoreEffectInstance.FrameBuffer start,

                             Vec3 from,Vec3 hitPosition,double hitDelta,double elapsed,double dt){

        if((effect.wakePlayback==null&&effect.trajectoryHistory==null)||hitDelta<=1e-12)return;

        double tStart=effect.core().effectTimeSeconds();

        if(effect.trajectoryHistory!=null&&effect.trajectoryHistory.getSampleCount()>0){

            tStart=Math.max(tStart,effect.trajectoryHistory.getHeadTime());

        }

        String compId=start.ids[row];

        var comp=effect.definition().components().get(compId);

        var path=comp!=null&&comp.path()!=null?effect.definition().paths().get(comp.path()):null;

        boolean curved=(path!=null&&!"LINEAR".equals(path.kind()))||effect.attachment()!=null;

        if(!curved){

            double segEnd=Math.max(tStart,tStart+hitDelta);

            if(effect.trajectoryHistory!=null){

                effect.trajectoryHistory.recordSegment(from.x,from.y,from.z,hitPosition.x,hitPosition.y,hitPosition.z,tStart,segEnd);

            }

            if(effect.wakePlayback!=null){

                if(effect.aerodynamicMailbox!=null){

                    effect.core().sampleCurrentPhaseInto(tStart+hitDelta,wakeScratch);

                    int hitRow=effect.findBoundOrHeadRow(wakeScratch);

                    if(hitRow<0)hitRow=row;

                    double sx=hitRow>=0&&hitRow<wakeScratch.count?wakeScratch.scaleX[hitRow]:1.0;

                    double sy=hitRow>=0&&hitRow<wakeScratch.count?wakeScratch.scaleY[hitRow]:1.0;

                    double sz=hitRow>=0&&hitRow<wakeScratch.count?wakeScratch.scaleZ[hitRow]:1.0;

                    double baseRadius;

                    double noseBluntness;

                    double coneHalfAngleRad;

                    if(effect.boundGeometry!=null){

                        effect.assembleBoundComponentBasis(wakeScratch, hitRow, (float)((elapsed + hitDelta) / dt), effect.aerodynamicBasisScratch);

                        effect.boundGeometry.setScale(sx, sy, sz);

                        effect.boundGeometry.setOrientationBasis(effect.aerodynamicBasisScratch);

                        baseRadius=effect.boundGeometry.computeEffectiveRadius(hitPosition.x-from.x,hitPosition.y-from.y,hitPosition.z-from.z);

                        noseBluntness=effect.boundGeometry.getNoseBluntness();

                        coneHalfAngleRad=effect.boundGeometry.getConeHalfAngleRad();

                    }else{

                        double sPerp=VdfInstance.computeTransverseScale(sx,sy,sz,hitPosition.x-from.x,hitPosition.y-from.y,hitPosition.z-from.z);

                        double localRb=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.baseRadius:0.1;

                        baseRadius=localRb*sPerp;

                        noseBluntness=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.bluntness:0.1;

                        coneHalfAngleRad=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.coneHalfAngleRad:Math.toRadians(15.0);

                    }

                    Double soundSpeedParam=effect.definition().defaultParameters().get("sound_speed");

                    double defaultSoundSpeed=soundSpeedParam!=null?soundSpeedParam.doubleValue():343.0;

                    double soundSpeed=effect.resolvedAeroSpec!=null?effect.resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed):defaultSoundSpeed;

                    double angleOfAttackRad=0.0;

                    effect.wakePlayback.addSegmentWithDynamics(from.x,from.y,from.z,hitPosition.x,hitPosition.y,hitPosition.z,tStart,segEnd,

                            baseRadius,soundSpeed,noseBluntness,coneHalfAngleRad,angleOfAttackRad);

                }else{

                    effect.wakePlayback.addSegment(from.x,from.y,from.z,hitPosition.x,hitPosition.y,hitPosition.z,tStart,segEnd);

                }

            }

            return;

        }

        double spacing=effect.definition().defaultParameters().getOrDefault("wake_spacing",effect.definition().defaultParameters().getOrDefault("spacing",1.0));

        double hitChord=Math.hypot(Math.hypot(hitPosition.x-from.x,hitPosition.y-from.y),hitPosition.z-from.z);

        int subSteps=WakeSequencePlayback.computeSubSteps(comp,path,hitDelta,spacing,hitChord,effect.attachment()!=null);

        double prevX=from.x,prevY=from.y,prevZ=from.z;double prevTime=tStart;

        for(int s=1;s<=subSteps;s++){

            double subFrac=s/(double)subSteps;

            double curTime=Math.max(prevTime,tStart+hitDelta*subFrac);

            double curX,curY,curZ;

            int fRow;

            var frame = wakeScratch;

            effect.core().sampleCurrentPhaseInto(curTime,wakeScratch);

            int sampleRow=effect.findBoundOrHeadRow(wakeScratch);

            if(sampleRow<0)sampleRow=row;

            fRow=sampleRow;

            if(s==subSteps){

                curX=hitPosition.x;curY=hitPosition.y;curZ=hitPosition.z;

            }else{

                transformWorld(wakeScratch.x[sampleRow],wakeScratch.y[sampleRow],wakeScratch.z[sampleRow],(elapsed+hitDelta*subFrac)/dt,wakeCurSample);

                curX=wakeCurSample[0];curY=wakeCurSample[1];curZ=wakeCurSample[2];

            }

            if(effect.trajectoryHistory!=null){

                effect.trajectoryHistory.recordSegment(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime);

            }

            if(effect.wakePlayback!=null){

                if(effect.aerodynamicMailbox!=null){

                    double sx=fRow>=0&&fRow<frame.count?frame.scaleX[fRow]:1.0;

                    double sy=fRow>=0&&fRow<frame.count?frame.scaleY[fRow]:1.0;

                    double sz=fRow>=0&&fRow<frame.count?frame.scaleZ[fRow]:1.0;

                    double baseRadius;

                    double noseBluntness;

                    double coneHalfAngleRad;

                    if(effect.boundGeometry!=null){

                        effect.assembleBoundComponentBasis(frame, fRow, (float)((elapsed + hitDelta * subFrac) / dt), effect.aerodynamicBasisScratch);

                        effect.boundGeometry.setScale(sx, sy, sz);

                        effect.boundGeometry.setOrientationBasis(effect.aerodynamicBasisScratch);

                        baseRadius=effect.boundGeometry.computeEffectiveRadius(curX-prevX,curY-prevY,curZ-prevZ);

                        noseBluntness=effect.boundGeometry.getNoseBluntness();

                        coneHalfAngleRad=effect.boundGeometry.getConeHalfAngleRad();

                    }else{

                        double sPerp=VdfInstance.computeTransverseScale(sx,sy,sz,curX-prevX,curY-prevY,curZ-prevZ);

                        double localRb=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.baseRadius:0.1;

                        baseRadius=localRb*sPerp;

                        noseBluntness=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.bluntness:0.1;

                        coneHalfAngleRad=effect.aerodynamicGeometry!=null?effect.aerodynamicGeometry.coneHalfAngleRad:Math.toRadians(15.0);

                    }

                    Double soundSpeedParam=effect.definition().defaultParameters().get("sound_speed");

                    double defaultSoundSpeed=soundSpeedParam!=null?soundSpeedParam.doubleValue():343.0;

                    double soundSpeed=effect.resolvedAeroSpec!=null?effect.resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed):defaultSoundSpeed;

                    double angleOfAttackRad=0.0;

                    effect.wakePlayback.addSegmentWithDynamics(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime,

                            baseRadius,soundSpeed,noseBluntness,coneHalfAngleRad,angleOfAttackRad);

                }else{

                    effect.wakePlayback.addSegment(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime);

                }

            }

            prevX=curX;prevY=curY;prevZ=curZ;prevTime=curTime;

        }

    }

    private void transformWorld(double inX,double inY,double inZ,double t,double[] out){

        var motion=effect.attachment();

        if(motion==null){out[0]=inX;out[1]=inY;out[2]=inZ;return;}

        motion.particlePose(-1,t,pose);

        rotation.set(pose[3],pose[4],pose[5],pose[6]);

        var origin=effect.placementOrigin();

        rotation.transform(vector.set(inX-origin.x,inY-origin.y,inZ-origin.z));

        out[0]=origin.x+pose[0]+vector.x;

        out[1]=origin.y+pose[1]+vector.y;

        out[2]=origin.z+pose[2]+vector.z;

    }

    private void collide(CoreEffectInstance.ParticleEventBuffer births,double before,double after){

        if(host==null||collisionComponents.isEmpty()||after<=before)return;var query=host.query();if(query==ParticleCollisionQuery.NONE)return;query.begin();

        var c=effect.currentParticles;var p=effect.previousParticles;int hits=0,corrections=0;

        boolean hasAttachment=effect.attachment()!=null;

        for(int row=0;row<c.count;row++){

            String compId=c.componentIds[row];if(!collisionComponents.contains(compId))continue;

            long spawn=c.spawnIndices[row],phase=c.phaseVisits[row];

            Identity id=hasAttachment?new Identity(compId,spawn,phase):null;

            int old=effect.previousParticleIndex.find(compId,spawn,phase);double start=before,fromX,fromY,fromZ;

            if(old>=0){fromX=p.x[old];fromY=p.y[old];fromZ=p.z[old];}

            else{

                int birth=-1;for(int i=0;i<births.count;i++)if(births.types[i]==CoreEffectInstance.ParticleEventType.BIRTH&&births.spawnIndices[i]==spawn&&births.phaseVisits[i]==phase&&compId.equals(births.componentIds[i])){birth=i;break;}

                if(birth<0)continue;start=births.effectTimes[birth];fromX=births.x[birth];fromY=births.y[birth];fromZ=births.z[birth];

            }

            double toX=c.x[row],toY=c.y[row],toZ=c.z[row];

            if(hasAttachment){
                Vec3 transformedFrom=world(id,new Vec3(fromX,fromY,fromZ),old>=0?0:fraction(start,before,after),false,false);
                fromX=transformedFrom.x;fromY=transformedFrom.y;fromZ=transformedFrom.z;
                Vec3 transformedTo=world(id,new Vec3(toX,toY,toZ),1,false,false);toX=transformedTo.x;toY=transformedTo.y;toZ=transformedTo.z;
            }

            Double sphereRad=componentSphereRadius.get(compId);boolean isSphere=sphereRad!=null;

            double effectiveRadius=isSphere?Math.abs(c.size[row]*sphereRad):Math.clamp(Math.abs(c.size[row])*.5,.01,1.25);

            boolean hasHit=isSphere
                    ?query.sweepSphereInto(fromX,fromY,fromZ,toX,toY,toZ,effectiveRadius,effect.collisionOwner(),collisionHit)
                    :query.sweepInto(fromX,fromY,fromZ,toX,toY,toZ,effectiveRadius,effect.collisionOwner(),collisionHit);
            if(!hasHit)continue;

            double normalX=collisionHit.normalX,normalY=collisionHit.normalY,normalZ=collisionHit.normalZ;
            double time=start+(after-start)*collisionHit.fraction,t=fraction(time,before,after);

            double hitX=collisionHit.x,hitY=collisionHit.y,hitZ=collisionHit.z;
            if(isSphere&&collisionHit.surfacePoint){hitX+=normalX*(effectiveRadius+1e-4);hitY+=normalY*(effectiveRadius+1e-4);hitZ+=normalZ*(effectiveRadius+1e-4);}

            if(hasAttachment){
                Vec3 raw=world(id,new Vec3(hitX,hitY,hitZ),t,true,false),rawNormal=world(id,new Vec3(normalX,normalY,normalZ),t,true,true);
                hitX=raw.x;hitY=raw.y;hitZ=raw.z;normalX=rawNormal.x;normalY=rawNormal.y;normalZ=rawNormal.z;
            }

            effect.core().reportParticleCollisionAt(compId,spawn,phase,time,hitX,hitY,hitZ,normalX,normalY,normalZ);collisions++;hits++;

            var simulation=effect.definition().components().get(compId).emission().particleSimulation();

            if(simulation.collisionResponse().mode()==ParticleCollisionMode.SLIDE
                    ||isSphere&&simulation.collisionResponse().mode()==ParticleCollisionMode.BOUNCE){
                contactComponents[corrections]=compId;contactSpawns[corrections]=spawn;contactPhases[corrections]=phase;
                contactX[corrections]=collisionHit.x;contactY[corrections]=collisionHit.y;contactZ[corrections]=collisionHit.z;
                contactNormalX[corrections]=collisionHit.normalX;contactNormalY[corrections]=collisionHit.normalY;contactNormalZ[corrections]=collisionHit.normalZ;
                contactRadius[corrections]=effectiveRadius;contactSurface[corrections]=collisionHit.surfacePoint;corrections++;
            }

        }

        if(hits>0){

            effect.core().snapshotParticleRenderInto(c);
            effect.currentParticleIndex.rebuildRenderFrame(c);

            // Only correct residual penetration while the same support plane still exists at the endpoint.
            for(int at=0;at<corrections;at++)correctSupportedContact(query,c,at,hasAttachment);

            if(corrections>0){effect.core().snapshotParticleRenderInto(c);effect.currentParticleIndex.rebuildRenderFrame(c);}

            effect.core().snapshotParticleTrailsInto(effect.trails);

        }

    }

    private void correctSupportedContact(ParticleCollisionQuery query,ParticleFrameData current,int contactIndex,
                                         boolean hasAttachment){
        String compId=contactComponents[contactIndex];long spawn=contactSpawns[contactIndex],phase=contactPhases[contactIndex];
        int row=effect.currentParticleIndex.find(compId,spawn,phase);if(row<0)return;
        Identity id=hasAttachment?new Identity(compId,spawn,phase):null;
        double nx=contactNormalX[contactIndex],ny=contactNormalY[contactIndex],nz=contactNormalZ[contactIndex];
        double normalLength=Math.sqrt(nx*nx+ny*ny+nz*nz);if(normalLength<1e-12)return;nx/=normalLength;ny/=normalLength;nz/=normalLength;
        double radius=contactRadius[contactIndex];boolean isSphere=componentSphereRadius.containsKey(compId);
        double surfaceX=contactX[contactIndex],surfaceY=contactY[contactIndex],surfaceZ=contactZ[contactIndex];
        boolean surface=contactSurface[contactIndex];
        double centerX=surfaceX,centerY=surfaceY,centerZ=surfaceZ;
        if(isSphere&&surface){centerX+=nx*(radius+1e-4);centerY+=ny*(radius+1e-4);centerZ+=nz*(radius+1e-4);}
        double endpointX=current.x[row],endpointY=current.y[row],endpointZ=current.z[row];
        if(hasAttachment){Vec3 endpoint=world(id,new Vec3(endpointX,endpointY,endpointZ),1,false,false);endpointX=endpoint.x;endpointY=endpoint.y;endpointZ=endpoint.z;}
        double inward=(endpointX-centerX)*nx+(endpointY-centerY)*ny+(endpointZ-centerZ)*nz;
        if(inward>=-1e-12)return;
        double projectedX=endpointX-nx*inward,projectedY=endpointY-ny*inward,projectedZ=endpointZ-nz*inward;
        double startX=projectedX+nx*.01;
        double startY=projectedY+ny*.01,startZ=projectedZ+nz*.01;
        double endX=projectedX-nx*.02,endY=projectedY-ny*.02,endZ=projectedZ-nz*.02;
        supportQueries++;
        boolean supported=isSphere
                ?query.sweepSphereInto(startX,startY,startZ,endX,endY,endZ,radius,effect.collisionOwner(),supportHit)
                :query.sweepInto(startX,startY,startZ,endX,endY,endZ,radius,effect.collisionOwner(),supportHit);
        if(!supported)return;
        double snx=supportHit.normalX,sny=supportHit.normalY,snz=supportHit.normalZ;
        double supportNormalLength=Math.sqrt(snx*snx+sny*sny+snz*snz);if(supportNormalLength<1e-12)return;
        snx/=supportNormalLength;sny/=supportNormalLength;snz/=supportNormalLength;
        if(snx*nx+sny*ny+snz*nz<.9)return;
        double supportCenterX=supportHit.x,supportCenterY=supportHit.y,supportCenterZ=supportHit.z;
        if(isSphere&&supportHit.surfacePoint){supportCenterX+=snx*(radius+1e-4);supportCenterY+=sny*(radius+1e-4);supportCenterZ+=snz*(radius+1e-4);}
        double dx=supportCenterX-projectedX,dy=supportCenterY-projectedY,dz=supportCenterZ-projectedZ;
        if(dx*dx+dy*dy+dz*dz>.05*.05)return;
        double planeX=supportCenterX,planeY=supportCenterY,planeZ=supportCenterZ;
        if(hasAttachment){
            Vec3 raw=world(id,new Vec3(planeX,planeY,planeZ),1,true,false),rawNormal=world(id,new Vec3(snx,sny,snz),1,true,true);
            planeX=raw.x;planeY=raw.y;planeZ=raw.z;snx=rawNormal.x;sny=rawNormal.y;snz=rawNormal.z;
        }
        var mode=effect.definition().components().get(compId).emission().particleSimulation().collisionResponse().mode();
        if(mode==ParticleCollisionMode.SLIDE)effect.core().constrainParticleContact(compId,spawn,phase,planeX,planeY,planeZ,snx,sny,snz);
        else effect.core().correctParticlePenetration(compId,spawn,phase,planeX,planeY,planeZ,snx,sny,snz);
        supportCorrections++;
    }

    private void capturePoses(CoreEffectInstance.ParticleEventBuffer buffer){

        if(effect.attachment()==null||!effect.attachment().detachedParticles())return;

        var c=effect.currentParticles;for(int row=0;row<c.count;row++){var id=identity(c,row);if(!birthPoses.containsKey(id)){var saved=new double[7];effect.attachment().particlePose(row,1,saved);birthPoses.put(id,saved);}}

        for(int i=0;i<buffer.count;i++)if(buffer.types[i]==CoreEffectInstance.ParticleEventType.BIRTH){var id=identity(buffer,i);if(!birthPoses.containsKey(id)){var saved=new double[7];effect.attachment().particlePose(-1,fraction(buffer.effectTimes[i],effect.previousParticles.effectTime,effect.currentParticles.effectTime),saved);birthPoses.put(id,saved);}}

    }

    private Vec3 world(Identity id,Vec3 input,double t,boolean inverse,boolean direction){

        var motion=effect.attachment();if(motion==null)return input;double[] transform=birthPoses.get(id);if(transform==null){motion.particlePose(-1,t,pose);transform=pose;}

        rotation.set(transform[3],transform[4],transform[5],transform[6]);var origin=effect.placementOrigin();

        if(direction){if(inverse)rotation.conjugate();rotation.transform(vector.set(input.x,input.y,input.z));}

        else if(inverse){rotation.conjugate().transform(vector.set(input.x-origin.x-transform[0],input.y-origin.y-transform[1],input.z-origin.z-transform[2]));vector.add(origin.x,origin.y,origin.z);}

        else{rotation.transform(vector.set(input.x-origin.x,input.y-origin.y,input.z-origin.z));vector.add(origin.x+transform[0],origin.y+transform[1],origin.z+transform[2]);}

        return new Vec3(vector.x,vector.y,vector.z);

    }

    private void route(CoreEffectInstance.ParticleEventBuffer e,double before,double after){for(int i=0;i<e.count;i++)routeOne(e,i,before,after);}

    private void routeOne(CoreEffectInstance.ParticleEventBuffer e,int row,double before,double after){

        String route=e.subEmitterIds[row];if(host==null||route==null||route.isBlank())return;

        if(depth>=MAX_DEPTH||family.remaining<=0){host.dropped();return;}family.remaining--;

        var definition=host.resolve(route);if(definition==null){host.dropped();return;}

        var id=identity(e,row);double t=fraction(e.effectTimes[row],before,after);

        Vec3 origin=world(id,new Vec3(e.x[row],e.y[row],e.z[row]),t,false,false),velocity=world(id,new Vec3(e.velocityX[row],e.velocityY[row],e.velocityZ[row]),t,false,true),normal=world(id,new Vec3(e.normalX[row],e.normalY[row],e.normalZ[row]),t,false,true);

        Vec3 direction=velocity.lengthSqr()>1e-12?velocity.normalize():new Vec3(effect.pose.basis[6],effect.pose.basis[7],effect.pose.basis[8]);

        var parameters=SubEmitterParameters.resolve(effect.core(),definition,Map.of(),new Model.Vec3(velocity.x,velocity.y,velocity.z),new Model.Vec3(normal.x,normal.y,normal.z),e.effectTimes[row],e.ages[row],e.lifetimes[row],new Model.Vec3(direction.x,direction.y,direction.z),Model.Vec3.FORWARD);

        long seed=effect.core().particleRandomSeed()^e.spawnIndices[row]*0x9e3779b97f4a7c15L^e.phaseVisits[row]*0xc2b2ae3d27d4eb4fL^Double.doubleToLongBits(e.effectTimes[row])^((long)route.hashCode()<<17)^e.types[row].ordinal();

        var child=host.child(effect,definition,origin,direction,parameters,seed,family,depth+1);if(child==null)return;

        children.add(child);child.setPresentationReady(effect.isPresentationReady());double age=Math.max(0,after-e.effectTimes[row]);if(age>1e-9)child.tick(age);

    }

    private void prunePoses(){if(birthPoses.isEmpty())return;retained.clear();var c=effect.currentParticles;for(int i=0;i<c.count;i++)retained.add(identity(c,i));var f=effect.trails;for(int i=0;i<f.count;i++)retained.add(new Identity(f.componentIds[i],f.spawnIndices[i],f.phaseVisits[i]));birthPoses.keySet().retainAll(retained);retained.clear();}

    private static Identity identity(ParticleFrameData f,int row){return new Identity(f.componentIds[row],f.spawnIndices[row],f.phaseVisits[row]);}

    private static Identity identity(CoreEffectInstance.ParticleEventBuffer f,int row){return new Identity(f.componentIds[row],f.spawnIndices[row],f.phaseVisits[row]);}

    private static double fraction(double time,double before,double after){return after>before?Math.clamp((time-before)/(after-before),0,1):1;}

    public RibbonTrails.TrailFrame trail(int row,float fraction){

        var f=effect.trails;var out=trailFrame;out.count=0;double time=effect.previousParticles.effectTime+(effect.currentParticles.effectTime-effect.previousParticles.effectTime)*fraction;

        var component=effect.definition().components().get(f.componentIds[row]);var spec=component.emission().particleSimulation().trail();var id=new Identity(f.componentIds[row],f.spawnIndices[row],f.phaseVisits[row]);

        var motion=effect.attachment();double[] transform=birthPoses.get(id);if(motion!=null&&transform==null){motion.renderPose(fraction,pose);transform=pose;}if(transform!=null)rotation.set(transform[3],transform[4],transform[5],transform[6]);var origin=effect.placementOrigin();

        for(int k=f.firstPoint[row],end=k+f.trailPointCounts[row];k<end;k++){

            if(f.pointTimes[k]>time+1e-9||f.pointTimes[k]<=time-spec.lifetimeSeconds())continue;int at=out.count++;

            if(transform==null){out.x[at]=f.x[k];out.y[at]=f.y[k];out.z[at]=f.z[k];}

            else{rotation.transform(vector.set(f.x[k]-origin.x,f.y[k]-origin.y,f.z[k]-origin.z));out.x[at]=origin.x+transform[0]+vector.x;out.y[at]=origin.y+transform[1]+vector.y;out.z[at]=origin.z+transform[2]+vector.z;}

            out.width[at]=f.width[k];out.r[at]=f.colorR[k];out.g[at]=f.colorG[k];out.b[at]=f.colorB[k];out.a[at]=f.colorA[k];

        }

        int live=effect.currentParticleIndex.find(id.component,id.spawn,id.phase);

        if(live>=0&&time+1e-9>=effect.currentParticles.effectTime-effect.currentParticles.age[live]&&out.count>0){

            effect.sampleParticlePosition(live,fraction,point);int last=out.count-1;

            if(Math.abs(point[0]-out.x[last])+Math.abs(point[1]-out.y[last])+Math.abs(point[2]-out.z[last])>1e-7){int at=out.count++;out.x[at]=point[0];out.y[at]=point[1];out.z[at]=point[2];out.width[at]=out.width[last];out.r[at]=out.r[last];out.g[at]=out.g[last];out.b[at]=out.b[last];out.a[at]=out.a[last];}

        }

        return out;

    }

    boolean keepsAlive(){if(busy)return true;for(var child:children)if(!child.isFinished())return true;return false;}

    void stop(){for(var child:children)child.stop();children.clear();birthPoses.clear();}

    void pause(boolean value){for(var child:children)child.setPaused(value);}

    void visible(boolean value){for(var child:children)child.setPresentationReady(value);}

    public long collisions(){return collisions;}public long eventDrops(){return eventDrops;}public int retainedBirthPoses(){return birthPoses.size();}
    public long supportQueries(){return supportQueries;}public long supportCorrections(){return supportCorrections;}

}



