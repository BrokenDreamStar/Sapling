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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.tr;

/**
 * Named group of saved bots for batch {@code /bot group load} and {@code /bot group unload}.
 * Ported from GCA's {@code BotGroupInfo}.
 */
public record BotGroupEntry(
    String name,
    List<String> bots,
    Optional<UUID> creatorUuid,
    Optional<String> creatorName
) implements BotJsonStore.Named, BotPageView.Renderable {

    private static final Codec<UUID> UUID_JSON_CODEC = Codec.withAlternative(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC);

    public static final Codec<BotGroupEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.STRING.fieldOf("name").forGetter(BotGroupEntry::name),
        Codec.STRING.listOf().fieldOf("bots").forGetter(BotGroupEntry::bots),
        UUID_JSON_CODEC.optionalFieldOf("creator_uuid").forGetter(BotGroupEntry::creatorUuid),
        Codec.STRING.optionalFieldOf("creator_name").forGetter(BotGroupEntry::creatorName)
    ).apply(instance, BotGroupEntry::new));

    public BotGroupEntry(String name, List<String> bots) {
        this(name, bots, Optional.empty(), Optional.empty());
    }

    public BotGroupEntry withBots(List<String> updatedBots) {
        return new BotGroupEntry(this.name, List.copyOf(updatedBots), this.creatorUuid, this.creatorName);
    }

    @Override
    public Component component(MinecraftServer server, String... args) {
        Component title = Component.literal(this.name).withStyle(
            Style.EMPTY.withHoverEvent(new HoverEvent.ShowText(Component.literal(this.name)))
        );
        Component load = Component.literal("[\u2191]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.GREEN)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.group.load")))
                .withClickEvent(new ClickEvent.RunCommand("/bot group load " + this.name))
        );
        Component unload = Component.literal("[\u2193]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.RED)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.group.unload")))
                .withClickEvent(new ClickEvent.RunCommand("/bot group unload " + this.name))
        );
        Component info = Component.literal("[i]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.GRAY)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.group.info")))
                .withClickEvent(new ClickEvent.RunCommand("/bot group info " + this.name))
        );
        Component delete = Component.literal("[\uD83D\uDDD1]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.RED)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.group.remove")))
                .withClickEvent(new ClickEvent.SuggestCommand("/bot group remove " + this.name))
        );
        MutableComponent line = Component.literal("\u25B6 ").append(title);
        line.append(" ").append(load);
        line.append(" ").append(unload);
        line.append(" ").append(info);
        return line.append(" ").append(delete);
    }
}
