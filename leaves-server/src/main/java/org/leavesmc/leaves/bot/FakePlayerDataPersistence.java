package org.leavesmc.leaves.bot;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueOutput;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.jspecify.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * Persists and inspects fake-player identity and item-bound creator ownership inside vanilla
 * {@code playerdata/<uuid>.dat} NBT without mutating files on read.
 * <p>
 * Rules:
 * <ul>
 *   <li>Real players (and {@code /player <self> shadow} entities) never write {@link #ROOT_TAG};
 *       an existing {@code .dat} lacking {@link #ROOT_TAG} is recognized as {@link Kind#REAL_PLAYER}.</li>
 *   <li>Non-shadow {@link FakePlayer}s always write {@code SaplingFakePlayer.Fake = true}.</li>
 *   <li>When a {@link FakePlayer} saves while carrying any item in its inventory, equipment, or
 *       ender chest, {@code CreatorUuid}/{@code CreatorName} (or {@code SystemOwned = true} for
 *       console-created bots) is persisted so unprivileged strangers cannot hijack its items after
 *       {@code /player <bot> kill}.</li>
 *   <li>When a {@link FakePlayer} saves with a completely empty inventory, equipment, and ender
 *       chest, creator lock tags are omitted ({@link Kind#FAKE_UNCLAIMED}) so common bot names are
 *       automatically released for reuse.</li>
 * </ul>
 */
public final class FakePlayerDataPersistence {

    public static final String ROOT_TAG = "SaplingFakePlayer";
    public static final String TAG_FAKE = "Fake";
    public static final String TAG_CREATOR_UUID = "CreatorUuid";
    public static final String TAG_CREATOR_NAME = "CreatorName";
    public static final String TAG_CONTROLLER_UUID = "ControllerUuid";
    public static final String TAG_CONTROLLER_NAME = "ControllerName";
    public static final String TAG_SYSTEM_OWNED = "SystemOwned";

    public enum Kind {
        /** No {@code playerdata/<uuid>.dat} exists on disk. */
        NONE,
        /** A {@code .dat} file exists without {@code SaplingFakePlayer.Fake = true} (offline real player). */
        REAL_PLAYER,
        /** A fake-player {@code .dat} exists with no stored items or no creator lock (freely reusable name). */
        FAKE_UNCLAIMED,
        /** A fake-player {@code .dat} exists carrying stored items and locked to its creator (or system). */
        FAKE_LOCKED
    }

    public record PersistedState(
        Kind kind,
        @Nullable UUID creatorUuid,
        @Nullable String creatorName,
        @Nullable UUID controllerUuid,
        @Nullable String controllerName,
        @Nullable String dimensionId,
        double x,
        double y,
        double z,
        float yRot,
        float xRot,
        boolean hasCoordinates
    ) {
        public static final PersistedState NONE = new PersistedState(
            Kind.NONE, null, null, null, null, null, 0.0, 0.0, 0.0, 0.0F, 0.0F, false
        );

        public @Nullable Location resolveLocation(MinecraftServer server) {
            if (!this.hasCoordinates || this.dimensionId == null) {
                return null;
            }
            Identifier dimIdentifier = Identifier.tryParse(this.dimensionId);
            if (dimIdentifier == null) {
                return null;
            }
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, dimIdentifier);
            ServerLevel level = server.getLevel(key);
            if (level == null) {
                return null;
            }
            return new Location(level.getWorld(), this.x, this.y, this.z, this.yRot, this.xRot);
        }
    }

    private FakePlayerDataPersistence() {
    }

    public static void writeFakePlayerNbt(FakePlayer player, ValueOutput output) {
        if (player.isAShadow) {
            return;
        }
        ValueOutput tag = output.child(ROOT_TAG);
        tag.putBoolean(TAG_FAKE, true);
        if (BotSettings.isResident() && player.controllerUuid != null) {
            tag.putString(TAG_CONTROLLER_UUID, player.controllerUuid.toString());
            if (player.controllerName != null && !player.controllerName.isBlank()) {
                tag.putString(TAG_CONTROLLER_NAME, player.controllerName);
            }
        }
        if (!player.hasStoredItems()) {
            return;
        }
        if (player.creatorUuid != null) {
            tag.putString(TAG_CREATOR_UUID, player.creatorUuid.toString());
            if (player.creatorName != null && !player.creatorName.isBlank()) {
                tag.putString(TAG_CREATOR_NAME, player.creatorName);
            }
        } else {
            tag.putBoolean(TAG_SYSTEM_OWNED, true);
        }
    }

    public static PersistedState inspect(MinecraftServer server, NameAndId profile) {
        Path playerDir = server.getPlayerList().playerIo.getPlayerDir().toPath();
        boolean checkOfflineFallback = Bukkit.getServer() != null && Bukkit.getOnlineMode();
        UUID offlineFallback = checkOfflineFallback ? UUIDUtil.createOfflinePlayerUUID(profile.name()) : null;
        return inspectPlayerDir(playerDir, profile.id(), offlineFallback);
    }

    /**
     * Resolves a bot name against {@code usercache.json} in memory (never triggering Mojang HTTP requests)
     * or deterministic offline UUID, and inspects its {@code playerdata} state.
     */
    public static PersistedState inspectByNameNonBlocking(MinecraftServer server, String botName) {
        NameAndId cached = server.services().nameToIdCache().getIfCached(botName);
        if (cached != null) {
            PersistedState fromCache = inspect(server, cached);
            if (fromCache.kind() != Kind.NONE) {
                return fromCache;
            }
        }
        Path playerDir = server.getPlayerList().playerIo.getPlayerDir().toPath();
        UUID offlineUuid = UUIDUtil.createOfflinePlayerUUID(botName);
        if (cached != null && offlineUuid.equals(cached.id())) {
            return PersistedState.NONE;
        }
        return inspectPlayerDir(playerDir, offlineUuid, null);
    }

    public static PersistedState inspectPlayerDir(
        Path playerDir,
        UUID primaryUuid,
        @Nullable UUID fallbackOfflineUuid
    ) {
        CompoundTag tag = readPlayerCompoundReadOnly(playerDir, primaryUuid);
        if (tag == null && fallbackOfflineUuid != null && !fallbackOfflineUuid.equals(primaryUuid)) {
            tag = readPlayerCompoundReadOnly(playerDir, fallbackOfflineUuid);
        }
        return inspectCompound(tag);
    }

    private static @Nullable CompoundTag readPlayerCompoundReadOnly(Path playerDir, UUID uuid) {
        CompoundTag primary = readCompressedIfRegularFile(playerDir.resolve(uuid + ".dat"));
        if (primary != null) {
            return primary;
        }
        return readCompressedIfRegularFile(playerDir.resolve(uuid + ".dat_old"));
    }

    private static @Nullable CompoundTag readCompressedIfRegularFile(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        } catch (Exception ignored) {
            return null;
        }
    }

    public static PersistedState inspectCompound(@Nullable CompoundTag root) {
        if (root == null) {
            return PersistedState.NONE;
        }

        String dimensionId = root.getString("Dimension").orElse(null);
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        boolean hasCoords = false;
        Optional<ListTag> posOpt = root.getList("Pos");
        if (posOpt.isPresent() && posOpt.get().size() >= 3) {
            ListTag pos = posOpt.get();
            x = pos.getDoubleOr(0, 0.0);
            y = pos.getDoubleOr(1, 0.0);
            z = pos.getDoubleOr(2, 0.0);
            hasCoords = true;
        }

        float yRot = 0.0F;
        float xRot = 0.0F;
        Optional<ListTag> rotOpt = root.getList("Rotation");
        if (rotOpt.isPresent() && rotOpt.get().size() >= 2) {
            ListTag rot = rotOpt.get();
            yRot = rot.getFloat(0).orElse(0.0F);
            xRot = rot.getFloat(1).orElse(0.0F);
        }

        Optional<CompoundTag> saplingOpt = root.getCompound(ROOT_TAG);
        if (saplingOpt.isEmpty() || !saplingOpt.get().getBoolean(TAG_FAKE).orElse(false)) {
            return new PersistedState(Kind.REAL_PLAYER, null, null, null, null, dimensionId, x, y, z, yRot, xRot, hasCoords);
        }

        CompoundTag sapling = saplingOpt.get();
        UUID controllerUuid = sapling.getString(TAG_CONTROLLER_UUID).map(FakePlayerDataPersistence::parseUuidQuietly).orElse(null);
        String controllerName = sapling.getString(TAG_CONTROLLER_NAME).filter(s -> !s.isBlank()).orElse(null);

        if (!compoundHasStoredItems(root)) {
            return new PersistedState(
                Kind.FAKE_UNCLAIMED, null, null, controllerUuid, controllerName, dimensionId, x, y, z, yRot, xRot, hasCoords
            );
        }

        UUID creatorUuid = sapling.getString(TAG_CREATOR_UUID).map(FakePlayerDataPersistence::parseUuidQuietly).orElse(null);
        String creatorName = sapling.getString(TAG_CREATOR_NAME).filter(s -> !s.isBlank()).orElse(null);
        boolean systemOwned = sapling.getBoolean(TAG_SYSTEM_OWNED).orElse(false);

        if (creatorUuid != null || systemOwned) {
            return new PersistedState(
                Kind.FAKE_LOCKED,
                creatorUuid,
                creatorName,
                controllerUuid != null ? controllerUuid : creatorUuid,
                controllerName != null ? controllerName : creatorName,
                dimensionId,
                x,
                y,
                z,
                yRot,
                xRot,
                hasCoords
            );
        }

        return new PersistedState(
            Kind.FAKE_UNCLAIMED, null, null, controllerUuid, controllerName, dimensionId, x, y, z, yRot, xRot, hasCoords
        );
    }

    public static boolean compoundHasStoredItems(CompoundTag root) {
        boolean hasInventory = root.getList("Inventory").map(list -> !list.isEmpty()).orElse(false);
        if (hasInventory) {
            return true;
        }
        boolean hasEquipment = root.getCompound("equipment").map(comp -> !comp.isEmpty()).orElse(false);
        if (hasEquipment) {
            return true;
        }
        return root.getList("EnderItems").map(list -> !list.isEmpty()).orElse(false);
    }

    private static @Nullable UUID parseUuidQuietly(@Nullable String raw) {
        if (raw == null || raw.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
