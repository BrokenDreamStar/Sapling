// Ported from fabric-carpet @9c1bec181eebae1cd8fbab3e1872bb6cd8139071 (MIT)
// https://github.com/gnembon/fabric-carpet (branch 26.1)
package org.leavesmc.leaves.bot;

import org.leavesmc.leaves.bot.ActionPack.Action;
import org.leavesmc.leaves.bot.ActionPack.ActionType;
import org.leavesmc.leaves.bot.storage.BotCommand;
import org.leavesmc.leaves.bot.storage.BotSpawnHelper;
import org.leavesmc.leaves.bot.storage.FakePlayerResidentManager;
import org.leavesmc.leaves.bot.storage.SavedBotEntry;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.GameModeArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.arguments.coordinates.RotationArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.OldUsersConverter;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.Consumer;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class PlayerCommand
{
    // TODO: allow any order like execute
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext commandBuildContext)
    {
        LiteralArgumentBuilder<CommandSourceStack> command = literal("player")
                .requires(PlayerPermissions::canUseRoot)
                .then(argument("player", StringArgument.word())
                        .suggests(SuggestionProviders.serverOnly((server, c, b) -> SuggestionContext.suggest(getPlayerSuggestions(c.getSource()), b)))
                        .then(literal("stop")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_STOP))
                                .executes(manipulation(ActionPack::stopAll)))
                        .then(makeActionCommand("use", ActionType.USE, PlayerPermissions.ACTION_USE))
                        .then(makeActionCommand("jump", ActionType.JUMP, PlayerPermissions.ACTION_JUMP))
                        .then(makeActionCommand("attack", ActionType.ATTACK, PlayerPermissions.ACTION_ATTACK))
                        .then(makeActionCommand("drop", ActionType.DROP_ITEM, PlayerPermissions.ACTION_DROP))
                        .then(makeDropCommand("drop", false, PlayerPermissions.ACTION_DROP))
                        .then(makeActionCommand("dropStack", ActionType.DROP_STACK, PlayerPermissions.ACTION_DROP_STACK))
                        .then(makeDropCommand("dropStack", true, PlayerPermissions.ACTION_DROP_STACK))
                        .then(makeActionCommand("swapHands", ActionType.SWAP_HANDS, PlayerPermissions.ACTION_SWAP_HANDS))
                        .then(literal("fish")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_FISH))
                                .executes(manipulation(ap -> ap.start(ActionType.FISH, Action.continuous())))
                                .then(literal("continuous").executes(manipulation(ap -> ap.start(ActionType.FISH, Action.continuous())))))
                        .then(literal("hotbar")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_HOTBAR))
                                .then(argument("slot", IntegerArgument.integer(1, 9))
                                        .executes(c -> manipulate(c, ap -> ap.setSlot(IntegerArgument.getInteger(c, "slot"))))))
                        .then(literal("kill")
                                .requires(PlayerPermissions::canKill)
                                .executes(PlayerCommand::kill))
                        .then(literal("shadow")
                                .requires(PlayerPermissions::canShadow)
                                .executes(PlayerCommand::shadow))
                        .then(literal("mount")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_MOUNT))
                                .executes(manipulation(ap -> ap.mount(true)))
                                .then(literal("anything").executes(manipulation(ap -> ap.mount(false)))))
                        .then(literal("dismount")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_DISMOUNT))
                                .executes(manipulation(ActionPack::dismount)))
                        .then(literal("sneak")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_SNEAK))
                                .executes(manipulation(ap -> ap.setSneaking(true))))
                        .then(literal("unsneak")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_SNEAK))
                                .executes(manipulation(ap -> ap.setSneaking(false))))
                        .then(literal("sprint")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_SPRINT))
                                .executes(manipulation(ap -> ap.setSprinting(true))))
                        .then(literal("unsprint")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_SPRINT))
                                .executes(manipulation(ap -> ap.setSprinting(false))))
                        .then(literal("look")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_LOOK))
                                .then(literal("north").executes(manipulation(ap -> ap.look(Direction.NORTH))))
                                .then(literal("south").executes(manipulation(ap -> ap.look(Direction.SOUTH))))
                                .then(literal("east").executes(manipulation(ap -> ap.look(Direction.EAST))))
                                .then(literal("west").executes(manipulation(ap -> ap.look(Direction.WEST))))
                                .then(literal("up").executes(manipulation(ap -> ap.look(Direction.UP))))
                                .then(literal("down").executes(manipulation(ap -> ap.look(Direction.DOWN))))
                                .then(literal("at").then(argument("position", Vec3Argument.vec3())
                                        .executes(c -> manipulate(c, ap -> ap.lookAt(Vec3Argument.getVec3(c, "position"))))))
                                .then(argument("direction", RotationArgument.rotation())
                                        .executes(c -> manipulate(c, ap -> ap.look(RotationArgument.getRotation(c, "direction").getRotation(c.getSource())))))
                        ).then(literal("turn")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_TURN))
                                .then(literal("left").executes(manipulation(ap -> ap.turn(-90, 0))))
                                .then(literal("right").executes(manipulation(ap -> ap.turn(90, 0))))
                                .then(literal("back").executes(manipulation(ap -> ap.turn(180, 0))))
                                .then(argument("rotation", RotationArgument.rotation())
                                        .executes(c -> manipulate(c, ap -> ap.turn(RotationArgument.getRotation(c, "rotation").getRotation(c.getSource())))))
                        ).then(literal("move")
                                .requires(s -> PlayerPermissions.canAction(s, PlayerPermissions.ACTION_MOVE))
                                .executes(manipulation(ActionPack::stopMovement))
                                .then(literal("forward").executes(manipulation(ap -> ap.setForward(1))))
                                .then(literal("backward").executes(manipulation(ap -> ap.setForward(-1))))
                                .then(literal("left").executes(manipulation(ap -> ap.setStrafing(1))))
                                .then(literal("right").executes(manipulation(ap -> ap.setStrafing(-1))))
                        ).then(literal("spawn")
                                .requires(PlayerPermissions::canSpawn)
                                .executes(PlayerCommand::spawn)
                                .then(literal("in").requires(PlayerPermissions::canSpawnWithGamemode)
                                        .then(argument("gamemode", GameModeArgument.gameMode())
                                        .executes(PlayerCommand::spawn)))
                                .then(literal("at").then(argument("position", Vec3Argument.vec3()).executes(PlayerCommand::spawn)
                                        .then(literal("facing").then(argument("direction", RotationArgument.rotation()).executes(PlayerCommand::spawn)
                                                .then(literal("in").then(argument("dimension", DimensionArgument.dimension()).executes(PlayerCommand::spawn)
                                                        .then(literal("in").requires(PlayerPermissions::canSpawnWithGamemode)
                                                                .then(argument("gamemode", GameModeArgument.gameMode())
                                                                .executes(PlayerCommand::spawn)
                                                        )))
                                        )))
                                ))
                        )
                );
        dispatcher.register(command);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> makeActionCommand(String actionName, ActionType type, String permission)
    {
        boolean requiresInventory = type == ActionType.DROP_ITEM || type == ActionType.DROP_STACK;
        return literal(actionName)
                .requires(s -> PlayerPermissions.canAction(s, permission))
                .executes(manipulation(ap -> ap.start(type, Action.once()), requiresInventory))
                .then(literal("once").executes(manipulation(ap -> ap.start(type, Action.once()), requiresInventory)))
                .then(literal("continuous").executes(manipulation(ap -> ap.start(type, Action.continuous()), requiresInventory)))
                .then(literal("interval").then(argument("ticks", IntegerArgument.integer(1))
                        .executes(c -> manipulate(c, ap -> ap.start(type, Action.interval(IntegerArgument.getInteger(c, "ticks"))), requiresInventory))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> makeDropCommand(String actionName, boolean dropAll, String permission)
    {
        return literal(actionName)
                .requires(s -> PlayerPermissions.canAction(s, permission))
                .then(literal("all").executes(manipulation(ap -> ap.drop(-2, dropAll), true)))
                .then(literal("mainhand").executes(manipulation(ap -> ap.drop(-1, dropAll), true)))
                .then(literal("offhand").executes(manipulation(ap -> ap.drop(40, dropAll), true)))
                .then(argument("slot", IntegerArgument.integer(0, 40)).
                        executes(c -> manipulate(c, ap -> ap.drop(IntegerArgument.getInteger(c, "slot"), dropAll), true)));
    }

    private static Collection<String> getPlayerSuggestions(SuggestionContext source)
    {
        Set<String> players = new LinkedHashSet<>(List.of("Steve", "Alex"));
        players.addAll(source.onlinePlayerNames());
        return players;
    }

    private static ServerPlayer getPlayer(CommandContext<CommandSourceStack> context)
    {
        String playerName = StringArgument.getString(context, "player");
        MinecraftServer server = context.getSource().getServer();
        return server.getPlayerList().getPlayerByName(playerName);
    }

    private static boolean cantManipulate(CommandContext<CommandSourceStack> context, boolean requiresInventory)
    {
        Player player = getPlayer(context);
        CommandSourceStack source = context.getSource();
        if (player == null)
        {
            Messenger.m(source, "r Can only manipulate existing players");
            return true;
        }
        Player sender = source.getPlayer();
        if (player instanceof FakePlayer fakePlayer)
        {
            if (requiresInventory)
            {
                if (!FakePlayerAccess.canDropItems(source, fakePlayer))
                {
                    Messenger.m(source, "r You don't have permission to drop items from other players' fake players");
                    return true;
                }
            }
            else if (!FakePlayerAccess.canControl(source, fakePlayer))
            {
                Messenger.m(source, "r You don't have permission to control other players' fake players");
                return true;
            }
            return false;
        }

        if (sender != player && !PlayerPermissions.canActionReal(source))
        {
            Messenger.m(source, "r Non OP players can't control other real players");
            return true;
        }
        return false;
    }

    private static boolean cantReMove(CommandContext<CommandSourceStack> context)
    {
        Player player = getPlayer(context);
        CommandSourceStack source = context.getSource();
        if (player == null)
        {
            Messenger.m(source, "r Can only manipulate existing players");
            return true;
        }
        Player sender = source.getPlayer();
        if (!(player instanceof FakePlayer fakePlayer))
        {
            if (sender != player && !PlayerPermissions.canActionReal(source))
            {
                Messenger.m(source, "r Non OP players can't control other real players");
                return true;
            }
            Messenger.m(source, "r Only fake players can be moved or killed");
            return true;
        }
        if (!FakePlayerAccess.canKill(source, fakePlayer))
        {
            Messenger.m(source, "r You don't have permission to kill other players' fake players");
            return true;
        }
        return false;
    }

    private static boolean cantSpawn(CommandContext<CommandSourceStack> context)
    {
        if (!BotSettings.isEnabled() || !PlayerPermissions.canSpawn(context.getSource()))
        {
            return true;
        }
        String rawName = StringArgument.getString(context, "player");
        String playerName = BotSettings.getFullName(rawName);
        MinecraftServer server = context.getSource().getServer();
        PlayerList manager = server.getPlayerList();

        // Sapling - restored Leaves unable-fakeplayer-names blacklist (checked on raw and final name)
        if (BotSettings.isUnableName(rawName) || BotSettings.isUnableName(playerName))
        {
            Messenger.m(context.getSource(), "r This name is not allowed in this server");
            return true;
        }

        // Sapling - prevent non-authorized players from spawning over a saved bot owned by someone else
        SavedBotEntry savedBot = BotCommand.getSavedBot(server, playerName);
        if (savedBot != null && !FakePlayerAccess.canControl(context.getSource(), server, savedBot))
        {
            Messenger.m(context.getSource(), "r You don't have permission to spawn saved fake player ", "rb " + playerName);
            return true;
        }

        // Sapling - restored Leaves bot count limits (server-wide + LuckPerms per-player)
        if (!BotLimits.canCreate(context.getSource(), false))
        {
            return true;
        }

        if (FakePlayer.isSpawningPlayer(playerName) || BotSpawnHelper.isSpawning(playerName))
        {
            Messenger.m(context.getSource(), "r Player ", "rb " + playerName, "r  is currently logging on");
            return true;
        }
        if (manager.getPlayerByName(playerName) != null)
        {
            Messenger.m(context.getSource(), "r Player ", "rb " + playerName, "r  is already logged on");
            return true;
        }
        UUID uuid = OldUsersConverter.convertMobOwnerIfNecessary(server, playerName);
        if (uuid == null)
        {
            if (!BotSettings.allowSpawningOfflinePlayers())
            {
                Messenger.m(context.getSource(), "r Player "+playerName+" is either banned by Mojang, or auth servers are down. " +
                        "Banned players can only be summoned in Singleplayer and in servers in off-line mode.");
                return true;
            } else {
                uuid = UUIDUtil.createOfflinePlayerUUID(playerName);
            }
        }
        //GameProfile profile = new GameProfile(uuid, playerName);
        NameAndId profile = server.services().nameToIdCache().get(uuid).orElse(null);
        if (profile == null)
        {
            if (!BotSettings.allowSpawningOfflinePlayers())
            {
                Messenger.m(context.getSource(), "r Player "+playerName+" is either banned by Mojang, or auth servers are down. " +
                        "Banned players can only be summoned in Singleplayer and in servers in off-line mode.");
                return true;
            } else {
                profile = new NameAndId(UUIDUtil.createOfflinePlayerUUID(playerName), playerName);
            }
        }
        if (manager.getBans().isBanned(profile))
        {
            Messenger.m(context.getSource(), "r Player ", "rb " + playerName, "r  is banned on this server");
            return true;
        }
        if (manager.isUsingWhitelist() && (manager.getOps().get(profile) != null || manager.getWhiteList().isWhiteListed(profile)) && !PlayerPermissions.canSpawnWhitelisted(context.getSource()))
        {
            Messenger.m(context.getSource(), "r Whitelisted players can only be spawned by operators");
            return true;
        }
        if (savedBot == null)
        {
            FakePlayerDataPersistence.PersistedState persisted = FakePlayerDataPersistence.inspect(server, profile);
            if (persisted.kind() == FakePlayerDataPersistence.Kind.REAL_PLAYER)
            {
                ServerPlayer sender = context.getSource().getPlayer();
                if (sender != null
                    && !sender.getUUID().equals(profile.id())
                    && BotSettings.restrictToCreator()
                    && !PlayerPermissions.canActionReal(context.getSource()))
                {
                    Messenger.m(context.getSource(), "r Non OP players can't spawn offline real players");
                    return true;
                }
            }
            else if (persisted.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED
                && !FakePlayerAccess.canControlOffline(context.getSource(), server, profile.name(), profile.id(), persisted))
            {
                Messenger.m(context.getSource(), "r You don't have permission to spawn fake player ", "rb " + playerName);
                return true;
            }
        }
        return false;
    }

    private static int kill(CommandContext<CommandSourceStack> context)
    {
        if (cantReMove(context)) return 0;
        ServerPlayer player = getPlayer(context);
        if (player instanceof FakePlayer fakePlayer)
        {
            FakePlayerResidentManager.onFakePlayerRemovedExplicitly(fakePlayer);
        }
        player.kill(player.level());
        return 1;
    }

    @FunctionalInterface
    interface SupplierWithCSE<T>
    {
        T get() throws CommandSyntaxException;
    }

    private static <T> T getArgOrDefault(SupplierWithCSE<T> getter, T defaultValue) throws CommandSyntaxException
    {
        try
        {
            return getter.get();
        }
        catch (IllegalArgumentException e)
        {
            return defaultValue;
        }
    }

    private static int spawn(CommandContext<CommandSourceStack> context) throws CommandSyntaxException
    {
        if (cantSpawn(context)) return 0;

        CommandSourceStack source = context.getSource();
        Vec3 pos = getArgOrDefault(
                () -> Vec3Argument.getVec3(context, "position"),
                source.getPosition()
        );
        Vec2 facing = getArgOrDefault(
                () -> RotationArgument.getRotation(context, "direction").getRotation(source),
                source.getRotation()
        );
        ResourceKey<Level> dimType = getArgOrDefault(
                () -> DimensionArgument.getDimension(context, "dimension").dimension(),
                source.getLevel().dimension()
        );
        GameType mode = GameType.CREATIVE;
        boolean flying = false;
        if (source.getEntity() instanceof ServerPlayer sender)
        {
            mode = sender.gameMode.getGameModeForPlayer();
            flying = sender.getAbilities().flying;
        }
        try {
            mode = GameModeArgument.getGameMode(context, "gamemode");
        } catch (IllegalArgumentException notPresent) {}

        if (mode == GameType.SPECTATOR)
        {
            // Force override flying to true for spectator players, or they will fell out of the world.
            flying = true;
        } else if (mode.isSurvival())
        {
            // Force override flying to false for survival-like players, or they will fly too
            flying = false;
        }
        String rawName = StringArgument.getString(context, "player");
        // Sapling - restored Leaves prefix/suffix naming (prefix + raw name + suffix)
        String playerName = BotSettings.getFullName(rawName);
        if (playerName.length() > maxNameLength(source.getServer()))
        {
            Messenger.m(source, "rb Player name: " + playerName + " is too long");
            return 0;
        }

        if (!Level.isInSpawnableBounds(BlockPos.containing(pos)))
        {
            Messenger.m(source, "rb Player " + playerName + " cannot be placed outside of the world");
            return 0;
        }
        ServerPlayer creator = source.getEntity() instanceof ServerPlayer serverPlayer ? serverPlayer : null;
        boolean success = FakePlayer.createFake(playerName, rawName, creator, source.getServer(), pos, facing.y, facing.x, dimType, mode, flying);
        if (!success) {
            Messenger.m(source, "rb Player " + playerName + " doesn't exist and cannot spawn in online mode. " +
                    "Turn the server offline or the allowSpawningOfflinePlayers on to spawn non-existing players");
            return 0;
        };
        return 1;
    }

    private static int maxNameLength(MinecraftServer server)
    {
        return server.getPort() >= 0 ? SharedConstants.MAX_PLAYER_NAME_LENGTH : 40;
    }

    private static int manipulate(CommandContext<CommandSourceStack> context, Consumer<ActionPack> action)
    {
        return manipulate(context, action, false);
    }

    private static int manipulate(CommandContext<CommandSourceStack> context, Consumer<ActionPack> action, boolean requiresInventory)
    {
        if (cantManipulate(context, requiresInventory)) return 0;
        ServerPlayer player = getPlayer(context);
        if (player instanceof FakePlayer fakePlayer && context.getSource().getPlayer() != null)
        {
            fakePlayer.setController(context.getSource().getPlayer());
        }
        action.accept(player.actionPack);
        return 1;
    }

    private static Command<CommandSourceStack> manipulation(Consumer<ActionPack> action)
    {
        return manipulation(action, false);
    }

    private static Command<CommandSourceStack> manipulation(Consumer<ActionPack> action, boolean requiresInventory)
    {
        return c -> manipulate(c, action, requiresInventory);
    }

    private static int shadow(CommandContext<CommandSourceStack> context)
    {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = getPlayer(context);
        if (player == null)
        {
            Messenger.m(source, "r Can only manipulate existing players");
            return 0;
        }
        if (player instanceof FakePlayer)
        {
            Messenger.m(source, "r Cannot shadow fake players");
            return 0;
        }
        Player sender = source.getPlayer();
        if (sender != player && !PlayerPermissions.canShadowReal(source))
        {
            Messenger.m(source, "r Non OP players can't control other real players");
            return 0;
        }
        if (player.level().getServer().isSingleplayerOwner(player.nameAndId())) {
            Messenger.m(source, "r Cannot shadow single-player server owner");
            return 0;
        }

        // Sapling - the server-wide bot limit also covers shadow fake players
        if (!BotLimits.canCreate(source, true)) return 0;

        FakePlayer.createShadow(player.level().getServer(), player);
        return 1;
    }
}
