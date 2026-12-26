package org.leavesmc.leaves.event.bot;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * Called when a non-owner, non-admin player attempts to access or operate a fake player
 * (either an online fake player or an offline saved bot entry).
 * <p>
 * Territory, claim, team, or database-backed bot-sharing plugins may listen to this event and set
 * {@link #setResult(Result)}:
 * <ul>
 *   <li>{@link Result#ALLOW}: explicitly grant access (e.g. creator shared this bot with the operator).</li>
 *   <li>{@link Result#DENY}: explicitly deny access (overrides {@code restrict-to-creator: false}).</li>
 *   <li>{@link Result#DEFAULT}: defer to Sapling's core {@code settings.fakeplayer.restrict-to-creator} rule.</li>
 * </ul>
 */
public class FakePlayerAccessCheckEvent extends Event {

    private static final HandlerList HANDLER_LIST = new HandlerList();

    private final @NotNull Player operator;
    private final @NotNull String botName;
    private final @Nullable UUID botUuid;
    private final @Nullable UUID creatorUuid;
    private final @Nullable String creatorName;
    private final @Nullable Location botLocation;
    private final @Nullable Player fakePlayer;
    private final @NotNull AccessAction action;
    private @NotNull Result result = Result.DEFAULT;

    public FakePlayerAccessCheckEvent(
        @NotNull Player operator,
        @NotNull String botName,
        @Nullable UUID botUuid,
        @Nullable UUID creatorUuid,
        @Nullable String creatorName,
        @Nullable Location botLocation,
        @Nullable Player fakePlayer,
        @NotNull AccessAction action
    ) {
        this.operator = Objects.requireNonNull(operator, "operator");
        this.botName = Objects.requireNonNull(botName, "botName");
        this.botUuid = botUuid;
        this.creatorUuid = creatorUuid;
        this.creatorName = creatorName;
        this.botLocation = botLocation != null ? botLocation.clone() : null;
        this.fakePlayer = fakePlayer;
        this.action = Objects.requireNonNull(action, "action");
    }

    /**
     * Gets the real player attempting the operation.
     */
    public @NotNull Player getOperator() {
        return this.operator;
    }

    /**
     * Gets the target fake player's name.
     */
    public @NotNull String getBotName() {
        return this.botName;
    }

    /**
     * Gets the target fake player's UUID when known (always non-null for online fake players).
     */
    public @Nullable UUID getBotUuid() {
        return this.botUuid;
    }

    /**
     * Gets the UUID of the player who originally created this fake player, or {@code null}
     * for console/system-created or legacy unowned bots.
     */
    public @Nullable UUID getCreatorUuid() {
        return this.creatorUuid;
    }

    /**
     * Gets the last recorded username of the player who created this fake player, if known.
     */
    public @Nullable String getCreatorName() {
        return this.creatorName;
    }

    /**
     * Gets a copy of the fake player's current location (if online) or saved location
     * (if offline and its target world is currently loaded), or {@code null} if unavailable.
     */
    public @Nullable Location getBotLocation() {
        return this.botLocation != null ? this.botLocation.clone() : null;
    }

    /**
     * Gets the online Bukkit {@link Player} instance representing the fake player,
     * or {@code null} when checking an offline saved bot entry.
     */
    public @Nullable Player getFakePlayer() {
        return this.fakePlayer;
    }

    /**
     * Returns whether the target fake player is currently online.
     */
    public boolean isOnline() {
        return this.fakePlayer != null;
    }

    /**
     * Gets the category of operation being requested.
     */
    public @NotNull AccessAction getAction() {
        return this.action;
    }

    /**
     * Gets the access decision result ({@link Result#DEFAULT} by default).
     */
    public @NotNull Result getResult() {
        return this.result;
    }

    /**
     * Sets the access decision result.
     */
    public void setResult(@NotNull Result result) {
        this.result = Objects.requireNonNull(result, "result");
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLER_LIST;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLER_LIST;
    }

    public enum AccessAction {
        /**
         * Controlling fake-player actions, loading/spawning a saved bot, or disconnecting/killing it.
         */
        CONTROL,
        /**
         * Opening or interacting with the fake player's inventory or ender chest GUI slots.
         */
        INVENTORY,
        /**
         * Modifying or deleting saved bot entries, startup macros, per-bot controllers, or sharing settings.
         */
        MANAGE
    }
}
