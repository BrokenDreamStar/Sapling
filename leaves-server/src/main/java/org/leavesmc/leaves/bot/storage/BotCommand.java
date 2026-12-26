/*
 * This file is part of Sapling, ported from GugleCarpetAddition (GCA).
 * Source: https://github.com/Gu-ZT/gugle-carpet-addition
 *
 * The MIT License (MIT)
 *
 * Copyright (c) 2022 Gugle
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.leavesmc.leaves.bot.storage;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.BotLimits;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.ControllerRegistry;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.FakePlayerAccess;
import org.leavesmc.leaves.bot.FakePlayerDataPersistence;
import org.leavesmc.leaves.bot.Messenger;
import org.leavesmc.leaves.bot.PlayerPermissions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.fmtTr;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.tr;

/**
 * Manual fake-player management command ({@code /bot}).
 * <p>
 * Ported from GCA's {@code BotCommand} (list, add, load, remove, group, action, controller)
 * and extended with Leaves-compatible {@code /bot save <player> [<desc>]} save-and-logout.
 */
public final class BotCommand {

    private static final BotJsonStore<SavedBotEntry> BOT_STORE =
        BotJsonStore.create("bot", SavedBotEntry.CODEC);
    private static final BotJsonStore<BotGroupEntry> BOT_GROUP_STORE =
        BotJsonStore.create("bot_group", BotGroupEntry.CODEC);
    public static final BotJsonStore<BotControllerEntry> BOT_CONTROLLER_STORE =
        BotJsonStore.create("controller", BotControllerEntry.CODEC);

    private static final String CONTROLLER_GLOBAL_KEY = "__$#GCA#$GlObAl$#__";

    private BotCommand() {
    }

    public static void initStores(MinecraftServer server) {
        BOT_STORE.tryInit(server);
        BOT_GROUP_STORE.tryInit(server);
        BOT_CONTROLLER_STORE.tryInit(server);
    }

    @Nullable
    public static SavedBotEntry getSavedBot(MinecraftServer server, String name) {
        BOT_STORE.tryInit(server);
        return BOT_STORE.getIgnoreCase(name);
    }

