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
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ControllerRegistry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Custom extra control-panel slot definitions for a specific bot (or global across all bots).
 * Ported from GCA's {@code BotControllerInfo} and bridged to {@link ControllerRegistry}.
 */
public record BotControllerEntry(
    String bot,
    Map<Integer, ControllerNode> controllers
) implements BotJsonStore.Named, BotPageView.Renderable {

    public static final Codec<BotControllerEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.STRING.fieldOf("bot").forGetter(BotControllerEntry::bot),
        ControllerNode.CODEC.listOf().fieldOf("controllers").xmap(
            list -> Collections.unmodifiableMap(list.stream().collect(
                Collectors.toMap(ControllerNode::slot, Function.identity(), (a, b) -> b, LinkedHashMap::new)
            )),
            map -> map.values().stream().toList()
        ).forGetter(BotControllerEntry::controllers)
    ).apply(instance, BotControllerEntry::new));

    @Override
    public String name() {
        return this.bot;
    }

    @Override
    public Component component(MinecraftServer server, String... args) {
        return Component.empty();
    }

    public record ControllerNode(int slot, String desc, String command) implements BotPageView.Renderable {
        public static final Codec<ControllerNode> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("slot").forGetter(ControllerNode::slot),
            Codec.STRING.fieldOf("desc").forGetter(ControllerNode::desc),
            Codec.STRING.fieldOf("command").forGetter(ControllerNode::command)
        ).apply(instance, ControllerNode::new));

        public static final ControllerNode EMPTY = new ControllerNode(-1, "EMPTY", "");

        public String command(@Nullable String botName) {
            return "player %s %s".formatted(botName == null ? "xxx" : botName, this.command);
        }

        public ControllerRegistry.ControllerSlot toControllerSlot() {
            return new ControllerRegistry.ControllerSlot(this.slot, this.desc, this.command);
        }

        @Override
        public Component component(MinecraftServer server, String... args) {
            String targetName = args.length > 0 ? args[0] : null;
            MutableComponent slotTag = Component.literal(String.format("[#%s]", this.slot)).withStyle(ChatFormatting.GOLD);
            MutableComponent descText = Component.literal(this.desc).withStyle(
                Style.EMPTY.withHoverEvent(new HoverEvent.ShowText(Component.literal(this.command(targetName))))
            );
            return Component.literal("").append(slotTag).append(" ").append(descText);
        }

        public void execute(ServerPlayer player) {
            MinecraftServer server = player.level().getServer();
            String playerName = player.getGameProfile().name();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), this.command(playerName));
        }
    }
}
