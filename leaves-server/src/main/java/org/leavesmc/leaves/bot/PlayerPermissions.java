package org.leavesmc.leaves.bot;

import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bukkit / LuckPerms permission definitions and evaluation rules for {@code /player}.
 * <p>
 * Evaluation order:
 * <ol>
 *   <li>When {@code fakeplayer.enable == false} or {@code fakeplayer.command-player == "false"},
 *       every {@code /player} operation is globally disabled (preserving Carpet parity).</li>
 *   <li>When a matching permission node is explicitly configured on the sender (e.g. via
 *       LuckPerms or a Bukkit {@code PermissionAttachment}, either {@code true} or {@code false}),
 *       that explicit value takes priority.</li>
 *   <li>Otherwise, checks fall back to Carpet's vanilla permission level rule
 *       ({@code command-player} for basic actions, {@code LEVEL_GAMEMASTERS} for gamemode /
 *       whitelisted spawning, and server operator status for cross-owner or real-player targets).</li>
 * </ol>
 */
public final class PlayerPermissions {

    /** Bukkit {@code VanillaCommandWrapper} permission node for {@code /player}. */
    public static final String MINECRAFT_COMMAND_PLAYER = "minecraft.command.player";

    /** Bukkit {@code VanillaCommandWrapper} permission node for {@code /bot}. */
    public static final String MINECRAFT_COMMAND_BOT = "minecraft.command.bot";

    /** Full {@code /player} and {@code /bot} administrator bundle. */
    public static final String ADMIN = "sapling.bot.admin";

    /** Basic {@code /player} and {@code /bot} bundle (own bots, and storage when enabled). */
    public static final String ROOT = "sapling.bot.player";

    public static final String STORAGE = "sapling.bot.storage";
    public static final String CONTROLLER_GLOBAL = "sapling.bot.controller.global";

    public static final String SPAWN = "sapling.bot.player.spawn";
    public static final String SPAWN_GAMEMODE = "sapling.bot.player.spawn.gamemode";
    public static final String SPAWN_WHITELIST = "sapling.bot.player.spawn.whitelist";

    public static final String ACTION = "sapling.bot.player.action";
    public static final String ACTION_STOP = "sapling.bot.player.action.stop";
    public static final String ACTION_USE = "sapling.bot.player.action.use";
    public static final String ACTION_JUMP = "sapling.bot.player.action.jump";
    public static final String ACTION_ATTACK = "sapling.bot.player.action.attack";
    public static final String ACTION_DROP = "sapling.bot.player.action.drop";
    public static final String ACTION_DROP_STACK = "sapling.bot.player.action.dropstack";
    public static final String ACTION_SWAP_HANDS = "sapling.bot.player.action.swaphands";
    public static final String ACTION_FISH = "sapling.bot.player.action.fish";
    public static final String ACTION_HOTBAR = "sapling.bot.player.action.hotbar";
    public static final String ACTION_MOUNT = "sapling.bot.player.action.mount";
    public static final String ACTION_DISMOUNT = "sapling.bot.player.action.dismount";
    public static final String ACTION_SNEAK = "sapling.bot.player.action.sneak";
    public static final String ACTION_SPRINT = "sapling.bot.player.action.sprint";
    public static final String ACTION_LOOK = "sapling.bot.player.action.look";
    public static final String ACTION_TURN = "sapling.bot.player.action.turn";
    public static final String ACTION_MOVE = "sapling.bot.player.action.move";

    public static final String SHADOW = "sapling.bot.player.shadow";
    public static final String KILL = "sapling.bot.player.kill";

    public static final String OTHERS = "sapling.bot.player.others";
    public static final String ACTION_OTHERS = "sapling.bot.player.action.others";
    public static final String KILL_OTHERS = "sapling.bot.player.kill.others";
    public static final String INVENTORY_OTHERS = "sapling.bot.inventory.others";
    public static final String MANAGE_OTHERS = "sapling.bot.manage.others";

    public static final String REAL = "sapling.bot.player.real";
    public static final String ACTION_REAL = "sapling.bot.player.action.real";
    public static final String SHADOW_REAL = "sapling.bot.player.shadow.real";

