package org.leavesmc.leaves.util;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;
import org.leavesmc.leaves.bot.FakePlayer;

/**
 * Native server-side Spear (PiercingWeapon & KineticWeapon) bug-fix and lag-compensation helper.
 *
 * <p>Addresses vanilla Java Edition spear combat bugs purely on the server without requiring client mods
 * or mutating item DataComponents:
 * <ul>
 *   <li>Inflated hitbox margin origin black hole in {@code ProjectileUtil#getManyEntityHitResult}</li>
 *   <li>Premature {@code rememberStabbedEntity} locking 10-tick contact cooldown on 0-effect frames</li>
 *   <li>Pursuit knockback-only hits ({@code MC-303451}) shoving fleeing targets out of damage threshold</li>
 *   <li>Sub-tick coalesced move-packet tunneling & 1-tick packet-jitter velocity drop to zero</li>
 *   <li>Broadphase-first swept view fan + bounded ping & client-interpolation rewind ({@code MC-312216})</li>
 *   <li>Optional {@code MC-306239} status effect / attribute modifier support on kinetic charge attacks</li>
 *   <li>Optional server-side {@code min_reach} close-range blindspot removal</li>
 * </ul>
 */
public final class SpearCombatFixHelper {

    public static final int HISTORY_CAPACITY = 12;
    public static final double MAX_REWIND_TICKS = 8.0;
    public static final double CLIENT_INTERP_TICKS = 2.5;
    public static final double REWIND_WINDOW_NEWER = 2.0;
    public static final double REWIND_WINDOW_OLDER = 1.5;
    public static final double REWIND_STEP_TICKS = 0.5;
    public static final double TELEPORT_BREAK_DIST_SQR = 64.0;
    public static final double BROADPHASE_REWIND_PADDING = 2.5;

    private static final int MAX_SUBTICK_VIEWS = 6;
    private static final int MAX_SWEEP_RAYS = 24;
    private static final double SWEEP_ANGLE_STEP_RAD = 0.06;
    private static final double SWEEP_EYE_STEP_BLOCKS = 0.25;
    private static final double MAX_SWEEP_EYE_JUMP_SQR = 36.0;

    private SpearCombatFixHelper() {
    }

    public static boolean containsInclusive(final AABB box, final Vec3 point) {
        return point.x >= box.minX && point.x <= box.maxX
            && point.y >= box.minY && point.y <= box.maxY
            && point.z >= box.minZ && point.z <= box.maxZ;
    }

    /**
     * Fixes the vanilla {@code AABB#clip} origin black hole where {@code from} starts inside
     * {@code entityBB.inflate(entityMargin)} (or exactly on a max face) and {@code clip()} returns empty.
     */
    public static @Nullable Vec3 clipEntityBoxWithMargin(
        final Level level,
        final Entity source,
        final Vec3 from,
        final Vec3 to,
        final AABB entityBB,
        final float entityMargin,
        final ClipContext.Block clipType,
        final boolean includeFromEntity,
        final boolean projectSurfaceHitLocation
    ) {
        if (includeFromEntity && containsInclusive(entityBB, from)) {
            return from;
        }

        Optional<Vec3> exactHit = entityBB.clip(from, to);
        if (exactHit.isPresent()) {
            return exactHit.get();
        }

        if (entityMargin > 0.0F) {
            AABB inflated = entityBB.inflate(entityMargin);
            Optional<Vec3> outsideHit = (includeFromEntity && containsInclusive(inflated, from))
                ? Optional.of(from)
                : inflated.clip(from, to);
            if (outsideHit.isPresent()) {
                Vec3 outsideHitPosition = outsideHit.get();
                Vec3 towardsTarget = entityBB.getCenter();
                BlockHitResult blockHit = level.clipIncludingBorder(
                    new ClipContext(outsideHitPosition, towardsTarget, clipType, ClipContext.Fluid.NONE, source)
                );
                if (blockHit.getType() != HitResult.Type.MISS) {
                    towardsTarget = blockHit.getLocation();
                }

                if (containsInclusive(entityBB.inflate(1.0E-6), outsideHitPosition)) {
                    return outsideHitPosition;
                }

                Optional<Vec3> surfaceHit = entityBB.clip(outsideHitPosition, towardsTarget);
                if (surfaceHit.isPresent()) {
                    return projectSurfaceHitLocation ? surfaceHit.get() : outsideHitPosition;
                }
            }
        }

        return null;
    }

    public static boolean isTrackableSpearTarget(final Entity entity) {
        return entity instanceof Interaction || entity.canBeHitByProjectile() || entity instanceof EnderDragonPart;
    }

    public static void recordTrackedEntity(final Entity entity) {
        long gameTime = entity.level().getGameTime();
        if (entity instanceof EnderDragon dragon) {
            Vec3 dragonMotion = KineticWeapon.getMotion(dragon);
            for (EnderDragonPart part : dragon.getSubEntities()) {
                recordEntityPosition(part, dragonMotion, gameTime);
            }
        }
        if (isTrackableSpearTarget(entity)) {
            recordEntityPosition(entity, KineticWeapon.getMotion(entity), gameTime);
        }
    }

    public static void recordEntityPosition(final Entity entity, final Vec3 motionPerSec, final long gameTime) {
        PositionHistory history = entity.sapling$spearPosHistory;
        if (history == null) {
            history = new PositionHistory();
            entity.sapling$spearPosHistory = history;
        }
        history.record(entity.getX(), entity.getY(), entity.getZ(), motionPerSec, gameTime);
    }

    public static void clearEntityHistory(final Entity entity) {
        if (entity.sapling$spearPosHistory != null) {
            entity.sapling$spearPosHistory.clear();
        }
    }

