package org.leavesmc.leaves.profiler;

import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.config.api.ConfigValidator;
import org.leavesmc.leaves.protocol.CarpetServerProtocol.CarpetRule;
import org.leavesmc.leaves.protocol.CarpetServerProtocol.CarpetRules;

import java.util.List;
import java.util.Locale;

/**
 * Validator for the Carpet-compatible {@code modify.command-profile} setting.
 * <p>
 * Accepts {@code "true"}, {@code "false"}, {@code "ops"}, {@code "0"}..{@code "4"}
 * (normalising YAML boolean/numeric scalars to Carpet's string form).
 */
public final class CommandProfileConfigValidator implements ConfigValidator<String> {

    public static final List<String> VALUES = List.of("true", "false", "ops", "0", "1", "2", "3", "4");

    private static String normalise(Object value) {
        if (value instanceof Boolean bool) {
            return bool.toString();
        }
        if (value instanceof Number number) {
            return Integer.toString(number.intValue());
        }
        return String.valueOf(value);
    }

    public static String parse(Object value) {
        String normalised = normalise(value).toLowerCase(Locale.ROOT);
        if (!VALUES.contains(normalised)) {
            throw new IllegalArgumentException("invalid command-profile value: " + normalised
                + " (expected one of " + VALUES + ")");
        }
        return normalised;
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
    public void verify(String old, String value) throws IllegalArgumentException {
        if (old != null && !old.equals(value)) {
            LeavesConfig.modify.commandProfile = value;
            applyState(value, true);
        }
    }

    @Override
    public void runAfterLoader(String value, boolean reload) {
        applyState(value, reload);
    }

    private static void applyState(String value, boolean refreshCommands) {
        ProfilePermissions.syncCommandProfileDefault(value);
        CarpetRules.register(new CarpetRule("carpet", "commandProfile", value));
        if ("false".equals(value)) {
            CarpetProfiler.cleanup_tick_report();
        }
        if (refreshCommands) {
            MinecraftServer server = MinecraftServer.getServer();
            if (server != null && server.getPlayerList() != null) {
                for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
                    player.updateCommands();
                }
            }
        }
    }

    @Override
    public List<String> valueSuggest() {
        return VALUES;
    }
}
