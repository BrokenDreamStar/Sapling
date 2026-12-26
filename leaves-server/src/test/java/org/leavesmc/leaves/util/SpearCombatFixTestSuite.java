package org.leavesmc.leaves.util;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.config.annotations.GlobalConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class SpearCombatFixTestSuite {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void resetConfig() {
        LeavesConfig.modify.spear.fixCombatBugs = false;
        LeavesConfig.modify.spear.applyDamageEffectsToCharge = false;
        LeavesConfig.modify.spear.ignoreMinReachBlindspot = false;
    }

    @Test
    void configDefaultsAndHotReloadabilityMatchSpec() throws Exception {
        LeavesConfig.ModifyConfig.SpearConfig spearConfig = new LeavesConfig.ModifyConfig.SpearConfig();
        assertFalse(spearConfig.fixCombatBugs);
        assertFalse(spearConfig.applyDamageEffectsToCharge);
        assertFalse(spearConfig.ignoreMinReachBlindspot);

        int count = 0;
        for (Field field : LeavesConfig.ModifyConfig.SpearConfig.class.getDeclaredFields()) {
            GlobalConfig annotation = field.getAnnotation(GlobalConfig.class);
            if (annotation != null) {
                assertFalse(annotation.lock(), "Spear config must support /sapling reload hot-reloading: " + annotation.value());
                count++;
            }
        }
        assertEquals(3, count);
    }

    @Test
    void inflatedHitboxMarginOriginBlackHoleIsResolvedAndRespectsBlockOcclusion() {
        ServerLevel level = mock(ServerLevel.class);
        Entity attacker = mock(Entity.class);

        // Target box at x=[0.0, 0.6], y=[0.0, 1.8], z=[1.8, 2.4]
        // Ray starts at from=(0.65, 1.0, 2.0) -> to=(0.65, 1.0, 4.5) with spear margin=0.125:
        // `from` is 0.05 outside maxX=0.6 (so entityBB.contains(from) == false and entityBB.clip == empty),
        // AND `from` is ALREADY inside inflatedBB (maxX=0.725, z=[1.675, 2.525]), where vanilla inflatedBB.clip() returns empty!
        AABB targetBox = new AABB(0.0, 0.0, 1.8, 0.6, 1.8, 2.4);
        Vec3 from = new Vec3(0.65, 1.0, 2.0);
        Vec3 to = new Vec3(0.65, 1.0, 4.5);

        assertFalse(targetBox.contains(from));
        assertTrue(targetBox.clip(from, to).isEmpty());
        assertTrue(targetBox.inflate(0.125).clip(from, to).isEmpty(), "Confirms vanilla AABB#clip origin black hole");

        when(level.clipIncludingBorder(any(ClipContext.class)))
            .thenReturn(BlockHitResult.miss(targetBox.getCenter(), Direction.WEST, BlockPos.ZERO));

        Vec3 hit = SpearCombatFixHelper.clipEntityBoxWithMargin(
            level, attacker, from, to, targetBox, 0.125F, ClipContext.Block.COLLIDER, true, true
        );
        assertNotNull(hit, "Margin origin black hole should register valid surface hit");
        assertEquals(0.6, hit.x, 1.0E-5);

        // Now verify a solid wall between outsideHitPosition (x=0.65) and center (x=0.3) blocks the margin hit
        when(level.clipIncludingBorder(any(ClipContext.class)))
            .thenReturn(new BlockHitResult(new Vec3(0.62, 1.0, 2.05), Direction.EAST, BlockPos.ZERO, false));

        Vec3 blockedHit = SpearCombatFixHelper.clipEntityBoxWithMargin(
            level, attacker, from, to, targetBox, 0.125F, ClipContext.Block.COLLIDER, true, true
        );
        assertNull(blockedHit, "Block occlusion between margin shell and hitbox must block the hit");
    }

    @Test
    void kineticChargeDoesNotLockCooldownBeforeLandingAndSuppressesPursuitZeroDamageShove() {
        KineticWeapon spearKinetic = new KineticWeapon(
            10,
            8,
            KineticWeapon.Condition.ofAttackerSpeed(50, 9.0F),
            KineticWeapon.Condition.ofAttackerSpeed(110, 5.1F),
            KineticWeapon.Condition.ofRelativeSpeed(175, 4.6F),
            0.38F,
            1.2F,
            Optional.empty(),
            Optional.empty()
        );

        // 1. Verify pursuit knockback-only suppression rule (MC-303451)
        assertTrue(
            SpearCombatFixHelper.shouldSuppressPursuitKnockbackOnly(spearKinetic, 20, false, true, false),
            "Within damage window, knockback-only (attacker >= 5.1, relative < 4.6) must be suppressed"
        );
        assertFalse(
            SpearCombatFixHelper.shouldSuppressPursuitKnockbackOnly(spearKinetic, 20, true, true, false),
            "Real damage + knockback hit must not be suppressed"
        );
        assertFalse(
            SpearCombatFixHelper.shouldSuppressPursuitKnockbackOnly(spearKinetic, 20, false, true, true),
            "High-speed dismount must not be suppressed"
        );

        // 2. Verify premature cooldown lock fix in damageKineticEntities
        LeavesConfig.modify.spear.fixCombatBugs = true;
        ServerLevel level = mock(ServerLevel.class);
        when(level.getGameTime()).thenReturn(100L);
        when(level.clipIncludingBorder(any(ClipContext.class)))
            .thenReturn(BlockHitResult.miss(new Vec3(0.0, 1.62, 4.5), Direction.NORTH, BlockPos.ZERO));

        Player attacker = mock(Player.class);
        Interaction target = mock(Interaction.class);
        ItemStack stack = mock(ItemStack.class);
        when(stack.getUseDuration(any())).thenReturn(72000);
        AttackRange range = new AttackRange(2.0F, 4.5F, 2.0F, 6.5F, 0.125F, 0.5F);

        when(attacker.level()).thenReturn(level);
        when(attacker.isCreative()).thenReturn(false);
        when(attacker.getEyePosition()).thenReturn(new Vec3(0.0, 1.62, 0.0));
        when(attacker.getHeadLookAngle()).thenReturn(new Vec3(0.0, 0.0, 1.0));
        when(attacker.getLookAngle()).thenReturn(new Vec3(0.0, 0.0, 1.0));
        when(attacker.getAttackRangeWith(any())).thenReturn(range);
        when(attacker.getAttributeBaseValue(Attributes.ATTACK_DAMAGE)).thenReturn(1.0);
        when(attacker.wasRecentlyStabbed(any(), anyInt())).thenReturn(false);

        when(target.isAlive()).thenReturn(true);
        when(target.isInvulnerableToPiercingWeapon()).thenReturn(false);
        when(target.getBoundingBox()).thenReturn(new AABB(-0.3, 0.8, 2.8, 0.3, 2.2, 3.4));
        when(target.position()).thenReturn(new Vec3(0.0, 0.8, 3.1));
        when(target.getKnownSpeed()).thenReturn(Vec3.ZERO);
        when(level.getEntities(any(Entity.class), any(AABB.class), any())).thenReturn(List.of(target));

        // Frame 1: Attacker still accelerating at 0.15 blocks/tick (3.0 m/s -> actionFactor 0.2 for mob means threshold 0.92; use 0.02 blocks/tick = 0.4 m/s < 0.92)
        when(attacker.getKnownMovement()).thenReturn(new Vec3(0.0, 0.0, 0.02));
        when(attacker.getKnownSpeed()).thenReturn(new Vec3(0.0, 0.0, 0.02));

        SpearCombatFixHelper.damageKineticEntities(spearKinetic, stack, 72000 - 20, attacker, EquipmentSlot.MAINHAND);
        verify(attacker, never()).rememberStabbedEntity(target);
        verify(attacker, never()).stabAttack(any(), any(), anyFloat(), anyBoolean(), anyBoolean(), anyBoolean());

        // Frame 2: Next tick attacker reaches charge speed (0.3 blocks/tick = 6.0 m/s) -> lands hit AND locks cooldown!
        when(attacker.getKnownMovement()).thenReturn(new Vec3(0.0, 0.0, 0.3));
        when(attacker.getKnownSpeed()).thenReturn(new Vec3(0.0, 0.0, 0.3));
        when(attacker.stabAttack(any(), any(), anyFloat(), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(true);

        SpearCombatFixHelper.damageKineticEntities(spearKinetic, stack, 72000 - 21, attacker, EquipmentSlot.MAINHAND);
        verify(attacker, times(1)).stabAttack(any(), any(), anyFloat(), anyBoolean(), anyBoolean(), anyBoolean());
        verify(attacker, times(1)).rememberStabbedEntity(target);
    }

    @Test
    void kineticBaseDamageIncludesStatusEffectsWithoutDoubleCountingWeaponModifier() {
        AttributeInstance attackAttr = new AttributeInstance(Attributes.ATTACK_DAMAGE, inst -> {});
        attackAttr.setBaseValue(1.0);
        // Simulate holding Netherite Spear (+4.0 BASE_ATTACK_DAMAGE_ID)
        attackAttr.addTransientModifier(
            new AttributeModifier(Item.BASE_ATTACK_DAMAGE_ID, 4.0, AttributeModifier.Operation.ADD_VALUE)
        );

        LivingEntity player = mock(LivingEntity.class);
        when(player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE)).thenReturn(1.0);
        when(player.getAttribute(Attributes.ATTACK_DAMAGE)).thenReturn(attackAttr);

        // 1. Unbuffed with toggle enabled: must still be 1.0 (must NOT include +4.0 weapon modifier)
        LeavesConfig.modify.spear.applyDamageEffectsToCharge = true;
        assertEquals(1.0, SpearCombatFixHelper.computeKineticBaseDamage(player), 1.0E-6);

        // 2. Strength II (+6.0): must become 7.0 when enabled, 1.0 when disabled
        Identifier strengthId = Identifier.withDefaultNamespace("effect.strength");
        attackAttr.addTransientModifier(new AttributeModifier(strengthId, 6.0, AttributeModifier.Operation.ADD_VALUE));
        assertEquals(7.0, SpearCombatFixHelper.computeKineticBaseDamage(player), 1.0E-6);

        LeavesConfig.modify.spear.applyDamageEffectsToCharge = false;
        assertEquals(1.0, SpearCombatFixHelper.computeKineticBaseDamage(player), 1.0E-6);

        // 3. Weakness I (-4.0) without Strength: unclamped value must be -3.0 so speed damage loses the full 4.0
        LeavesConfig.modify.spear.applyDamageEffectsToCharge = true;
        attackAttr.removeModifier(strengthId);
        attackAttr.addTransientModifier(
            new AttributeModifier(Identifier.withDefaultNamespace("effect.weakness"), -4.0, AttributeModifier.Operation.ADD_VALUE)
        );
        assertEquals(-3.0, SpearCombatFixHelper.computeKineticBaseDamage(player), 1.0E-6);
    }

    @Test
    void positionHistoryInterpolatesSmoothlyAndBreaksAcrossTeleports() {
        SpearCombatFixHelper.PositionHistory history = new SpearCombatFixHelper.PositionHistory();
        Vec3 vel = new Vec3(6.0, 0.0, 0.0);
        history.record(0.0, 64.0, 3.0, vel, 100L);
        history.record(0.3, 64.0, 3.0, vel, 101L);
        history.record(0.6, 64.0, 3.0, vel, 102L);
        history.record(0.9, 64.0, 3.0, vel, 103L);

        SpearCombatFixHelper.SamplePoint out = new SpearCombatFixHelper.SamplePoint();
        // Current tick = 104, livePos = (1.2, 64.0, 3.0); age = 2.5 ticks -> tick 101.5 -> x = 0.45
        boolean ok = history.sample(104L, 2.5, new Vec3(1.2, 64.0, 3.0), vel, out);
        assertTrue(ok);
        assertEquals(0.45, out.x, 1.0E-6);
        assertEquals(64.0, out.y, 1.0E-6);
        assertEquals(3.0, out.z, 1.0E-6);

        // Teleport > 8 blocks at tick 105 resets history so interpolation cannot span across teleport chord
        history.record(50.0, 64.0, 3.0, Vec3.ZERO, 105L);
        assertEquals(1, history.size());
        assertFalse(history.sample(105L, 2.0, new Vec3(50.0, 64.0, 3.0), Vec3.ZERO, out));
    }

    @Test
    void lagCompensatedPiercingAimAndCloseRangeBlindspotWorkOnMovingAndPointBlankTargets() {
        ServerLevel level = mock(ServerLevel.class);
        when(level.getGameTime()).thenReturn(200L);
        when(level.clipIncludingBorder(any(ClipContext.class)))
            .thenReturn(BlockHitResult.miss(new Vec3(0.0, 1.62, 4.5), Direction.NORTH, BlockPos.ZERO));

        ServerPlayer attacker = mock(ServerPlayer.class);
        ServerGamePacketListenerImpl connection = mock(ServerGamePacketListenerImpl.class);
        attacker.connection = connection;
        when(connection.latency()).thenReturn(50); // 50ms RTT (1 tick) + 2.5 ticks client interp = 3.5 ticks expected rewind

        when(attacker.level()).thenReturn(level);
        when(attacker.getEyePosition()).thenReturn(new Vec3(0.0, 1.62, 0.0));
        when(attacker.getHeadLookAngle()).thenReturn(new Vec3(0.0, 0.0, 1.0));
        when(attacker.getKnownMovement()).thenReturn(Vec3.ZERO);
        when(attacker.isCreative()).thenReturn(false);

        // Target moved laterally along +X at 0.4 blocks/tick:
        // At tick 196..197 (3..4 ticks ago, where client rendered it!) target was at x=0.0..0.4;
        // At tick 200 (server now) target is already at x=1.6 (completely outside crosshair ray along x=0!)
        Interaction movingTarget = mock(Interaction.class);
        when(movingTarget.isAlive()).thenReturn(true);
        when(movingTarget.isInvulnerableToPiercingWeapon()).thenReturn(false);
        when(movingTarget.position()).thenReturn(new Vec3(1.6, 0.8, 3.2));
        when(movingTarget.getBoundingBox()).thenReturn(new AABB(1.3, 0.8, 2.9, 1.9, 2.2, 3.5));
        when(movingTarget.getKnownSpeed()).thenReturn(new Vec3(0.4, 0.0, 0.0));

        SpearCombatFixHelper.PositionHistory hist = new SpearCombatFixHelper.PositionHistory();
        Vec3 speed = new Vec3(8.0, 0.0, 0.0);
        hist.record(0.0, 0.8, 3.2, speed, 196L);
        hist.record(0.4, 0.8, 3.2, speed, 197L);
        hist.record(0.8, 0.8, 3.2, speed, 198L);
        hist.record(1.2, 0.8, 3.2, speed, 199L);
        movingTarget.sapling$spearPosHistory = hist;

        when(level.getEntities(any(Entity.class), any(AABB.class), any())).thenReturn(List.of(movingTarget));
        AttackRange spearRange = new AttackRange(2.0F, 4.5F, 2.0F, 6.5F, 0.125F, 0.5F);

        // With fixCombatBugs = true -> rewound window [1.5, 5.0] catches target at x=0.0..0.4!
        LeavesConfig.modify.spear.fixCombatBugs = true;
        Collection<EntityHitResult> rewoundHits = SpearCombatFixHelper.resolvePiercingTargets(attacker, spearRange);
        assertEquals(1, rewoundHits.size(), "Lag-compensated aim should connect on client-rendered target position");

        // Point-blank target at z = 1.0 (< 2.0 minReach blindspot)
        Interaction closeTarget = mock(Interaction.class);
        when(closeTarget.isAlive()).thenReturn(true);
        when(closeTarget.isInvulnerableToPiercingWeapon()).thenReturn(false);
        when(closeTarget.position()).thenReturn(new Vec3(0.0, 0.8, 1.0));
        when(closeTarget.getBoundingBox()).thenReturn(new AABB(-0.3, 0.8, 0.7, 0.3, 2.2, 1.3));
        when(closeTarget.getKnownSpeed()).thenReturn(Vec3.ZERO);
        when(level.getEntities(any(Entity.class), any(AABB.class), any())).thenReturn(List.of(closeTarget));

        LeavesConfig.modify.spear.ignoreMinReachBlindspot = false;
        assertTrue(SpearCombatFixHelper.resolvePiercingTargets(attacker, spearRange).isEmpty(), "2.0m min_reach blindspot active when off");

        LeavesConfig.modify.spear.ignoreMinReachBlindspot = true;
        assertEquals(1, SpearCombatFixHelper.resolvePiercingTargets(attacker, spearRange).size(), "Close-range target hit when blindspot option enabled");
    }

    @Test
    void subTickJitterPreservesOneTickSprintMomentumAndExpiresCleanly() {
        LeavesConfig.modify.spear.fixCombatBugs = true;
        ServerLevel level = mock(ServerLevel.class);
        ServerPlayer player = mock(ServerPlayer.class);
        when(player.level()).thenReturn(level);
        when(player.getEyePosition()).thenReturn(new Vec3(0.0, 1.62, 0.0));
        when(player.getHeadLookAngle()).thenReturn(new Vec3(0.0, 0.0, 1.0));
        when(player.isSprinting()).thenReturn(true);

        // Tick 500: real movement packet arrives (0.28 blocks/tick = 5.6 m/s)
        when(level.getGameTime()).thenReturn(500L);
        Vec3 sprintDelta = new Vec3(0.0, 0.0, 0.28);
        when(player.getKnownMovement()).thenReturn(sprintDelta);
        SpearCombatFixHelper.recordPlayerSubTickMove(player, sprintDelta);
        SpearCombatFixHelper.onPlayerTickEnd(player);

        // Tick 501: 1-tick packet jitter boundary gap where ClientTickEnd cleared knownMovement to ZERO
        when(level.getGameTime()).thenReturn(501L);
        when(player.getKnownMovement()).thenReturn(Vec3.ZERO);
        assertEquals(5.6, SpearCombatFixHelper.getEffectiveKineticMotion(player).z, 1.0E-5);
        SpearCombatFixHelper.onPlayerTickEnd(player);

        // Tick 502: 2nd tick with no movement -> player actually stopped, velocity must decay to 0
        when(level.getGameTime()).thenReturn(502L);
        assertEquals(0.0, SpearCombatFixHelper.getEffectiveKineticMotion(player).z, 1.0E-5);
    }
}