    public static final List<String> ACTION_LEAVES = List.of(
        ACTION_STOP,
        ACTION_USE,
        ACTION_JUMP,
        ACTION_ATTACK,
        ACTION_DROP,
        ACTION_DROP_STACK,
        ACTION_SWAP_HANDS,
        ACTION_FISH,
        ACTION_HOTBAR,
        ACTION_MOUNT,
        ACTION_DISMOUNT,
        ACTION_SNEAK,
        ACTION_SPRINT,
        ACTION_LOOK,
        ACTION_TURN,
        ACTION_MOVE
    );

    private static final List<String> ALL_SAPLING_NODES = List.of(
        SPAWN,
        SPAWN_GAMEMODE,
        SPAWN_WHITELIST,
        ACTION_STOP,
        ACTION_USE,
        ACTION_JUMP,
        ACTION_ATTACK,
        ACTION_DROP,
        ACTION_DROP_STACK,
        ACTION_SWAP_HANDS,
        ACTION_FISH,
        ACTION_HOTBAR,
        ACTION_MOUNT,
        ACTION_DISMOUNT,
        ACTION_SNEAK,
        ACTION_SPRINT,
        ACTION_LOOK,
        ACTION_TURN,
        ACTION_MOVE,
        ACTION,
        SHADOW,
        KILL,
        STORAGE,
        CONTROLLER_GLOBAL,
        ACTION_OTHERS,
        KILL_OTHERS,
        INVENTORY_OTHERS,
        MANAGE_OTHERS,
        OTHERS,
        ACTION_REAL,
        SHADOW_REAL,
        REAL,
        ROOT,
        ADMIN
    );

    private PlayerPermissions() {
    }

    public static PermissionDefault defaultForCommandPlayer() {
        if (!BotSettings.isEnabled()) {
            return PermissionDefault.FALSE;
        }
        return defaultForCommandPlayer(BotSettings.commandPlayer());
    }

    public static PermissionDefault defaultForCommandPlayer(String commandPlayer) {
        if (!BotSettings.isEnabled()) {
            return PermissionDefault.FALSE;
        }
        return switch (commandPlayer) {
            case "false" -> PermissionDefault.FALSE;
            case "true", "0" -> PermissionDefault.TRUE;
            default -> PermissionDefault.OP;
        };
    }

