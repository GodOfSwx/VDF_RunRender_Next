package dev.vdfrunrender.network;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.*;
import net.minecraft.commands.arguments.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import java.util.*;

/** Explicit operator tools for exercising real server-to-client playback with existing effects. */
public final class VfxServerCommand{
    private VfxServerCommand(){}
    public static void register(CommandDispatcher<CommandSourceStack> d){
        d.register(Commands.literal("vdfserver").requires(s->s.hasPermission(2))
            .then(start("play",false)).then(start("hand",true))
            .then(Commands.literal("attach").then(Commands.argument("effect",ResourceLocationArgument.id()).then(Commands.argument("target",EntityArgument.entity()).executes(c->attach(c.getSource(),ResourceLocationArgument.getId(c,"effect"),EntityArgument.getEntity(c,"target"),200,AttachmentPoint.BODY))
                .then(Commands.argument("seconds",IntegerArgumentType.integer(1,60)).executes(c->attach(c.getSource(),ResourceLocationArgument.getId(c,"effect"),EntityArgument.getEntity(c,"target"),IntegerArgumentType.getInteger(c,"seconds")*20,AttachmentPoint.BODY))))))
            .then(Commands.literal("move").then(Commands.argument("effect",ResourceLocationArgument.id()).then(Commands.argument("speed",DoubleArgumentType.doubleArg(.1,256)).executes(c->move(c.getSource(),ResourceLocationArgument.getId(c,"effect"),DoubleArgumentType.getDouble(c,"speed"))))))
            .then(Commands.literal("stop").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).executes(c->{boolean stopped=ServerVfxPlayback.stop(c.getSource().getServer(),UuidArgument.getUuid(c,"id"));c.getSource().sendSuccess(()->Component.literal(stopped?"Đã dừng VFX đồng bộ.":"ID VFX không còn hoạt động."),false);return stopped?1:0;})))
            .then(Commands.literal("stopall").executes(c->{ServerVfxPlayback.stopAll(c.getSource().getServer());return 1;}))
            .then(Commands.literal("pause").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).executes(c->control(c.getSource(),UuidArgument.getUuid(c,"id"),true))))
            .then(Commands.literal("resume").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).executes(c->control(c.getSource(),UuidArgument.getUuid(c,"id"),false))))
            .then(Commands.literal("set").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).then(Commands.argument("parameter",StringArgumentType.word()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.parameterSpecs(c.getSource().getServer(),UuidArgument.getUuid(c,"id")).entrySet().stream().filter(e->e.getValue().mutability()==dev.archetype.vfx.core.ParameterMutability.RUNTIME).map(Map.Entry::getKey).toList(),b)).then(Commands.argument("value",DoubleArgumentType.doubleArg()).executes(c->parameter(c.getSource(),UuidArgument.getUuid(c,"id"),StringArgumentType.getString(c,"parameter"),DoubleArgumentType.getDouble(c,"value")))))))
            .then(Commands.literal("list").executes(c->{var source=c.getSource();for(var info:ServerVfxPlayback.list(source.getServer()))source.sendSuccess(()->Component.literal(describe(info)),false);return 1;}))
            .then(Commands.literal("info").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).executes(c->info(c.getSource(),UuidArgument.getUuid(c,"id")))))
            .then(Commands.literal("params").then(Commands.argument("id",UuidArgument.uuid()).suggests((c,b)->SharedSuggestionProvider.suggest(ServerVfxPlayback.list(c.getSource().getServer()).stream().map(i->i.id().toString()).toList(),b)).executes(c->specs(c.getSource(),UuidArgument.getUuid(c,"id")))))
            .then(Commands.literal("status").executes(c->{c.getSource().sendSuccess(()->Component.literal("VFX server: "+ServerVfxPlayback.activeCount(c.getSource().getServer())+" lượt đang được quản lý."),false);return 1;})));
    }
    private static LiteralArgumentBuilder<CommandSourceStack> start(String name,boolean hand){return Commands.literal(name).then(Commands.argument("effect",ResourceLocationArgument.id()).executes(c->play(c.getSource(),ResourceLocationArgument.getId(c,"effect"),200,hand)).then(Commands.argument("seconds",IntegerArgumentType.integer(1,60)).executes(c->play(c.getSource(),ResourceLocationArgument.getId(c,"effect"),IntegerArgumentType.getInteger(c,"seconds")*20,hand))));}
    private static Vec3 direction(CommandSourceStack s){return s.getEntity()==null?new Vec3(0,0,1):s.getEntity().getViewVector(1);}
    private static int play(CommandSourceStack source,ResourceLocation effect,int ticks,boolean hand)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        if(hand)return attach(source,effect,source.getPlayerOrException(),ticks,AttachmentPoint.RIGHT_HAND);
        try{Vec3 dir=direction(source);UUID id=ServerVfxPlayback.play(source.getLevel(),new EffectRequest(effect,source.getPosition().add(0,1,0).add(dir.scale(3)),dir,Map.of(),source.getLevel().random.nextLong()),ticks);return report(source,id);}catch(RuntimeException failure){source.sendFailure(Component.literal(failure.getMessage()));return 0;}
    }
    private static int attach(CommandSourceStack source,ResourceLocation effect,net.minecraft.world.entity.Entity target,int ticks,AttachmentPoint point){
        try{UUID id=ServerVfxPlayback.playAttached(source.getLevel(),target,new EffectRequest(effect,target.getEyePosition(),target.getViewVector(1),Map.of(),source.getLevel().random.nextLong()),point,AttachmentOrientation.KEEP_INITIAL,ParticleAttachmentMode.STAY_IN_WORLD,VdfAttachmentTransform.IDENTITY,ticks);return report(source,id);}catch(RuntimeException failure){source.sendFailure(Component.literal(failure.getMessage()));return 0;}
    }
    private static int move(CommandSourceStack source,ResourceLocation effect,double speed){
        try{Vec3 dir=direction(source);var from=source.getPosition().add(0,1.4,0).add(dir);var request=new MovingEffectRequest(effect,from,from.add(dir.scale(24)),speed,FlightMotion.straight(),source.getLevel().random.nextLong());int ttl=(int)Math.ceil(request.distance()/speed*20)+20;UUID id=ServerVfxPlayback.playMoving(source.getLevel(),request,ttl);return report(source,id);}catch(RuntimeException failure){source.sendFailure(Component.literal(failure.getMessage()));return 0;}
    }
    private static int control(CommandSourceStack source,UUID id,boolean paused){try{boolean ok=paused?ServerVfxPlayback.pause(source.getServer(),id):ServerVfxPlayback.resume(source.getServer(),id);source.sendSuccess(()->Component.literal(ok?(paused?"Đã tạm dừng VFX.":"Đã tiếp tục VFX."):"ID VFX không còn hoạt động."),false);return ok?1:0;}catch(RuntimeException error){source.sendFailure(Component.literal(error.getMessage()));return 0;}}
    private static int parameter(CommandSourceStack source,UUID id,String name,double value){try{boolean ok=ServerVfxPlayback.updateParameters(source.getServer(),id,Map.of(name,value));source.sendSuccess(()->Component.literal(ok?"Đã cập nhật tham số VFX.":"ID VFX không còn hoạt động."),false);return ok?1:0;}catch(RuntimeException error){source.sendFailure(Component.literal(error.getMessage()));return 0;}}
    private static String describe(SyncServerState.Info info){return info.id()+" | "+info.effect()+" | "+info.dimension()+" | "+(info.paused()?"PAUSED":info.scheduled()?"SCHEDULED":"RUNNING")+" | tuổi "+info.ageTicks()/20.0+"s, còn "+info.remainingTicks()/20.0+"s | "+info.kind()+(info.entity()==null?"":" entity="+info.entity())+" | rev="+info.revision();}
    private static int info(CommandSourceStack source,UUID id){var info=ServerVfxPlayback.inspect(source.getServer(),id);if(info==null){source.sendFailure(Component.literal("ID VFX không còn hoạt động."));return 0;}source.sendSuccess(()->Component.literal(describe(info)+" | params="+info.parameters()),false);return 1;}
    private static int specs(CommandSourceStack source,UUID id){try{var specs=ServerVfxPlayback.parameterSpecs(source.getServer(),id);for(var item:specs.entrySet())source.sendSuccess(()->Component.literal(item.getKey()+" "+item.getValue().mutability()+" ["+item.getValue().min()+", "+item.getValue().max()+"] default="+item.getValue().defaultValue()),false);return 1;}catch(RuntimeException error){source.sendFailure(Component.literal(error.getMessage()));return 0;}}
    private static int report(CommandSourceStack s,UUID id){s.sendSuccess(()->Component.literal("VFX đồng bộ: ").append(Component.literal(id.toString()).withStyle(style->style.withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.COPY_TO_CLIPBOARD,id.toString())).withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,Component.literal("Bấm để sao chép UUID; dùng Tab trong lệnh để chọn lượt."))))).append(Component.literal(" (client cần cùng resource).")),false);return 1;}
}
