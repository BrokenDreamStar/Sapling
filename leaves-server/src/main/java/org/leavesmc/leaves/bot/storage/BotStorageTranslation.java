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

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesConfig;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/**
 * Server-side translation helper for GCA-ported {@code /bot} commands and chat UI.
 * Selects {@code zh_cn} or {@code en_us} fallbacks dynamically from {@link LeavesConfig.MicsConfig#serverLang}.
 */
public final class BotStorageTranslation {

    private static final Map<String, String> EN_US = Map.ofEntries(
        Map.entry("msg.gca.page.total", "Total %s"),
        Map.entry("msg.gca.page.footer", "Page %s/%s"),
        Map.entry("msg.gca.page.previous", "Previous Page"),
        Map.entry("msg.gca.page.next", "Next Page"),

        Map.entry("msg.gca.bot.list", "Bot List"),
        Map.entry("msg.gca.bot.not_exist", "Bot %s does not exist."),
        Map.entry("msg.gca.bot.load.logging", "Bot %s is currently logging in"),
        Map.entry("msg.gca.bot.load.already", "Bot %s already exists."),
        Map.entry("msg.gca.bot.load.failed", "Bot %s failed to load."),
        Map.entry("msg.gca.bot.add.not_fake", "%s is not a fake player."),
        Map.entry("msg.gca.bot.add.already", "Bot %s is already saved."),
        Map.entry("msg.gca.bot.add.success", "Bot %s added."),
        Map.entry("msg.gca.bot.add.updated", "Bot %s updated."),
        Map.entry("msg.gca.bot.save.success", "Bot %s saved and unloaded."),
        Map.entry("msg.gca.bot.remove.not_exist", "Bot %s does not exist."),
        Map.entry("msg.gca.bot.remove.success", "Bot %s removed."),
        Map.entry("msg.gca.bot.load", "Load Bot"),
        Map.entry("msg.gca.bot.unload", "Unload Bot"),
        Map.entry("msg.gca.bot.remove", "Remove Bot"),
        Map.entry("msg.gca.bot.actions", "%s Actions"),

        Map.entry("msg.gca.bot.group.list", "Bot Group List"),
        Map.entry("msg.gca.bot.group.list.bot", "Bot Group %s"),
        Map.entry("msg.gca.bot.group.not_exist", "Bot Group %s does not exist."),
        Map.entry("msg.gca.bot.group.already", "Bot Group %s already exists."),
        Map.entry("msg.gca.bot.group.add.success", "Bot Group %s created successfully."),
        Map.entry("msg.gca.bot.group.remove.success", "Bot Group %s removed."),
        Map.entry("msg.gca.bot.group.generate.success", "Bot Group %s generated successfully."),
        Map.entry("msg.gca.bot.group.load", "Load Bot Group"),
        Map.entry("msg.gca.bot.group.unload", "Unload Bot Group"),
        Map.entry("msg.gca.bot.group.info", "Bot Group Info"),
        Map.entry("msg.gca.bot.group.remove", "Remove Bot Group"),
        Map.entry("msg.gca.bot.group.bot.add.already", "Bot %s is already in Bot Group %s."),
        Map.entry("msg.gca.bot.group.bot.add.success", "Bot %s added to Bot Group %s."),
        Map.entry("msg.gca.bot.group.bot.remove.not_exist", "Bot %s does not exist in Bot Group %s."),
        Map.entry("msg.gca.bot.group.bot.remove.success", "Bot %s removed from Bot Group %s."),

        Map.entry("msg.gca.bot.action.list", "Bot %s's Action List"),
        Map.entry("msg.gca.bot.action.not_found", "Action %s not found for Bot %s."),
        Map.entry("msg.gca.bot.action.invalid", "Invalid action"),
        Map.entry("msg.gca.bot.action.success", "Action %s added to Bot %s."),
        Map.entry("msg.gca.bot.action.remove.success", "Action %s removed from Bot %s."),
        Map.entry("msg.gca.bot.action.startup.set", "set"),
        Map.entry("msg.gca.bot.action.startup.not_set", "not set"),
        Map.entry("msg.gca.bot.action.startup.already", "Action %s is already %s as startup action for Bot %s."),
        Map.entry("msg.gca.bot.action.startup.success", "Action %s is now %s as startup action for Bot %s."),
        Map.entry("msg.gca.bot.action.clear", "Bot %s's startup action has been cleared."),
        Map.entry("msg.gca.bot.action.execute", "Execute Action"),
        Map.entry("msg.gca.bot.action.remove", "Remove Action"),
        Map.entry("msg.gca.bot.action.startup", "Startup Execution"),

        Map.entry("msg.gca.bot.controller.global", "Global"),
        Map.entry("msg.gca.bot.controller.list", "%s's Extra Button List"),
        Map.entry("msg.gca.bot.controller.set.success", "Successfully added the button %3$s to slot %1$s of the %2$s's extra controller."),
        Map.entry("msg.gca.bot.controller.not_exist", "No extra buttons are defined for %s."),
        Map.entry("msg.gca.bot.controller.clear.all", "Successfully cleared all defined buttons in %s's extra control panel."),
        Map.entry("msg.gca.bot.controller.clear", "Successfully removed the button \"%3$s\" defined in slot %2$s of %1$s's extra control panel."),
        Map.entry("msg.gca.bot.controller.slot.not_exist", "No button is defined in slot %2$s of %1$s's extra control panel."),

        Map.entry("msg.sapling.bot.no_permission", "You don't have permission to operate fake player %s."),
        Map.entry("msg.sapling.bot.no_manage_permission", "You don't have permission to manage fake player %s."),
        Map.entry("msg.sapling.bot.group.no_manage_permission", "You don't have permission to manage bot group %s."),
        Map.entry("msg.sapling.bot.controller.no_global_permission", "You don't have permission to modify global fake-player controllers.")
    );

