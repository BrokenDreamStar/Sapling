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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;

import java.util.Collection;

import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.tr;

/**
 * Saved {@code /player <name> ...} action macro entry for a bot, optionally marked as a startup action.
 * Ported from GCA's {@code BotExecutorInfo}.
 */
public record BotExecutorEntry(
    long id,
    String desc,
    String action,
    boolean startup
) implements BotPageView.Renderable {

    public static final Codec<BotExecutorEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.LONG.fieldOf("id").forGetter(BotExecutorEntry::id),
        Codec.STRING.fieldOf("desc").forGetter(BotExecutorEntry::desc),
        Codec.STRING.fieldOf("action").forGetter(BotExecutorEntry::action),
        Codec.BOOL.fieldOf("startup").forGetter(BotExecutorEntry::startup)
    ).apply(instance, BotExecutorEntry::new));

    public static long nextId(Collection<BotExecutorEntry> entries) {
        return entries.stream().mapToLong(BotExecutorEntry::id).max().orElse(0L) + 1L;
    }

    public String command(String botName) {
        return "/player %s %s".formatted(botName, this.action);
    }

    public BotExecutorEntry withStartup(boolean startup) {
        return new BotExecutorEntry(this.id, this.desc, this.action, startup);
    }

    @Override
    public Component component(MinecraftServer server, String... args) {
        if (args.length == 0) {
            return Component.literal("Error: No player name provided").withStyle(ChatFormatting.RED);
        }
        String name = args[0];
        String command = this.command(name);
        Component tooltip = Component.literal("")
            .append(Component.literal(String.valueOf(this.id)).withStyle(ChatFormatting.AQUA))
            .append(Component.literal("\n" + command));
        Component descComponent = Component.literal(this.desc).withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.GRAY)
                .withHoverEvent(new HoverEvent.ShowText(tooltip))
        );
        Component execute = Component.literal("[>]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.GREEN)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.action.execute")))
                .withClickEvent(new ClickEvent.RunCommand(command))
        );
        Component delete = Component.literal("[\uD83D\uDDD1]").withStyle(
            Style.EMPTY
                .applyFormat(ChatFormatting.RED)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.action.remove")))
                .withClickEvent(new ClickEvent.SuggestCommand("/bot action %s remove %s".formatted(name, this.id)))
        );
        MutableComponent mark = Component.literal("\u25B6");
        if (this.startup) {
            mark.withStyle(Style.EMPTY
                .withColor(ChatFormatting.GOLD)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.bot.action.startup")))
            );
        }

        return Component.literal("")
            .append(mark).append(" ")
            .append(descComponent).append(" ")
            .append(execute).append(" ")
            .append(delete);
    }
}
