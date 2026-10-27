package dev.archetype.vfx.core;

import com.google.gson.GsonBuilder;
import java.nio.file.*;
import java.io.IOException;
import java.util.Map;
import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Desktop authoring entrypoint: validate, compile or simulate a VDF without starting Minecraft. */
public final class CoreCli {
    private CoreCli() {}
    public static void main(String[] args) {
        int exitCode = run(args);
        if (exitCode != 0) System.exit(exitCode);
    }

    static int run(String[] args) {
        try {
            if(args.length<2) throw new IllegalArgumentException("Usage: validate input | migrate input output [report] | compile input output [capabilities] [--strict-target] | simulate input output seconds [parameters.json] [--local-identity] [--seed long]");
            var definition=VdfLoader.load(Files.readString(Path.of(args[1])));
            var gson=new GsonBuilder().setPrettyPrinting().create();
            switch(args[0]) {
                case "validate" -> System.out.println("PASS: "+definition.id()+" (VDF v1, Java 21)");
                case "migrate" -> {
                    if(args.length<3||args.length>4)
                        throw new IllegalArgumentException("migrate requires input output [report]");
                    var migration=VdfCurveMigration.migrate(Files.readString(Path.of(args[1])));
                    String reportPath=args.length==4?args[3]:args[2]+".migration.json";
                    write(args[2],migration.json().stripTrailing());
                    write(reportPath,gson.toJson(Map.of("source",Path.of(args[1]).toString(),
                            "destination",Path.of(args[2]).toString(),"changes",migration.changes())));
                    System.out.println("PASS: "+definition.id()+" -> canonical CurveSpec VDF; "+migration.changes().size()
                            +" migration changes; report: "+reportPath);
                }
                case "compile" -> {
                    if(args.length<3) throw new IllegalArgumentException("compile requires output path");
                    boolean strictTarget=false;
                    String capabilitiesFile=null;
                    for(int i=3;i<args.length;i++) {
                        if(args[i].equals("--strict-target")) {
                            if(strictTarget) throw new IllegalArgumentException("--strict-target may only be specified once");
                            strictTarget=true;
                        } else if(args[i].startsWith("--")) {
                            throw new IllegalArgumentException("Unknown compile option: "+args[i]);
                        } else if(capabilitiesFile==null) {
                            capabilitiesFile=args[i];
                        } else {
                            throw new IllegalArgumentException("Only one capabilities JSON file is allowed");
                        }
                    }
                    if(strictTarget&&capabilitiesFile==null)
                        throw new IllegalArgumentException("--strict-target requires a capabilities JSON file");
                    String report=null;
                    if(capabilitiesFile!=null) {
                        var target=CoreCompiler.loadCapabilities(Files.readString(Path.of(capabilitiesFile)));
                        var entries=CoreCompiler.analyze(definition,target);
                        report=gson.toJson(Map.of("target",target.target(),"entries",entries));
                        var unsupported=entries.stream().filter(entry->!"SUPPORTED".equals(entry.status())).toList();
                        if(strictTarget&&!unsupported.isEmpty()) {
                            System.err.println("FAIL: "+definition.id()+" is not fully supported by target '"+target.target()+"':");
                            for(var entry:unsupported)
                                System.err.println("  "+entry.status()+" "+entry.feature()+" at "+entry.location()+": "+entry.reason());
                            return 1;
                        }
                    }
                    String irJson=CoreCompiler.toIrJson(definition);
                    write(args[2],irJson);
                    if(report!=null) write(args[2]+".capabilities.json",report);
                    int version=VdfLoader.parse(irJson).getAsJsonObject().get("irVersion").getAsInt();
                    System.out.println("PASS: "+definition.id()+" -> Core IR v"+version);
                }
                case "simulate" -> {
                    if(args.length<4||args.length>8) throw new IllegalArgumentException("simulate input output seconds [parameters.json] [--local-identity] [--seed long]");
                    boolean identity=false;String parametersFile=null;Long particleSeed=null;
                    for(int i=4;i<args.length;i++) {
                        if(args[i].equals("--local-identity"))identity=true;
                        else if(args[i].equals("--seed")) {
                            if(particleSeed!=null||i+1>=args.length)throw new IllegalArgumentException("--seed requires exactly one long value");
                            particleSeed=Long.parseLong(args[++i]);
                        } else if(args[i].startsWith("--"))throw new IllegalArgumentException("Unknown simulate option: "+args[i]);
                        else if(parametersFile==null)parametersFile=args[i];
                        else throw new IllegalArgumentException("Only one parameters JSON file is allowed");
                    }
                    var parameters=new java.util.LinkedHashMap<String,Double>();
                    if(parametersFile!=null) {
                        var values=VdfLoader.obj(VdfLoader.parse(Files.readString(Path.of(parametersFile))));
                        for(var e:values.entrySet())parameters.put(e.getKey(),VdfLoader.numeric(e.getValue(),e.getKey(),-Double.MAX_VALUE,Double.MAX_VALUE));
                    }
                    CoreEffectInstance effect;
                    if(identity) {
                        CoreEffectInstance.SpaceResolver resolver=(space,point,anchor,time)->{
                            VdfLoader.require(space!=Model.Space.PARENT_ATTACHMENT,"CORE_SPACE_UNSUPPORTED","path.space","CLI has no parent attachment");
                            return anchor.add(point);
                        };
                        effect=CoreEffectInstance.start(definition,Model.Vec3.ZERO,resolver,parameters);
                    } else effect=CoreEffectInstance.start(definition,parameters);
                    if(particleSeed!=null)effect.setParticleRandomSeed(particleSeed);
                    var snapshot=effect.update(Double.parseDouble(args[3]));
                    boolean hasParticleSimulation=definition.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null);
                    if (hasParticleSimulation) {
                        var particles=effect.newParticleFrameBuffer(); effect.snapshotParticlesInto(particles);
                        var particleStates=new ArrayList<Map<String,Object>>(particles.count);
                        for(int i=0;i<particles.count;i++) {
                            var item=new LinkedHashMap<String,Object>();
                            item.put("componentId",particles.componentIds[i]); item.put("spawnIndex",particles.spawnIndices[i]);
                            item.put("particleType",particles.particleTypes[i]);
                            item.put("phaseVisit",particles.phaseVisits[i]); item.put("age",particles.age[i]);
                            item.put("normalizedAge",particles.normalizedAge[i]); item.put("lifetime",particles.lifetime[i]);
                            item.put("position",new double[]{particles.x[i],particles.y[i],particles.z[i]});
                            item.put("velocity",new double[]{particles.velocityX[i],particles.velocityY[i],particles.velocityZ[i]});
                            item.put("rotationRadians",particles.rotationRadians[i]);
                            item.put("flipbookFrame",particles.flipbookFrame[i]);
                            item.put("flipbookNextFrame",particles.flipbookNextFrame[i]);
                            item.put("flipbookBlend",particles.flipbookBlend[i]);
                            item.put("size",particles.size[i]); item.put("opacity",particles.opacity[i]);
                            item.put("color",new double[]{particles.colorR[i],particles.colorG[i],particles.colorB[i],particles.colorA[i]});
                            particleStates.add(item);
                        }
                        var result=new LinkedHashMap<String,Object>();
                        result.put("effect",snapshot);result.put("particles",particleStates);result.put("droppedCount",particles.droppedCount);
                        boolean hasTrails=definition.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null
                                &&c.emission().particleSimulation().trail()!=null);
                        if(hasTrails) {
                            var trails=effect.newParticleTrailBuffer();effect.snapshotParticleTrailsInto(trails);
                            var trailStates=new ArrayList<Map<String,Object>>(trails.count);
                            for(int i=0;i<trails.count;i++) {
                                var points=new ArrayList<Map<String,Object>>(trails.trailPointCounts[i]);
                                int end=trails.firstPoint[i]+trails.trailPointCounts[i];
                                for(int p=trails.firstPoint[i];p<end;p++) {
                                    var point=new LinkedHashMap<String,Object>();
                                    point.put("time",trails.pointTimes[p]);point.put("age",trails.pointAges[p]);
                                    point.put("normalizedAge",trails.normalizedAges[p]);point.put("position",new double[]{trails.x[p],trails.y[p],trails.z[p]});
                                    point.put("width",trails.width[p]);point.put("color",new double[]{trails.colorR[p],trails.colorG[p],trails.colorB[p],trails.colorA[p]});
                                    points.add(point);
                                }
                                var trail=new LinkedHashMap<String,Object>();trail.put("componentId",trails.componentIds[i]);
                                trail.put("spawnIndex",trails.spawnIndices[i]);trail.put("phaseVisit",trails.phaseVisits[i]);trail.put("points",points);
                                trailStates.add(trail);
                            }
                            result.put("trails",trailStates);
                        }
                        write(args[2],gson.toJson(result));
                    } else write(args[2],gson.toJson(snapshot));
                    System.out.println("PASS: phase="+snapshot.phaseId()+", time="+snapshot.effectTimeSeconds()+", status="+snapshot.status());
                }
                default -> throw new IllegalArgumentException("Unknown command: "+args[0]);
            }
            return 0;
        } catch(IOException|IllegalArgumentException e) { System.err.println(e.getMessage()); return 1; }
    }
    private static void write(String destination,String content) throws IOException {
        var path=Path.of(destination).toAbsolutePath(); Files.createDirectories(path.getParent()); Files.writeString(path,content+"\n");
    }
}