    public static void recordPlayerSubTickMove(final ServerPlayer player, final Vec3 clientDeltaMovement) {
        if (!LeavesConfig.modify.spear.fixCombatBugs || player instanceof FakePlayer) {
            return;
        }
        AttackerState state = getOrCreateAttackerState(player);
        state.appendSubTickView(player.getEyePosition(), player.getHeadLookAngle());
        if (clientDeltaMovement.lengthSqr() > 1.0E-6) {
            state.hadPositionMoveThisTick = true;
            state.lastNonZeroMovement = clientDeltaMovement;
            state.lastNonZeroMovementTick = player.level().getGameTime();
            if (clientDeltaMovement.lengthSqr() > state.bestMovementThisTick.lengthSqr()) {
                state.bestMovementThisTick = clientDeltaMovement;
            }
        }
    }

    public static void recordPlayerSubTickView(final ServerPlayer player) {
        if (!LeavesConfig.modify.spear.fixCombatBugs || player instanceof FakePlayer) {
            return;
        }
        getOrCreateAttackerState(player).appendSubTickView(player.getEyePosition(), player.getHeadLookAngle());
    }

    public static void onPlayerTickEnd(final ServerPlayer player) {
        if (!LeavesConfig.modify.spear.fixCombatBugs || player instanceof FakePlayer) {
            return;
        }
        getOrCreateAttackerState(player).rotateTickEnd(player.getEyePosition(), player.getHeadLookAngle());
    }

    public static void clearPlayerState(final ServerPlayer player) {
        if (player.sapling$spearAttackerState != null) {
            player.sapling$spearAttackerState.clear();
        }
        clearEntityHistory(player);
    }

    private static AttackerState getOrCreateAttackerState(final ServerPlayer player) {
        AttackerState state = player.sapling$spearAttackerState;
        if (state == null) {
            state = new AttackerState();
            player.sapling$spearAttackerState = state;
        }
        return state;
    }

    public static int getStabChargeTolerance(final ServerPlayer player) {
        if (player instanceof FakePlayer || player.connection == null) {
            return 5;
        }
        int pingTicks = Math.clamp((Math.max(0, player.connection.latency()) + 49) / 50, 1, 5);
        return 5 + pingTicks;
    }

    public static Vec3 getEffectiveKnownMovement(final Entity entity) {
        Vec3 base = entity.getKnownMovement();
        if (!LeavesConfig.modify.spear.fixCombatBugs || !(entity instanceof ServerPlayer player) || player instanceof FakePlayer) {
            return base;
        }
        Entity vehicle = player.getVehicle();
        if (vehicle != null && vehicle.getControllingPassenger() != player) {
            return base;
        }
        AttackerState state = player.sapling$spearAttackerState;
        if (state == null) {
            return base;
        }
        if (state.hadPositionMoveThisTick && state.bestMovementThisTick.lengthSqr() > base.lengthSqr()) {
            return state.bestMovementThisTick;
        }
        if (base.lengthSqr() <= 1.0E-6
            && !state.hadPositionMoveThisTick
            && (player.level().getGameTime() - state.lastNonZeroMovementTick) <= 1L
            && (player.isSprinting() || player.isFallFlying() || player.isPassenger())) {
            return state.lastNonZeroMovement;
        }
        return base;
    }

    public static Vec3 getEffectiveKineticMotion(final Entity entity) {
        if (!(entity instanceof Player) && entity.isPassenger()) {
            return entity.getRootVehicle().getKnownSpeed().scale(20.0);
        }
        if (entity instanceof ServerPlayer player && !(player instanceof FakePlayer) && LeavesConfig.modify.spear.fixCombatBugs) {
            Entity vehicle = player.getVehicle();
            if (vehicle != null && vehicle.getControllingPassenger() != player) {
                return vehicle.getKnownSpeed().scale(20.0);
            }
            return getEffectiveKnownMovement(player).scale(20.0);
        }
        return entity.getKnownSpeed().scale(20.0);
    }

    /**
     * Computes unclamped kinetic base attack damage. When {@code apply-damage-effects-to-charge} is active,
     * includes potion effects (Strength/Weakness) and custom attribute modifiers while excluding the mainhand
     * weapon's own {@link Item#BASE_ATTACK_DAMAGE_ID} modifier so material melee bonuses are not double-counted.
     */
    public static double computeKineticBaseDamage(final LivingEntity livingEntity) {
        if (!LeavesConfig.modify.spear.applyDamageEffectsToCharge) {
            return livingEntity.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        }
        AttributeInstance instance = livingEntity.getAttribute(Attributes.ATTACK_DAMAGE);
        if (instance == null) {
            return 0.0;
        }
        return instance.sapling$calculateUnclampedValueExcluding(Item.BASE_ATTACK_DAMAGE_ID);
    }

