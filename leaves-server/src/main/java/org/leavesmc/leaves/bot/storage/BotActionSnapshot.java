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

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ActionPack;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Serializable snapshot of a {@link org.leavesmc.leaves.bot.FakePlayer}'s {@link ActionPack}.
 * <p>
 * Remains backwards-compatible with GCA's {@code BotActionInfo} JSON fields
 * ({@code sneaking}, {@code sprinting}, {@code forward}, {@code strafing}, {@code attack}, {@code use}, {@code jump})
 * while additionally storing exact tick-phase details ({@code limit}, {@code interval}, {@code offset},
 * {@code count}, {@code next}, {@code continuous}) for all 6 {@link ActionPack.ActionType}s.
 */
public record BotActionSnapshot(
    boolean sneaking,
    boolean sprinting,
    float forward,
    float strafing,
    int attack,
    int use,
    int jump,
    Optional<Map<ActionPack.ActionType, ActionEntry>> details
) {

    public static final Codec<ActionPack.ActionType> ACTION_TYPE_CODEC = Codec.STRING.comapFlatMap(
        raw -> {
            try {
                return DataResult.success(ActionPack.ActionType.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                return DataResult.error(() -> "Unknown ActionType: " + raw);
            }
        },
        type -> type.name().toLowerCase(Locale.ROOT)
    );

    public record ActionEntry(
        int limit,
        int interval,
        int offset,
        int count,
        int next,
        boolean continuous
    ) {
        public static final Codec<ActionEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("limit").forGetter(ActionEntry::limit),
            Codec.INT.fieldOf("interval").forGetter(ActionEntry::interval),
            Codec.INT.optionalFieldOf("offset", 0).forGetter(ActionEntry::offset),
            Codec.INT.optionalFieldOf("count", 0).forGetter(ActionEntry::count),
            Codec.INT.fieldOf("next").forGetter(ActionEntry::next),
            Codec.BOOL.fieldOf("continuous").forGetter(ActionEntry::continuous)
        ).apply(instance, ActionEntry::new));

        public static ActionEntry fromAction(ActionPack.Action action) {
            return new ActionEntry(
                action.limit,
                action.interval,
                action.offset,
                action.getCount(),
                action.getNext(),
                action.isContinuous()
            );
        }

        public ActionPack.Action toAction() {
            return ActionPack.Action.restore(
                this.limit,
                this.interval,
                this.offset,
                this.count,
                this.next,
                this.continuous
            );
        }
    }

    private static final Codec<Map<ActionPack.ActionType, ActionEntry>> DETAILS_CODEC =
        Codec.unboundedMap(ACTION_TYPE_CODEC, ActionEntry.CODEC).xmap(
            map -> {
                if (map.isEmpty()) {
                    return Map.of();
                }
                EnumMap<ActionPack.ActionType, ActionEntry> ordered = new EnumMap<>(ActionPack.ActionType.class);
                ordered.putAll(map);
                return Collections.unmodifiableMap(ordered);
            },
            map -> map
        );

    public static final Codec<BotActionSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.BOOL.optionalFieldOf("sneaking", false).forGetter(BotActionSnapshot::sneaking),
        Codec.BOOL.optionalFieldOf("sprinting", false).forGetter(BotActionSnapshot::sprinting),
        Codec.FLOAT.optionalFieldOf("forward", 0.0F).forGetter(BotActionSnapshot::forward),
        Codec.FLOAT.optionalFieldOf("strafing", 0.0F).forGetter(BotActionSnapshot::strafing),
        Codec.INT.optionalFieldOf("attack", 0).forGetter(BotActionSnapshot::attack),
        Codec.INT.optionalFieldOf("use", 0).forGetter(BotActionSnapshot::use),
        Codec.INT.optionalFieldOf("jump", 0).forGetter(BotActionSnapshot::jump),
        DETAILS_CODEC.optionalFieldOf("details").forGetter(BotActionSnapshot::details)
    ).apply(instance, BotActionSnapshot::new));

    public static final BotActionSnapshot EMPTY = new BotActionSnapshot(
        false, false, 0.0F, 0.0F, 0, 0, 0, Optional.empty()
    );

    public static BotActionSnapshot fromActionPack(@Nullable ActionPack pack) {
        if (pack == null) {
            return EMPTY;
        }
        Map<ActionPack.ActionType, ActionPack.Action> liveActions = pack.getActions();
        EnumMap<ActionPack.ActionType, ActionEntry> captured = new EnumMap<>(ActionPack.ActionType.class);
        for (ActionPack.ActionType type : ActionPack.ActionType.values()) {
            ActionPack.Action action = liveActions.get(type);
            if (action != null && !action.done) {
                captured.put(type, ActionEntry.fromAction(action));
            }
        }
        Optional<Map<ActionPack.ActionType, ActionEntry>> detailsOpt = captured.isEmpty()
            ? Optional.empty()
            : Optional.of(Collections.unmodifiableMap(captured));

        return new BotActionSnapshot(
            pack.isSneaking(),
            pack.isSprinting(),
            pack.getForward(),
            pack.getStrafing(),
            getLegacyInterval(liveActions.get(ActionPack.ActionType.ATTACK)),
            getLegacyInterval(liveActions.get(ActionPack.ActionType.USE)),
            getLegacyInterval(liveActions.get(ActionPack.ActionType.JUMP)),
            detailsOpt
        );
    }

    public void applyTo(ActionPack pack) {
        pack.stopAll();
        pack.setSneaking(this.sneaking);
        if (this.sprinting && !this.sneaking) {
            pack.setSprinting(true);
        } else {
            pack.setSprinting(false);
        }
        pack.setForward(this.forward);
        pack.setStrafing(this.strafing);

        if (this.details.isPresent()) {
            Map<ActionPack.ActionType, ActionEntry> detailMap = this.details.get();
            for (ActionPack.ActionType type : ActionPack.ActionType.values()) {
                ActionEntry entry = detailMap.get(type);
                if (entry != null) {
                    pack.start(type, entry.toAction());
                }
            }
            return;
        }

        // Legacy GCA format fallback (when 'details' was not present in JSON)
        applyLegacyInterval(pack, ActionPack.ActionType.ATTACK, this.attack);
        applyLegacyInterval(pack, ActionPack.ActionType.USE, this.use);
        applyLegacyInterval(pack, ActionPack.ActionType.JUMP, this.jump);
    }

    private static int getLegacyInterval(ActionPack.@Nullable Action action) {
        if (action == null || action.done) {
            return 0;
        }
        if (action.isContinuous()) {
            return -1;
        }
        return action.interval;
    }

    private static void applyLegacyInterval(ActionPack pack, ActionPack.ActionType type, int interval) {
        if (interval == 0) {
            return;
        }
        ActionPack.Action action = interval < 0
            ? ActionPack.Action.continuous()
            : ActionPack.Action.interval(interval);
        pack.start(type, action);
    }
}