    /**
     * Registers (or refreshes) {@code minecraft.command.player} and all {@code sapling.bot.*}
     * permissions on Bukkit's {@link PluginManager}.
     * <p>
     * {@code sapling.bot.*} nodes use {@link PermissionDefault#FALSE} so {@code isPermissionSet}
     * reliably distinguishes explicit LuckPerms / {@code PermissionAttachment} grants & negations
     * from unconfigured defaults, which fall back to {@code command-player} / OP checks.
     */
    public static void syncRegistration() {
        FakePlayerAccess.registerService();
        if (Bukkit.getServer() == null) {
            return;
        }
        PluginManager pm = Bukkit.getServer().getPluginManager();
        PermissionDefault desiredDefault = defaultForCommandPlayer();
        syncMinecraftCommandPermission(pm, MINECRAFT_COMMAND_PLAYER, "Allows the user to control fake players via /player", desiredDefault);
        syncMinecraftCommandPermission(pm, MINECRAFT_COMMAND_BOT, "Allows the user to manage and share fake players via /bot", desiredDefault);

        if (!BotSettings.isEnabled()) {
            for (String node : ALL_SAPLING_NODES) {
                if (pm.getPermission(node) != null) {
                    pm.removePermission(node);
                }
            }
            return;
        }

        // Leaf nodes
        addIfAbsent(pm, SPAWN, "Allows spawning fake players via /player <name> spawn", null);
        addIfAbsent(pm, SPAWN_GAMEMODE, "Allows specifying a gamemode in /player <name> spawn ... in <gamemode>", null);
        addIfAbsent(pm, SPAWN_WHITELIST, "Allows spawning fake players matching whitelisted player profiles", null);

        addIfAbsent(pm, ACTION_STOP, "Allows /player <name> stop", null);
        addIfAbsent(pm, ACTION_USE, "Allows /player <name> use", null);
        addIfAbsent(pm, ACTION_JUMP, "Allows /player <name> jump", null);
        addIfAbsent(pm, ACTION_ATTACK, "Allows /player <name> attack", null);
        addIfAbsent(pm, ACTION_DROP, "Allows /player <name> drop", null);
        addIfAbsent(pm, ACTION_DROP_STACK, "Allows /player <name> dropStack", null);
        addIfAbsent(pm, ACTION_SWAP_HANDS, "Allows /player <name> swapHands", null);
        addIfAbsent(pm, ACTION_FISH, "Allows /player <name> fish", null);
        addIfAbsent(pm, ACTION_HOTBAR, "Allows /player <name> hotbar", null);
        addIfAbsent(pm, ACTION_MOUNT, "Allows /player <name> mount", null);
        addIfAbsent(pm, ACTION_DISMOUNT, "Allows /player <name> dismount", null);
        addIfAbsent(pm, ACTION_SNEAK, "Allows /player <name> sneak and unsneak", null);
        addIfAbsent(pm, ACTION_SPRINT, "Allows /player <name> sprint and unsprint", null);
        addIfAbsent(pm, ACTION_LOOK, "Allows /player <name> look", null);
        addIfAbsent(pm, ACTION_TURN, "Allows /player <name> turn", null);
        addIfAbsent(pm, ACTION_MOVE, "Allows /player <name> move", null);

        addIfAbsent(pm, SHADOW, "Allows shadowing oneself via /player <self> shadow", null);
        addIfAbsent(pm, KILL, "Allows removing own fake players via /player <name> kill", null);
        addIfAbsent(pm, STORAGE, "Allows saving, loading, and grouping fake players via /bot when manual-save-and-load is enabled", null);
        addIfAbsent(pm, CONTROLLER_GLOBAL, "Allows modifying global fake-player GUI controller buttons via /bot controller global", null);

        addIfAbsent(pm, ACTION_OTHERS, "Allows controlling fake players created by other players or console", null);
        addIfAbsent(pm, KILL_OTHERS, "Allows killing fake players created by other players or console", null);
        addIfAbsent(pm, INVENTORY_OTHERS, "Allows accessing inventory and ender chest GUIs of other players' fake players", null);
        addIfAbsent(pm, MANAGE_OTHERS, "Allows modifying or deleting saved archives and controllers of other players' fake players", null);

        addIfAbsent(pm, ACTION_REAL, "Allows controlling other real players via /player <name> <action>", null);
        addIfAbsent(pm, SHADOW_REAL, "Allows shadowing other real players via /player <name> shadow", null);

        // Composite parent nodes
        addIfAbsent(pm, ACTION, "Allows all /player <name> action subcommands", childrenMap(ACTION_LEAVES));
        addIfAbsent(pm, OTHERS, "Allows controlling, killing, opening inventories of, and managing other players' fake players",
            childrenMap(List.of(ACTION_OTHERS, KILL_OTHERS, INVENTORY_OTHERS, MANAGE_OTHERS)));
        addIfAbsent(pm, REAL, "Allows controlling and shadowing other real players",
            childrenMap(List.of(ACTION_REAL, SHADOW_REAL)));
        addIfAbsent(pm, ROOT, "Allows basic fake-player operations (spawn, own bot actions/kill/storage, shadow self)",
            childrenMap(List.of(SPAWN, ACTION, SHADOW, KILL, STORAGE)));
        addIfAbsent(pm, ADMIN, "Allows all fake-player operations including gamemode, whitelist, global controllers, others' bots, and real players",
            childrenMap(List.of(ROOT, CONTROLLER_GLOBAL, SPAWN_GAMEMODE, SPAWN_WHITELIST, OTHERS, REAL)));
    }

    public static void syncCommandPlayerDefault(String commandPlayer) {
        if (Bukkit.getServer() == null) {
            return;
        }
        PluginManager pm = Bukkit.getServer().getPluginManager();
        PermissionDefault desiredDefault = defaultForCommandPlayer(commandPlayer);
        syncMinecraftCommandPermission(pm, MINECRAFT_COMMAND_PLAYER, "Allows the user to control fake players via /player", desiredDefault);
        syncMinecraftCommandPermission(pm, MINECRAFT_COMMAND_BOT, "Allows the user to manage and share fake players via /bot", desiredDefault);
    }

