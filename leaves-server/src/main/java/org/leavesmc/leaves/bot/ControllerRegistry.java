package org.leavesmc.leaves.bot;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Shared decoupled bridge connecting {@link ActionPack}, the GCA-ported GUI
 * ({@code org.leavesmc.leaves.bot.gui}) and the GCA-ported {@code /bot controller}
 * storage ({@code org.leavesmc.leaves.bot.storage}).
 */
public final class ControllerRegistry {

    public record ControllerSlot(int slot, String desc, String command) {
        public void execute(ServerPlayer targetPlayer) {
            execute(targetPlayer, null);
        }

        public void execute(ServerPlayer targetPlayer, @Nullable ServerPlayer executor) {
            MinecraftServer server = targetPlayer.level().getServer();
            String name = targetPlayer.getGameProfile().name();
            String fullCommand = "player " + name + " " + this.command;
            CommandSourceStack source = executor != null
                ? executor.createCommandSourceStack()
                : server.createCommandSourceStack();
            server.getCommands().performPrefixedCommand(source, fullCommand);
        }
    }

    private static volatile Function<ServerPlayer, Map<Integer, ControllerSlot>> slotProvider = player -> Map.of();
    private static volatile BiConsumer<ServerPlayer, ActionPack.ActionType> actionStartListener = (player, type) -> {};

    private ControllerRegistry() {
    }

    public static void setSlotProvider(Function<ServerPlayer, Map<Integer, ControllerSlot>> provider) {
        slotProvider = provider != null ? provider : (player -> Map.of());
    }

    public static Map<Integer, ControllerSlot> getControllers(ServerPlayer player) {
        return slotProvider.apply(player);
    }

    public static void setActionStartListener(BiConsumer<ServerPlayer, ActionPack.ActionType> listener) {
        actionStartListener = listener != null ? listener : ((player, type) -> {});
    }

    public static void notifyActionStart(ServerPlayer player, ActionPack.ActionType type) {
        actionStartListener.accept(player, type);
    }
}
