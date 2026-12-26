package org.leavesmc.leaves.bot;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.Event.Result;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.storage.BotGroupEntry;
import org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent;
import org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent.AccessAction;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FakePlayerAccessTestSuite {

    @AfterEach
    void resetGlobals() throws Exception {
        LeavesConfig.fakeplayer.enable = true;
        LeavesConfig.fakeplayer.commandPlayer = "true";
        LeavesConfig.fakeplayer.restrictToCreator = true;
        for (RegisteredListener listener : FakePlayerAccessCheckEvent.getHandlerList().getRegisteredListeners()) {
            FakePlayerAccessCheckEvent.getHandlerList().unregister(listener);
        }
        setBukkitServer(null);
    }

    @Test
    void fakePlayerServiceIsRegisteredAndRejectsRegularMockPlayer() {
        FakePlayerAccess.registerService();
        FakePlayerService service = FakePlayerService.get();
        assertNotNull(service);
        Player mockBukkitPlayer = mock(Player.class);
        assertFalse(service.isFakePlayer(mockBukkitPlayer));
    }

    @Test
    void botGroupCodecRemainsBackwardCompatibleWithLegacyJson() {
        String legacyGroupJson = """
            {
              "name": "raid_farm",
              "bots": ["BotA", "BotB"]
            }
            """;
        BotGroupEntry legacy = BotGroupEntry.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(legacyGroupJson)).getOrThrow();
        assertEquals("raid_farm", legacy.name());
        assertEquals(List.of("BotA", "BotB"), legacy.bots());
        assertTrue(legacy.creatorUuid().isEmpty());

        UUID creatorId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        BotGroupEntry owned = new BotGroupEntry("gold_farm", List.of("BotC"), Optional.of(creatorId), Optional.of("Alice"));
        JsonElement encoded = BotGroupEntry.CODEC.encodeStart(JsonOps.INSTANCE, owned).getOrThrow();
        BotGroupEntry decoded = BotGroupEntry.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(creatorId, decoded.creatorUuid().orElseThrow());
        assertEquals("Alice", decoded.creatorName().orElseThrow());
    }

    @Test
    void evaluateRespectsRestrictToCreatorConfigAdminOverridesAndPluginEvents() throws Exception {
        UUID aliceId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID bobId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        UUID opId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");

        Server bukkitServer = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(bukkitServer.getPluginManager()).thenReturn(pluginManager);
        doAnswer(invocation -> {
            Event ev = invocation.getArgument(0);
            for (RegisteredListener listener : ev.getHandlers().getRegisteredListeners()) {
                listener.callEvent(ev);
            }
            return null;
        }).when(pluginManager).callEvent(any(Event.class));
        setBukkitServer(bukkitServer);

        Player aliceBukkit = mock(Player.class);
        Player bobBukkit = mock(Player.class);
        Player opBukkit = mock(Player.class);

        // 1. Default restrict-to-creator = true: owner & OP allowed, non-owner denied, system (null creator) denied for non-OP
        LeavesConfig.fakeplayer.restrictToCreator = true;
        for (AccessAction action : AccessAction.values()) {
            assertTrue(eval(aliceId, aliceBukkit, "AliceBot", aliceId, action, null, false));
            assertTrue(eval(opId, opBukkit, "AliceBot", aliceId, action, null, true));
            assertFalse(eval(bobId, bobBukkit, "AliceBot", aliceId, action, null, false));
            assertFalse(eval(bobId, bobBukkit, "SystemBot", null, action, null, false));
            assertTrue(eval(opId, opBukkit, "SystemBot", null, action, null, true));
        }

        // 2. Explicit LuckPerms sapling.bot.*.others grant/negation
        assertTrue(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.CONTROL, Boolean.TRUE, false));
        assertFalse(eval(opId, opBukkit, "AliceBot", aliceId, AccessAction.CONTROL, Boolean.FALSE, true));

        // 3. restrict-to-creator = false: non-owner allowed by default (unless explicitly negated in LuckPerms)
        LeavesConfig.fakeplayer.restrictToCreator = false;
        assertTrue(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.CONTROL, null, false));
        assertTrue(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.INVENTORY, null, false));
        assertTrue(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.MANAGE, null, false));
        assertFalse(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.CONTROL, Boolean.FALSE, false));

        // 4. Plugin FakePlayerAccessCheckEvent overrides both restrict-to-creator = true (ALLOW) and false (DENY)
        AtomicReference<Result> pluginDecision = new AtomicReference<>(Result.ALLOW);
        AtomicReference<AccessAction> observedAction = new AtomicReference<>();
        Plugin dummyPlugin = mock(Plugin.class);
        when(dummyPlugin.isEnabled()).thenReturn(true);
        RegisteredListener listener = new RegisteredListener(
            new Listener() {},
            (l, event) -> {
                if (event instanceof FakePlayerAccessCheckEvent accessEvent) {
                    observedAction.set(accessEvent.getAction());
                    accessEvent.setResult(pluginDecision.get());
                }
            },
            EventPriority.NORMAL,
            dummyPlugin,
            false
        );
        FakePlayerAccessCheckEvent.getHandlerList().register(listener);

        LeavesConfig.fakeplayer.restrictToCreator = true;
        pluginDecision.set(Result.ALLOW);
        assertTrue(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.INVENTORY, null, false));
        assertEquals(AccessAction.INVENTORY, observedAction.get());

        LeavesConfig.fakeplayer.restrictToCreator = false;
        pluginDecision.set(Result.DENY);
        assertFalse(eval(bobId, bobBukkit, "AliceBot", aliceId, AccessAction.CONTROL, null, false));
        assertEquals(AccessAction.CONTROL, observedAction.get());
    }

    @Test
    void persistedPlayerDataLocksItemCarryingBotsReleasesEmptyBotsAndDetectsRealPlayers(@TempDir Path playerDir) throws Exception {
        UUID realPlayerUuid = UUID.fromString("10000000-0000-0000-0000-000000000010");
        UUID lockedBotUuid = UUID.fromString("10000000-0000-0000-0000-000000000020");
        UUID emptyBotUuid = UUID.fromString("10000000-0000-0000-0000-000000000030");
        UUID enderBotUuid = UUID.fromString("10000000-0000-0000-0000-000000000040");
        UUID equipBotUuid = UUID.fromString("10000000-0000-0000-0000-000000000050");
        UUID missingUuid = UUID.fromString("10000000-0000-0000-0000-000000000099");
        UUID aliceCreatorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

        // 1. Missing .dat -> NONE
        assertEquals(
            FakePlayerDataPersistence.Kind.NONE,
            FakePlayerDataPersistence.inspectPlayerDir(playerDir, missingUuid, null).kind()
        );

        // 2. Real player .dat (no SaplingFakePlayer tag) -> REAL_PLAYER
        CompoundTag realTag = new CompoundTag();
        realTag.putString("Dimension", "minecraft:overworld");
        NbtIo.writeCompressed(realTag, playerDir.resolve(realPlayerUuid + ".dat"));
        FakePlayerDataPersistence.PersistedState realState = FakePlayerDataPersistence.inspectPlayerDir(playerDir, realPlayerUuid, null);
        assertEquals(FakePlayerDataPersistence.Kind.REAL_PLAYER, realState.kind());
        assertNull(realState.creatorUuid());

        // 3. Fake player .dat carrying main-inventory item -> FAKE_LOCKED to Alice
        CompoundTag lockedTag = new CompoundTag();
        lockedTag.putString("Dimension", "minecraft:the_nether");
        ListTag pos = new ListTag();
        pos.add(DoubleTag.valueOf(12.5));
        pos.add(DoubleTag.valueOf(64.0));
        pos.add(DoubleTag.valueOf(-30.25));
        lockedTag.put("Pos", pos);
        ListTag inv = new ListTag();
        CompoundTag slotItem = new CompoundTag();
        slotItem.putString("id", "minecraft:diamond_sword");
        slotItem.putInt("count", 1);
        inv.add(slotItem);
        lockedTag.put("Inventory", inv);
        CompoundTag saplingLocked = new CompoundTag();
        saplingLocked.putBoolean(FakePlayerDataPersistence.TAG_FAKE, true);
        saplingLocked.putString(FakePlayerDataPersistence.TAG_CREATOR_UUID, aliceCreatorId.toString());
        saplingLocked.putString(FakePlayerDataPersistence.TAG_CREATOR_NAME, "Alice");
        lockedTag.put(FakePlayerDataPersistence.ROOT_TAG, saplingLocked);
        NbtIo.writeCompressed(lockedTag, playerDir.resolve(lockedBotUuid + ".dat"));

        FakePlayerDataPersistence.PersistedState lockedState = FakePlayerDataPersistence.inspectPlayerDir(playerDir, lockedBotUuid, null);
        assertEquals(FakePlayerDataPersistence.Kind.FAKE_LOCKED, lockedState.kind());
        assertEquals(aliceCreatorId, lockedState.creatorUuid());
        assertEquals("Alice", lockedState.creatorName());
        assertTrue(lockedState.hasCoordinates());
        assertEquals(12.5, lockedState.x());

        // 4. Fake player .dat with ONLY Ender Chest item -> FAKE_LOCKED
        CompoundTag enderTag = new CompoundTag();
        ListTag enderItems = new ListTag();
        enderItems.add(slotItem.copy());
        enderTag.put("EnderItems", enderItems);
        enderTag.put(FakePlayerDataPersistence.ROOT_TAG, saplingLocked.copy());
        NbtIo.writeCompressed(enderTag, playerDir.resolve(enderBotUuid + ".dat"));
        assertEquals(
            FakePlayerDataPersistence.Kind.FAKE_LOCKED,
            FakePlayerDataPersistence.inspectPlayerDir(playerDir, enderBotUuid, null).kind()
        );

        // 5. Fake player .dat with ONLY armor/offhand equipment ( saved under .dat_old fallback ) -> SystemOwned FAKE_LOCKED
        CompoundTag equipTag = new CompoundTag();
        CompoundTag equipment = new CompoundTag();
        equipment.put("head", slotItem.copy());
        equipTag.put("equipment", equipment);
        CompoundTag sysLocked = new CompoundTag();
        sysLocked.putBoolean(FakePlayerDataPersistence.TAG_FAKE, true);
        sysLocked.putBoolean(FakePlayerDataPersistence.TAG_SYSTEM_OWNED, true);
        equipTag.put(FakePlayerDataPersistence.ROOT_TAG, sysLocked);
        NbtIo.writeCompressed(equipTag, playerDir.resolve(equipBotUuid + ".dat_old"));
        FakePlayerDataPersistence.PersistedState sysState = FakePlayerDataPersistence.inspectPlayerDir(playerDir, equipBotUuid, null);
        assertEquals(FakePlayerDataPersistence.Kind.FAKE_LOCKED, sysState.kind());
        assertNull(sysState.creatorUuid());

        // 6. Fake player .dat with completely empty Inventory, equipment, and EnderItems -> FAKE_UNCLAIMED (name released!)
        CompoundTag emptyTag = new CompoundTag();
        emptyTag.put("Inventory", new ListTag());
        emptyTag.put("EnderItems", new ListTag());
        CompoundTag saplingEmpty = new CompoundTag();
        saplingEmpty.putBoolean(FakePlayerDataPersistence.TAG_FAKE, true);
        emptyTag.put(FakePlayerDataPersistence.ROOT_TAG, saplingEmpty);
        NbtIo.writeCompressed(emptyTag, playerDir.resolve(emptyBotUuid + ".dat"));
        FakePlayerDataPersistence.PersistedState emptyState = FakePlayerDataPersistence.inspectPlayerDir(playerDir, emptyBotUuid, null);
        assertEquals(FakePlayerDataPersistence.Kind.FAKE_UNCLAIMED, emptyState.kind());
        assertNull(emptyState.creatorUuid());
    }

    private static boolean eval(
        UUID operatorId,
        Player operatorBukkit,
        String botName,
        UUID creatorId,
        AccessAction action,
        Boolean explicitOthers,
        boolean op
    ) {
        return FakePlayerAccess.evaluate(
            operatorId,
            () -> operatorBukkit,
            botName,
            null,
            creatorId,
            creatorId != null ? "Alice" : null,
            () -> null,
            null,
            action,
            () -> explicitOthers,
            () -> op
        );
    }

    private static void setBukkitServer(Server server) throws Exception {
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        serverField.set(null, server);
    }
}