    public static Map<Integer, ControllerRegistry.ControllerSlot> getControllerSlots(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        BOT_CONTROLLER_STORE.tryInit(server);
        String name = player.getGameProfile().name();

        Map<Integer, ControllerRegistry.ControllerSlot> slots = new LinkedHashMap<>();
        BotControllerEntry globalInfo = BOT_CONTROLLER_STORE.get(CONTROLLER_GLOBAL_KEY);
        if (globalInfo != null) {
            for (Map.Entry<Integer, BotControllerEntry.ControllerNode> entry : globalInfo.controllers().entrySet()) {
                slots.put(entry.getKey(), entry.getValue().toControllerSlot());
            }
        }
        BotControllerEntry playerInfo = BOT_CONTROLLER_STORE.getIgnoreCase(name);
        if (playerInfo != null) {
            for (Map.Entry<Integer, BotControllerEntry.ControllerNode> entry : playerInfo.controllers().entrySet()) {
                slots.put(entry.getKey(), entry.getValue().toControllerSlot());
            }
        }
        return Collections.unmodifiableMap(slots);
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        FakePlayerResidentManager.init();

        dispatcher.register(literal("bot")
            .requires(PlayerPermissions::canUseBotRoot)
            .executes(BotCommand::list)
            .then(literal("list")
                .requires(PlayerPermissions::canUseStorage)
                .executes(BotCommand::list)
                .then(argument("page", IntegerArgument.integer(1))
                    .executes(BotCommand::list)
                )
            )
            .then(literal("add")
                .requires(PlayerPermissions::canUseStorage)
                .then(argument("player", EntityArgument.player())
                    .suggests(SuggestionProviders.serverOnly(BotCommand::suggestOnlineFakePlayers))
                    .executes(ctx -> add(ctx, null))
                    .then(argument("desc", StringArgument.greedyString())
                        .executes(ctx -> add(ctx, StringArgument.getString(ctx, "desc")))
                    )
                )
            )
            .then(literal("save")
                .requires(PlayerPermissions::canUseStorage)
                .then(argument("player", EntityArgument.player())
                    .suggests(SuggestionProviders.serverOnly(BotCommand::suggestOnlineFakePlayers))
                    .executes(ctx -> save(ctx, null))
                    .then(argument("desc", StringArgument.greedyString())
                        .executes(ctx -> save(ctx, StringArgument.getString(ctx, "desc")))
                    )
                )
            )
            .then(literal("load")
                .requires(PlayerPermissions::canUseStorage)
                .then(argument("player", StringArgument.string())
                    .suggests(BOT_STORE.suggestKeys())
                    .executes(BotCommand::load)
                )
            )
            .then(literal("remove")
                .requires(PlayerPermissions::canUseStorage)
                .then(argument("player", StringArgument.string())
                    .suggests(BOT_STORE.suggestKeys())
                    .executes(BotCommand::remove)
                )
            )
            .then(literal("group")
                .requires(PlayerPermissions::canUseStorage)
                .executes(BotCommand::groupList)
                .then(literal("create")
                    .then(argument("name", StringArgument.greedyString())
                        .executes(BotCommand::groupCreate)
                    )
                )
                .then(literal("generated")
                    .then(argument("name", StringArgument.word())
                        .executes(BotCommand::groupGenerated)
                        .then(argument("count", IntegerArgument.integer(1, 32))
                            .executes(BotCommand::groupGenerated)
                            .then(argument("load", BooleanArgument.bool())
                                .executes(BotCommand::groupGenerated)
                            )
                        )
                    )
                )
                .then(literal("list")
                    .executes(BotCommand::groupList)
                    .then(argument("page", IntegerArgument.integer(1))
                        .executes(BotCommand::groupList)
                    )
                )
                .then(literal("add")
                    .then(argument("bot", StringArgument.string())
                        .suggests(BOT_STORE.suggestKeys())
                        .then(argument("group", StringArgument.greedyString())
                            .suggests(BOT_GROUP_STORE.suggestKeys())
                            .executes(BotCommand::groupAddBot)
                        )
                    )
                )
                .then(literal("remove")
                    .then(argument("bot", StringArgument.string())
                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                            BOT_STORE.tryInit(server);
                            BOT_GROUP_STORE.tryInit(server);
                            List<String> combined = new ArrayList<>(BOT_STORE.keys());
                            combined.addAll(BOT_GROUP_STORE.keys());
                            return SuggestionContext.suggest(combined, builder);
                        }))
                        .executes(BotCommand::groupRemove)
                        .then(argument("group", StringArgument.greedyString())
                            .suggests(BOT_GROUP_STORE.suggestKeys())
                            .executes(BotCommand::groupRemoveBot)
                        )
                    )
                )
                .then(literal("load")
                    .then(argument("group", StringArgument.greedyString())
                        .suggests(BOT_GROUP_STORE.suggestKeys())
                        .executes(BotCommand::groupLoadBot)
                    )
                )
                .then(literal("unload")
                    .then(argument("group", StringArgument.greedyString())
                        .suggests(BOT_GROUP_STORE.suggestKeys())
                        .executes(BotCommand::groupUnloadBot)
                    )
                )
                .then(literal("info")
                    .then(argument("group", StringArgument.greedyString())
                        .suggests(BOT_GROUP_STORE.suggestKeys())
                        .executes(BotCommand::groupInfo)
                    )
                )
            )
            .then(literal("action")
                .requires(PlayerPermissions::canUseStorage)
                .then(argument("player", StringArgument.string())
                    .suggests(BOT_STORE.suggestKeys())
                    .executes(BotCommand::actionList)
                    .then(literal("list")
                        .executes(BotCommand::actionList)
                        .then(argument("page", IntegerArgument.integer(1))
                            .executes(BotCommand::actionList)
                        )
                    )
                    .then(literal("add")
                        .then(carpetActionLoop(dispatcher, BotCommand::actionAdd))
                    )
                    .then(literal("remove")
                        .then(argument("id", LongArgument.longArg())
                            .suggests(SuggestionProviders.serverOnly(BotCommand::suggestActions))
                            .executes(BotCommand::actionRemove)
                        )
                    )
                    .then(literal("startup")
                        .then(literal("toggle")
                            .then(argument("id", LongArgument.longArg())
                                .suggests(SuggestionProviders.serverOnly(BotCommand::suggestActions))
                                .executes(BotCommand::actionStartupToggle)
                                .then(argument("value", BooleanArgument.bool())
                                    .executes(BotCommand::actionStartupToggle)
                                )
                            )
                        )
                        .then(literal("clear")
                            .executes(BotCommand::actionStartupClear)
                        )
                    )
                )
            )
            .then(literal("controller")
                .requires(PlayerPermissions::canUseStorage)
                .executes(BotCommand::controllerList)
                .then(literal("list")
                    .executes(BotCommand::controllerList)
                    .then(argument("player", StringArgument.string())
                        .suggests(BOT_STORE.suggestKeys())
                        .executes(BotCommand::controllerList)
                    )
                )
                .then(controllerOperator(literal("global").requires(PlayerPermissions::canEditGlobalController), dispatcher))
                .then(literal("player")
                    .then(controllerOperator(
                        argument("player", StringArgument.string())
                            .suggests(BOT_STORE.suggestKeys()),
                        dispatcher
                    ))
                )
            )
        );
    }

    private static ArgumentBuilder<CommandSourceStack, ?> controllerOperator(
        ArgumentBuilder<CommandSourceStack, ?> node,
        CommandDispatcher<CommandSourceStack> dispatcher
    ) {
        return node
            .then(literal("set")
                .then(argument("slot", IntegerArgument.integer(3, 26))
                    .then(carpetActionLoop(dispatcher, BotCommand::controllerSet))
                )
            )
            .then(literal("clear")
                .then(literal("all")
                    .executes(BotCommand::controllerClear)
                )
                .then(argument("slot", IntegerArgument.integer(3, 26))
                    .suggests(SuggestionProviders.serverOnly((server, context, builder) ->
                        SuggestionContext.suggest(IntStream.rangeClosed(3, 26).mapToObj(Integer::toString), builder)))
                    .executes(BotCommand::controllerClear)
                )
            );
    }

    private static ArgumentBuilder<CommandSourceStack, ?> carpetActionLoop(
        CommandDispatcher<CommandSourceStack> dispatcher,
        Command<CommandSourceStack> execute
    ) {
        ArgumentBuilder<CommandSourceStack, ?> node = argument("desc", StringArgument.string());
        CommandNode<CommandSourceStack> playerRoot = dispatcher.getRoot().getChild("player");
        CommandNode<CommandSourceStack> playerOperateNode = playerRoot != null ? playerRoot.getChild("player") : null;
        if (playerOperateNode != null) {
            loopCommand(node, playerOperateNode, execute);
        } else {
            node.then(argument("command", StringArgument.greedyString()).executes(execute));
        }
        return node;
    }

    private static void loopCommand(
        ArgumentBuilder<CommandSourceStack, ?> node,
        CommandNode<CommandSourceStack> parent,
        Command<CommandSourceStack> execute
    ) {
        for (CommandNode<CommandSourceStack> child : parent.getChildren()) {
            ArgumentBuilder<CommandSourceStack, ?> builder = child.createBuilder();
            if (builder.getCommand() != null) {
                builder.executes(execute);
            }
            loopCommand(builder, child, execute);
            node.then(builder);
        }
    }

    private static void tryInit(CommandContext<CommandSourceStack> context) {
        initStores(context.getSource().getServer());
    }

    private static CompletableFuture<Suggestions> suggestOnlineFakePlayers(
        MinecraftServer server,
        CommandContext<? extends SuggestionContext> context,
        SuggestionsBuilder builder
    ) {
        List<String> names = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player instanceof FakePlayer) {
                names.add(player.getGameProfile().name());
            }
        }
        return SuggestionContext.suggest(names, builder);
    }

    private static CompletableFuture<Suggestions> suggestActions(
        MinecraftServer server,
        CommandContext<? extends SuggestionContext> context,
        SuggestionsBuilder builder
    ) {
        initStores(server);
        String name = StringArgument.getString(context, "player");
        SavedBotEntry bot = BOT_STORE.getIgnoreCase(name);
        List<String> actionIds = bot == null
            ? List.of()
            : bot.executors().stream().map(it -> String.valueOf(it.id())).toList();
        return SuggestionContext.suggest(actionIds, builder);
    }

    @Nullable
    private static SavedBotEntry getBotOrSendFailure(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        String name = StringArgument.getString(context, "player");
        SavedBotEntry bot = BOT_STORE.getIgnoreCase(name);
        if (bot == null) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.not_exist", name));
        }
        return bot;
    }

    @Nullable
    private static BotActionLookup getBotActionOrSendFailure(CommandContext<CommandSourceStack> context) {
        SavedBotEntry bot = getBotOrSendFailure(context);
        if (bot == null) {
            return null;
        }
        long id = LongArgument.getLong(context, "id");
        BotExecutorEntry executor = bot.executors().stream()
            .filter(it -> it.id() == id)
            .findFirst()
            .orElse(null);
        if (executor == null) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.action.not_found", id, bot.name()));
            return null;
        }
        return new BotActionLookup(bot, executor);
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        BotPageView<SavedBotEntry> page = BotPageView.of(context, BOT_STORE.values());
        String actionPermission = Boolean.toString(PlayerPermissions.canUseStorage(context.getSource()));
        page.sendPageInfo(context, "msg.gca.bot.list", "/bot list", actionPermission);
        return Command.SINGLE_SUCCESS;
    }

    private static int add(CommandContext<CommandSourceStack> context, @Nullable String descArg) throws CommandSyntaxException {
        tryInit(context);
        CommandSourceStack source = context.getSource();
        ServerPlayer target = EntityArgument.getPlayer(context, "player");
        if (!(target instanceof FakePlayer fake)) {
            source.sendFailure(fmtTr("msg.gca.bot.add.not_fake", target.getGameProfile().name()));
            return 0;
        }
        String name = fake.getGameProfile().name();
        if (!FakePlayerAccess.canManage(source, fake)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", name));
            return 0;
        }
        SavedBotEntry existing = BOT_STORE.getIgnoreCase(name);
        if (existing != null && !FakePlayerAccess.canManage(source, source.getServer(), existing)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", existing.name()));
            return 0;
        }
        String effectiveDesc;
        if (descArg != null && !descArg.isBlank()) {
            effectiveDesc = descArg;
        } else if (existing != null && !existing.desc().isBlank()) {
            effectiveDesc = existing.desc();
        } else {
            effectiveDesc = "Saved bot";
        }

        if (existing != null && !existing.name().equals(name)) {
            BOT_STORE.remove(existing.name());
        }
        SavedBotEntry updated = SavedBotEntry.fromFakePlayer(fake, effectiveDesc, true, existing);
        BOT_STORE.update(updated);
        String msgKey = existing != null ? "msg.gca.bot.add.updated" : "msg.gca.bot.add.success";
        source.sendSuccess(() -> fmtTr(msgKey, name), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int save(CommandContext<CommandSourceStack> context, @Nullable String descArg) throws CommandSyntaxException {
        tryInit(context);
        CommandSourceStack source = context.getSource();
        ServerPlayer target = EntityArgument.getPlayer(context, "player");
        if (!(target instanceof FakePlayer fake)) {
            source.sendFailure(fmtTr("msg.gca.bot.add.not_fake", target.getGameProfile().name()));
            return 0;
        }
        String name = fake.getGameProfile().name();
        if (!FakePlayerAccess.canManage(source, fake)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", name));
            return 0;
        }
        SavedBotEntry existing = BOT_STORE.getIgnoreCase(name);
        if (existing != null && !FakePlayerAccess.canManage(source, source.getServer(), existing)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", existing.name()));
            return 0;
        }
        String effectiveDesc;
        if (descArg != null && !descArg.isBlank()) {
            effectiveDesc = descArg;
        } else if (existing != null && !existing.desc().isBlank()) {
            effectiveDesc = existing.desc();
        } else {
            effectiveDesc = "Saved bot";
        }

        if (existing != null && !existing.name().equals(name)) {
            BOT_STORE.remove(existing.name());
        }
        SavedBotEntry saved = SavedBotEntry.fromFakePlayer(fake, effectiveDesc, true, existing);
        BOT_STORE.update(saved);

        // Remove from residents.json and disconnect synchronously so playerdata/<uuid>.dat is saved immediately
        FakePlayerResidentManager.onFakePlayerRemovedExplicitly(fake);
        FakePlayerResidentManager.disconnectSynchronously(fake, Component.literal("Bot saved"));

        source.sendSuccess(() -> fmtTr("msg.gca.bot.save.success", name), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int load(CommandContext<CommandSourceStack> context) {
        SavedBotEntry bot = getBotOrSendFailure(context);
        if (bot == null) {
            return 0;
        }
        return spawnManualBot(context.getSource(), bot, 0) ? Command.SINGLE_SUCCESS : 0;
    }

    private static boolean spawnManualBot(CommandSourceStack source, SavedBotEntry bot, int additionalInFlightFromBatch) {
        MinecraftServer server = source.getServer();
        if (!FakePlayerAccess.canControl(source, server, bot)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_permission", bot.name()));
            return false;
        }
        if (BotSettings.isUnableName(bot.name())) {
            Messenger.m(source, "r This name is not allowed in this server");
            return false;
        }
        if (BotSpawnHelper.isSpawningOrFakeSpawning(bot.name())) {
            source.sendFailure(fmtTr("msg.gca.bot.load.logging", bot.name()));
            return false;
        }
        if (server.getPlayerList().getPlayerByName(bot.name()) != null) {
            source.sendFailure(fmtTr("msg.gca.bot.load.already", bot.name()));
            return false;
        }

        // Check global and per-player bot limits (accounting for async spawns already in flight)
        int globalLimit = BotSettings.limit();
        int totalPendingAndOnline = BotLimits.currentBots(server) + BotSpawnHelper.spawningCount();
        if (globalLimit > 0 && totalPendingAndOnline >= globalLimit) {
            Messenger.m(source, "r Bot number limit exceeded");
            return false;
        }
        if (!BotLimits.canCreate(source, false)) {
            return false;
        }
        if (additionalInFlightFromBatch > 0 && source.getEntity() instanceof ServerPlayer creator) {
            int playerLimit = BotLimits.limitForPlayer(creator);
            if (playerLimit >= 0 && BotLimits.botsCreatedBy(server, creator.getUUID()) + additionalInFlightFromBatch >= playerLimit) {
                Messenger.m(source, "r You have reached your bot limit (", "rb " + playerLimit, "r )");
                return false;
            }
        }

        ServerPlayer issuer = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        boolean success = BotSpawnHelper.spawnBot(server, bot, false, true, issuer);
        if (!success) {
            source.sendFailure(fmtTr("msg.gca.bot.load.failed", bot.name()));
        }
        return success;
    }

    private static int remove(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        CommandSourceStack source = context.getSource();
        String name = StringArgument.getString(context, "player");
        SavedBotEntry existing = BOT_STORE.getIgnoreCase(name);
        if (existing == null) {
            source.sendFailure(fmtTr("msg.gca.bot.remove.not_exist", name));
            return 0;
        }
        if (!FakePlayerAccess.canManage(source, source.getServer(), existing)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", existing.name()));
            return 0;
        }
        BOT_STORE.remove(existing.name());
        source.sendSuccess(() -> fmtTr("msg.gca.bot.remove.success", existing.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    // Group subcommands

    private static boolean canManageGroup(CommandSourceStack source, BotGroupEntry group) {
        ServerPlayer sender = source.getPlayer();
        if (sender == null) {
            return true;
        }
        if (group.creatorUuid().isPresent() && sender.getUUID().equals(group.creatorUuid().get())) {
            return true;
        }
        return PlayerPermissions.canManageOthersOrAllowedByConfig(source);
    }

    @Nullable
    private static GroupNode getGroupNode(CommandContext<CommandSourceStack> context, String groupName) {
        tryInit(context);
        BotGroupEntry groupInfo = BOT_GROUP_STORE.getIgnoreCase(groupName);
        if (groupInfo == null) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.group.not_exist", groupName));
            return null;
        }
        List<SavedBotEntry> bots = groupInfo.bots().stream()
            .map(BOT_STORE::getIgnoreCase)
            .filter(Objects::nonNull)
            .toList();
        if (bots.size() != groupInfo.bots().size()) {
            BOT_GROUP_STORE.update(groupInfo.withBots(bots.stream().map(SavedBotEntry::name).toList()));
        }
        return new GroupNode(groupInfo, bots);
    }

    private static int groupList(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        BotPageView<BotGroupEntry> page = BotPageView.of(context, BOT_GROUP_STORE.values());
        page.sendPageInfo(context, "msg.gca.bot.group.list", "/bot group list");
        return Command.SINGLE_SUCCESS;
    }

    private static int groupCreate(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        CommandSourceStack source = context.getSource();
        String groupName = StringArgument.getString(context, "name");
        if (BOT_GROUP_STORE.containsIgnoreCase(groupName)) {
            source.sendFailure(fmtTr("msg.gca.bot.group.already", groupName));
            return 0;
        }
        ServerPlayer creator = source.getPlayer();
        BOT_GROUP_STORE.update(new BotGroupEntry(
            groupName,
            List.of(),
            creator != null ? Optional.of(creator.getUUID()) : Optional.empty(),
            creator != null ? Optional.of(creator.getGameProfile().name()) : Optional.empty()
        ));
        source.sendSuccess(() -> fmtTr("msg.gca.bot.group.add.success", groupName), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int groupRemove(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        String groupName = StringArgument.getString(context, "bot");
        return removeGroupByName(context.getSource(), groupName);
    }

    private static int removeGroupByName(CommandSourceStack source, String groupName) {
        BotGroupEntry existing = BOT_GROUP_STORE.getIgnoreCase(groupName);
        if (existing == null) {
            source.sendFailure(fmtTr("msg.gca.bot.group.not_exist", groupName));
            return 0;
        }
        if (!canManageGroup(source, existing)) {
            source.sendFailure(fmtTr("msg.sapling.bot.group.no_manage_permission", existing.name()));
            return 0;
        }
        BOT_GROUP_STORE.remove(existing.name());
        source.sendSuccess(() -> fmtTr("msg.gca.bot.group.remove.success", existing.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int groupInfo(CommandContext<CommandSourceStack> context) {
        String groupName = StringArgument.getString(context, "group");
        GroupNode group = getGroupNode(context, groupName);
        if (group == null) {
            return 0;
        }
        BotPageView<SavedBotEntry> page = BotPageView.ofAll(context, group.bots());
        String actionPermission = Boolean.toString(PlayerPermissions.canUseStorage(context.getSource()));
        page.sendPageInfoWithTitleArgs(
            context,
            "msg.gca.bot.group.list.bot",
            new Object[]{group.group().name()},
            "/bot group info " + group.group().name(),
            actionPermission
        );
        return Command.SINGLE_SUCCESS;
    }

    private static int groupAddBot(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        String groupName = StringArgument.getString(context, "group");
        String botName = StringArgument.getString(context, "bot");
        SavedBotEntry bot = BOT_STORE.getIgnoreCase(botName);
        if (bot == null) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.not_exist", botName));
            return 0;
        }
        GroupNode group = getGroupNode(context, groupName);
        if (group == null) {
            return 0;
        }
        CommandSourceStack source = context.getSource();
        if (!canManageGroup(source, group.group())) {
            source.sendFailure(fmtTr("msg.sapling.bot.group.no_manage_permission", group.group().name()));
            return 0;
        }
        if (!FakePlayerAccess.canControl(source, source.getServer(), bot)) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_permission", bot.name()));
            return 0;
        }
        List<String> bots = new ArrayList<>(group.group().bots());
        boolean alreadyPresent = bots.stream().anyMatch(b -> b.equalsIgnoreCase(bot.name()));
        if (alreadyPresent) {
            source.sendFailure(fmtTr("msg.gca.bot.group.bot.add.already", bot.name(), group.group().name()));
            return 0;
        }
        bots.add(bot.name());
        BOT_GROUP_STORE.update(group.group().withBots(bots));
        source.sendSuccess(() -> fmtTr("msg.gca.bot.group.bot.add.success", bot.name(), group.group().name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int groupRemoveBot(CommandContext<CommandSourceStack> context) {
        tryInit(context);
        String botName = StringArgument.getString(context, "bot");
        String groupName = StringArgument.getString(context, "group");

        // Disambiguate '/bot group remove <multi-word group name>' when the group name contains spaces
        if (!BOT_GROUP_STORE.containsIgnoreCase(groupName)) {
            String combinedGroupName = botName + " " + groupName;
            if (BOT_GROUP_STORE.containsIgnoreCase(combinedGroupName)) {
                return removeGroupByName(context.getSource(), combinedGroupName);
            }
        }

        GroupNode group = getGroupNode(context, groupName);
        if (group == null) {
            return 0;
        }
        if (!canManageGroup(context.getSource(), group.group())) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.group.no_manage_permission", group.group().name()));
            return 0;
        }
        List<String> bots = new ArrayList<>(group.group().bots());
        boolean removed = bots.removeIf(b -> b.equalsIgnoreCase(botName));
        if (!removed) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.group.bot.remove.not_exist", botName, group.group().name()));
            return 0;
        }
        BOT_GROUP_STORE.update(group.group().withBots(bots));
        context.getSource().sendSuccess(() -> fmtTr("msg.gca.bot.group.bot.remove.success", botName, group.group().name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int groupLoadBot(CommandContext<CommandSourceStack> context) {
        String groupName = StringArgument.getString(context, "group");
        GroupNode group = getGroupNode(context, groupName);
        if (group == null) {
            return 0;
        }
        CommandSourceStack source = context.getSource();
        int spawned = 0;
        for (SavedBotEntry bot : group.bots()) {
            if (spawnManualBot(source, bot, spawned)) {
                spawned++;
            }
        }
        return spawned;
    }

    private static int groupUnloadBot(CommandContext<CommandSourceStack> context) {
        String groupName = StringArgument.getString(context, "group");
        GroupNode group = getGroupNode(context, groupName);
        if (group == null) {
            return 0;
        }
        CommandSourceStack source = context.getSource();
        if (!PlayerPermissions.canKill(source)) {
            Messenger.m(source, "r You don't have permission to kill fake players");
            return 0;
        }
        PlayerList players = source.getServer().getPlayerList();
        int unloaded = 0;
        boolean deniedAny = false;
        for (SavedBotEntry bot : group.bots()) {
            ServerPlayer player = players.getPlayerByName(bot.name());
            if (!(player instanceof FakePlayer fake)) {
                continue;
            }
            if (!FakePlayerAccess.canKill(source, fake)) {
                deniedAny = true;
                continue;
            }
            FakePlayerResidentManager.onFakePlayerRemovedExplicitly(fake);
            FakePlayerResidentManager.disconnectSynchronously(fake, Component.literal("Manual logout"));
            unloaded++;
        }
        if (unloaded == 0 && deniedAny) {
            source.sendFailure(fmtTr("msg.sapling.bot.group.no_manage_permission", group.group().name()));
            return 0;
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int groupGenerated(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayerOrException();
        tryInit(context);
        String groupName = StringArgument.getString(context, "name");
        int groupCount = getArgOrDefault(() -> IntegerArgument.getInteger(context, "count"), () -> 1);
        boolean groupLoad = getArgOrDefault(() -> BooleanArgument.getBool(context, "load"), () -> true);
        if (BOT_GROUP_STORE.containsIgnoreCase(groupName)) {
            source.sendFailure(fmtTr("msg.gca.bot.group.already", groupName));
            return 0;
        }

        MinecraftServer server = source.getServer();
        List<SavedBotEntry> bots = new ArrayList<>();
        for (int i = 0; i < groupCount; i++) {
            String rawBotName = "bot_%s_%s".formatted(groupName, i);
            String botName = BotSettings.getFullName(rawBotName);
            if (BotSettings.isUnableName(rawBotName) || BotSettings.isUnableName(botName)) {
                Messenger.m(source, "r This name is not allowed in this server");
                continue;
            }
            if (BOT_STORE.containsIgnoreCase(botName) || server.getPlayerList().getPlayerByName(botName) != null) {
                source.sendFailure(fmtTr("msg.gca.bot.load.already", botName));
                continue;
            }
            FakePlayerDataPersistence.PersistedState persisted =
                FakePlayerDataPersistence.inspectByNameNonBlocking(server, botName);
            if (persisted.kind() == FakePlayerDataPersistence.Kind.REAL_PLAYER
                && BotSettings.restrictToCreator()
                && !PlayerPermissions.canActionReal(source)) {
                Messenger.m(source, "r Non OP players can't spawn offline real players");
                continue;
            }
            if (persisted.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED
                && !FakePlayerAccess.canManageOffline(source, server, botName, null, persisted)) {
                source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", botName));
                continue;
            }
            SavedBotEntry bot = SavedBotEntry.fromTemplate(botName, botName, player);
            BOT_STORE.update(bot, false);
            bots.add(bot);
        }
        BOT_STORE.setDirty();
        BOT_GROUP_STORE.update(new BotGroupEntry(
            groupName,
            bots.stream().map(SavedBotEntry::name).toList(),
            Optional.of(player.getUUID()),
            Optional.of(player.getGameProfile().name())
        ));

        if (groupLoad) {
            int spawned = 0;
            for (SavedBotEntry bot : bots) {
                if (spawnManualBot(source, bot, spawned)) {
                    spawned++;
                }
            }
        }
        source.sendSuccess(() -> fmtTr("msg.gca.bot.group.generate.success", groupName), false);
        return bots.size();
    }

    // Action subcommands

    private static int actionList(CommandContext<CommandSourceStack> context) {
        SavedBotEntry bot = getBotOrSendFailure(context);
        if (bot == null) {
            return 0;
        }
        if (!FakePlayerAccess.canControl(context.getSource(), context.getSource().getServer(), bot)) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_permission", bot.name()));
            return 0;
        }
        BotPageView<BotExecutorEntry> page = BotPageView.of(context, bot.executors());
        page.sendPageInfoWithTitleArgs(
            context,
            "msg.gca.bot.action.list",
            new Object[]{bot.name()},
            "/bot action " + bot.name() + " list",
            bot.name()
        );
        return Command.SINGLE_SUCCESS;
    }

    private static int actionAdd(CommandContext<CommandSourceStack> context) {
        SavedBotEntry bot = getBotOrSendFailure(context);
        if (bot == null) {
            return 0;
        }
        if (!FakePlayerAccess.canManage(context.getSource(), context.getSource().getServer(), bot)) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", bot.name()));
            return 0;
        }
        String action = extractTrailingCommandAfterDesc(context);
        if (action == null || action.isEmpty()) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.action.invalid"));
            return 0;
        }
        long id = BotExecutorEntry.nextId(bot.executors());
        String desc = StringArgument.getString(context, "desc");
        List<BotExecutorEntry> executors = new ArrayList<>(bot.executors());
        executors.add(new BotExecutorEntry(id, desc, action, false));
        BOT_STORE.update(bot.withExecutors(executors));
        context.getSource().sendSuccess(() -> fmtTr("msg.gca.bot.action.success", desc, bot.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int actionRemove(CommandContext<CommandSourceStack> context) {
        BotActionLookup lookup = getBotActionOrSendFailure(context);
        if (lookup == null) {
            return 0;
        }
        SavedBotEntry bot = lookup.bot();
        if (!FakePlayerAccess.canManage(context.getSource(), context.getSource().getServer(), bot)) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", bot.name()));
            return 0;
        }
        BotExecutorEntry action = lookup.executor();
        List<BotExecutorEntry> executors = new ArrayList<>(bot.executors());
        executors.removeIf(it -> it.id() == action.id());
        BOT_STORE.update(bot.withExecutors(executors));
        context.getSource().sendSuccess(() -> fmtTr("msg.gca.bot.action.remove.success", action.desc(), bot.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int actionStartupToggle(CommandContext<CommandSourceStack> context) {
        BotActionLookup lookup = getBotActionOrSendFailure(context);
        if (lookup == null) {
            return 0;
        }
        SavedBotEntry bot = lookup.bot();
        if (!FakePlayerAccess.canManage(context.getSource(), context.getSource().getServer(), bot)) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", bot.name()));
            return 0;
        }
        BotExecutorEntry action = lookup.executor();
        boolean set = getArgOrDefault(
            () -> BooleanArgument.getBool(context, "value"),
            () -> !action.startup()
        );
        Component setComponent = tr(set ? "msg.gca.bot.action.startup.set" : "msg.gca.bot.action.startup.not_set");
        if (action.startup() == set) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.action.startup.already", action.desc(), setComponent, bot.name()));
            return 0;
        }
        BotExecutorEntry updatedAction = action.withStartup(set);
        List<BotExecutorEntry> executors = new ArrayList<>(bot.executors());
        for (int i = 0; i < executors.size(); i++) {
            if (executors.get(i).id() == updatedAction.id()) {
                executors.set(i, updatedAction);
                break;
            }
        }
        BOT_STORE.update(bot.withExecutors(executors));
        context.getSource().sendSuccess(() -> fmtTr("msg.gca.bot.action.startup.success", action.desc(), setComponent, bot.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int actionStartupClear(CommandContext<CommandSourceStack> context) {
        SavedBotEntry bot = getBotOrSendFailure(context);
        if (bot == null) {
            return 0;
        }
        if (!FakePlayerAccess.canManage(context.getSource(), context.getSource().getServer(), bot)) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", bot.name()));
            return 0;
        }
        List<BotExecutorEntry> executors = bot.executors().stream()
            .map(it -> it.withStartup(false))
            .toList();
        BOT_STORE.update(bot.withExecutors(executors));
        context.getSource().sendSuccess(() -> fmtTr("msg.gca.bot.action.clear", bot.name()), false);
        return Command.SINGLE_SUCCESS;
    }

    // Controller subcommands

    private static boolean canManageControllerTarget(CommandSourceStack source, String targetBotName) {
        MinecraftServer server = source.getServer();
        SavedBotEntry saved = BOT_STORE.getIgnoreCase(targetBotName);
        if (saved != null) {
            return FakePlayerAccess.canManage(source, server, saved);
        }
        ServerPlayer online = server.getPlayerList().getPlayerByName(targetBotName);
        if (online instanceof FakePlayer onlineFake) {
            return FakePlayerAccess.canManage(source, onlineFake);
        }
        FakePlayerDataPersistence.PersistedState persisted =
            FakePlayerDataPersistence.inspectByNameNonBlocking(server, targetBotName);
        if (persisted.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED) {
            return FakePlayerAccess.canManageOffline(source, server, targetBotName, null, persisted);
        }
        return PlayerPermissions.canManageOthersOrAllowedByConfig(source);
    }

    private static int controllerList(CommandContext<CommandSourceStack> context) {
        BOT_CONTROLLER_STORE.tryInit(context);

        Map<Integer, BotControllerEntry.ControllerNode> controllers = new LinkedHashMap<>();
        BotControllerEntry globalInfo = BOT_CONTROLLER_STORE.get(CONTROLLER_GLOBAL_KEY);
        if (globalInfo != null) {
            controllers.putAll(globalInfo.controllers());
        }

        Optional<String> optionalPlayer = getOptionalArg(() -> StringArgument.getString(context, "player"));
        String effectivePlayerName = null;
        if (optionalPlayer.isPresent()) {
            effectivePlayerName = resolveStoredControllerKey(optionalPlayer.get());
            BotControllerEntry botInfo = BOT_CONTROLLER_STORE.getIgnoreCase(effectivePlayerName);
            if (botInfo != null) {
                effectivePlayerName = botInfo.bot();
                controllers.putAll(botInfo.controllers());
            }
        }

        List<BotControllerEntry.ControllerNode> list = controllers.values().stream()
            .sorted(Comparator.comparingInt(BotControllerEntry.ControllerNode::slot))
            .toList();

        Optional<String> displayOpt = Optional.ofNullable(effectivePlayerName);
        BotPageView.ofAll(context, list).sendPageInfoWithTitleArgs(
            context,
            "msg.gca.bot.controller.list",
            new Object[]{optControllerTargetLabel(displayOpt)},
            "/bot controller list" + displayOpt.map(it -> " " + it).orElse(""),
            effectivePlayerName != null ? new String[]{effectivePlayerName} : new String[0]
        );
        return Command.SINGLE_SUCCESS;
    }

    private static int controllerSet(CommandContext<CommandSourceStack> context) {
        BOT_CONTROLLER_STORE.tryInit(context);

        int slot = IntegerArgument.getInteger(context, "slot");
        String desc = StringArgument.getString(context, "desc");
        String command = extractTrailingCommandAfterDesc(context);
        if (command == null || command.isEmpty()) {
            context.getSource().sendFailure(fmtTr("msg.gca.bot.action.invalid"));
            return 0;
        }

        Optional<String> optionalPlayer = getOptionalArg(() -> StringArgument.getString(context, "player"))
            .map(BotCommand::resolveStoredControllerKey);
        if (optionalPlayer.isEmpty()) {
            if (!PlayerPermissions.canEditGlobalController(context.getSource())) {
                context.getSource().sendFailure(fmtTr("msg.sapling.bot.controller.no_global_permission"));
                return 0;
            }
        } else if (!canManageControllerTarget(context.getSource(), optionalPlayer.get())) {
            context.getSource().sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", optionalPlayer.get()));
            return 0;
        }
        String key = optionalPlayer.orElse(CONTROLLER_GLOBAL_KEY);

        BotControllerEntry existing = optionalPlayer.isPresent()
            ? BOT_CONTROLLER_STORE.getIgnoreCase(key)
            : BOT_CONTROLLER_STORE.get(CONTROLLER_GLOBAL_KEY);

        Map<Integer, BotControllerEntry.ControllerNode> controllers = new LinkedHashMap<>();
        String canonicalKey = key;
        if (existing != null) {
            canonicalKey = existing.bot();
            controllers.putAll(existing.controllers());
        }

        controllers.put(slot, new BotControllerEntry.ControllerNode(slot, desc, command));
        BOT_CONTROLLER_STORE.update(new BotControllerEntry(canonicalKey, controllers));

        Optional<String> labelOpt = optionalPlayer.isPresent() ? Optional.of(canonicalKey) : Optional.empty();
        context.getSource().sendSuccess(
            () -> fmtTr("msg.gca.bot.controller.set.success", slot, optControllerTargetLabel(labelOpt), desc),
            false
        );
        return Command.SINGLE_SUCCESS;
    }

    private static int controllerClear(CommandContext<CommandSourceStack> context) {
        BOT_CONTROLLER_STORE.tryInit(context);
        CommandSourceStack source = context.getSource();

        int slot = getArgOrDefault(
            () -> IntegerArgument.getInteger(context, "slot"),
            () -> -1
        );

        Optional<String> optionalPlayer = getOptionalArg(() -> StringArgument.getString(context, "player"))
            .map(BotCommand::resolveStoredControllerKey);
        if (optionalPlayer.isEmpty()) {
            if (!PlayerPermissions.canEditGlobalController(source)) {
                source.sendFailure(fmtTr("msg.sapling.bot.controller.no_global_permission"));
                return 0;
            }
        } else if (!canManageControllerTarget(source, optionalPlayer.get())) {
            source.sendFailure(fmtTr("msg.sapling.bot.no_manage_permission", optionalPlayer.get()));
            return 0;
        }
        String key = optionalPlayer.orElse(CONTROLLER_GLOBAL_KEY);

        BotControllerEntry info = optionalPlayer.isPresent()
            ? BOT_CONTROLLER_STORE.getIgnoreCase(key)
            : BOT_CONTROLLER_STORE.get(CONTROLLER_GLOBAL_KEY);
        Optional<String> labelOpt = optionalPlayer.isPresent()
            ? Optional.of(info != null ? info.bot() : key)
            : Optional.empty();
        Object targetLabel = optControllerTargetLabel(labelOpt);

        if (info == null) {
            source.sendFailure(fmtTr("msg.gca.bot.controller.not_exist", targetLabel));
            return 0;
        }

        if (slot == -1) {
            BOT_CONTROLLER_STORE.remove(info.bot());
            source.sendSuccess(() -> fmtTr("msg.gca.bot.controller.clear.all", targetLabel), true);
        } else {
            Map<Integer, BotControllerEntry.ControllerNode> controllers = new LinkedHashMap<>(info.controllers());
            BotControllerEntry.ControllerNode removed = controllers.remove(slot);
            if (removed == null) {
                source.sendFailure(fmtTr("msg.gca.bot.controller.slot.not_exist", targetLabel, slot));
                return 0;
            }
            if (controllers.isEmpty()) {
                BOT_CONTROLLER_STORE.remove(info.bot());
            } else {
                BOT_CONTROLLER_STORE.update(new BotControllerEntry(info.bot(), controllers));
            }
            source.sendSuccess(() -> fmtTr("msg.gca.bot.controller.clear", targetLabel, slot, removed.desc()), true);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static String resolveStoredControllerKey(String rawPlayerName) {
        SavedBotEntry saved = BOT_STORE.getIgnoreCase(rawPlayerName);
        if (saved != null) {
            return saved.name();
        }
        BotControllerEntry existing = BOT_CONTROLLER_STORE.getIgnoreCase(rawPlayerName);
        return existing != null ? existing.bot() : rawPlayerName;
    }

    private static Object optControllerTargetLabel(Optional<String> optionalPlayer) {
        return optionalPlayer.<Object>map(s -> s).orElseGet(() -> tr("msg.gca.bot.controller.global"));
    }

    @Nullable
    private static String extractTrailingCommandAfterDesc(CommandContext<CommandSourceStack> context) {
        int descEnd = -1;
        for (ParsedCommandNode<CommandSourceStack> node : context.getNodes()) {
            if ("desc".equals(node.getNode().getName())) {
                descEnd = node.getRange().getEnd();
                break;
            }
        }
        if (descEnd < 0 || descEnd >= context.getInput().length()) {
            return null;
        }
        return context.getInput().substring(descEnd).trim();
    }

    private static <T> Optional<T> getOptionalArg(Supplier<T> getter) {
        try {
            return Optional.ofNullable(getter.get());
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    private static <T> T getArgOrDefault(Supplier<T> getter, Supplier<T> fallback) {
        try {
            return getter.get();
        } catch (IllegalArgumentException ignored) {
            return fallback.get();
        }
    }

    private record GroupNode(BotGroupEntry group, List<SavedBotEntry> bots) {
    }

    private record BotActionLookup(SavedBotEntry bot, BotExecutorEntry executor) {
    }
}
