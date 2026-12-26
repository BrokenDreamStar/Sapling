package org.leavesmc.leaves.bot;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Minimal read-only service exposed by Sapling so external plugins (such as database-backed
 * bot-sharing, claim, or team plugins) can inspect fake-player identity and creator ownership
 * alongside {@link org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent}.
 */
public interface FakePlayerService {

    /**
     * Obtains the active {@link FakePlayerService} instance, or {@code null} if not yet initialized.
     */
    static @Nullable FakePlayerService get() {
        return FakePlayerServiceProvider.instance();
    }

    @ApiStatus.Internal
    static void setInstance(@Nullable FakePlayerService service) {
        FakePlayerServiceProvider.setInstance(service);
    }

    /**
     * Returns whether the given online {@link Player} is a Sapling fake player.
     */
    boolean isFakePlayer(@NotNull Player player);

    /**
     * Gets the UUID of the player who created the given online fake player, or {@code null}
     * if {@code player} is not a fake player or was created by console/system.
     */
    @Nullable UUID getCreatorUniqueId(@NotNull Player player);

    /**
     * Gets the last recorded username of the player who created the given online fake player,
     * or {@code null} if unavailable.
     */
    @Nullable String getCreatorName(@NotNull Player player);

    /**
     * Gets the UUID of the player currently responsible for summoning or controlling the given
     * online fake player (for example, a teammate or public-bot user who spawned or last issued
     * an action to this fake player), falling back to {@link #getCreatorUniqueId(Player)}.
     */
    default @Nullable UUID getControllerUniqueId(@NotNull Player player) {
        return getCreatorUniqueId(player);
    }

    /**
     * Gets the last recorded username of the player currently responsible for summoning or
     * controlling the given online fake player, falling back to {@link #getCreatorName(Player)}.
     */
    default @Nullable String getControllerName(@NotNull Player player) {
        return getCreatorName(player);
    }

    /**
     * Returns whether a saved fake-player archive with the given name exists in {@code /bot} storage.
     */
    boolean isSavedBot(@NotNull String botName);

    /**
     * Gets the creator UUID recorded on a saved {@code /bot} archive entry, or {@code null}
     * if the archive does not exist or has no recorded player creator.
     */
    @Nullable UUID getSavedBotCreatorUniqueId(@NotNull String botName);

    /**
     * Returns whether an offline fake player's {@code playerdata/<uuid>.dat} currently carries
     * items and therefore holds a persisted creator lock (even if not saved via {@code /bot save}).
     */
    default boolean isPersistedLockedBot(@NotNull String botName) {
        return false;
    }

    /**
     * Gets the creator UUID recorded in {@code playerdata/<uuid>.dat} for an offline item-locked
     * fake player, or {@code null} if the fake player is unlocked, system-owned, or has no data.
     */
    default @Nullable UUID getPersistedBotCreatorUniqueId(@NotNull String botName) {
        return null;
    }

    /**
     * Gets the creator username recorded in {@code playerdata/<uuid>.dat} for an offline item-locked
     * fake player, or {@code null} if unavailable.
     */
    default @Nullable String getPersistedBotCreatorName(@NotNull String botName) {
        return null;
    }

    /**
     * Cleanly disconnects and removes an online Sapling fake player (clearing resident auto-respawn
     * tracking), since fake players deliberately ignore standard client {@code kick()} packets.
     *
     * @return {@code true} if {@code player} was an online fake player and removal was scheduled
     */
    default boolean disconnectFakePlayer(@NotNull Player player) {
        return false;
    }
}
