package org.leavesmc.leaves.bot;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event.Result;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.storage.BotCommand;
import org.leavesmc.leaves.bot.storage.FakePlayerResidentManager;
import org.leavesmc.leaves.bot.storage.SavedBotEntry;
import org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent;
import org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent.AccessAction;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Unified fake-player ownership and plugin-extensible access evaluator.
 * <p>
 * Core rule:
 * <ol>
 *   <li>Non-player command sources (console / RCON / internal startup macros) are always allowed.</li>
 *   <li>The creator of the fake player (or self for {@code shadow}) is always allowed.</li>
 *   <li>Operators and holders of {@code sapling.bot.*.others} / {@code sapling.bot.admin} bypass
 *       creator restrictions (unless explicitly negated in LuckPerms).</li>
 *   <li>When any plugin listens to {@link FakePlayerAccessCheckEvent}, {@link Result#ALLOW} grants
 *       access and {@link Result#DENY} denies access (allowing database-backed sharing, claim, or
 *       team plugins to implement custom policies).</li>
 *   <li>Otherwise ({@link Result#DEFAULT}), access is denied when
 *       {@code settings.fakeplayer.restrict-to-creator} is {@code true}, and allowed when {@code false}
 *       (unless explicitly negated via {@code sapling.bot.*.others = false}).</li>
 * </ol>
 */
public final class FakePlayerAccess {

    private static final FakePlayerService SERVICE_IMPL = new FakePlayerServiceImpl();

    static {
        FakePlayerService.setInstance(SERVICE_IMPL);
    }

    private FakePlayerAccess() {
    }

    public static void registerService() {
        FakePlayerService.setInstance(SERVICE_IMPL);
    }

    // --- Online FakePlayer checks (CommandSourceStack) ---

    public static boolean canControl(CommandSourceStack source, FakePlayer target) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateOnline(
            operator,
            target,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.ACTION_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canKill(CommandSourceStack source, FakePlayer target) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateOnline(
            operator,
            target,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.KILL_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canDropItems(CommandSourceStack source, FakePlayer target) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateOnline(
            operator,
            target,
            AccessAction.INVENTORY,
            () -> {
                Boolean inv = PlayerPermissions.explicitOthers(source, PlayerPermissions.INVENTORY_OTHERS);
                return inv != null ? inv : PlayerPermissions.explicitOthers(source, PlayerPermissions.ACTION_OTHERS);
            },
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canManage(CommandSourceStack source, FakePlayer target) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateOnline(
            operator,
            target,
            AccessAction.MANAGE,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.MANAGE_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    // --- Online FakePlayer checks (ServerPlayer viewer for GUI) ---

    public static boolean canControl(ServerPlayer operator, FakePlayer target) {
        return evaluateOnline(
            operator,
            target,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(operator, PlayerPermissions.ACTION_OTHERS),
            () -> PlayerPermissions.isOp(operator)
        );
    }

    public static boolean canKill(ServerPlayer operator, FakePlayer target) {
        return evaluateOnline(
            operator,
            target,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(operator, PlayerPermissions.KILL_OTHERS),
            () -> PlayerPermissions.isOp(operator)
        );
    }

    public static boolean canAccessInventory(ServerPlayer operator, FakePlayer target) {
        return evaluateOnline(
            operator,
            target,
            AccessAction.INVENTORY,
            () -> PlayerPermissions.explicitOthers(operator, PlayerPermissions.INVENTORY_OTHERS),
            () -> PlayerPermissions.isOp(operator)
        );
    }

    // --- Offline / Stored SavedBotEntry checks ---

    public static boolean canControl(CommandSourceStack source, MinecraftServer server, SavedBotEntry entry) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateSaved(
            operator,
            server,
            entry,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.ACTION_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canManage(CommandSourceStack source, MinecraftServer server, SavedBotEntry entry) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluateSaved(
            operator,
            server,
            entry,
            AccessAction.MANAGE,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.MANAGE_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canControlOffline(
        CommandSourceStack source,
        MinecraftServer server,
        String botName,
        UUID botUuid,
        FakePlayerDataPersistence.PersistedState persistedState
    ) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluate(
            operator.getUUID(),
            operator::getBukkitEntity,
            botName,
            botUuid,
            persistedState.creatorUuid(),
            persistedState.creatorName(),
            () -> persistedState.resolveLocation(server),
            null,
            AccessAction.CONTROL,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.ACTION_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    public static boolean canManageOffline(
        CommandSourceStack source,
        MinecraftServer server,
        String botName,
        @Nullable UUID botUuid,
        FakePlayerDataPersistence.PersistedState persistedState
    ) {
        ServerPlayer operator = source.getPlayer();
        if (operator == null) {
            return true;
        }
        return evaluate(
            operator.getUUID(),
            operator::getBukkitEntity,
            botName,
            botUuid,
            persistedState.creatorUuid(),
            persistedState.creatorName(),
            () -> persistedState.resolveLocation(server),
            null,
            AccessAction.MANAGE,
            () -> PlayerPermissions.explicitOthers(source, PlayerPermissions.MANAGE_OTHERS),
            () -> PlayerPermissions.isOp(source)
        );
    }

    // --- Core evaluation ---

    private static boolean evaluateOnline(
        ServerPlayer operator,
        FakePlayer target,
        AccessAction action,
        Supplier<@Nullable Boolean> explicitOthersPerm,
        BooleanSupplier opCheck
    ) {
        MinecraftServer server = target.level().getServer();
        String botName = target.getGameProfile().name();
        SavedBotEntry saved = BotCommand.getSavedBot(server, botName);

        UUID creatorUuid = target.creatorUuid != null
            ? target.creatorUuid
            : (saved != null ? saved.creatorUuid().orElse(null) : null);
        String creatorName = target.creatorName != null
            ? target.creatorName
            : (saved != null ? saved.creatorName().orElse(null) : null);

        return evaluate(
            operator.getUUID(),
            operator::getBukkitEntity,
            botName,
            target.getUUID(),
            creatorUuid,
            creatorName,
            () -> target.getBukkitEntity().getLocation(),
            target.getBukkitEntity(),
            action,
            explicitOthersPerm,
            opCheck
        );
    }

    private static boolean evaluateSaved(
        ServerPlayer operator,
        MinecraftServer server,
        SavedBotEntry entry,
        AccessAction action,
        Supplier<@Nullable Boolean> explicitOthersPerm,
        BooleanSupplier opCheck
    ) {
        ServerPlayer onlinePlayer = server.getPlayerList().getPlayerByName(entry.name());
        if (onlinePlayer instanceof FakePlayer onlineFake) {
            return evaluateOnline(operator, onlineFake, action, explicitOthersPerm, opCheck);
        }

        return evaluate(
            operator.getUUID(),
            operator::getBukkitEntity,
            entry.name(),
            null,
            entry.creatorUuid().orElse(null),
            entry.creatorName().orElse(null),
            () -> resolveSavedLocation(server, entry),
            null,
            action,
            explicitOthersPerm,
            opCheck
        );
    }

    static boolean evaluate(
        UUID operatorId,
        Supplier<Player> operatorBukkitPlayer,
        String botName,
        @Nullable UUID botUuid,
        @Nullable UUID creatorUuid,
        @Nullable String creatorName,
        Supplier<@Nullable Location> locationSupplier,
        @Nullable Player onlineBukkitBot,
        AccessAction action,
        Supplier<@Nullable Boolean> explicitOthersPerm,
        BooleanSupplier opCheck
    ) {
        if ((creatorUuid != null && operatorId.equals(creatorUuid))
            || (botUuid != null && operatorId.equals(botUuid))) {
            return true;
        }

        Boolean explicitPerm = explicitOthersPerm.get();
        if (Boolean.TRUE.equals(explicitPerm) || (explicitPerm == null && opCheck.getAsBoolean())) {
            return true;
        }

        Result eventResult = fireAccessCheckEvent(
            operatorBukkitPlayer,
            botName,
            botUuid,
            creatorUuid,
            creatorName,
            locationSupplier,
            onlineBukkitBot,
            action
        );
        if (eventResult == Result.ALLOW) {
            return true;
        }
        if (eventResult == Result.DENY) {
            return false;
        }

        if (Boolean.FALSE.equals(explicitPerm)) {
            return false;
        }

        return !BotSettings.restrictToCreator();
    }

    private static Result fireAccessCheckEvent(
        Supplier<Player> operatorBukkitPlayer,
        String botName,
        @Nullable UUID botUuid,
        @Nullable UUID creatorUuid,
        @Nullable String creatorName,
        Supplier<@Nullable Location> locationSupplier,
        @Nullable Player onlineBukkitBot,
        AccessAction action
    ) {
        if (Bukkit.getServer() == null
            || FakePlayerAccessCheckEvent.getHandlerList().getRegisteredListeners().length == 0) {
            return Result.DEFAULT;
        }
        FakePlayerAccessCheckEvent event = new FakePlayerAccessCheckEvent(
            operatorBukkitPlayer.get(),
            botName,
            botUuid,
            creatorUuid,
            creatorName,
            locationSupplier.get(),
            onlineBukkitBot,
            action
        );
        Bukkit.getServer().getPluginManager().callEvent(event);
        return event.getResult();
    }

    private static @Nullable Location resolveSavedLocation(MinecraftServer server, SavedBotEntry entry) {
        ServerLevel level = server.getLevel(entry.dimension());
        if (level == null) {
            return null;
        }
        Vec3 pos = entry.pos();
        Vec2 facing = entry.facing();
        return new Location(
            level.getWorld(),
            pos != null ? pos.x : 0.0,
            pos != null ? pos.y : 0.0,
            pos != null ? pos.z : 0.0,
            facing != null ? facing.y : 0.0F,
            facing != null ? facing.x : 0.0F
        );
    }

    private static final class FakePlayerServiceImpl implements FakePlayerService {
        @Override
        public boolean isFakePlayer(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            return player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer;
        }

        @Override
        public @Nullable UUID getCreatorUniqueId(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            if (player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer fake) {
                return fake.creatorUuid;
            }
            return null;
        }

        @Override
        public @Nullable String getCreatorName(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            if (player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer fake) {
                return fake.creatorName;
            }
            return null;
        }

        @Override
        public @Nullable UUID getControllerUniqueId(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            if (player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer fake) {
                return fake.controllerUuid != null ? fake.controllerUuid : fake.creatorUuid;
            }
            return null;
        }

        @Override
        public @Nullable String getControllerName(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            if (player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer fake) {
                return fake.controllerName != null ? fake.controllerName : fake.creatorName;
            }
            return null;
        }

        @Override
        public boolean isSavedBot(@NotNull String botName) {
            Objects.requireNonNull(botName, "botName");
            MinecraftServer server = MinecraftServer.getServer();
            return server != null && BotCommand.getSavedBot(server, botName) != null;
        }

        @Override
        public @Nullable UUID getSavedBotCreatorUniqueId(@NotNull String botName) {
            Objects.requireNonNull(botName, "botName");
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) {
                return null;
            }
            SavedBotEntry entry = BotCommand.getSavedBot(server, botName);
            return entry != null ? entry.creatorUuid().orElse(null) : null;
        }

        @Override
        public boolean isPersistedLockedBot(@NotNull String botName) {
            Objects.requireNonNull(botName, "botName");
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) {
                return false;
            }
            return FakePlayerDataPersistence.inspectByNameNonBlocking(server, botName).kind()
                == FakePlayerDataPersistence.Kind.FAKE_LOCKED;
        }

        @Override
        public @Nullable UUID getPersistedBotCreatorUniqueId(@NotNull String botName) {
            Objects.requireNonNull(botName, "botName");
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) {
                return null;
            }
            FakePlayerDataPersistence.PersistedState state = FakePlayerDataPersistence.inspectByNameNonBlocking(server, botName);
            return state.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED ? state.creatorUuid() : null;
        }

        @Override
        public @Nullable String getPersistedBotCreatorName(@NotNull String botName) {
            Objects.requireNonNull(botName, "botName");
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) {
                return null;
            }
            FakePlayerDataPersistence.PersistedState state = FakePlayerDataPersistence.inspectByNameNonBlocking(server, botName);
            return state.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED ? state.creatorName() : null;
        }

        @Override
        public boolean disconnectFakePlayer(@NotNull Player player) {
            Objects.requireNonNull(player, "player");
            if (player instanceof CraftPlayer craftPlayer && craftPlayer.getHandle() instanceof FakePlayer fake) {
                FakePlayerResidentManager.onFakePlayerRemovedExplicitly(fake);
                fake.kill(Messenger.s("Killed"));
                return true;
            }
            return false;
        }
    }
}