    private static void syncMinecraftCommandPermission(
        PluginManager pm,
        String permissionName,
        String description,
        PermissionDefault desiredDefault
    ) {
        Permission existing = pm.getPermission(permissionName);
        if (existing == null) {
            Permission created = new Permission(
                permissionName,
                description,
                desiredDefault
            );
            pm.addPermission(created);
            created.recalculatePermissibles();
        } else if (existing.getDefault() != desiredDefault) {
            existing.setDefault(desiredDefault);
            existing.recalculatePermissibles();
        }
    }

    private static void addIfAbsent(
        PluginManager pm,
        String name,
        String description,
        @Nullable Map<String, Boolean> children
    ) {
        if (pm.getPermission(name) != null) {
            return;
        }
        Permission permission = children == null
            ? new Permission(name, description, PermissionDefault.FALSE)
            : new Permission(name, description, PermissionDefault.FALSE, children);
        pm.addPermission(permission);
    }

    private static Map<String, Boolean> childrenMap(List<String> names) {
        Map<String, Boolean> map = new LinkedHashMap<>(names.size());
        for (String name : names) {
            map.put(name, Boolean.TRUE);
        }
        return map;
    }

    // --- Permission evaluation ---

    public static boolean isGlobalAllowed() {
        return BotSettings.isEnabled() && !"false".equals(BotSettings.commandPlayer());
    }

    public static boolean canUseRoot(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        return canSpawn(source) || canKill(source) || canShadow(source) || canAnyAction(source);
    }