    /**
     * Resolves piercing jab targets ({@code PiercingWeapon#attack}), supporting swept view rays,
     * ping + client-interpolation rewind, optional min-reach blindspot removal, and same-dragon part deduplication.
     */
    public static Collection<EntityHitResult> resolvePiercingTargets(final LivingEntity attacker, final AttackRange attackRange) {
        boolean fixBugs = LeavesConfig.modify.spear.fixCombatBugs;
        float minRange = LeavesConfig.modify.spear.ignoreMinReachBlindspot ? 0.0F : attackRange.effectiveMinRange(attacker);
        float maxRange = attackRange.effectiveMaxRange(attacker);
        float margin = attackRange.hitboxMargin();
        Vec3 attackerMovement = getEffectiveKnownMovement(attacker);
        Predicate<Entity> predicate = e -> PiercingWeapon.canHitEntity(attacker, e);

        List<ViewRay> rays = buildSweptRays(attacker, minRange, maxRange, attackerMovement, fixBugs);
        boolean useRewind = fixBugs && attacker instanceof ServerPlayer sp && !(sp instanceof FakePlayer);
        AABB broadphase = computeBroadphaseBox(rays, margin, useRewind ? BROADPHASE_REWIND_PADDING : 0.0);

        Level level = attacker.level();
        List<Entity> candidates = level.getEntities(attacker, broadphase, predicate);
        if (candidates.isEmpty()) {
            return List.of();
        }

        clipRaysAgainstBlocks(level, attacker, rays, ClipContext.Block.COLLIDER);
        boolean anyActiveRay = false;
        for (ViewRay ray : rays) {
            if (!ray.blockedBeforeMin) {
                anyActiveRay = true;
                break;
            }
        }
        if (!anyActiveRay) {
            return List.of();
        }

        double expectedRewind = useRewind ? computeExpectedRewindTicks((ServerPlayer) attacker) : 0.0;
        double windowMin = Math.max(0.0, expectedRewind - REWIND_WINDOW_NEWER);
        double windowMax = Math.min(MAX_REWIND_TICKS, expectedRewind + REWIND_WINDOW_OLDER);
        long gameTime = level.getGameTime();

        List<EntityHitResult> hits = new ArrayList<>(candidates.size());
        Set<Entity> hitDragons = null;
        SamplePoint sample = useRewind ? new SamplePoint() : null;

        for (Entity candidate : candidates) {
            Vec3 hitLocation = findFirstRayHitOnBox(level, attacker, rays, candidate.getBoundingBox(), margin, fixBugs);
            if (hitLocation == null && useRewind) {
                hitLocation = findRewoundPiercingHit(level, attacker, rays, candidate, margin, gameTime, windowMin, windowMax, sample);
            }
            if (hitLocation != null) {
                if (candidate instanceof EnderDragonPart dragonPart) {
                    if (hitDragons == null) {
                        hitDragons = new ReferenceOpenHashSet<>(2);
                    }
                    if (!hitDragons.add(dragonPart.parentMob)) {
                        continue;
                    }
                }
                hits.add(new EntityHitResult(candidate, hitLocation));
            }
        }

        return hits;
    }