    private static final Map<String, String> ZH_CN = Map.ofEntries(
        Map.entry("msg.gca.page.total", "共%s项"),
        Map.entry("msg.gca.page.footer", "第%s/%s页"),
        Map.entry("msg.gca.page.previous", "上一页"),
        Map.entry("msg.gca.page.next", "下一页"),

        Map.entry("msg.gca.bot.list", "假人列表"),
        Map.entry("msg.gca.bot.not_exist", "假人%s不存在"),
        Map.entry("msg.gca.bot.load.logging", "假人%s正在登录中"),
        Map.entry("msg.gca.bot.load.already", "假人%s已存在"),
        Map.entry("msg.gca.bot.load.failed", "假人%s加载失败"),
        Map.entry("msg.gca.bot.add.not_fake", "%s不是假人"),
        Map.entry("msg.gca.bot.add.already", "假人%s已经保存过了"),
        Map.entry("msg.gca.bot.add.success", "假人%s添加成功"),
        Map.entry("msg.gca.bot.add.updated", "假人%s更新成功"),
        Map.entry("msg.gca.bot.save.success", "假人%s已保存并下线"),
        Map.entry("msg.gca.bot.remove.not_exist", "假人%s不存在"),
        Map.entry("msg.gca.bot.remove.success", "假人%s已移除"),
        Map.entry("msg.gca.bot.load", "上线"),
        Map.entry("msg.gca.bot.unload", "下线"),
        Map.entry("msg.gca.bot.remove", "删除"),
        Map.entry("msg.gca.bot.actions", "%s个动作"),

        Map.entry("msg.gca.bot.group.list", "Bot Group List"),
        Map.entry("msg.gca.bot.group.list.bot", "Bot Group %s"),
        Map.entry("msg.gca.bot.group.not_exist", "%s不存在"),
        Map.entry("msg.gca.bot.group.already", "%s已存在"),
        Map.entry("msg.gca.bot.group.add.success", "%s创建成功"),
        Map.entry("msg.gca.bot.group.remove.success", "%s已移除"),
        Map.entry("msg.gca.bot.group.generate.success", "%s生成成功"),
        Map.entry("msg.gca.bot.group.load", "上线此组"),
        Map.entry("msg.gca.bot.group.unload", "下线此组"),
        Map.entry("msg.gca.bot.group.info", "查看此组信息"),
        Map.entry("msg.gca.bot.group.remove", "移除此组"),
        Map.entry("msg.gca.bot.group.bot.add.already", "假人%s已在组%s中"),
        Map.entry("msg.gca.bot.group.bot.add.success", "成功将假人%s添加到组%s"),
        Map.entry("msg.gca.bot.group.bot.remove.not_exist", "%2$s中没有假人%1$s"),
        Map.entry("msg.gca.bot.group.bot.remove.success", "假人%s已从%s中移除"),

        Map.entry("msg.gca.bot.action.list", "Bot %s's Action List"),
        Map.entry("msg.gca.bot.action.not_found", "假人%2$s没有此动作"),
        Map.entry("msg.gca.bot.action.invalid", "无效动作"),
        Map.entry("msg.gca.bot.action.success", "动作%s已添加至假人%s"),
        Map.entry("msg.gca.bot.action.remove.success", "动作%s已从假人%s移除"),
        Map.entry("msg.gca.bot.action.startup.set", "设置"),
        Map.entry("msg.gca.bot.action.startup.not_set", "取消"),
        Map.entry("msg.gca.bot.action.startup.already", "动作%s已%s为%s的登入动作, 无需重复设置"),
        Map.entry("msg.gca.bot.action.startup.success", "成功将动作%s%s为%s的登入动作"),
        Map.entry("msg.gca.bot.action.clear", "假人%s的登入动作已清除"),
        Map.entry("msg.gca.bot.action.execute", "执行动作"),
        Map.entry("msg.gca.bot.action.remove", "删除动作"),
        Map.entry("msg.gca.bot.action.startup", "登入后执行"),

        Map.entry("msg.gca.bot.controller.global", "全局"),
        Map.entry("msg.gca.bot.controller.list", "%s的自定义按钮列表"),
        Map.entry("msg.gca.bot.controller.set.success", "成功为%2$s的第%1$s槽添加按钮%3$s"),
        Map.entry("msg.gca.bot.controller.not_exist", "%s没有为额外控制面板自定义按钮"),
        Map.entry("msg.gca.bot.controller.clear.all", "已清除%s的额外控制面板中所有自定义的按钮"),
        Map.entry("msg.gca.bot.controller.clear", "成功移除%s的额外控制面板第%s槽自定义的按钮%s "),
        Map.entry("msg.gca.bot.controller.slot.not_exist", "%1$s的额外控制面板第%2$s槽没有自定义按钮"),

        Map.entry("msg.sapling.bot.no_permission", "你没有权限操作假人 %s"),
        Map.entry("msg.sapling.bot.no_manage_permission", "你没有权限管理假人 %s"),
        Map.entry("msg.sapling.bot.group.no_manage_permission", "你没有权限管理假人组 %s"),
        Map.entry("msg.sapling.bot.controller.no_global_permission", "你没有权限修改全局假人控制面板")
    );

