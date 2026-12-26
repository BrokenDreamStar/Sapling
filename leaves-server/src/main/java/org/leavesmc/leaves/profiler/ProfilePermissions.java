package org.leavesmc.leaves.profiler;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.CommandHelper;

/**
 * Bukkit / LuckPerms permission definitions and evaluation rules for {@code /profile}.
 * <p>
 * Evaluation order:
 * <ol>
 *   <li>When {@code modify.command-profile == "false"}, {@code /profile} is globally disabled
 *       (preserving Carpet's {@code commandProfile} parity).</li>
 *   <li>When {@code sapling.command.profile} or {@code minecraft.command.profile} is explicitly
 *       configured on the sender (e.g. via LuckPerms or a {@code PermissionAttachment}, either
 *       {@code true} or {@code false}), that explicit value takes priority.</li>
 *   <li>Otherwise, falls back to Carpet's vanilla permission level rule ({@code command-profile}).</li>
 * </ol>
 */
public final class ProfilePermissions {

    /** Bukkit {@code VanillaCommandWrapper} permission node for {@code /profile}. */
    public static final String MINECRAFT_COMMAND_PROFILE = "minecraft.command.profile";

    /** Explicit Sapling permission node for {@code /profile}. */
    public static final String SAPLING_COMMAND_PROFILE = "sapling.command.profile";

    private ProfilePermissions() {
    }

    public static String commandProfile() {
        return LeavesConfig.modify.commandProfile;
    }

    public static boolean isGlobalAllowed() {
        return !"false".equals(commandProfile());
    }

    public static PermissionDefault defaultForCommandProfile(String commandProfile) {
        return switch (commandProfile) {
            case "false" -> PermissionDefault.FALSE;
            case "true", "0" -> PermissionDefault.TRUE;
            default -> PermissionDefault.OP;
        };
    }

    public static void syncRegistration() {
        syncCommandProfileDefault(commandProfile());
    }

    public static void syncCommandProfileDefault(String commandProfile) {
        if (Bukkit.getServer() == null) {
            return;
        }
        PluginManager pm = Bukkit.getServer().getPluginManager();
        PermissionDefault desiredDefault = defaultForCommandProfile(commandProfile);
        syncPermission(
            pm,
            MINECRAFT_COMMAND_PROFILE,
            "Allows the user to profile server performance via /profile",
            desiredDefault
        );

        if ("false".equals(commandProfile)) {
            if (pm.getPermission(SAPLING_COMMAND_PROFILE) != null) {
                pm.removePermission(SAPLING_COMMAND_PROFILE);
            }
        } else if (pm.getPermission(SAPLING_COMMAND_PROFILE) == null) {
            pm.addPermission(new Permission(
                SAPLING_COMMAND_PROFILE,
                "Allows running Carpet-compatible /profile health and entity reports",
                PermissionDefault.FALSE
            ));
        }
    }

    private static void syncPermission(
        PluginManager pm,
        String permissionName,
        String description,
        PermissionDefault desiredDefault
    ) {
        Permission existing = pm.getPermission(permissionName);
        if (existing == null) {
            Permission created = new Permission(permissionName, description, desiredDefault);
            pm.addPermission(created);
            created.recalculatePermissibles();
        } else if (existing.getDefault() != desiredDefault) {
            existing.setDefault(desiredDefault);
            existing.recalculatePermissibles();
        }
    }

    public static boolean canUse(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source);
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, commandProfile());
    }

    private static @Nullable Boolean resolveExplicit(CommandSourceStack source) {
        if (source.source == CommandSource.NULL || Bukkit.getServer() == null) {
            return null;
        }
        return resolveExplicitSender(source.getBukkitSender());
    }

    static @Nullable Boolean resolveExplicitSender(@Nullable CommandSender sender) {
        if (sender == null || Bukkit.getServer() == null) {
            return null;
        }
        if (sender.isPermissionSet(SAPLING_COMMAND_PROFILE)) {
            return sender.hasPermission(SAPLING_COMMAND_PROFILE);
        }
        Permission mcPerm = Bukkit.getServer().getPluginManager().getPermission(MINECRAFT_COMMAND_PROFILE);
        PermissionDefault def = mcPerm != null ? mcPerm.getDefault() : Permission.DEFAULT_PERMISSION;
        boolean defaultVal = def.getValue(sender.isOp());
        boolean actualVal = sender.hasPermission(MINECRAFT_COMMAND_PROFILE);
        if (actualVal != defaultVal) {
            return actualVal;
        }
        return null;
    }
}
