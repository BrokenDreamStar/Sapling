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

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import io.papermc.paper.util.KeepAlive;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.OldUsersConverter;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesLogger;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.FakeClientConnection;
import org.leavesmc.leaves.bot.FakePlayer;
import org.leavesmc.leaves.bot.FakePlayerDataPersistence;
import org.leavesmc.leaves.bot.MojangAPI;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spawns a {@link FakePlayer} from a {@link SavedBotEntry} for either resident reload
 * ({@code preserveResidentState == true}) or manual {@code /bot load}
 * ({@code preserveResidentState == false}).
 * <p>
 * Ported from GCA's {@code BotSpawnUtil}.
 */
public final class BotSpawnHelper {

    private static final Set<String> SPAWNING = ConcurrentHashMap.newKeySet();

    private BotSpawnHelper() {
    }

    public static boolean isSpawning(String name) {
        if (name == null) {
            return false;
        }
        if (SPAWNING.contains(name)) {
            return true;
        }
        for (String pending : SPAWNING) {
            if (pending.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isSpawningOrFakeSpawning(String name) {
        return isSpawning(name) || FakePlayer.isSpawningPlayer(name);
    }

    public static int spawningCount() {
        return SPAWNING.size();
    }

    public static void clearSpawning() {
        SPAWNING.clear();
    }

    public static boolean spawnBot(MinecraftServer server, SavedBotEntry entry) {
        return spawnBot(server, entry, false, true, null);
    }

    public static boolean spawnBot(
        MinecraftServer server,
        SavedBotEntry entry,
        boolean preserveResidentState,
        boolean applyAction,
        @Nullable ServerPlayer commandIssuer
    ) {
        ServerLevel initialLevel = server.getLevel(entry.dimension());
        if (initialLevel == null) {
            return false;
        }

        String username = entry.name();
        if (isSpawningOrFakeSpawning(username)) {
            return false;
        }

        UUID uuid;
        boolean useAuth = server.isDedicatedServer() && server.usesAuthentication();
        server.services().nameToIdCache().resolveOfflineUsers(false);
        try {
            uuid = OldUsersConverter.convertMobOwnerIfNecessary(server, username);
        } finally {
            server.services().nameToIdCache().resolveOfflineUsers(useAuth);
        }

        if (uuid == null && BotSettings.allowSpawningOfflinePlayers()) {
            uuid = UUIDUtil.createOfflinePlayerUUID(username);
        }
        if (uuid == null) {
            return false;
        }

        GameProfile fallbackProfile = new GameProfile(uuid, username);
        String spawningName = fallbackProfile.name();
        SPAWNING.add(spawningName);

        CompletableFuture<ProfileAndSkin> profileFuture = fetchGameProfile(server, fallbackProfile.id())
            .thenApply(resolved -> new ProfileAndSkin(resolved, null));
        if (BotSettings.useSkinCache()) {
            String skinName = entry.skinName().filter(s -> !s.isBlank()).orElse(username);
            profileFuture = profileFuture.thenCombine(
                MojangAPI.getSkinAsync(skinName),
                (profileAndSkin, skin) -> new ProfileAndSkin(profileAndSkin.profile(), skin)
            );
        }

        profileFuture.whenCompleteAsync((profileAndSkin, throwable) -> {
            try {
                if (throwable != null) {
                    LeavesLogger.LOGGER.warn("Failed to resolve profile for saved bot {}", spawningName, throwable);
                    return;
                }
                if (!server.isRunning() || server.isStopped() || !BotSettings.isEnabled()) {
                    return;
                }

                GameProfile resolved = (profileAndSkin == null || profileAndSkin.profile().name().isEmpty())
                    ? fallbackProfile
                    : profileAndSkin.profile();
                if (profileAndSkin != null && profileAndSkin.skin() != null) {
                    resolved = withSkin(resolved, profileAndSkin.skin());
                }

                if (server.getPlayerList().getPlayerByName(resolved.name()) != null
                    || server.getPlayerList().getPlayer(resolved.id()) != null) {
                    return;
                }

                ServerLevel targetLevel = server.getLevel(entry.dimension());
                if (targetLevel == null) {
                    return;
                }

                placeAndRestoreBot(server, targetLevel, entry, resolved, preserveResidentState, applyAction, commandIssuer);
            } finally {
                SPAWNING.remove(spawningName);
            }
        }, server);
        return true;
    }

    private static void placeAndRestoreBot(
        MinecraftServer server,
        ServerLevel targetLevel,
        SavedBotEntry entry,
        GameProfile profile,
        boolean preserveResidentState,
        boolean applyAction,
        @Nullable ServerPlayer commandIssuer
    ) {
        FakePlayerResidentManager.clearExplicitRemovalTracking(profile.name(), profile.id());

        FakePlayer instance = FakePlayer.respawnFake(server, targetLevel, profile, ClientInformation.createDefault());
        SavedBotEntry resolvedEntry = entry.pos() == null ? entry.withPos(instance.position()) : entry;
        Vec3 targetPos = resolvedEntry.pos();
        Vec2 targetFacing = resolvedEntry.facing() != null ? resolvedEntry.facing() : Vec2.ZERO;

        instance.creatorUuid = resolvedEntry.creatorUuid().orElse(null);
        instance.creatorName = resolvedEntry.creatorName().orElse(null);
        FakePlayerDataPersistence.PersistedState persisted = FakePlayerDataPersistence.inspect(server, instance.nameAndId());
        if (instance.creatorUuid == null
            && persisted.kind() == FakePlayerDataPersistence.Kind.FAKE_LOCKED
            && persisted.creatorUuid() != null) {
            instance.creatorUuid = persisted.creatorUuid();
            instance.creatorName = persisted.creatorName();
        }
        instance.quotaOwnerUuid = (!preserveResidentState && commandIssuer != null)
            ? commandIssuer.getUUID()
            : instance.creatorUuid;
        if (!preserveResidentState && commandIssuer != null) {
            instance.setController(commandIssuer);
        } else if (preserveResidentState && persisted.controllerUuid() != null) {
            instance.controllerUuid = persisted.controllerUuid();
            instance.controllerName = persisted.controllerName();
        } else {
            instance.controllerUuid = instance.creatorUuid;
            instance.controllerName = instance.creatorName;
        }
        instance.notSleepTicks = preserveResidentState ? resolvedEntry.notSleepTicks() : 0;

        instance.fixStartingPosition = () -> instance.snapTo(
            targetPos.x, targetPos.y, targetPos.z, targetFacing.y, targetFacing.x
        );

        server.getPlayerList().placeNewPlayer(
            new FakeClientConnection(PacketFlow.SERVERBOUND),
            instance,
            new CommonListenerCookie(
                profile,
                0,
                instance.clientInformation(),
                false,
                null,
                new HashSet<>(),
                new KeepAlive()
            )
        );

        LoadedPlayerDataState loadedState = loadPlayerData(instance);

        if (preserveResidentState) {
            // Resident reload: preserve exact playerdata (inventory, food, XP, ender pearls, mounted vehicle).
            boolean sameDimension = loadedState.savedDimension()
                .map(dim -> dim.equals(targetLevel.dimension()))
                .orElse(true);
            if (!loadedState.hadPlayerData() || !loadedState.hadSavedPosition() || !sameDimension) {
                instance.teleportTo(
                    targetLevel,
                    targetPos.x,
                    targetPos.y,
                    targetPos.z,
                    Set.of(),
                    targetFacing.y,
                    targetFacing.x,
                    true
                );
            } else {
                targetLevel.getChunkSource().move(instance);
            }

            if (resolvedEntry.health().isPresent() && resolvedEntry.health().get() > 0.0F) {
                instance.setHealth(Math.min(resolvedEntry.health().get(), instance.getMaxHealth()));
            } else if (!loadedState.hadPlayerData() || instance.getHealth() <= 0.0F) {
                instance.setHealth(20.0F);
            }
            instance.notSleepTicks = resolvedEntry.notSleepTicks();
        } else {
            // Manual /bot load: match GCA BotSpawnUtil semantics (dismount & teleport to saved entry coordinates).
            instance.stopRiding();
            instance.teleportTo(
                targetLevel,
                targetPos.x,
                targetPos.y,
                targetPos.z,
                Set.of(),
                targetFacing.y,
                targetFacing.x,
                true
            );
            float health = resolvedEntry.health().filter(h -> h > 0.0F).orElse(20.0F);
            instance.setHealth(Math.min(health, instance.getMaxHealth()));
        }

        instance.unsetRemoved();
        AttributeInstance stepHeight = instance.getAttribute(Attributes.STEP_HEIGHT);
        if (stepHeight != null) {
            stepHeight.setBaseValue(0.6F);
        }
        instance.gameMode.changeGameModeForPlayer(resolvedEntry.mode(), org.bukkit.event.player.PlayerGameModeChangeEvent.Cause.UNKNOWN, null);
        instance.getAbilities().flying = resolvedEntry.flying();
        instance.onUpdateAbilities();
        instance.getEntityData().set(Player.DATA_PLAYER_MODE_CUSTOMISATION, (byte) 0x7f);

        BotSettings.applySimulationDistance(instance);

        server.getPlayerList().broadcastAll(
            new ClientboundRotateHeadPacket(instance, (byte) (instance.yHeadRot * 256 / 360)),
            targetLevel.dimension()
        );
        server.getPlayerList().broadcastAll(
            ClientboundEntityPositionSyncPacket.of(instance),
            targetLevel.dimension()
        );
        instance.renderData();

        if (applyAction) {
            applyStartupOrSnapshotActions(server, instance, resolvedEntry);
        }
    }

    private static void applyStartupOrSnapshotActions(MinecraftServer server, FakePlayer instance, SavedBotEntry entry) {
        List<BotExecutorEntry> startups = entry.getStartups();
        if (startups.isEmpty()) {
            entry.actions().applyTo(instance.actionPack);
            return;
        }
        CommandSourceStack source = server.createCommandSourceStack()
            .withPosition(instance.position())
            .withRotation(instance.getRotationVector())
            .withLevel(instance.level());
        for (BotExecutorEntry startup : startups) {
            server.getCommands().performPrefixedCommand(source, startup.command(entry.name()));
        }
    }

    private static LoadedPlayerDataState loadPlayerData(FakePlayer player) {
        try (ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(player.problemPath(), LeavesLogger.LOGGER)) {
            Optional<CompoundTag> optionalTag = player.level().getServer().getPlayerList().loadPlayerData(player.nameAndId());
            if (optionalTag.isEmpty()) {
                return new LoadedPlayerDataState(false, false, Optional.empty());
            }
            CompoundTag compoundTag = optionalTag.get();
            boolean hadPos = compoundTag.contains("Pos");
            ValueInput valueInput = TagValueInput.create(scopedCollector, player.registryAccess(), compoundTag);
            Optional<ResourceKey<Level>> savedDim = valueInput.read("Dimension", ResourceKey.codec(Registries.DIMENSION));
            player.load(valueInput);
            player.loadAndSpawnEnderPearls(valueInput);
            player.loadAndSpawnParentVehicle(valueInput);
            return new LoadedPlayerDataState(true, hadPos, savedDim);
        }
    }

    private static CompletableFuture<GameProfile> fetchGameProfile(MinecraftServer server, UUID id) {
        ResolvableProfile resolvable = ResolvableProfile.createUnresolved(id);
        return resolvable.resolveProfile(server.services().profileResolver());
    }

    private static GameProfile withSkin(GameProfile profile, String[] skin) {
        if (skin == null || skin.length < 2) {
            return profile;
        }
        ImmutableMultimap.Builder<String, Property> builder = ImmutableMultimap.builder();
        for (Map.Entry<String, Property> entry : profile.properties().entries()) {
            if (!"textures".equals(entry.getKey())) {
                builder.put(entry);
            }
        }
        builder.put("textures", new Property("textures", skin[0], skin[1]));
        return new GameProfile(profile.id(), profile.name(), new PropertyMap(builder.build()));
    }

    private record ProfileAndSkin(GameProfile profile, String @Nullable [] skin) {
    }

    private record LoadedPlayerDataState(
        boolean hadPlayerData,
        boolean hadSavedPosition,
        Optional<ResourceKey<Level>> savedDimension
    ) {
    }
}
