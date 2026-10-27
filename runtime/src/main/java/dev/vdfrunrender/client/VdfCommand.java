package dev.vdfrunrender.client;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.vdfrunrender.runtime.*;
import net.minecraft.commands.*;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
public final class VdfCommand {
    private VdfCommand(){}
    private static int profile(CommandSourceStack source){source.sendSuccess(()->Component.literal(VdfRunRenderClient.profiler().describe()+"\n"+VdfRunRenderClient.gpuTimer().describe()),false);return 1;}
    private static int quality(CommandSourceStack source){source.sendSuccess(()->Component.literal(VdfRunRenderClient.quality().describe()+"\n"+VdfRunRenderClient.gpuTimer().describe()),false);return 1;}
    private static int visibility(CommandSourceStack source){source.sendSuccess(()->Component.literal(VdfRunRenderClient.visibility().describe()),false);return 1;}
    private static int shoot(CommandSourceStack command,boolean explosion,double speed){return shoot(command,explosion,speed,false,0);}
    private static int shoot(CommandSourceStack command,boolean explosion,double speed,boolean curved,double height){
        var mc=net.minecraft.client.Minecraft.getInstance();if(mc.player==null){command.sendFailure(Component.literal("Cần vào world để thử đạn VFX"));return 0;}
        try {
            var source=dev.vdfrunrender.api.VfxPlayback.pointOnEntity(mc.player,dev.vdfrunrender.api.AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY).position(1);
            if(source==null)throw new IllegalArgumentException("Không tìm thấy vị trí tay");
            var target=mc.player.pick(24,1,false).getLocation();
            var id=net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/projectile_"+(curved?"arc_":"")+(explosion?"explosion":"sparks"));
            double length,seconds;
            if(curved){
                var request=new dev.vdfrunrender.api.ArcProjectileRequest(id,source,target,speed,height);
                dev.vdfrunrender.api.VfxPlayback.playArcProjectile(request);length=request.pathLength();seconds=request.travelSeconds();
            }else{
                var request=new dev.vdfrunrender.api.ProjectileRequest(id,source,target,speed);
                dev.vdfrunrender.api.VfxPlayback.playProjectile(request);length=request.distance();seconds=request.travelSeconds();
            }
            command.sendSuccess(()->Component.literal(String.format(java.util.Locale.ROOT,"Đạn VFX: đường bay %.2f block, %.1f block/giây, đến sau %.2f giây.",length,speed,seconds)),false);return 1;
        }catch(RuntimeException error){command.sendFailure(Component.literal(error.getMessage()));return 0;}
    }
    private static int shootPreset(CommandSourceStack command, String presetName, String mode) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) {
            command.sendFailure(Component.literal("Cần vào world để thử preset khí động học"));
            return 0;
        }
        try {
            boolean isCross = !"forward".equalsIgnoreCase(mode);
            VdfPlaybackBrowserController.INSTANCE.setTrajectoryMode(isCross ? VdfPlaybackBrowserController.TrajectoryMode.FLYBY_CROSS : VdfPlaybackBrowserController.TrajectoryMode.FORWARD);
            boolean ok = VdfPlaybackBrowserController.INSTANCE.playPreset(presetName);
            if (!ok) {
                command.sendFailure(Component.literal(VdfPlaybackBrowserController.INSTANCE.getPlaybackError()));
                return 0;
            }
            String modeDesc = isCross ? "bay ngang qua tầm mắt (Flyby / Cross view)" : "bắn thẳng về hướng nhìn (Forward view)";
            command.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                    "Phát đạn khí động học [%s] - %s thành công.", presetName, modeDesc)), false);
            return 1;
        } catch (RuntimeException error) {
            command.sendFailure(Component.literal(error.getMessage()));
            return 0;
        }
    }
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> arcCommand(String name,boolean explosion){
        return Commands.literal(name).executes(c->shoot(c.getSource(),explosion,8,true,3))
            .then(Commands.argument("speed",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(.1,256))
                .executes(c->shoot(c.getSource(),explosion,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"),true,3))
                .then(Commands.argument("height",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0,64))
                    .executes(c->shoot(c.getSource(),explosion,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"),true,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"height")))));
    }
    private static int moving(CommandSourceStack command,String kind,String styleName,double speed,double amount,int count){
        var mc=net.minecraft.client.Minecraft.getInstance();if(mc.player==null){command.sendFailure(Component.literal("Cần vào world để thử chuyển động"));return 0;}
        try {
            var source=dev.vdfrunrender.api.VfxPlayback.pointOnEntity(mc.player,dev.vdfrunrender.api.AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY).position(1);
            if(source==null)throw new IllegalArgumentException("Không tìm thấy vị trí tay");
            var target=mc.player.pick(24,1,false).getLocation();
            dev.vdfrunrender.api.FlightMotion motion=switch(kind){
                case "straight"->dev.vdfrunrender.api.FlightMotion.straight();case "arc"->dev.vdfrunrender.api.FlightMotion.arc(amount);
                case "helix"->dev.vdfrunrender.api.FlightMotion.helix(amount,count);case "spiral"->dev.vdfrunrender.api.FlightMotion.spiral(amount,count);
                case "zigzag"->dev.vdfrunrender.api.FlightMotion.zigzag(amount,count);case "smooth"->dev.vdfrunrender.api.FlightMotion.smoothZigzag(amount,count);
                default->throw new IllegalArgumentException("Unknown motion: "+kind);
            };
            var style=net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/"+(styleName.equals("sparks")||styleName.equals("explosion")?"projectile_"+styleName:styleName.equals("orb")?"orb_core":styleName));
            dev.vdfrunrender.api.VfxPlayback.playMoving(new dev.vdfrunrender.api.MovingEffectRequest(style,source,target,speed,motion));
            command.sendSuccess(()->Component.literal("VFX "+kind+": "+speed+" block/giây, đích chốt lúc phát."),false);return 1;
        }catch(RuntimeException error){command.sendFailure(Component.literal(error.getMessage()));return 0;}
    }
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> motionCommand(String kind){
        boolean zig=kind.equals("zigzag")||kind.equals("smooth");double amount=kind.equals("arc")?3:zig?.8:.75;int count=zig?7:3;
        var node=Commands.literal(kind).executes(c->moving(c.getSource(),kind,"sparks",8,amount,count));
        node.then(motionOptions("sparks",kind,"sparks",amount,count));node.then(motionOptions("explosion",kind,"explosion",amount,count));node.then(motionOptions("orb",kind,"orb",amount,count));node.then(motionOptions("orb_aura",kind,"orb_aura",amount,count));node.then(motionOptions("orb_energy",kind,"orb_energy",amount,count));return node;
    }
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> motionOptions(String name,String kind,String styleName,double amount,int count){
        var node=Commands.literal(name).executes(c->moving(c.getSource(),kind,styleName,8,amount,count));
        var speed=Commands.argument("speed",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(.1,256)).executes(c->moving(c.getSource(),kind,styleName,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"),amount,count));
        if(!kind.equals("straight")){
            var size=Commands.argument("amount",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0,64)).executes(c->moving(c.getSource(),kind,styleName,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"),com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"amount"),count));
            if(!kind.equals("arc"))size.then(Commands.argument("count",com.mojang.brigadier.arguments.IntegerArgumentType.integer(1,(kind.equals("helix")||kind.equals("spiral"))?16:32)).executes(c->moving(c.getSource(),kind,styleName,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"),com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"amount"),com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"count"))));
            speed.then(size);
        }
        return node.then(speed);
    }
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher){dispatcher.register(Commands.literal("vdf")
        .then(Commands.literal("play").then(Commands.argument("effect",ResourceLocationArgument.id()).suggests((c,b)->SharedSuggestionProvider.suggest(VdfPlaybackBrowserController.INSTANCE.listAvailableEffects().stream().map(Object::toString).toList(),b)).executes(c->{var id=ResourceLocationArgument.getId(c,"effect");boolean ok=VdfPlaybackBrowserController.INSTANCE.play(id);if(!ok)c.getSource().sendFailure(Component.literal(VdfPlaybackBrowserController.INSTANCE.getPlaybackError()));return ok?1:0;})))
        .then(Commands.literal("beam").then(Commands.literal("hand").executes(c->{
            var mc=net.minecraft.client.Minecraft.getInstance();if(mc.player==null){c.getSource().sendFailure(Component.literal("Cần vào world để thử beam"));return 0;}
            try {
                var target=mc.player.pick(16,1,false).getLocation();
                var source=dev.vdfrunrender.api.VfxPlayback.pointOnEntity(mc.player,dev.vdfrunrender.api.AttachmentPoint.RIGHT_HAND,VdfAttachmentTransform.IDENTITY);
                dev.vdfrunrender.api.VfxPlayback.playBetween(new dev.vdfrunrender.api.BeamRequest(net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/beam_points_fixed"),source,dev.vdfrunrender.api.BeamRequest.fixed(target)));
                c.getSource().sendSuccess(()->Component.literal("Beam từ tay phải tới điểm đã chọn: 12 giây. Dùng F5 và di chuyển để thử."),false);return 1;
            }catch(RuntimeException error){c.getSource().sendFailure(Component.literal(error.getMessage()));return 0;}
        })))
        .then(Commands.literal("orb").then(Commands.literal("hand").executes(c->{
            var mc=net.minecraft.client.Minecraft.getInstance();if(mc.player==null){c.getSource().sendFailure(Component.literal("Cần vào world để thử quả cầu"));return 0;}
            try {
                dev.vdfrunrender.api.VfxPlayback.playAttached(net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/orb_aura"),mc.player,VdfAttachmentTransform.IDENTITY,dev.vdfrunrender.api.AttachmentPoint.RIGHT_HAND,dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL,dev.vdfrunrender.api.ParticleAttachmentMode.STAY_IN_WORLD);
                c.getSource().sendSuccess(()->Component.literal("Quả cầu ở tay phải: khí đã phát lưu lại trong world, 12 giây. F5 để xem."),false);return 1;
            }catch(RuntimeException error){c.getSource().sendFailure(Component.literal(error.getMessage()));return 0;}
        })))
        .then(Commands.literal("energy").executes(c->{
            var mc=net.minecraft.client.Minecraft.getInstance();if(mc.player==null){c.getSource().sendFailure(Component.literal("Cần vào world để thử quả cầu"));return 0;}
            try{dev.vdfrunrender.api.VfxPlayback.playAttached(net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/orb_energy"),mc.player,VdfAttachmentTransform.IDENTITY,dev.vdfrunrender.api.AttachmentPoint.RIGHT_HAND,dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL,dev.vdfrunrender.api.ParticleAttachmentMode.STAY_IN_WORLD);return 1;}
            catch(RuntimeException error){c.getSource().sendFailure(Component.literal(error.getMessage()));return 0;}
        }))
        .then(Commands.literal("shoot").executes(c->shoot(c.getSource(),false,8))
            .then(Commands.literal("sparks").executes(c->shoot(c.getSource(),false,8))
                .then(Commands.argument("speed",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(.1,256)).executes(c->shoot(c.getSource(),false,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed")))))
            .then(Commands.literal("explosion").executes(c->shoot(c.getSource(),true,8))
                .then(Commands.argument("speed",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(.1,256)).executes(c->shoot(c.getSource(),true,com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"speed"))))))
        .then(Commands.literal("arc").executes(c->shoot(c.getSource(),false,8,true,3))
            .then(arcCommand("sparks",false)).then(arcCommand("explosion",true)))
        .then(Commands.literal("preset")
            .then(Commands.literal("sphere")
                .executes(c -> shootPreset(c.getSource(), "sphere", "cross"))
                .then(Commands.literal("cross").executes(c -> shootPreset(c.getSource(), "sphere", "cross")))
                .then(Commands.literal("forward").executes(c -> shootPreset(c.getSource(), "sphere", "forward"))))
            .then(Commands.literal("meteor")
                .executes(c -> shootPreset(c.getSource(), "meteor", "cross"))
                .then(Commands.literal("cross").executes(c -> shootPreset(c.getSource(), "meteor", "cross")))
                .then(Commands.literal("forward").executes(c -> shootPreset(c.getSource(), "meteor", "forward"))))
            .then(Commands.literal("subtle")
                .executes(c -> shootPreset(c.getSource(), "subtle", "cross"))
                .then(Commands.literal("cross").executes(c -> shootPreset(c.getSource(), "subtle", "cross")))
                .then(Commands.literal("forward").executes(c -> shootPreset(c.getSource(), "subtle", "forward"))))
            .then(Commands.literal("kinetic")
                .executes(c -> shootPreset(c.getSource(), "kinetic", "cross"))
                .then(Commands.literal("cross").executes(c -> shootPreset(c.getSource(), "kinetic", "cross")))
                .then(Commands.literal("forward").executes(c -> shootPreset(c.getSource(), "kinetic", "forward"))))
            .then(Commands.literal("anime")
                .executes(c -> shootPreset(c.getSource(), "anime", "cross"))
                .then(Commands.literal("cross").executes(c -> shootPreset(c.getSource(), "anime", "cross")))
                .then(Commands.literal("forward").executes(c -> shootPreset(c.getSource(), "anime", "forward")))))
        .then(Commands.literal("move").then(motionCommand("straight")).then(motionCommand("arc")).then(motionCommand("helix")).then(motionCommand("spiral")).then(motionCommand("zigzag")).then(motionCommand("smooth")))
        .then(Commands.literal("stopall").executes(c->{VdfPlaybackBrowserController.INSTANCE.stopAll();return 1;}))
        .then(Commands.literal("culling").executes(c->visibility(c.getSource()))
            .then(Commands.literal("on").executes(c->{VdfRunRenderClient.visibility().setEnabled(true);return visibility(c.getSource());}))
            .then(Commands.literal("off").executes(c->{VdfRunRenderClient.visibility().setEnabled(false);return visibility(c.getSource());}))
            .then(Commands.literal("distance").then(Commands.argument("blocks",com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(16,4096)).executes(c->{VdfRunRenderClient.visibility().setDistance(com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c,"blocks"));return visibility(c.getSource());}))))
        .then(Commands.literal("panel").executes(c->{net.minecraft.client.Minecraft.getInstance().setScreen(new VdfEffectBrowserScreen());return 1;}))
        .then(Commands.literal("profile").executes(c->profile(c.getSource()))
            .then(Commands.literal("on").executes(c->{VdfRunRenderClient.profiler().setEnabled(true);return profile(c.getSource());}))
            .then(Commands.literal("off").executes(c->{VdfRunRenderClient.profiler().setEnabled(false);return profile(c.getSource());}))
            .then(Commands.literal("reset").executes(c->{VdfRunRenderClient.profiler().reset();return profile(c.getSource());})))
        .then(Commands.literal("quality").executes(c->quality(c.getSource()))
            .then(Commands.literal("on").executes(c->{VdfRunRenderClient.quality().setEnabled(true);return quality(c.getSource());}))
            .then(Commands.literal("off").executes(c->{VdfRunRenderClient.quality().setEnabled(false);return quality(c.getSource());}))
            .then(Commands.literal("budget").then(Commands.argument("vertices",com.mojang.brigadier.arguments.LongArgumentType.longArg(4096,8000000))
                .then(Commands.argument("transparent",com.mojang.brigadier.arguments.LongArgumentType.longArg(4096,8000000)).executes(c->{try{VdfRunRenderClient.quality().budgets(com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"vertices"),com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"transparent"));return quality(c.getSource());}catch(IllegalArgumentException invalid){c.getSource().sendFailure(Component.literal(invalid.getMessage()));return 0;}})))))
        .then(Commands.literal("diagnostics").executes(c->{var m=VdfRuntimeManager.INSTANCE;c.getSource().sendSuccess(()->Component.literal("RunRender Next: effects="+m.activeCount()+", ticks="+m.tickCount()+", failures="+m.failureCount()+" "+m.lastFailure()),false);return 1;}))
    );}
}
