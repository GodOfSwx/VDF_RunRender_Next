package dev.vdfrunrender.gameplay.runtime;

import com.mojang.brigadier.CommandDispatcher;
import dev.vdfrunrender.gameplay.GameplayEngine;
import dev.vdfrunrender.gameplay.StrikeSpec;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Single manual operator command for the prototype skill. */
public final class SkillCommand {
    private SkillCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("vdfskill").requires(source -> source.hasPermission(2))
                .then(Commands.literal("strike").executes(context -> strike(context.getSource()))));
    }

    private static int strike(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("VDF Strike: cần người chơi thực hiện lệnh."));
            return 0;
        }
        GameplayEngine.Result result = GameplaySessions.engine(source.getServer())
                .cast(player.getUUID(), GameplaySessions.now(source.getServer()), () -> StrikeAdapter.execute(player, StrikeSpec.DEFAULT));
        source.sendSuccess(() -> Component.literal(describe(result)), false);
        return result.accepted() ? 1 : 0;
    }

    private static String describe(GameplayEngine.Result result) {
        return switch (result.outcome()) {
            case COOLDOWN -> "VDF Strike: cooldown, còn " + result.remainingCooldownTicks() + " tick.";
            case MISS -> "VDF Strike: miss, không trúng mục tiêu.";
            case BLOCKED -> "VDF Strike: blocked, trúng vật cản.";
            case DAMAGE_REJECTED -> "VDF Strike: damage rejected, mục tiêu không nhận sát thương.";
            case DAMAGE_APPLIED -> "VDF Strike: accepted, Minecraft đã chấp nhận sát thương (không phải lượng HP thực tế bị mất).";
        };
    }
}