    public static boolean canSpawn(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, true, SPAWN, ROOT, ADMIN);
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, BotSettings.commandPlayer());
    }

    public static boolean canSpawnWithGamemode(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, SPAWN_GAMEMODE, ADMIN);
        return explicit != null ? explicit : CommandPermissionLevels.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    public static boolean canSpawnWhitelisted(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, SPAWN_WHITELIST, ADMIN);
        return explicit != null ? explicit : CommandPermissionLevels.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    public static boolean canAction(CommandSourceStack source, String specificActionPerm) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, true, specificActionPerm, ACTION, ROOT, ADMIN);
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, BotSettings.commandPlayer());
    }

    public static boolean canAnyAction(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        for (String actionPerm : ACTION_LEAVES) {
            if (canAction(source, actionPerm)) {
                return true;
            }
        }
        return false;
    }

    public static boolean canShadow(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, true, SHADOW, ROOT, ADMIN);
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, BotSettings.commandPlayer());
    }

    public static boolean canKill(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, true, KILL, ROOT, ADMIN);
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, BotSettings.commandPlayer());
    }

    public static boolean isOwner(Player sender, FakePlayer fakeTarget) {
        UUID senderId = sender.getUUID();
        return senderId.equals(fakeTarget.creatorUuid) || senderId.equals(fakeTarget.getUUID());
    }

    public static boolean canActionOthers(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, ACTION_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static boolean canActionOthers(ServerPlayer player) {
        if (!BotSettings.isEnabled()) {
            return false;
        }
        Boolean explicit = resolveExplicitSender(player.getBukkitEntity(), null, ACTION_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpPlayer(player);
    }

    public static boolean canKillOthers(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, KILL_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static boolean canKillOthers(ServerPlayer player) {
        if (!BotSettings.isEnabled()) {
            return false;
        }
        Boolean explicit = resolveExplicitSender(player.getBukkitEntity(), null, KILL_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpPlayer(player);
    }

    public static boolean canInventoryOthers(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, INVENTORY_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static boolean canInventoryOthers(ServerPlayer player) {
        if (!BotSettings.isEnabled()) {
            return false;
        }
        Boolean explicit = resolveExplicitSender(player.getBukkitEntity(), null, INVENTORY_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpPlayer(player);
    }

    public static boolean canManageOthers(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, MANAGE_OTHERS, OTHERS, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static @Nullable Boolean explicitOthers(CommandSourceStack source, String specificOthersNode) {
        return resolveExplicit(source, false, specificOthersNode, OTHERS, ADMIN);
    }

    public static @Nullable Boolean explicitOthers(ServerPlayer player, String specificOthersNode) {
        return resolveExplicitSender(player.getBukkitEntity(), null, specificOthersNode, OTHERS, ADMIN);
    }

    public static boolean isOp(CommandSourceStack source) {
        return isDefaultOpSource(source);
    }

    public static boolean isOp(ServerPlayer player) {
        return isDefaultOpPlayer(player);
    }

    public static boolean canManageOthersOrAllowedByConfig(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = explicitOthers(source, MANAGE_OTHERS);
        if (explicit != null) {
            return explicit;
        }
        return isDefaultOpSource(source) || !BotSettings.restrictToCreator();
    }

    public static boolean canUseBotRoot(CommandSourceStack source) {
        return canUseStorage(source) || canEditGlobalController(source);
    }

    public static boolean canUseStorage(CommandSourceStack source) {
        if (!isGlobalAllowed() || !BotSettings.canManualSaveAndLoad()) {
            return false;
        }
        Boolean explicit = resolveExplicitWithAlias(source, MINECRAFT_COMMAND_BOT, STORAGE, ROOT, ADMIN);
        if (explicit == null) {
            explicit = resolveExplicitWithAlias(source, MINECRAFT_COMMAND_PLAYER);
        }
        return explicit != null ? explicit : CommandHelper.canUseCommand(source, BotSettings.commandPlayer());
    }

    public static boolean canEditGlobalController(CommandSourceStack source) {
        if (!isGlobalAllowed() || !BotSettings.canManualSaveAndLoad()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, CONTROLLER_GLOBAL, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static boolean canActionReal(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, ACTION_REAL, REAL, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    public static boolean canShadowReal(CommandSourceStack source) {
        if (!isGlobalAllowed()) {
            return false;
        }
        Boolean explicit = resolveExplicit(source, false, SHADOW_REAL, REAL, ADMIN);
        return explicit != null ? explicit : isDefaultOpSource(source);
    }

    private static boolean isDefaultOpSource(CommandSourceStack source) {
        ServerPlayer sender = source.getPlayer();
        return sender == null || isDefaultOpPlayer(sender) || CommandPermissionLevels.LEVEL_GAMEMASTERS.check(source.permissions());
    }

    private static boolean isDefaultOpPlayer(ServerPlayer player) {
        return player.level().getServer().getPlayerList().isOp(player.nameAndId())
            || CommandPermissionLevels.LEVEL_GAMEMASTERS.check(player.permissions());
    }

    private static @Nullable Boolean resolveExplicit(
        CommandSourceStack source,
        boolean checkMinecraftCommandAlias,
        String... hierarchyFromSpecificToBroad
    ) {
        return resolveExplicitWithAlias(
            source,
            checkMinecraftCommandAlias ? MINECRAFT_COMMAND_PLAYER : null,
            hierarchyFromSpecificToBroad
        );
    }

    private static @Nullable Boolean resolveExplicitWithAlias(
        CommandSourceStack source,
        @Nullable String commandAliasPerm,
        String... hierarchyFromSpecificToBroad
    ) {
        if (source.source == CommandSource.NULL || Bukkit.getServer() == null) {
            return null;
        }
        return resolveExplicitSender(source.getBukkitSender(), commandAliasPerm, hierarchyFromSpecificToBroad);
    }

    private static @Nullable Boolean resolveExplicitSender(
        @Nullable CommandSender sender,
        @Nullable String commandAliasPerm,
        String... hierarchyFromSpecificToBroad
    ) {
        if (sender == null || Bukkit.getServer() == null) {
            return null;
        }
        for (String node : hierarchyFromSpecificToBroad) {
            if (sender.isPermissionSet(node)) {
                return sender.hasPermission(node);
            }
        }
        if (commandAliasPerm != null) {
            Permission mcPerm = Bukkit.getServer().getPluginManager().getPermission(commandAliasPerm);
            PermissionDefault def = mcPerm != null ? mcPerm.getDefault() : Permission.DEFAULT_PERMISSION;
            boolean defaultVal = def.getValue(sender.isOp());
            boolean actualVal = sender.hasPermission(commandAliasPerm);
            if (actualVal != defaultVal) {
                return actualVal;
            }
        }
        return null;
    }
}
