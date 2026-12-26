/*
 * This file is part of Sapling, licensed under the MIT License (ported code).
 *
 * Ported from:
 * - Gugle Carpet Addition (GCA): https://github.com/Gu-ZT/gugle-carpet-addition
 *   Copyright (c) 2022 Gugle (MIT License)
 * - Carpet Org Addition (COA): https://github.com/fcsailboat/Carpet-Org-Addition
 *   Copyright (c) 2024 fcsailboat (MIT License)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package org.leavesmc.leaves.bot.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Embedded GCA & COA localization and safe button item factory for fake-player GUIs.
 * Uses {@link Component#translatableWithFallback(String, String, Object...)} so clients
 * with GCA/COA installed render their own client-side translations while vanilla clients
 * render clean localized fallback strings matching {@code LeavesConfig.mics.serverLang}.
 */
public final class GcaTranslationHelper {

    public static final String GCA_CLEAR = "GcaClear";
    public static final String GCA_BUTTON = "GcaButton";

    public static final Style BOLD_NON_ITALIC = Style.EMPTY.withBold(true).withItalic(false);
    public static final Style ON_STYLE = BOLD_NON_ITALIC.withColor(ChatFormatting.GREEN);
    public static final Style OFF_STYLE = BOLD_NON_ITALIC.withColor(ChatFormatting.RED);
    public static final Style WHITE_BOLD_STYLE = BOLD_NON_ITALIC.withColor(ChatFormatting.WHITE);
    public static final Style CUSTOM_NAME_STYLE = Style.EMPTY.withColor(ChatFormatting.WHITE).withBold(false).withItalic(false);
    public static final Style LORE_HINT_STYLE = Style.EMPTY.withColor(ChatFormatting.GRAY).withItalic(true);
    public static final Style COMMAND_TOOLTIP_STYLE = Style.EMPTY.withColor(ChatFormatting.GRAY).withBold(false).withItalic(false);

    public static final String KEY_STOP_RIGHT_SORT = "carpet-org-addition.button.action.stop.right";
    public static final String KEY_ATTACK_CONTINUOUS_RIGHT = "carpet-org-addition.button.action.attack.continuous.right";
    public static final String KEY_USE_CONTINUOUS_RIGHT = "carpet-org-addition.button.action.use.continuous.right";

    private static final Map<String, String> EN_US = Map.ofEntries(
        Map.entry("gca.action.attack.interval.12", "Attack every 12 gt: %s"),
        Map.entry("gca.action.attack.continuous", "Attack continuous: %s"),
        Map.entry("gca.action.use.continuous", "Use continuous: %s"),
        Map.entry("gca.action.stop_all", "Stop all action"),
        Map.entry("gca.action.sneak", "Sneak"),
        Map.entry("gca.action.jump_continuous", "Jump Continuous"),
        Map.entry("gca.action.quit", "Quit"),
        Map.entry("gca.hotbar", "Hotbar: %s"),
        Map.entry("gca.button.none", "No function at this time"),
        Map.entry("gca.button.on", "on"),
        Map.entry("gca.button.off", "off"),
        Map.entry("gca.player.ender_chest", "%s's Ender Chest"),
        Map.entry("gca.player.other_controller", "%s's Other Controller"),
        Map.entry("gca.player.inventory", "%s's Inventory"),
        Map.entry("gca.tool.damaged", "%s's Tool %s is broken!"),
        Map.entry("gca.tool.restock.failed", "%s failed to restock %s!"),
        Map.entry(KEY_STOP_RIGHT_SORT, "Right-click: Sort Inventory"),
        Map.entry(KEY_ATTACK_CONTINUOUS_RIGHT, "Right-click: Left-click once"),
        Map.entry(KEY_USE_CONTINUOUS_RIGHT, "Right-click: Right-click once")
    );

    private static final Map<String, String> ZH_CN = Map.ofEntries(
        Map.entry("gca.action.attack.interval.12", "间隔 12 gt攻击：%s"),
        Map.entry("gca.action.attack.continuous", "一直左键：%s"),
        Map.entry("gca.action.use.continuous", "一直右键：%s"),
        Map.entry("gca.action.stop_all", "停止所有动作"),
        Map.entry("gca.action.sneak", "潜行"),
        Map.entry("gca.action.jump_continuous", "连续跳跃"),
        Map.entry("gca.action.quit", "退出游戏"),
        Map.entry("gca.hotbar", "快捷栏：%s"),
        Map.entry("gca.button.none", "暂无功能"),
        Map.entry("gca.button.on", "开启"),
        Map.entry("gca.button.off", "关闭"),
        Map.entry("gca.player.ender_chest", "%s的末影箱"),
        Map.entry("gca.player.other_controller", "%s的额外控制面板"),
        Map.entry("gca.player.inventory", "%s的背包"),
        Map.entry("gca.tool.damaged", "%s的工具%s已损坏!"),
        Map.entry("gca.tool.restock.failed", "%s补货%s失败!"),
        Map.entry(KEY_STOP_RIGHT_SORT, "右键单击：整理物品栏"),
        Map.entry(KEY_ATTACK_CONTINUOUS_RIGHT, "右键单击：仅左键一次"),
        Map.entry(KEY_USE_CONTINUOUS_RIGHT, "右键单击：仅右键一次")
    );

    private GcaTranslationHelper() {
    }

    public static String currentLangTag() {
        String lang = LeavesConfig.mics.serverLang;
        return (lang != null && lang.toLowerCase(Locale.ROOT).startsWith("zh")) ? "zh_cn" : "en_us";
    }

    public static boolean isChinese() {
        return "zh_cn".equals(currentLangTag());
    }

    public static @Nullable String getFallback(String key) {
        return isChinese() ? ZH_CN.getOrDefault(key, EN_US.get(key)) : EN_US.get(key);
    }

    public static MutableComponent tr(String key, Object... args) {
        String fallback = getFallback(key);
        if (args.length == 0) {
            return Component.translatableWithFallback(key, fallback);
        }
        return Component.translatableWithFallback(key, fallback, sanitizeArgs(args));
    }

    public static MutableComponent tr(String key, Style style, Object... args) {
        return tr(key, args).setStyle(style);
    }

    private static Object[] sanitizeArgs(Object[] args) {
        Object[] sanitized = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg instanceof Component || TranslatableContents.isAllowedPrimitiveArgument(arg)) {
                sanitized[i] = arg;
            } else {
                sanitized[i] = String.valueOf(arg);
            }
        }
        return sanitized;
    }

    /**
     * Creates a COA 26.3 safe GUI button {@link ItemStack} backed by {@link Items#APPLE}
     * with {@link DataComponents#ITEM_MODEL} overridden to the desired icon item
     * ({@link Items#BARRIER}, {@link Items#STRUCTURE_VOID}, or {@code Items.STAINED_GLASS_PANE.red()})
     * and GCA custom data tags {@code {GcaClear: true, GcaButton: slot}}.
     */
    public static ItemStack createButtonStack(int slot, int count, Item modelItem, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(Items.APPLE, count);
        stack.set(DataComponents.ITEM_MODEL, BuiltInRegistries.ITEM.getKey(modelItem));
        stack.set(DataComponents.CUSTOM_NAME, name);
        if (!lore.isEmpty()) {
            stack.set(DataComponents.LORE, new ItemLore(List.copyOf(lore)));
        }
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(GCA_CLEAR, true);
        tag.putInt(GCA_BUTTON, slot);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    public static boolean isGcaButtonItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        return customData != null && customData.contains(GCA_CLEAR);
    }
}