    /**
     * Executes {@code KineticWeapon#damageEntities} with native server-side bug fixes when any
     * {@code modify.spear.*} toggle is active.
     */
    public static void damageKineticEntities(
        final KineticWeapon weapon,
        final ItemStack stack,
        final int ticksRemaining,
        final LivingEntity livingEntity,
        final EquipmentSlot equipmentSlot
    ) {
        int ticksUsed = stack.getUseDuration(livingEntity) - ticksRemaining;
        if (ticksUsed < weapon.delayTicks()) {
            return;
        }
        ticksUsed -= weapon.delayTicks();

        boolean fixBugs = LeavesConfig.modify.spear.fixCombatBugs;
        float actionFactor = livingEntity instanceof Player ? 1.0F : 0.2F;
        AttackRange attackRange = livingEntity.getAttackRangeWith(stack);
        float minRange = LeavesConfig.modify.spear.ignoreMinReachBlindspot ? 0.0F : attackRange.effectiveMinRange(livingEntity);
        float maxRange = attackRange.effectiveMaxRange(livingEntity);
        float margin = attackRange.hitboxMargin();

        Vec3 attackerMovement = getEffectiveKnownMovement(livingEntity);
        Vec3 attackerMotionPerSec = getEffectiveKineticMotion(livingEntity);
        List<ViewRay> rays = buildSweptRays(livingEntity, minRange, maxRange, attackerMovement, fixBugs);
        boolean useRewind = fixBugs && livingEntity instanceof ServerPlayer sp && !(sp instanceof FakePlayer);
        AABB broadphase = computeBroadphaseBox(rays, margin, useRewind ? BROADPHASE_REWIND_PADDING : 0.0);

        Level level = livingEntity.level();
        List<Entity> candidates = level.getEntities(livingEntity, broadphase, e -> PiercingWeapon.canHitEntity(livingEntity, e));
        if (candidates.isEmpty()) {
            return;
        }

        clipRaysAgainstBlocks(level, livingEntity, rays, ClipContext.Block.COLLIDER);
        boolean anyActiveRay = false;
        for (ViewRay ray : rays) {
            if (!ray.blockedBeforeMin) {
                anyActiveRay = true;
                break;
            }
        }
        if (!anyActiveRay) {
            return;
        }

        double baseMobDamage = computeKineticBaseDamage(livingEntity);
        double expectedRewind = useRewind ? computeExpectedRewindTicks((ServerPlayer) livingEntity) : 0.0;
        double windowMin = Math.max(0.0, expectedRewind - REWIND_WINDOW_NEWER);
        double windowMax = Math.min(MAX_REWIND_TICKS, expectedRewind + REWIND_WINDOW_OLDER);
        long gameTime = level.getGameTime();
        SamplePoint sample = useRewind ? new SamplePoint() : null;

        boolean affected = false;
        Set<Entity> evaluatedTargets = null;

        for (Entity rawCandidate : candidates) {
            Entity otherEntity = rawCandidate instanceof EnderDragonPart dragonPart ? dragonPart.parentMob : rawCandidate;
            if (evaluatedTargets != null && evaluatedTargets.contains(otherEntity)) {
                continue;
            }

            if (livingEntity.wasRecentlyStabbed(otherEntity, weapon.contactCooldownTicks())) {
                continue;
            }

            if (!fixBugs) {
                // Vanilla cooldown order (only reachable when applyDamageEffectsToCharge or ignoreMinReachBlindspot is on alone)
                Vec3 hitLoc = findFirstRayHitOnBox(level, livingEntity, rays, rawCandidate.getBoundingBox(), margin, false);
                if (hitLoc == null) {
                    continue;
                }
                livingEntity.rememberStabbedEntity(otherEntity);
                Vec3 look = livingEntity.getLookAngle();
                double attackerSpeedProj = look.dot(attackerMotionPerSec);
                double targetSpeedProj = look.dot(KineticWeapon.getMotion(otherEntity));
                double relativeSpeed = Math.max(0.0, attackerSpeedProj - targetSpeedProj);
                boolean dealsDismount = weapon.dismountConditions().isPresent()
                    && weapon.dismountConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);
                boolean dealsKnockback = weapon.knockbackConditions().isPresent()
                    && weapon.knockbackConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);
                boolean dealsDamage = weapon.damageConditions().isPresent()
                    && weapon.damageConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);
                if (dealsDismount || dealsKnockback || dealsDamage) {
                    double rawDamage = baseMobDamage + Mth.floor(relativeSpeed * weapon.damageMultiplier());
                    float damageDealt = (float) Math.max(0.0, rawDamage);
                    if (dealsDamage && LeavesConfig.modify.spear.applyDamageEffectsToCharge && rawDamage <= 0.0 && level instanceof ServerLevel serverLevel) {
                        if (EnchantmentHelper.modifyDamage(serverLevel, stack, otherEntity, stack.getDamageSource(livingEntity), 0.0F) <= 0.0F) {
                            dealsDamage = false;
                        }
                    }
                    if (dealsDismount || dealsKnockback || dealsDamage) {
                        affected |= livingEntity.stabAttack(equipmentSlot, otherEntity, damageDealt, dealsDamage, dealsKnockback, dealsDismount);
                    }
                }
                continue;
            }

            // Native fixCombatBugs path: evaluate current box + rewound window across swept rays,
            // suppress premature pursuit knockback-only hits, and only lock contactCooldownTicks on actual hit!
            KineticEvaluation best = evaluateBestKineticContact(
                weapon,
                level,
                livingEntity,
                rawCandidate,
                otherEntity,
                rays,
                margin,
                attackerMotionPerSec,
                ticksUsed,
                actionFactor,
                useRewind,
                gameTime,
                expectedRewind,
                windowMin,
                windowMax,
                sample
            );

            if (best != null) {
                boolean dealsDamage = best.dealsDamage;
                boolean dealsKnockback = best.dealsKnockback;
                boolean dealsDismount = best.dealsDismount;
                double rawDamage = baseMobDamage + Mth.floor(best.relativeSpeed * weapon.damageMultiplier());
                float damageDealt = (float) Math.max(0.0, rawDamage);
                if (dealsDamage && LeavesConfig.modify.spear.applyDamageEffectsToCharge && rawDamage <= 0.0 && level instanceof ServerLevel serverLevel) {
                    if (EnchantmentHelper.modifyDamage(serverLevel, stack, otherEntity, stack.getDamageSource(livingEntity), 0.0F) <= 0.0F) {
                        dealsDamage = false;
                    }
                }
                if (dealsDismount || dealsKnockback || dealsDamage) {
                    boolean hit = livingEntity.stabAttack(equipmentSlot, otherEntity, damageDealt, dealsDamage, dealsKnockback, dealsDismount);
                    if (hit) {
                        livingEntity.rememberStabbedEntity(otherEntity);
                        if (rawCandidate != otherEntity) {
                            if (evaluatedTargets == null) {
                                evaluatedTargets = new ReferenceOpenHashSet<>(4);
                            }
                            evaluatedTargets.add(otherEntity);
                        }
                        affected = true;
                    }
                }
            }
        }

        if (affected) {
            level.broadcastEntityEvent(livingEntity, EntityEvent.KINETIC_HIT);
            if (livingEntity instanceof ServerPlayer player) {
                CriteriaTriggers.SPEAR_MOBS_TRIGGER.trigger(player, livingEntity.stabbedEntities(e -> e instanceof LivingEntity));
            }
        }
    }

    public static boolean shouldSuppressPursuitKnockbackOnly(
        final KineticWeapon weapon,
        final int ticksUsed,
        final boolean dealsDamage,
        final boolean dealsKnockback,
        final boolean dealsDismount
    ) {
        if (!dealsKnockback || dealsDamage || dealsDismount) {
            return false;
        }
        // When damageConditions is present and still within its active duration window,
        // a knockback-only trigger means attackerSpeed >= knockbackThreshold while relativeSpeed < damageThreshold
        // (chasing a same-direction moving target). Suppressing premature 0-damage shove avoids pushing the target
        // out of reach and burning the 10-tick contact cooldown before full relative speed connects.
        return weapon.damageConditions().isPresent() && ticksUsed <= weapon.damageConditions().get().maxDurationTicks();
    }

    private static @Nullable KineticEvaluation evaluateBestKineticContact(
        final KineticWeapon weapon,
        final Level level,
        final LivingEntity attacker,
        final Entity hitBoxEntity,
        final Entity targetEntity,
        final List<ViewRay> rays,
        final float margin,
        final Vec3 attackerMotionPerSec,
        final int ticksUsed,
        final float actionFactor,
        final boolean useRewind,
        final long gameTime,
        final double expectedRewind,
        final double windowMin,
        final double windowMax,
        final @Nullable SamplePoint sample
    ) {
        AABB liveBox = hitBoxEntity.getBoundingBox();
        Vec3 livePos = hitBoxEntity.position();
        Vec3 liveTargetMotion = getEffectiveKineticMotion(targetEntity);

        KineticEvaluation best = evaluateRaysAgainstSample(
            weapon, level, attacker, rays, liveBox, margin, attackerMotionPerSec, liveTargetMotion, ticksUsed, actionFactor, 0.0, expectedRewind, null
        );
        if (best != null && best.dealsDamage && !useRewind) {
            return best;
        }

        if (useRewind && sample != null) {
            PositionHistory history = hitBoxEntity.sapling$spearPosHistory;
            for (double age = windowMin; age <= windowMax + 1.0E-6; age += REWIND_STEP_TICKS) {
                if (age <= 1.0E-4) {
                    continue;
                }
                if (sampleEntityAtAge(hitBoxEntity, history, gameTime, age, livePos, liveTargetMotion, sample)) {
                    AABB rewoundBox = liveBox.move(sample.x - livePos.x, sample.y - livePos.y, sample.z - livePos.z);
                    Vec3 rewoundMotion = new Vec3(sample.vx, sample.vy, sample.vz);
                    best = evaluateRaysAgainstSample(
                        weapon, level, attacker, rays, rewoundBox, margin, attackerMotionPerSec, rewoundMotion, ticksUsed, actionFactor, age, expectedRewind, best
                    );
                }
            }
        }

        return best;
    }

    private static @Nullable KineticEvaluation evaluateRaysAgainstSample(
        final KineticWeapon weapon,
        final Level level,
        final LivingEntity attacker,
        final List<ViewRay> rays,
        final AABB targetBox,
        final float margin,
        final Vec3 attackerMotionPerSec,
        final Vec3 targetMotionPerSec,
        final int ticksUsed,
        final float actionFactor,
        final double rewindAge,
        final double expectedRewind,
        @Nullable KineticEvaluation currentBest
    ) {
        for (ViewRay ray : rays) {
            if (ray.blockedBeforeMin) {
                continue;
            }
            Vec3 hit = clipEntityBoxWithMargin(level, attacker, ray.from, ray.clippedTo, targetBox, margin, ClipContext.Block.COLLIDER, true, true);
            if (hit == null) {
                continue;
            }
            double attackerSpeedProj = ray.look.dot(attackerMotionPerSec);
            double targetSpeedProj = ray.look.dot(targetMotionPerSec);
            double relativeSpeed = Math.max(0.0, attackerSpeedProj - targetSpeedProj);

            boolean dealsDismount = weapon.dismountConditions().isPresent()
                && weapon.dismountConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);
            boolean dealsKnockback = weapon.knockbackConditions().isPresent()
                && weapon.knockbackConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);
            boolean dealsDamage = weapon.damageConditions().isPresent()
                && weapon.damageConditions().get().test(ticksUsed, attackerSpeedProj, relativeSpeed, actionFactor);

            if (shouldSuppressPursuitKnockbackOnly(weapon, ticksUsed, dealsDamage, dealsKnockback, dealsDismount)) {
                dealsKnockback = false;
            }

            if (!dealsDismount && !dealsKnockback && !dealsDamage) {
                continue;
            }

            KineticEvaluation candidate = new KineticEvaluation(dealsDamage, dealsKnockback, dealsDismount, relativeSpeed, rewindAge);
            if (candidate.isBetterThan(currentBest, expectedRewind)) {
                currentBest = candidate;
            }
        }
        return currentBest;
    }

    private static @Nullable Vec3 findFirstRayHitOnBox(
        final Level level,
        final LivingEntity attacker,
        final List<ViewRay> rays,
        final AABB targetBox,
        final float margin,
        final boolean fixMarginBlackHole
    ) {
        for (ViewRay ray : rays) {
            if (ray.blockedBeforeMin) {
                continue;
            }
            if (fixMarginBlackHole) {
                Vec3 hit = clipEntityBoxWithMargin(level, attacker, ray.from, ray.clippedTo, targetBox, margin, ClipContext.Block.COLLIDER, true, true);
                if (hit != null) {
                    return hit;
                }
            } else {
                if (targetBox.contains(ray.from)) {
                    return ray.from;
                }
                Optional<Vec3> exact = targetBox.clip(ray.from, ray.clippedTo);
                if (exact.isPresent()) {
                    return exact.get();
                }
                if (margin > 0.0F) {
                    Optional<Vec3> outside = targetBox.inflate(margin).clip(ray.from, ray.clippedTo);
                    if (outside.isPresent()) {
                        Vec3 outsidePos = outside.get();
                        Vec3 towards = targetBox.getCenter();
                        BlockHitResult blockHit = level.clipIncludingBorder(
                            new ClipContext(outsidePos, towards, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)
                        );
                        if (blockHit.getType() != HitResult.Type.MISS) {
                            towards = blockHit.getLocation();
                        }
                        Optional<Vec3> surface = targetBox.clip(outsidePos, towards);
                        if (surface.isPresent()) {
                            return surface.get();
                        }
                    }
                }
            }
        }
        return null;
    }

    private static @Nullable Vec3 findRewoundPiercingHit(
        final Level level,
        final LivingEntity attacker,
        final List<ViewRay> rays,
        final Entity candidate,
        final float margin,
        final long gameTime,
        final double windowMin,
        final double windowMax,
        final SamplePoint sample
    ) {
        AABB liveBox = candidate.getBoundingBox();
        Vec3 livePos = candidate.position();
        Vec3 liveMotion = KineticWeapon.getMotion(candidate);
        PositionHistory history = candidate.sapling$spearPosHistory;

        for (double age = windowMin; age <= windowMax + 1.0E-6; age += REWIND_STEP_TICKS) {
            if (age <= 1.0E-4) {
                continue;
            }
            if (sampleEntityAtAge(candidate, history, gameTime, age, livePos, liveMotion, sample)) {
                AABB rewoundBox = liveBox.move(sample.x - livePos.x, sample.y - livePos.y, sample.z - livePos.z);
                Vec3 hit = findFirstRayHitOnBox(level, attacker, rays, rewoundBox, margin, true);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private static boolean sampleEntityAtAge(
        final Entity entity,
        final @Nullable PositionHistory history,
        final long currentGameTime,
        final double targetAgeTicks,
        final Vec3 livePos,
        final Vec3 liveMotion,
        final SamplePoint out
    ) {
        if (history != null && history.sample(currentGameTime, targetAgeTicks, livePos, liveMotion, out)) {
            return true;
        }
        // 1-tick fallback using Entity.(xo, yo, zo) when entity just entered tracking
        if (targetAgeTicks <= 1.0) {
            double dx = entity.xo - livePos.x;
            double dy = entity.yo - livePos.y;
            double dz = entity.zo - livePos.z;
            double distSqr = dx * dx + dy * dy + dz * dz;
            if (distSqr > 1.0E-8 && distSqr <= TELEPORT_BREAK_DIST_SQR) {
                out.x = livePos.x + dx * targetAgeTicks;
                out.y = livePos.y + dy * targetAgeTicks;
                out.z = livePos.z + dz * targetAgeTicks;
                out.vx = liveMotion.x;
                out.vy = liveMotion.y;
                out.vz = liveMotion.z;
                return true;
            }
        }
        return false;
    }

    public static double computeExpectedRewindTicks(final ServerPlayer attacker) {
        int pingMs = attacker.connection != null ? Math.max(0, attacker.connection.latency()) : 0;
        return Math.min(MAX_REWIND_TICKS, pingMs / 50.0 + CLIENT_INTERP_TICKS);
    }

    private static List<ViewRay> buildSweptRays(
        final LivingEntity attacker,
        final float minRange,
        final float maxRange,
        final Vec3 attackerMovement,
        final boolean enableSweep
    ) {
        Vec3 currEye = attacker.getEyePosition();
        Vec3 currLook = attacker.getHeadLookAngle();
        List<ViewRay> rays = new ArrayList<>(4);
        // Always prioritize current live view first
        rays.add(createRay(currEye, currLook, minRange, maxRange, attackerMovement));

        if (!enableSweep || !(attacker instanceof ServerPlayer player) || player instanceof FakePlayer) {
            return rays;
        }

        AttackerState state = player.sapling$spearAttackerState;
        if (state == null || (!state.hasPrevTickView && state.subViewCount == 0)) {
            return rays;
        }

        int knotCount = (state.hasPrevTickView ? 1 : 0) + state.subViewCount + 1;
        double[] knotEyes = new double[knotCount * 3];
        double[] knotLooks = new double[knotCount * 3];
        int k = 0;
        if (state.hasPrevTickView) {
            knotEyes[0] = state.prevEyeX;
            knotEyes[1] = state.prevEyeY;
            knotEyes[2] = state.prevEyeZ;
            knotLooks[0] = state.prevLookX;
            knotLooks[1] = state.prevLookY;
            knotLooks[2] = state.prevLookZ;
            k = 1;
        }
        for (int i = 0; i < state.subViewCount; i++) {
            int src = i * 6;
            int dst = k * 3;
            knotEyes[dst] = state.subViews[src];
            knotEyes[dst + 1] = state.subViews[src + 1];
            knotEyes[dst + 2] = state.subViews[src + 2];
            knotLooks[dst] = state.subViews[src + 3];
            knotLooks[dst + 1] = state.subViews[src + 4];
            knotLooks[dst + 2] = state.subViews[src + 5];
            k++;
        }
        int last = k * 3;
        knotEyes[last] = currEye.x;
        knotEyes[last + 1] = currEye.y;
        knotEyes[last + 2] = currEye.z;
        knotLooks[last] = currLook.x;
        knotLooks[last + 1] = currLook.y;
        knotLooks[last + 2] = currLook.z;

        int remainingBudget = MAX_SWEEP_RAYS - 1;
        for (int seg = knotCount - 1; seg > 0 && remainingBudget > 0; seg--) {
            int a = (seg - 1) * 3;
            int b = seg * 3;
            double edx = knotEyes[b] - knotEyes[a];
            double edy = knotEyes[b + 1] - knotEyes[a + 1];
            double edz = knotEyes[b + 2] - knotEyes[a + 2];
            double eyeDistSqr = edx * edx + edy * edy + edz * edz;
            if (eyeDistSqr > MAX_SWEEP_EYE_JUMP_SQR) {
                break; // Discontinuity (teleport), stop sweeping older segments
            }

            double dot = Math.clamp(
                knotLooks[a] * knotLooks[b] + knotLooks[a + 1] * knotLooks[b + 1] + knotLooks[a + 2] * knotLooks[b + 2],
                -1.0,
                1.0
            );
            double angle = Math.acos(dot);
            double eyeDist = Math.sqrt(eyeDistSqr);
            int steps = Math.max(
                (int) Math.ceil(angle / SWEEP_ANGLE_STEP_RAD),
                (int) Math.ceil(eyeDist / SWEEP_EYE_STEP_BLOCKS)
            );
            steps = Math.min(steps, remainingBudget);
            if (steps <= 0) {
                continue;
            }

            double sinAngle = Math.sin(angle);
            // Include knot `a` (t = 0) and intermediate steps `1 .. steps - 1` (`b` was already included)
            for (int s = steps - 1; s >= 0 && remainingBudget > 0; s--) {
                double t = steps == 1 ? 0.0 : (double) s / (double) steps;
                Vec3 eye = new Vec3(
                    knotEyes[a] + edx * t,
                    knotEyes[a + 1] + edy * t,
                    knotEyes[a + 2] + edz * t
                );
                Vec3 look;
                if (sinAngle > 1.0E-4) {
                    double wa = Math.sin((1.0 - t) * angle) / sinAngle;
                    double wb = Math.sin(t * angle) / sinAngle;
                    look = new Vec3(
                        knotLooks[a] * wa + knotLooks[b] * wb,
                        knotLooks[a + 1] * wa + knotLooks[b + 1] * wb,
                        knotLooks[a + 2] * wa + knotLooks[b + 2] * wb
                    );
                } else {
                    look = new Vec3(
                        knotLooks[a] + (knotLooks[b] - knotLooks[a]) * t,
                        knotLooks[a + 1] + (knotLooks[b + 1] - knotLooks[a + 1]) * t,
                        knotLooks[a + 2] + (knotLooks[b + 2] - knotLooks[a + 2]) * t
                    ).normalize();
                }
                rays.add(createRay(eye, look, minRange, maxRange, attackerMovement));
                remainingBudget--;
            }
        }

        return rays;
    }

    private static ViewRay createRay(
        final Vec3 eye,
        final Vec3 look,
        final float minRange,
        final float maxRange,
        final Vec3 attackerMovement
    ) {
        Vec3 from = eye.add(look.scale(minRange));
        double moveComp = Math.max(0.0, attackerMovement.dot(look));
        Vec3 rawTo = eye.add(look.scale(maxRange + moveComp));
        return new ViewRay(eye, look, from, rawTo);
    }

    private static AABB computeBroadphaseBox(final List<ViewRay> rays, final float margin, final double extraPadding) {
        ViewRay first = rays.get(0);
        double minX = Math.min(first.from.x, first.rawTo.x);
        double minY = Math.min(first.from.y, first.rawTo.y);
        double minZ = Math.min(first.from.z, first.rawTo.z);
        double maxX = Math.max(first.from.x, first.rawTo.x);
        double maxY = Math.max(first.from.y, first.rawTo.y);
        double maxZ = Math.max(first.from.z, first.rawTo.z);

        for (int i = 1; i < rays.size(); i++) {
            ViewRay r = rays.get(i);
            minX = Math.min(minX, Math.min(r.from.x, r.rawTo.x));
            minY = Math.min(minY, Math.min(r.from.y, r.rawTo.y));
            minZ = Math.min(minZ, Math.min(r.from.z, r.rawTo.z));
            maxX = Math.max(maxX, Math.max(r.from.x, r.rawTo.x));
            maxY = Math.max(maxY, Math.max(r.from.y, r.rawTo.y));
            maxZ = Math.max(maxZ, Math.max(r.from.z, r.rawTo.z));
        }

        double inflate = margin + extraPadding + 1.0;
        return new AABB(minX - inflate, minY - inflate, minZ - inflate, maxX + inflate, maxY + inflate, maxZ + inflate);
    }

    private static void clipRaysAgainstBlocks(
        final Level level,
        final LivingEntity attacker,
        final List<ViewRay> rays,
        final ClipContext.Block blockClipType
    ) {
        for (ViewRay ray : rays) {
            BlockHitResult blockHit = level.clipIncludingBorder(
                new ClipContext(ray.eye, ray.rawTo, blockClipType, ClipContext.Fluid.NONE, attacker)
            );
            if (blockHit.getType() != HitResult.Type.MISS) {
                Vec3 loc = blockHit.getLocation();
                if (ray.eye.distanceToSqr(loc) < ray.eye.distanceToSqr(ray.from)) {
                    ray.blockedBeforeMin = true;
                } else {
                    ray.clippedTo = loc;
                }
            }
        }
    }

    private static final class ViewRay {
        final Vec3 eye;
        final Vec3 look;
        final Vec3 from;
        final Vec3 rawTo;
        Vec3 clippedTo;
        boolean blockedBeforeMin;

        ViewRay(final Vec3 eye, final Vec3 look, final Vec3 from, final Vec3 rawTo) {
            this.eye = eye;
            this.look = look;
            this.from = from;
            this.rawTo = rawTo;
            this.clippedTo = rawTo;
        }
    }

    private record KineticEvaluation(
        boolean dealsDamage,
        boolean dealsKnockback,
        boolean dealsDismount,
        double relativeSpeed,
        double rewindAge
    ) {
        int rank() {
            return (this.dealsDamage ? 4 : 0) + (this.dealsDismount ? 2 : 0) + (this.dealsKnockback ? 1 : 0);
        }

        boolean isBetterThan(final @Nullable KineticEvaluation other, final double expectedRewind) {
            if (other == null) {
                return true;
            }
            int myRank = this.rank();
            int otherRank = other.rank();
            if (myRank != otherRank) {
                return myRank > otherRank;
            }
            double myDiff = Math.abs(this.rewindAge - expectedRewind);
            double otherDiff = Math.abs(other.rewindAge - expectedRewind);
            if (Math.abs(myDiff - otherDiff) > 1.0E-4) {
                return myDiff < otherDiff;
            }
            return this.relativeSpeed > other.relativeSpeed;
        }
    }

    public static final class SamplePoint {
        public double x;
        public double y;
        public double z;
        public double vx;
        public double vy;
        public double vz;
    }

    /**
     * Compact zero-allocation primitive ring buffer storing recent world-tick positions & velocities.
     */
    public static final class PositionHistory {
        private final double[] pos = new double[HISTORY_CAPACITY * 3];
        private final double[] vel = new double[HISTORY_CAPACITY * 3];
        private final long[] tick = new long[HISTORY_CAPACITY];
        private int head = -1;
        private int count = 0;

        public void clear() {
            this.head = -1;
            this.count = 0;
        }

        public int size() {
            return this.count;
        }

        public void record(final double x, final double y, final double z, final Vec3 motionPerSec, final long gameTime) {
            if (this.count > 0) {
                long lastTick = this.tick[this.head];
                if (gameTime < lastTick || gameTime - lastTick > 3L) {
                    this.clear();
                } else {
                    int base = this.head * 3;
                    double dx = x - this.pos[base];
                    double dy = y - this.pos[base + 1];
                    double dz = z - this.pos[base + 2];
                    if (dx * dx + dy * dy + dz * dz > TELEPORT_BREAK_DIST_SQR) {
                        this.clear();
                    } else if (gameTime == lastTick) {
                        this.pos[base] = x;
                        this.pos[base + 1] = y;
                        this.pos[base + 2] = z;
                        this.vel[base] = motionPerSec.x;
                        this.vel[base + 1] = motionPerSec.y;
                        this.vel[base + 2] = motionPerSec.z;
                        return;
                    }
                }
            }

            this.head = (this.head + 1) % HISTORY_CAPACITY;
            int base = this.head * 3;
            this.pos[base] = x;
            this.pos[base + 1] = y;
            this.pos[base + 2] = z;
            this.vel[base] = motionPerSec.x;
            this.vel[base + 1] = motionPerSec.y;
            this.vel[base + 2] = motionPerSec.z;
            this.tick[this.head] = gameTime;
            if (this.count < HISTORY_CAPACITY) {
                this.count++;
            }
        }

        public boolean sample(
            final long currentGameTime,
            final double targetAgeTicks,
            final Vec3 livePos,
            final Vec3 liveMotionPerSec,
            final SamplePoint out
        ) {
            if (targetAgeTicks <= 0.0 || this.count == 0) {
                return false;
            }

            double newerAge = 0.0;
            double newerX = livePos.x;
            double newerY = livePos.y;
            double newerZ = livePos.z;
            double newerVx = liveMotionPerSec.x;
            double newerVy = liveMotionPerSec.y;
            double newerVz = liveMotionPerSec.z;

            for (int i = 0; i < this.count; i++) {
                int idx = (this.head - i + HISTORY_CAPACITY) % HISTORY_CAPACITY;
                double entryAge = (double) (currentGameTime - this.tick[idx]);
                if (entryAge < 0.0) {
                    return false;
                }
                int base = idx * 3;
                double olderX = this.pos[base];
                double olderY = this.pos[base + 1];
                double olderZ = this.pos[base + 2];
                double olderVx = this.vel[base];
                double olderVy = this.vel[base + 1];
                double olderVz = this.vel[base + 2];

                if (entryAge <= newerAge + 1.0E-6) {
                    newerX = olderX;
                    newerY = olderY;
                    newerZ = olderZ;
                    newerVx = olderVx;
                    newerVy = olderVy;
                    newerVz = olderVz;
                    newerAge = entryAge;
                    continue;
                }

                double gap = entryAge - newerAge;
                double dx = olderX - newerX;
                double dy = olderY - newerY;
                double dz = olderZ - newerZ;
                if (gap > 3.0 || (dx * dx + dy * dy + dz * dz) > TELEPORT_BREAK_DIST_SQR) {
                    return false;
                }

                if (targetAgeTicks <= entryAge + 1.0E-6) {
                    double t = Math.clamp((targetAgeTicks - newerAge) / gap, 0.0, 1.0);
                    out.x = newerX + dx * t;
                    out.y = newerY + dy * t;
                    out.z = newerZ + dz * t;
                    out.vx = newerVx + (olderVx - newerVx) * t;
                    out.vy = newerVy + (olderVy - newerVy) * t;
                    out.vz = newerVz + (olderVz - newerVz) * t;
                    return true;
                }

                newerAge = entryAge;
                newerX = olderX;
                newerY = olderY;
                newerZ = olderZ;
                newerVx = olderVx;
                newerVy = olderVy;
                newerVz = olderVz;
            }

            return false;
        }
    }

    /**
     * Per-player sub-tick view & movement state for coalesced-packet sweep and 1-tick jitter inertia.
     */
    public static final class AttackerState {
        private boolean hasPrevTickView;
        private double prevEyeX;
        private double prevEyeY;
        private double prevEyeZ;
        private double prevLookX;
        private double prevLookY;
        private double prevLookZ;

        private final double[] subViews = new double[MAX_SUBTICK_VIEWS * 6];
        private int subViewCount;

        private Vec3 lastNonZeroMovement = Vec3.ZERO;
        private long lastNonZeroMovementTick = Long.MIN_VALUE;
        private Vec3 bestMovementThisTick = Vec3.ZERO;
        private boolean hadPositionMoveThisTick;

        public void clear() {
            this.hasPrevTickView = false;
            this.subViewCount = 0;
            this.lastNonZeroMovement = Vec3.ZERO;
            this.lastNonZeroMovementTick = Long.MIN_VALUE;
            this.bestMovementThisTick = Vec3.ZERO;
            this.hadPositionMoveThisTick = false;
        }

        public void appendSubTickView(final Vec3 eye, final Vec3 look) {
            if (this.subViewCount > 0) {
                int last = (this.subViewCount - 1) * 6;
                double dx = eye.x - this.subViews[last];
                double dy = eye.y - this.subViews[last + 1];
                double dz = eye.z - this.subViews[last + 2];
                double ldx = look.x - this.subViews[last + 3];
                double ldy = look.y - this.subViews[last + 4];
                double ldz = look.z - this.subViews[last + 5];
                if ((dx * dx + dy * dy + dz * dz) < 1.0E-6 && (ldx * ldx + ldy * ldy + ldz * ldz) < 1.0E-6) {
                    return;
                }
            }
            if (this.subViewCount >= MAX_SUBTICK_VIEWS) {
                System.arraycopy(this.subViews, 6, this.subViews, 0, (MAX_SUBTICK_VIEWS - 1) * 6);
                this.subViewCount = MAX_SUBTICK_VIEWS - 1;
            }
            int dst = this.subViewCount * 6;
            this.subViews[dst] = eye.x;
            this.subViews[dst + 1] = eye.y;
            this.subViews[dst + 2] = eye.z;
            this.subViews[dst + 3] = look.x;
            this.subViews[dst + 4] = look.y;
            this.subViews[dst + 5] = look.z;
            this.subViewCount++;
        }

        public void rotateTickEnd(final Vec3 eye, final Vec3 look) {
            this.prevEyeX = eye.x;
            this.prevEyeY = eye.y;
            this.prevEyeZ = eye.z;
            this.prevLookX = look.x;
            this.prevLookY = look.y;
            this.prevLookZ = look.z;
            this.hasPrevTickView = true;
            this.subViewCount = 0;
            this.bestMovementThisTick = Vec3.ZERO;
            this.hadPositionMoveThisTick = false;
        }
    }
}
