package org.leavesmc.leaves.command.leaves;

import java.util.List;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leaves.command.CommandUtils;
import org.leavesmc.leaves.command.RootNode;
import org.leavesmc.leaves.command.leaves.subcommands.BlockUpdateCommand;
import org.leavesmc.leaves.command.leaves.subcommands.ConfigCommand;
import org.leavesmc.leaves.command.leaves.subcommands.CounterCommand;
import org.leavesmc.leaves.command.leaves.subcommands.ReloadCommand;
import org.leavesmc.leaves.command.leaves.subcommands.ReportCommand;
import org.leavesmc.leaves.command.leaves.subcommands.UpdateCommand;

public class LeavesCommand extends RootNode {

    private static final String PERM_BASE = "bukkit.command.leaves";
    private static final String SAPLING_PERM_BASE = "bukkit.command.sapling";
    private static final String CONFIG_NOTIFY_PERM = "leaves.command.config.notify";
    private static final String SAPLING_CONFIG_NOTIFY_PERM = "sapling.command.config.notify";

    public static final LeavesCommand INSTANCE = new LeavesCommand("leaves", PERM_BASE);
    public static final LeavesCommand SAPLING_ALIAS = new LeavesCommand("sapling", SAPLING_PERM_BASE);

    private LeavesCommand(String commandName, String permissionBase) {
        super(commandName, permissionBase);
        children(
            BlockUpdateCommand::new,
            ConfigCommand::new,
            CounterCommand::new,
            ReloadCommand::new,
            ReportCommand::new,
            UpdateCommand::new
        );
    }

    public static void registerCommands() {
        INSTANCE.register();
        SAPLING_ALIAS.register();
        CommandUtils.registerPermissions(List.of(CONFIG_NOTIFY_PERM, SAPLING_CONFIG_NOTIFY_PERM));
    }

    public static boolean hasPermission(@NotNull CommandSender sender, String subcommand) {
        return sender.hasPermission(PERM_BASE)
            || sender.hasPermission(PERM_BASE + "." + subcommand)
            || sender.hasPermission(SAPLING_PERM_BASE)
            || sender.hasPermission(SAPLING_PERM_BASE + "." + subcommand);
    }

    public static boolean hasConfigNotifyPermission(@NotNull CommandSender sender) {
        return sender.hasPermission(CONFIG_NOTIFY_PERM) || sender.hasPermission(SAPLING_CONFIG_NOTIFY_PERM);
    }
}
