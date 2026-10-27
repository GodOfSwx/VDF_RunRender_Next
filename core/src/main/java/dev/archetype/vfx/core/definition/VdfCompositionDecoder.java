package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Decodes phase membership, completion rules, transitions and handoff contracts. */
final class VdfCompositionDecoder {
    private VdfCompositionDecoder() {}
    record Decoded(String initial,Map<String,Phase> phases,List<Transition> transitions) {}
    private static final int MAX_PHASES=1024,MAX_TRANSITIONS=4096;
    private static final double[] ZERO_TIME=new double[3];
    static Decoded decode(JsonObject root,Map<String,Component> components,
                          Map<String,List<String>> repeatedComponents,ParameterLayout parameterLayout) {
        var composition=object(root.get("composition"),"composition","initial_phase","phases","transitions");
        var phases=new LinkedHashMap<String,Phase>();
        var phaseValues=array(composition,"phases");
        require(phaseValues.size()<=MAX_PHASES,"CORE_COLLECTION_SIZE","phases","Too many phases");
        for(var e:phaseValues) {
            var p=object(e,"phases","id","components","completion","sounds"); var rawIds=strings(array(p,"components"),"components");
            var ids=new ArrayList<String>();
            for(var compId:rawIds) {
                if(repeatedComponents.containsKey(compId)) {
                    ids.addAll(repeatedComponents.get(compId));
                } else {
                    ids.add(compId);
                }
            }
            for(var id:ids) ref(components,id,"phases.components");
            for(var id:ids) {
                String parent=components.get(id).parentComponent();
                require(parent==null||ids.contains(parent),"CORE_PARENT_PHASE",id,"Parent component must belong to the same phase");
            }
            var completion=obj(p.get("completion")); String kind=token(completion,"kind","ALL_COMPONENTS","COMPONENT");
            exact(completion,"completion",kind.equals("COMPONENT")?new String[]{"kind","component"}:new String[]{"kind"});
            String component=kind.equals("COMPONENT")?text(completion,"component"):null;
            if(component!=null&&repeatedComponents.containsKey(component)) component=repeatedComponents.get(component).getLast();
            require(component==null||ids.contains(component),"CORE_REFERENCE","completion.component","Must belong to phase");
            var sounds = new ArrayList<Model.SoundSpec>();
            if (p.has("sounds")) {
                var soundArray = array(p, "sounds");
                for (JsonElement se : soundArray) {
                    var sObj = object(se, "sounds", "id", "trigger", "loop", "delay", "volume", "pitch", "pitch_variation", "attenuation_distance");
                    String sId = text(sObj, "id");
                    String sTrigger = sObj.has("trigger") ? text(sObj, "trigger") : "PHASE_START";
                    boolean sLoop = sObj.has("loop") && bool(sObj, "loop");
                    double sDelay = sObj.has("delay") ? nonnegative(sObj, "delay") : 0.0;
                    double sVolume = sObj.has("volume") ? nonnegative(sObj, "volume") : 1.0;
                    double sPitch = sObj.has("pitch") ? number(sObj, "pitch", 0.0001, Double.MAX_VALUE) : 1.0;
                    double sPitchVar = sObj.has("pitch_variation") ? nonnegative(sObj, "pitch_variation") : 0.0;
                    double sAtten = sObj.has("attenuation_distance") ? number(sObj, "attenuation_distance", 0.0001, Double.MAX_VALUE) : 32.0;
                    sounds.add(new Model.SoundSpec(sId, sTrigger, sLoop, sDelay, sVolume, sPitch, sPitchVar, sAtten));
                }
            }
            String id=text(p,"id"); put(phases,id,new Phase(id,ids,kind,component,sounds));
        }
        String initial=text(composition,"initial_phase"); ref(phases,initial,"composition.initial_phase");
        var transitions=new ArrayList<Transition>(); var ids=new HashSet<String>(); var triggerKeys=new HashSet<String>();
        var transitionValues=array(composition,"transitions");
        require(transitionValues.size()<=MAX_TRANSITIONS,"CORE_COLLECTION_SIZE","transitions","Too many transitions");
        for(var e:transitionValues) {
            var t=object(e,"transitions","id","from","to","trigger","anchor");
            String id=text(t,"id"),from=text(t,"from"),to=text(t,"to");
            require(ids.add(id),"CORE_DUPLICATE","transitions.id",id); ref(phases,from,"transitions.from"); ref(phases,to,"transitions.to");
            var trigger=obj(t.get("trigger")); String kind=token(trigger,"kind","PHASE_COMPLETE","TIME_REACHED","SIGNAL");
            exact(trigger,"trigger",switch(kind){case "TIME_REACHED"->new String[]{"kind","seconds"};case "SIGNAL"->new String[]{"kind","signal"};default->new String[]{"kind"};});
            String signal=kind.equals("SIGNAL")?text(trigger,"signal"):null;
            ScalarProgram secondsProgram = null;
            double seconds = 0;
            if (kind.equals("TIME_REACHED")) {
                JsonElement secElem = trigger.get("seconds");
                require(secElem != null, "CORE_REQUIRED", "trigger.seconds", "Missing seconds");
                secondsProgram = ExpressionCompiler.compileScalarProperty(secElem, parameterLayout, 0.0, false);
                double[] evalStack = new double[Math.max(1, secondsProgram.maxStack())];
                seconds = ExpressionEvaluator.evaluate(secondsProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack);
                require(seconds >= 0, "CORE_RANGE", "trigger.seconds", "Seconds must be nonnegative");
            }
            if(from.equals(to)) {
                // PHASE_COMPLETE self-transition is strictly forbidden to prevent zero-duration infinite transition loops
                require(!kind.equals("PHASE_COMPLETE"),"CORE_TRANSITION",id,"PHASE_COMPLETE self-transition is forbidden");
                if(kind.equals("TIME_REACHED")) {
                    require(seconds>=0.05,"CORE_TRANSITION",id,"TIME_REACHED self-transition requires at least 0.05s delay");
                }
            }
            require(triggerKeys.add(from+"\0"+kind+"\0"+(signal==null?"":signal)),"CORE_AMBIGUOUS_TRANSITION",id,"Duplicate trigger in phase");
            String anchor=null,pose=null;
            if(t.has("anchor")) {
                var a=object(t.get("anchor"),"anchor","component","pose"); anchor=text(a,"component"); pose=token(a,"pose","CURRENT","TERMINAL");
                if(repeatedComponents.containsKey(anchor)) {
                    String resolved=repeatedComponents.get(anchor).getLast();
                    if(phases.get(from).components().contains(resolved)) anchor=resolved;
                }
                require(phases.get(from).components().contains(anchor),"CORE_REFERENCE","anchor.component","Must belong to source phase");
            }
            transitions.add(new Transition(id,from,to,kind,seconds,signal,anchor,pose,secondsProgram));
        }
        var reachable=new HashSet<String>(); reachable.add(initial);
        boolean changed;
        do { changed=false; for(var t:transitions) if(reachable.contains(t.from())) changed|=reachable.add(t.to()); } while(changed);
        for(var id:phases.keySet()) require(reachable.contains(id),"CORE_UNREACHABLE_PHASE",id,"Cannot reach phase from initial phase");
        return new Decoded(initial,phases,transitions);
    }
}
