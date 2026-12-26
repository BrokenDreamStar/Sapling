// Ported from fabric-carpet @9c1bec181eebae1cd8fbab3e1872bb6cd8139071 (MIT)
// https://github.com/gnembon/fabric-carpet/blob/26.1/src/main/java/carpet/commands/ProfileCommand.java
package org.leavesmc.leaves.profiler;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class ProfileCommand {

    private ProfileCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext commandBuildContext) {
        LiteralArgumentBuilder<CommandSourceStack> literalargumentbuilder = literal("profile")
            .requires(ProfilePermissions::canUse)
            .executes(c -> healthReport(c.getSource(), 100))
            .then(literal("health")
                .executes(c -> healthReport(c.getSource(), 100))
                .then(argument("ticks", integer(20, 24000))
                    .executes(c -> healthReport(c.getSource(), getInteger(c, "ticks")))))
            .then(literal("entities")
                .executes(c -> healthEntities(c.getSource(), 100))
                .then(argument("ticks", integer(20, 24000))
                    .executes(c -> healthEntities(c.getSource(), getInteger(c, "ticks")))));
        dispatcher.register(literalargumentbuilder);
    }

    public static int healthReport(CommandSourceStack source, int ticks) {
        CarpetProfiler.prepare_tick_report(source, ticks);
        return 1;
    }

    public static int healthEntities(CommandSourceStack source, int ticks) {
        CarpetProfiler.prepare_entity_report(source, ticks);
        return 1;
    }
}
