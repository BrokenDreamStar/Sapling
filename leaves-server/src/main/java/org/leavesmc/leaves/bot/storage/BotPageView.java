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

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.fmt;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.highlight;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.intro;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.prefix;
import static org.leavesmc.leaves.bot.storage.BotStorageTranslation.tr;

/**
 * Paginated chat list renderer for {@code /bot} commands.
 * Ported from GCA's {@code PageInfo}.
 */
public record BotPageView<T extends BotPageView.Renderable>(
    int pageSize,
    int pageNum,
    int maxPage,
    int total,
    List<T> page
) {

    public static final int DEFAULT_PAGE_SIZE = 8;

    public interface Renderable {
        Component component(MinecraftServer server, String... args);
    }

    public static <T extends Renderable> BotPageView<T> ofAll(CommandContext<CommandSourceStack> context, Collection<T> collection) {
        return of(context, collection, Math.max(collection.size(), DEFAULT_PAGE_SIZE));
    }

    public static <T extends Renderable> BotPageView<T> of(CommandContext<CommandSourceStack> context, Collection<T> collection) {
        return of(context, collection, DEFAULT_PAGE_SIZE);
    }

    public static <T extends Renderable> BotPageView<T> of(CommandContext<CommandSourceStack> context, Collection<T> collection, int pageSize) {
        int safePageSize = Math.max(1, pageSize);
        int pageNum = getPage(context);
        int total = collection.size();
        int maxPage = Math.max(1, (total + safePageSize - 1) / safePageSize);
        List<T> page = collection.stream()
            .skip((long) (pageNum - 1) * safePageSize)
            .limit(safePageSize)
            .toList();
        return new BotPageView<>(safePageSize, pageNum, maxPage, total, page);
    }

    public static int getPage(CommandContext<CommandSourceStack> context) {
        try {
            return IntegerArgumentType.getInteger(context, "page");
        } catch (IllegalArgumentException ignored) {
            return 1;
        }
    }

    public void sendPageInfo(CommandContext<CommandSourceStack> context, String titleKey, String command, String... args) {
        this.sendPageInfo(context, tr(titleKey), command, args);
    }

    public void sendPageInfoWithTitleArgs(CommandContext<CommandSourceStack> context, String titleKey, Object[] titleArgs, String command, String... args) {
        Object[] highlightedArgs = Arrays.stream(titleArgs).map(BotStorageTranslation::highlight).toArray();
        this.sendPageInfo(context, tr(titleKey, highlightedArgs), command, args);
    }

    public void sendPageInfo(CommandContext<CommandSourceStack> context, MutableComponent title, String command, String... args) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();

        List<Component> lines = new ArrayList<>(this.page.size() + 2);
        lines.add(intro(fmt("%s (%s)", title, tr("msg.gca.page.total", highlight(this.total)))
            .withStyle(ChatFormatting.WHITE)));

        for (T node : this.page) {
            lines.add(node.component(server, args));
        }

        MutableComponent previous = Component.literal("<<<");
        MutableComponent next = Component.literal(">>>");

        if (this.pageNum <= 1) {
            previous.withStyle(ChatFormatting.DARK_GRAY);
        } else {
            previous.withStyle(Style.EMPTY
                .applyFormat(ChatFormatting.GREEN)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.page.previous")))
                .withClickEvent(new ClickEvent.RunCommand(command + " " + (this.pageNum - 1)))
            );
        }

        if (this.pageNum >= this.maxPage) {
            next.withStyle(ChatFormatting.DARK_GRAY);
        } else {
            next.withStyle(Style.EMPTY
                .applyFormat(ChatFormatting.GREEN)
                .withHoverEvent(new HoverEvent.ShowText(tr("msg.gca.page.next")))
                .withClickEvent(new ClickEvent.RunCommand(command + " " + (this.pageNum + 1)))
            );
        }

        lines.add(intro(fmt(
            "%s (%s) %s",
            previous,
            tr("msg.gca.page.footer", highlight(this.pageNum), highlight(this.maxPage)),
            next
        ).withStyle(ChatFormatting.WHITE)));

        lines.forEach(line -> source.sendSystemMessage(prefix(line)));
    }
}