    private BotStorageTranslation() {
    }

    private static Map<String, String> activeTranslations() {
        String lang = LeavesConfig.mics != null && LeavesConfig.mics.serverLang != null
            ? LeavesConfig.mics.serverLang.toLowerCase(Locale.ROOT)
            : "en_us";
        return lang.startsWith("zh") ? ZH_CN : EN_US;
    }

    @Nullable
    public static String fallbackFor(String key) {
        String value = activeTranslations().get(key);
        return value != null ? value : EN_US.get(key);
    }

    public static MutableComponent tr(String key, Object... args) {
        return tr(key, null, Style.EMPTY, args);
    }

    public static MutableComponent tr(String key, @Nullable TextColor color, Style style, Object... args) {
        if (color != null) {
            style = style.withColor(color);
        }
        String fallback = fallbackFor(key);
        Object[] safeArgs = sanitizeArgs(args);
        return Component.translatableWithFallback(key, fallback, safeArgs).setStyle(style);
    }

    public static MutableComponent fmt(String format, Object... args) {
        return Component.translatableWithFallback("gca.format.empty", format, sanitizeArgs(args));
    }

    public static Component highlight(Object value) {
        MutableComponent component;
        if (value instanceof MutableComponent mutable) {
            component = mutable;
        } else if (value instanceof Component existing) {
            component = Component.literal("").append(existing);
        } else if (value instanceof String str && str.startsWith("msg.gca.")) {
            component = tr(str);
        } else {
            component = Component.literal(String.valueOf(value));
        }
        return component.withStyle(ChatFormatting.GOLD);
    }

    public static Component fmtTr(String key, Object... args) {
        Object[] highlighted = Arrays.stream(args).map(BotStorageTranslation::highlight).toArray();
        return tr(key, highlighted);
    }

    public static Component prefix(Component content) {
        return Component.literal("")
            .append(Component.literal("[Bot]").withStyle(ChatFormatting.DARK_AQUA))
            .append(" ")
            .append(content);
    }

    public static Component intro(Component content) {
        return fmt("======== %s ========", content).withStyle(ChatFormatting.GRAY);
    }

    private static Object[] sanitizeArgs(Object... args) {
        if (args == null || args.length == 0) {
            return TranslatableContents.NO_ARGS;
        }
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
}
