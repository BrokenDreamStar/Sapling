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
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ActionPack;
import org.leavesmc.leaves.bot.BotSettings;
import org.leavesmc.leaves.bot.FakePlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.tr;

/**
 * Persisted fake-player state used by both {@code bot.json} (manual {@code /bot}) and
 * {@code residents.json} (resident fake players across server restarts and world unloads).
 * <p>
 * Ported from GCA's {@code BotInfo} with optional Sapling metadata ({@code skinName},
 * {@code creatorUuid}, {@code creatorName}, {@code notSleepTicks}, {@code health}).
 */
public record SavedBotEntry(
    String name,
    String desc,
    Vec3 pos,
    Vec2 facing,
    ResourceKey<Level> dimension,
    GameType mode,
    boolean flying,
    BotActionSnapshot actions,
    List<BotExecutorEntry> executors,
    Optional<String> skinName,
    Optional<UUID> creatorUuid,
    Optional<String> creatorName,
    int notSleepTicks,
    Optional<Float> health
) implements BotJsonStore.Named, BotPageView.Renderable {

    private static final Codec<UUID> UUID_JSON_CODEC = Codec.withAlternative(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC);

    public static final Codec<SavedBotEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.STRING.fieldOf("name").forGetter(SavedBotEntry::name),
        Codec.STRING.fieldOf("desc").forGetter(SavedBotEntry::desc),
        Vec3.CODEC.fieldOf("pos").forGetter(SavedBotEntry::pos),
        Vec2.CODEC.fieldOf("facing").forGetter(SavedBotEntry::facing),
        ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(SavedBotEntry::dimension),
        GameType.CODEC.fieldOf("mode").forGetter(SavedBotEntry::mode),
        Codec.BOOL.fieldOf("flying").forGetter(SavedBotEntry::flying),
        BotActionSnapshot.CODEC.fieldOf("actions").forGetter(SavedBotEntry::actions),
        BotExecutorEntry.CODEC.listOf().optionalFieldOf("executors", List.of()).forGetter(SavedBotEntry::executors),
        Codec.STRING.optionalFieldOf("skin_name").forGetter(SavedBotEntry::skinName),
        UUID_JSON_CODEC.optionalFieldOf("creator_uuid").forGetter(SavedBotEntry::creatorUuid),
        Codec.STRING.optionalFieldOf("creator_name").forGetter(SavedBotEntry::creatorName),
        Codec.INT.optionalFieldOf("not_sleep_ticks", 0).forGetter(SavedBotEntry::notSleepTicks),
        Codec.FLOAT.optionalFieldOf("health").forGetter(SavedBotEntry::health)
    ).apply(instance, SavedBotEntry::new));

    public List<BotExecutorEntry> getStartups() {
        return this.executors.stream().filter(BotExecutorEntry::startup).toList();
    }

    public static SavedBotEntry fromFakePlayer(
        FakePlayer player,
        String desc,
        boolean saveAction,
        @Nullable SavedBotEntry previous
    ) {
        String name = player.getGameProfile().name();
        ActionPack pack = saveAction ? player.actionPack : null;
        List<BotExecutorEntry> executors = previous != null ? previous.executors() : List.of();
        Optional<String> skinName = previous != null && previous.skinName().isPresent()
            ? previous.skinName()
            : Optional.of(deriveRawSkinName(name));
        Optional<UUID> creatorUuid = player.creatorUuid != null
            ? Optional.of(player.creatorUuid)
            : (previous != null ? previous.creatorUuid() : Optional.empty());
        Optional<String> creatorName = player.creatorName != null
            ? Optional.of(player.creatorName)
            : (previous != null ? previous.creatorName() : Optional.empty());

        return new SavedBotEntry(
            name,
            desc,
            player.position(),
            player.getRotationVector(),
            player.level().dimension(),
            player.gameMode.getGameModeForPlayer(),
            player.getAbilities().flying,
            BotActionSnapshot.fromActionPack(pack),
            executors,
            skinName,
            creatorUuid,
            creatorName,
            player.notSleepTicks,
            Optional.of(player.getHealth())
        );
    }

    public static SavedBotEntry fromTemplate(String botName, String desc, ServerPlayer templatePlayer) {
        return new SavedBotEntry(
            botName,
            desc,
            templatePlayer.position(),
            templatePlayer.getRotationVector(),
            templatePlayer.level().dimension(),
            templatePlayer.gameMode.getGameModeForPlayer(),
            templatePlayer.getAbilities().flying,
            BotActionSnapshot.EMPTY,
            List.of(),
            Optional.of(deriveRawSkinName(botName)),
            Optional.of(templatePlayer.getUUID()),
            Optional.of(templatePlayer.getGameProfile().name()),
            0,
            Optional.of(20.0F)
        );
    }

    private static String deriveRawSkinName(String fullName) {
        String raw = fullName;
        String prefix = BotSettings.prefix();
        if (!prefix.isEmpty() && raw.startsWith(prefix) && raw.length() > prefix.length()) {
            raw = raw.substring(prefix.length());
        }
        String suffix = BotSettings.suffix();
        if (!suffix.isEmpty() && raw.endsWith(suffix) && raw.length() > suffix.length()) {
            raw = raw.substring(0, raw.length() - suffix.length());
        }
        return raw;
    }

    public SavedBotEntry withPos(Vec3 newPos) {
        return new SavedBotEntry(
            this.name,
            this.desc,
            newPos,
            this.facing,
            this.dimension,
            this.mode,
            this.flying,
            this.actions,
            this.executors,
            this.skinName,
            this.creatorUuid,
            this.creatorName,
            this.notSleepTicks,
            this.health
        );
    }

    public SavedBotEntry withExecutors(@Nullable SavedBotEntry other) {
        if (other == null) {
            return this;
        }
        return this.withExecutors(other.executors());
    }

    public SavedBotEntry withExecutors(List<BotExecutorEntry> newExecutors) {
        return new SavedBotEntry(
            this.name,
            this.desc,
            this.pos,
            this.facing,
            this.dimension,
            this.mode,
            this.flying,
            this.actions,
            List.copyOf(newExecutors),
            this.skinName,
            this.creatorUuid,
            this.creatorName,
            this.notSleepTicks,
            this.health
        );
    }

    @Override
    public Component component(MinecraftServer server, String... args) {
        boolean showAction = args.length == 0 || "true".equals(args[0]);
        String labelText = (this.desc == null || this.desc.isEmpty()) ? this.name : this.desc;
        Component descComponent = Component.literal(labelText).withStyle(
            Style.EMPTY.withHoverEvent(new HoverEvent.ShowText(Component.literal(this.name)))
        );

        boolean online = server.getPlayerList().getPlayerByName(this.name) != null;

        Component spawn = Component.literal("[\u2191]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.GREEN)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.load")))
                .withClickEvent(new ClickEvent.RunCommand("/bot load " + this.name))
        );
        Component kill = Component.literal("[\u2193]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.RED)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.unload")))
                .withClickEvent(new ClickEvent.RunCommand("/player " + this.name + " kill"))
        );
        Component remove = Component.literal("[\uD83D\uDDD1]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.RED)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.remove")))
                .withClickEvent(new ClickEvent.SuggestCommand("/bot remove " + this.name))
        );

        MutableComponent result = Component.literal("")
            .append(Component.literal("\u25B6").withStyle(
                Style.EMPTY
                    .withColor(online ? ChatFormatting.GREEN : ChatFormatting.RED)
                    .withHoverEvent(new HoverEvent.ShowText(Component.translatable(
                        online ? "multiplayer.status.online" : "gui.socialInteractions.status_offline"
                    )))
            ))
            .append(" ").append(descComponent)
            .append(" ").append(spawn)
            .append(" ").append(kill);

        if (showAction) {
            Component action = Component.literal("[\u2699]").withStyle(
                Style.EMPTY
                    .applyFormat(ChatFormatting.GRAY)
                    .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.actions", this.executors.size())))
                    .withClickEvent(new ClickEvent.RunCommand("/bot action " + this.name))
            );
            result.append(" ").append(action);
        }

        result.append(" ").append(remove);
        return result;
    }
}
