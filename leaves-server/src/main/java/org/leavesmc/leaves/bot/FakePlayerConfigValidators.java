package org.leavesmc.leaves.bot;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.config.api.ConfigValidator;
import org.leavesmc.leaves.config.api.impl.ConfigValidatorImpl;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Config validators and hot-reload handlers for {@link LeavesConfig.FakeplayerSettings}.
 * <p>
 * Note on {@code GlobalConfigManager}:
 * - {@code /leaves config <path> <val>} invokes {@code verify(old, value)} with non-null {@code old}
 *   and does NOT invoke {@code runAfterLoader}.
 * - {@code /leaves reload} invokes {@code verify(null, value)} BEFORE setting the field, and then
 *   invokes {@code runAfterLoader(value, true)} AFTER all fields are updated.
 * Both paths are handled idempotently below.
 */
public final class FakePlayerConfigValidators {

    private FakePlayerConfigValidators() {
    }

    private static MinecraftServer liveServer() {
        MinecraftServer server = MinecraftServer.getServer();
        return (server != null && server.getPlayerList() != null) ? server : null;
    }

    static void refreshOnlinePlayerCommandTrees() {
        if (liveServer() == null) {
            return;
        }
        for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
            player.updateCommands();
        }
    }

    public static final class EnableValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.enable = value;
                apply(value);
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            PlayerPermissions.syncRegistration();
            if (reload) {
                apply(value);
            }
        }

        private static void apply(boolean enabled) {
            PlayerPermissions.syncRegistration();
            MinecraftServer server = liveServer();
            if (server == null) {
                return;
            }
            if (!enabled) {
                BotSettings.handleDisabled(server);
            }
            refreshOnlinePlayerCommandTrees();
        }
    }

    public static final class SkipSleepValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.skipSleepCheck = value;
                apply(value);
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                apply(value);
            }
        }

        private static void apply(boolean skipSleep) {
            MinecraftServer server = liveServer();
            if (server == null) {
                return;
            }
            Set<ServerLevel> touchedLevels = new HashSet<>();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player instanceof FakePlayer fake) {
                    fake.fauxSleeping = skipSleep;
                    touchedLevels.add(fake.level());
                }
            }
            for (ServerLevel level : touchedLevels) {
                level.updateSleepingPlayerList();
            }
        }
    }

    public static final class ManualSaveAndLoadValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.manualSaveAndLoad = value;
                refreshOnlinePlayerCommandTrees();
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                refreshOnlinePlayerCommandTrees();
            }
        }
    }

    public static final class SimulationDistanceValidator extends ConfigValidatorImpl.IntConfigValidator {
        @Override
        public void verify(Integer old, Integer value) throws IllegalArgumentException {
            if ((value < 2 && value != -1) || value > 32) {
                throw new IllegalArgumentException("simulation-distance must be -1 or a number between 2 and 32, got: " + value);
            }
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.simulationDistance = value;
                BotSettings.applySimulationDistanceToAll(value);
            }
        }

        @Override
        public void runAfterLoader(Integer value, boolean reload) {
            if (reload) {
                BotSettings.applySimulationDistanceToAll(value);
            }
        }

        @Override
        public List<String> valueSuggest() {
            return List.of("-1", "2", "4", "8", "10", "12", "16", "32");
        }
    }

    public static final class LocatorBarValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.enableLocatorBar = value;
                apply(value);
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                apply(value);
            }
        }

        private static void apply(boolean enableLocatorBar) {
            MinecraftServer server = liveServer();
            if (server == null) {
                return;
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!(player instanceof FakePlayer fake)) {
                    continue;
                }
                ServerWaypointManager manager = fake.level().getWaypointManager();
                if (enableLocatorBar) {
                    if (fake.isTransmittingWaypoint()) {
                        manager.trackWaypoint(fake);
                    }
                } else {
                    manager.untrackWaypoint(fake);
                    manager.removePlayer(fake);
                }
            }
        }
    }

    public static final class RegenAmountValidator extends ConfigValidatorImpl.DoubleConfigValidator {
        @Override
        public Double loadConvert(Object value) throws IllegalArgumentException {
            if (value instanceof Number number) {
                double d = number.doubleValue();
                check(d);
                return d;
            }
            return stringConvert(String.valueOf(value));
        }

        @Override
        public Double stringConvert(String value) throws IllegalArgumentException {
            double d = super.stringConvert(value);
            check(d);
            return d;
        }

        @Override
        public void verify(Double old, Double value) throws IllegalArgumentException {
            check(value);
        }

        private static void check(Double value) {
            if (value == null || !Double.isFinite(value) || value < 0.0) {
                throw new IllegalArgumentException("regen-amount must be a finite number >= 0.0");
            }
        }
    }

    public static final class EnderChestValidator implements ConfigValidator<String> {
        public static final List<String> VALUES = List.of("false", "true", "ender_chest");

        private static String parse(Object value) {
            String raw = (value instanceof Boolean b ? b.toString() : String.valueOf(value)).toLowerCase(Locale.ROOT);
            if (!VALUES.contains(raw)) {
                throw new IllegalArgumentException("invalid open-fakeplayer-ender-chest value: " + raw
                    + " (expected one of " + VALUES + ")");
            }
            return raw;
        }

        @Override
        public String stringConvert(String value) throws IllegalArgumentException {
            return parse(value);
        }

        @Override
        public String loadConvert(Object value) throws IllegalArgumentException {
            return parse(value);
        }

        @Override
        public List<String> valueSuggest() {
            return VALUES;
        }
    }

    public static final class AutoReplaceToolValidator implements ConfigValidator<String> {
        public static final List<String> VALUES = List.of("false", "true", "keep");

        private static String parse(Object value) {
            String raw = (value instanceof Boolean b ? b.toString() : String.valueOf(value)).toLowerCase(Locale.ROOT);
            if (!VALUES.contains(raw)) {
                throw new IllegalArgumentException("invalid auto-replace-tool value: " + raw
                    + " (expected one of " + VALUES + ")");
            }
            return raw;
        }

        @Override
        public String stringConvert(String value) throws IllegalArgumentException {
            return parse(value);
        }

        @Override
        public String loadConvert(Object value) throws IllegalArgumentException {
            return parse(value);
        }

        @Override
        public List<String> valueSuggest() {
            return VALUES;
        }
    }

    public static final class IncludeInPlayerCountValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.includeInPlayerCount = value;
                invalidateStatus();
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                invalidateStatus();
            }
        }

        private static void invalidateStatus() {
            MinecraftServer server = liveServer();
            if (server != null) {
                server.invalidateStatus();
            }
        }
    }

    public static final class UnlockAdvancementsValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.unlockAdvancements = value;
                apply(value);
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                apply(value);
            }
        }

        private static void apply(boolean enabled) {
            MinecraftServer server = liveServer();
            if (server == null || !enabled) {
                return;
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player instanceof FakePlayer fake) {
                    fake.getAdvancements().reload(server.getAdvancements());
                }
            }
        }
    }

    public static final class AlwaysSendDataValidator extends ConfigValidatorImpl.BooleanConfigValidator {
        @Override
        public void verify(Boolean old, Boolean value) throws IllegalArgumentException {
            if (old != null && !old.equals(value)) {
                LeavesConfig.fakeplayer.alwaysSendData = value;
                apply(value);
            }
        }

        @Override
        public void runAfterLoader(Boolean value, boolean reload) {
            if (reload) {
                apply(value);
            }
        }

        private static void apply(boolean enabled) {
            MinecraftServer server = liveServer();
            if (server == null) {
                return;
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player instanceof FakePlayer fake) {
                    if (enabled) {
                        fake.renderData();
                    } else {
                        fake.removeDistantFakeData();
                    }
                }
            }
        }
    }
}
