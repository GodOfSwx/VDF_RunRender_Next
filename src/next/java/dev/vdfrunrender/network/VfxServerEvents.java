package dev.vdfrunrender.network;

import dev.vdfrunrender.api.ServerVfxPlayback;
import dev.vdfrunrender.gameplay.runtime.ChargedOrbRuntime;
import dev.vdfrunrender.gameplay.runtime.GravityOrbRuntime;
import dev.vdfrunrender.gameplay.runtime.GameplaySessions;
import dev.vdfrunrender.gameplay.runtime.LaserRuntime;
import dev.vdfrunrender.gameplay.runtime.ProjectileRuntime;
import dev.vdfrunrender.gameplay.runtime.SkillCommand;
import dev.vdfrunrender.gameplay.runtime.SweepRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ExplosionKnockbackEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid="vdfrunrender")
public final class VfxServerEvents{
    @SubscribeEvent public static void tick(ServerTickEvent.Post e){ServerVfxPlayback.tick(e.getServer());SweepRuntime.tick(e.getServer());ProjectileRuntime.tick(e.getServer());LaserRuntime.tick(e.getServer());ChargedOrbRuntime.tick(e.getServer());GravityOrbRuntime.tick(e.getServer());}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){ServerVfxPlayback.serverStopped(e.getServer());GameplaySessions.serverStopped(e.getServer());SweepRuntime.serverStopped(e.getServer());ProjectileRuntime.serverStopped(e.getServer());LaserRuntime.serverStopped(e.getServer());ChargedOrbRuntime.serverStopped(e.getServer());GravityOrbRuntime.serverStopped(e.getServer());}
    @SubscribeEvent public static void commands(RegisterCommandsEvent e){VfxServerCommand.register(e.getDispatcher());SkillCommand.register(e.getDispatcher());}
    // A held charge, scheduled contact or live laser never survives logout, death, respawn or a
    // dimension change. A projectile already in flight is intentionally not cleared.
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof net.minecraft.server.level.ServerPlayer p){SweepRuntime.clearTransient(p);LaserRuntime.clearTransient(p);ChargedOrbRuntime.clearTransient(p);}}
    @SubscribeEvent public static void death(LivingDeathEvent e){if(e.getEntity() instanceof net.minecraft.server.level.ServerPlayer p){SweepRuntime.clearTransient(p);LaserRuntime.clearTransient(p);ChargedOrbRuntime.clearTransient(p);}}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof net.minecraft.server.level.ServerPlayer p){SweepRuntime.clearTransient(p);LaserRuntime.clearTransient(p);ChargedOrbRuntime.clearTransient(p);}}
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e){if(e.getEntity() instanceof net.minecraft.server.level.ServerPlayer p){SweepRuntime.clearTransient(p);LaserRuntime.clearTransient(p);ChargedOrbRuntime.clearTransient(p);}}
    // Level unload is the "world loss" case with no player event: a live beam's stored level is
    // stale, so drop every held charge and beam for that server.
    @SubscribeEvent public static void levelUnload(LevelEvent.Unload e){if(e.getLevel() instanceof net.minecraft.server.level.ServerLevel level){LaserRuntime.clearTransient(level.getServer());ChargedOrbRuntime.clearTransient(level.getServer());}}
    // Selected K interruption policy: one damage event reporting >= 4.0 actual health lost interrupts
    // a held charge. Separate smaller hits are never aggregated. A launched orb is not recalled.
    @SubscribeEvent public static void orbDamage(LivingDamageEvent.Post e){
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        if(e.getNewDamage()<ChargedOrbRuntime.INTERRUPT_DAMAGE_THRESHOLD)return;
        ChargedOrbRuntime.interrupt(p);
    }
    // Selected K interruption policy: a nonzero explosion knockback on the player interrupts a held
    // charge. LOWEST runs after earlier handlers may have zeroed the vector, so a zeroed knockback
    // is correctly not an interruption.
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void orbKnockback(ExplosionKnockbackEvent e){
        if(!(e.getAffectedEntity() instanceof ServerPlayer p))return;
        Vec3 velocity=e.getKnockbackVelocity();
        if(velocity==null||velocity.lengthSqr()<=0.0)return;
        ChargedOrbRuntime.interrupt(p);
    }
}
