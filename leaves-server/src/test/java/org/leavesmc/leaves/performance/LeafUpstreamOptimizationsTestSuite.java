package org.leavesmc.leaves.performance;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.SpecialDates;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkSpreader;
import net.minecraft.world.level.block.entity.SculkCatalystBlockEntity;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.block.entity.SculkShriekerBlockEntity;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.config.annotations.GlobalConfig;
import org.leavesmc.leaves.lithium.common.util.collections.FixedChunkAccessSectionBitBuffer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class LeafUpstreamOptimizationsTestSuite {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void resetDefaults() {
        LeavesConfig.performance.skipCanSeeCheckIfEmpty = true;
        LeavesConfig.performance.skipUnchangedMovementCheck = true;
        LeavesConfig.performance.skipFireSpreadCheckWhenDisabled = true;
        LeavesConfig.performance.cacheSpecialDates = true;
        LeavesConfig.performance.cacheSheepOffspringColor = true;
        LeavesConfig.performance.skipRedundantMapAndStatsCopy = true;
        LeavesConfig.performance.sleepingBlockEntity = false;
        SpecialDates.clearCache();
    }

    @Test
    void configKeysAndDefaultsMatchSpec() throws Exception {
        LeavesConfig.PerformanceConfig perf = new LeavesConfig.PerformanceConfig();
        Map<String, Boolean> expectedDefaults = new HashMap<>(Map.of(
            "skip-can-see-check-if-empty", true,
            "skip-unchanged-movement-check", true,
            "skip-fire-spread-check-when-disabled", true,
            "cache-special-dates", true,
            "cache-sheep-offspring-color", true,
            "skip-redundant-map-and-stats-copy", true
        ));
        expectedDefaults.putAll(Map.of(
            "skip-inactive-entity-navigations", true,
            "cache-moving-block-shapes", true,
            "optimize-game-event-dispatch", true,
            "optimize-pathing", true,
            "optimize-non-poi-block-search", true,
            "optimize-brain", true,
            "optimize-inside-block-effects", true,
            "combine-heightmap-updates", true,
            "optimize-chunk-tick-scheduler", true
        ));
        Set<String> expectedLocked = Set.of("optimize-chunk-tick-scheduler");

        int matched = 0;
        for (Field field : LeavesConfig.PerformanceConfig.class.getDeclaredFields()) {
            GlobalConfig annotation = field.getAnnotation(GlobalConfig.class);
            if (annotation != null && expectedDefaults.containsKey(annotation.value())) {
                field.setAccessible(true);
                assertEquals(expectedDefaults.get(annotation.value()), field.getBoolean(perf), "Default mismatch for " + annotation.value());
                assertEquals(expectedLocked.contains(annotation.value()), annotation.lock(), "Lock mismatch for " + annotation.value());
                matched++;
            }
        }
        assertEquals(expectedDefaults.size(), matched);
    }

    @Test
    void specialDatesCacheMatchesUncachedOutputs() {
        SpecialDates.clearCache();
        LeavesConfig.performance.cacheSpecialDates = false;
        var uncachedDay = SpecialDates.dayNow();
        boolean uncachedHalloween = SpecialDates.isHalloween();
        boolean uncachedChristmas = SpecialDates.isExtendedChristmas();

        LeavesConfig.performance.cacheSpecialDates = true;
        assertEquals(uncachedDay, SpecialDates.dayNow());
        assertEquals(uncachedHalloween, SpecialDates.isHalloween());
        assertEquals(uncachedChristmas, SpecialDates.isExtendedChristmas());
    }

    @Test
    void canSeeSkipsGetUniqueIdWhenHiddenMapIsEmptyAndPreservesTruthTable() throws Exception {
        CraftPlayer player = mock(CraftPlayer.class);
        Field hiddenField = CraftPlayer.class.getDeclaredField("invertedVisibilityEntities");
        hiddenField.setAccessible(true);
        Map<UUID, Set<?>> hiddenMap = new HashMap<>();
        hiddenField.set(player, hiddenMap);
        doCallRealMethod().when(player).canSee(any(Entity.class));

        Entity visibleEntity = mock(Entity.class);
        when(visibleEntity.isVisibleByDefault()).thenReturn(true);

        Entity invisibleByDefaultEntity = mock(Entity.class);
        when(invisibleByDefaultEntity.isVisibleByDefault()).thenReturn(false);

        // When hiddenMap is empty, getUniqueId() must never be invoked
        LeavesConfig.performance.skipCanSeeCheckIfEmpty = true;
        assertTrue(player.canSee(visibleEntity));
        assertFalse(player.canSee(invisibleByDefaultEntity));
        verify(visibleEntity, never()).getUniqueId();
        verify(invisibleByDefaultEntity, never()).getUniqueId();

        // When hiddenMap has an entry, inverted visibility works identically to unoptimized branch
        UUID targetUuid = UUID.randomUUID();
        when(visibleEntity.getUniqueId()).thenReturn(targetUuid);
        hiddenMap.put(targetUuid, Set.of());

        assertFalse(player.canSee(visibleEntity));
        LeavesConfig.performance.skipCanSeeCheckIfEmpty = false;
        assertFalse(player.canSee(visibleEntity));
        verify(visibleEntity, times(2)).getUniqueId();
    }

    @Test
    void sheepColorCacheMemoizesNullAndNonNullResultsInvalidatesAndPreservesRngSequence() throws Exception {
        RecipeManager recipeManager = mock(RecipeManager.class);
        doCallRealMethod().when(recipeManager).sapling$getOrComputeSheepColorMix(any(), any(), any());
        doCallRealMethod().when(recipeManager).sapling$invalidateSheepColorCache();

        Field valuesField = RecipeManager.class.getDeclaredField("sapling$sheepColorMixValues");
        Field computedField = RecipeManager.class.getDeclaredField("sapling$sheepColorMixComputed");
        valuesField.setAccessible(true);
        computedField.setAccessible(true);

        // Pre-populate two cached entries via real cache arrays:
        // RED + WHITE -> PINK (non-null mix), WHITE + WHITE -> null, BLUE + GREEN -> null
        DyeColor[] values = new DyeColor[256];
        boolean[] computed = new boolean[256];
        int redWhiteIdx = (DyeColor.RED.ordinal() << 4) | DyeColor.WHITE.ordinal();
        int whiteWhiteIdx = (DyeColor.WHITE.ordinal() << 4) | DyeColor.WHITE.ordinal();
        int blueGreenIdx = (DyeColor.BLUE.ordinal() << 4) | DyeColor.GREEN.ordinal();
        values[redWhiteIdx] = DyeColor.PINK;
        computed[redWhiteIdx] = true;
        values[whiteWhiteIdx] = null;
        computed[whiteWhiteIdx] = true;
        values[blueGreenIdx] = null;
        computed[blueGreenIdx] = true;
        valuesField.set(recipeManager, values);
        computedField.set(recipeManager, computed);

        ServerLevel cachedLevel = mock(ServerLevel.class);
        RandomSource cachedRng = RandomSource.create(20261224L);
        when(cachedLevel.getRandom()).thenReturn(cachedRng);
        when(cachedLevel.recipeAccess()).thenReturn(recipeManager);

        RandomSource baselineRng = RandomSource.create(20261224L);

        // 1. Mixed pair (RED + WHITE -> PINK): returns cached PINK without touching registries/recipes or advancing RNG
        LeavesConfig.performance.cacheSheepOffspringColor = true;
        for (int i = 0; i < 10; i++) {
            assertEquals(DyeColor.PINK, DyeColor.getMixedColor(cachedLevel, DyeColor.RED, DyeColor.WHITE));
        }

        // 2. Same-color & unmixable pairs (cached null): MUST still advance level.getRandom().nextBoolean() every time
        for (int i = 0; i < 32; i++) {
            DyeColor c1 = (i % 2 == 0) ? DyeColor.WHITE : DyeColor.BLUE;
            DyeColor c2 = (i % 2 == 0) ? DyeColor.WHITE : DyeColor.GREEN;
            DyeColor actual = DyeColor.getMixedColor(cachedLevel, c1, c2);
            DyeColor expected = baselineRng.nextBoolean() ? c1 : c2;
            assertEquals(expected, actual, "RNG sequence diverged at iteration " + i);
        }
        assertEquals(baselineRng.nextLong(), cachedRng.nextLong(), "Subsequent world RNG state must be identical");

        // 3. Invalidation clears both arrays so future recipe reloads recompute cleanly
        assertNotNull(valuesField.get(recipeManager));
        recipeManager.sapling$invalidateSheepColorCache();
        assertNull(valuesField.get(recipeManager));
        assertNull(computedField.get(recipeManager));
    }

    @Test
    void fixedChunkAccessSectionBitBufferUsesHorizontalRangeForPositiveZ() {
        // Regression test for +Z boundary truncation & (+X, +Z) IndexOutOfBoundsException when verticalRange < horizontalRange
        BlockPos center = new BlockPos(360, -56, 360); // chunk (22, 22), local (8, 8, 8)
        FixedChunkAccessSectionBitBuffer buffer = new FixedChunkAccessSectionBitBuffer(center, 23, 3);

        assertEquals(21, buffer.xMin);
        assertEquals(3, buffer.xLength, "X chunks must cover [21, 22, 23]");
        assertEquals(21, buffer.zMin);
        assertEquals(3, buffer.zLength, "+Z chunks must use horizontalRangeInclusive and cover [21, 22, 23]");
        assertEquals(9, buffer.numChunks);

        boolean sawSouthEastChunk = false;
        for (long cp : buffer.getChunkPosInRange()) {
            if (ChunkPos.getX(cp) == 23 && ChunkPos.getZ(cp) == 23) {
                sawSouthEastChunk = true;
            }
        }
        assertTrue(sawSouthEastChunk, "Chunk iterator must include (+X, +Z) corner chunk (23, 23)");

        // Accessing (+X, +Z) corner within searchRange=23 must not throw IndexOutOfBoundsException
        BlockPos southEastPos = new BlockPos(380, -56, 375);
        assertDoesNotThrow(() -> buffer.getChunkAccess(southEastPos));
        assertDoesNotThrow(() -> buffer.getChunkSectionBit(southEastPos));
    }

    @Test
    void sculkBlockEntitiesRegisterWakeCallbackRegardlessOfInitialConfigFlag() throws Exception {
        // Construct all 3 Sculk BlockEntities while sleepingBlockEntity is initially FALSE
        LeavesConfig.performance.sleepingBlockEntity = false;
        BlockPos pos = new BlockPos(16, -60, 16);
        final boolean[] woke = {false, false, false};

        SculkSensorBlockEntity sensor = new SculkSensorBlockEntity(pos, Blocks.SCULK_SENSOR.defaultBlockState()) {
            @Override
            public void wakeUpNow() {
                woke[0] = true;
            }
        };
        SculkShriekerBlockEntity shrieker = new SculkShriekerBlockEntity(pos, Blocks.SCULK_SHRIEKER.defaultBlockState()) {
            @Override
            public void wakeUpNow() {
                woke[1] = true;
            }
        };
        SculkCatalystBlockEntity catalyst = new SculkCatalystBlockEntity(pos, Blocks.SCULK_CATALYST.defaultBlockState()) {
            @Override
            public void wakeUpNow() {
                woke[2] = true;
            }
        };

        Field vibCallbackField = VibrationSystem.Listener.class.getDeclaredField("gameEventCallback");
        vibCallbackField.setAccessible(true);
        Field spreaderCallbackField = SculkSpreader.class.getDeclaredField("gameEventCallback");
        spreaderCallbackField.setAccessible(true);

        Runnable sensorCb = (Runnable) vibCallbackField.get(sensor.getListener());
        Runnable shriekerCb = (Runnable) vibCallbackField.get(shrieker.getListener());
        Runnable catalystCb = (Runnable) spreaderCallbackField.get(catalyst.getListener().getSculkSpreader());

        assertNotNull(sensorCb, "SculkSensor wake callback must be wired even when constructed with sleepingBlockEntity=false");
        assertNotNull(shriekerCb, "SculkShrieker wake callback must be wired even when constructed with sleepingBlockEntity=false");
        assertNotNull(catalystCb, "SculkCatalyst wake callback must be wired even when constructed with sleepingBlockEntity=false");

        sensorCb.run();
        shriekerCb.run();
        catalystCb.run();
        assertTrue(woke[0] && woke[1] && woke[2], "All 3 Sculk wake callbacks must invoke wakeUpNow()");
    }
}
