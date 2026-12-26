package org.leavesmc.leaves.profiler;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.sun.management.ThreadMXBean;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.leavesmc.leaves.LeavesConfig;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class CarpetProfilerTestSuite {

    private static RegistryAccess.Frozen BUILTIN_REGISTRIES;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BUILTIN_REGISTRIES = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @AfterEach
    void resetGlobals() throws Exception {
        CarpetProfiler.cleanup_tick_report();
        LeavesConfig.modify.commandProfile = "ops";
        setBukkitServer(null);
    }

    @Test
    void validatorNormalisesCarpetScalarsAndCancelsActiveReportOnDisable() {
        CommandProfileConfigValidator validator = new CommandProfileConfigValidator();
        assertEquals("true", validator.loadConvert(Boolean.TRUE));
        assertEquals("false", validator.loadConvert(Boolean.FALSE));
        assertEquals("ops", validator.loadConvert("OPS"));
        assertEquals("0", validator.loadConvert(0));
        assertEquals("4", validator.loadConvert(4));
        assertThrows(IllegalArgumentException.class, () -> validator.loadConvert("5"));
        assertThrows(IllegalArgumentException.class, () -> validator.loadConvert(-1));
        assertThrows(IllegalArgumentException.class, () -> validator.stringConvert("invalid"));

        CommandSourceStack requester = mock(CommandSourceStack.class);
        CarpetProfiler.prepare_tick_report(requester, 40);
        assertEquals(40, CarpetProfiler.tick_health_requested);

        validator.verify("ops", "false");
        assertEquals("false", LeavesConfig.modify.commandProfile);
        assertEquals(0, CarpetProfiler.tick_health_requested);
    }

    @Test
    void permissionsRespectConfigDefaultsAndExplicitLuckPermsOverrides() throws Exception {
        Map<String, Permission> registered = new HashMap<>();
        Server bukkitServer = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(bukkitServer.getPluginManager()).thenReturn(pm);
        when(pm.getPermission(any(String.class))).thenAnswer(inv -> registered.get(inv.getArgument(0)));
        doAnswer(inv -> {
            Permission p = inv.getArgument(0);
            registered.put(p.getName(), p);
            return null;
        }).when(pm).addPermission(any(Permission.class));
        doAnswer(inv -> {
            Object arg = inv.getArgument(0);
            if (arg instanceof String name) {
                registered.remove(name);
            } else if (arg instanceof Permission p) {
                registered.remove(p.getName());
            }
            return null;
        }).when(pm).removePermission(any(String.class));
        setBukkitServer(bukkitServer);

        LeavesConfig.modify.commandProfile = "ops";
        ProfilePermissions.syncRegistration();
        assertEquals(PermissionDefault.OP, registered.get(ProfilePermissions.MINECRAFT_COMMAND_PROFILE).getDefault());
        assertNotNull(registered.get(ProfilePermissions.SAPLING_COMMAND_PROFILE));

        CommandSender nonOpSender = mock(CommandSender.class);
        when(nonOpSender.isOp()).thenReturn(false);
        when(nonOpSender.isPermissionSet(ProfilePermissions.SAPLING_COMMAND_PROFILE)).thenReturn(false);
        when(nonOpSender.hasPermission(ProfilePermissions.MINECRAFT_COMMAND_PROFILE)).thenReturn(false);

        CommandSourceStack nonOpStack = mockSourceStack(nonOpSender, LevelBasedPermissionSet.ALL);
        assertFalse(ProfilePermissions.canUse(nonOpStack));

        // Explicit LuckPerms grant on sapling.command.profile overrides default OP requirement
        when(nonOpSender.isPermissionSet(ProfilePermissions.SAPLING_COMMAND_PROFILE)).thenReturn(true);
        when(nonOpSender.hasPermission(ProfilePermissions.SAPLING_COMMAND_PROFILE)).thenReturn(true);
        assertTrue(ProfilePermissions.canUse(nonOpStack));

        // Global "false" disables /profile even with explicit permission grant
        LeavesConfig.modify.commandProfile = "false";
        ProfilePermissions.syncRegistration();
        assertEquals(PermissionDefault.FALSE, registered.get(ProfilePermissions.MINECRAFT_COMMAND_PROFILE).getDefault());
        assertNull(registered.get(ProfilePermissions.SAPLING_COMMAND_PROFILE));
        assertFalse(ProfilePermissions.canUse(nonOpStack));

        // Explicit denial on OP when command-profile = "ops"
        LeavesConfig.modify.commandProfile = "ops";
        ProfilePermissions.syncRegistration();
        CommandSender opSender = mock(CommandSender.class);
        when(opSender.isOp()).thenReturn(true);
        when(opSender.isPermissionSet(ProfilePermissions.SAPLING_COMMAND_PROFILE)).thenReturn(true);
        when(opSender.hasPermission(ProfilePermissions.SAPLING_COMMAND_PROFILE)).thenReturn(false);
        CommandSourceStack opStack = mockSourceStack(opSender, LevelBasedPermissionSet.OWNER);
        assertFalse(ProfilePermissions.canUse(opStack));
    }

    @Test
    void profileCommandTreeMatchesCarpetSyntaxAndBounds() throws Exception {
        LeavesConfig.modify.commandProfile = "true";
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        ProfileCommand.register(dispatcher, null);

        CommandSourceStack source = mockSourceStack(null, LevelBasedPermissionSet.ALL);

        assertEquals(1, dispatcher.execute("profile", source));
        assertEquals(100, CarpetProfiler.tick_health_requested);

        assertEquals(1, dispatcher.execute("profile health 25", source));
        assertEquals(25, CarpetProfiler.tick_health_requested);

        assertEquals(1, dispatcher.execute("profile entities 50", source));
        assertEquals(50, CarpetProfiler.tick_health_requested);

        // Carpet bounds: integer(20, 24000)
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("profile health 19", source));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("profile entities 24001", source));
    }

    @Test
    void healthReportIgnoresPartialTickExcludesBroadcastAndOutputsHoverTooltips() throws Exception {
        List<Component> captured = new ArrayList<>();
        List<Boolean> broadcasts = new ArrayList<>();
        CommandSourceStack requester = capturingRequester(captured, broadcasts);

        ServerLevel overworld = allocateTestLevel(Level.OVERWORLD);

        MinecraftServer server = mock(MinecraftServer.class);
        Set<ResourceKey<Level>> dims = new LinkedHashSet<>();
        dims.add(Level.OVERWORLD);
        when(server.levelKeys()).thenReturn(dims);

        // Inactive fast path returns 0L
        assertEquals(0L, CarpetProfiler.start_section());

        // Invoked mid-tick: remainder of current tick must be ignored
        CarpetProfiler.prepare_tick_report(requester, 2);
        assertEquals(0L, CarpetProfiler.start_section());
        CarpetProfiler.record_async_tasks_nanos(5_000_000L);
        CarpetProfiler.end_tick_profiling(server);
        assertTrue(captured.isEmpty());

        // Run 2 complete ticks with deterministic synthetic start timestamps
        for (int i = 0; i < 2; i++) {
            CarpetProfiler.start_tick_profiling();
            long now = System.nanoTime();
            CarpetProfiler.end_global_section(CarpetProfiler.GlobalSection.NETWORK, now - 200_000L);
            CarpetProfiler.end_world_section(overworld, CarpetProfiler.WorldSection.ENTITIES, now - 600_000L);
            CarpetProfiler.end_tick_work();
            CarpetProfiler.record_async_tasks_nanos(300_000L);
            CarpetProfiler.end_tick_profiling(server);
        }

        // Report finalized & cleaned up
        assertEquals(0, CarpetProfiler.tick_health_requested);
        assertFalse(captured.isEmpty());
        // Every single line must use broadcast = false (no broadcastToAdmins console/OP spam)
        assertTrue(broadcasts.stream().noneMatch(Boolean::booleanValue));

        List<String> lines = captured.stream().map(Component::getString).toList();
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("Average tick time:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("Network:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("Async Tasks:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.equals("overworld:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("- Entities:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("The Rest, whatever that might be:")), () -> "Actual lines: " + lines);

        // Verify Carpet hover tooltip on section lines
        Component entitiesLine = captured.stream()
            .filter(c -> c.getString().startsWith("- Entities:"))
            .findFirst()
            .orElseThrow();
        boolean hasHover = entitiesLine.toFlatList().stream()
            .anyMatch(part -> part.getStyle().getHoverEvent() instanceof HoverEvent.ShowText);
        assertTrue(hasHover);
    }

    @Test
    void entityReportComputesCarpetCountsAndCpuHogsWithoutBroadcastSpam() throws Exception {
        List<Component> captured = new ArrayList<>();
        List<Boolean> broadcasts = new ArrayList<>();
        CommandSourceStack requester = capturingRequester(captured, broadcasts);

        ServerLevel overworld = allocateTestLevel(Level.OVERWORLD);
        Pig pig = allocateTestPig();
        HopperBlockEntity hopper = new HopperBlockEntity(BlockPos.ZERO, Blocks.HOPPER.defaultBlockState());

        MinecraftServer server = mock(MinecraftServer.class);

        CarpetProfiler.prepare_entity_report(requester, 20);
        for (int t = 0; t < 20; t++) {
            CarpetProfiler.start_tick_profiling();
            for (int e = 0; e < 5; e++) {
                long start = CarpetProfiler.start_entity_tick();
                assertNotEquals(0L, start);
                CarpetProfiler.end_entity_tick(overworld, pig, System.nanoTime() - 100_000L);
            }
            for (int b = 0; b < 2; b++) {
                long start = CarpetProfiler.start_entity_tick();
                assertNotEquals(0L, start);
                CarpetProfiler.end_block_entity_tick(overworld, hopper, System.nanoTime() - 50_000L);
            }
            CarpetProfiler.end_tick_profiling(server);
        }

        assertEquals(0, CarpetProfiler.tick_health_requested);
        assertTrue(broadcasts.stream().noneMatch(Boolean::booleanValue));

        List<String> lines = captured.stream().map(Component::getString).toList();
        assertTrue(lines.stream().anyMatch(s -> s.equals("Top 10 counts:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.equals("Top 10 CPU hogs:")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.equals("- pig in overworld: 5.0")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.equals("- hopper in overworld: 2.0")), () -> "Actual lines: " + lines);
        assertTrue(lines.stream().anyMatch(s -> s.startsWith("- pig in overworld: ") && s.endsWith("ms")), () -> "Actual lines: " + lines);
    }

    @Test
    void steadyStateSamplingAllocatesZeroHeapBytesPerTick() throws Exception {
        ThreadMXBean threadMx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!threadMx.isThreadAllocatedMemorySupported()) {
            return;
        }
        threadMx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().threadId();

        ServerLevel overworld = allocateTestLevel(Level.OVERWORLD);
        Pig pig = allocateTestPig();
        HopperBlockEntity hopper = new HopperBlockEntity(BlockPos.ZERO, Blocks.HOPPER.defaultBlockState());

        // Warmup + verify /profile health steady-state allocation == 0 B/tick
        // (sample minimum across consecutive 200-tick windows to filter one-off JVM JIT tier transitions)
        CarpetProfiler.prepare_tick_report(null, 5000);
        for (int warm = 0; warm < 400; warm++) {
            runSyntheticHealthTick(overworld);
        }
        long minHealthAllocated = Long.MAX_VALUE;
        for (int w = 0; w < 5 && minHealthAllocated > 0L; w++) {
            long beforeHealthBytes = threadMx.getCurrentThreadAllocatedBytes();
            for (int t = 0; t < 200; t++) {
                runSyntheticHealthTick(overworld);
            }
            minHealthAllocated = Math.min(minHealthAllocated, threadMx.getCurrentThreadAllocatedBytes() - beforeHealthBytes);
        }
        assertEquals(0L, minHealthAllocated, "Expected 0 B steady-state allocation across 200 /profile health ticks");
        CarpetProfiler.cleanup_tick_report();

        // Warmup + verify /profile entities steady-state allocation == 0 B/tick
        CarpetProfiler.prepare_entity_report(null, 5000);
        for (int warm = 0; warm < 400; warm++) {
            runSyntheticEntityTick(overworld, pig, hopper);
        }
        long minEntityAllocated = Long.MAX_VALUE;
        for (int w = 0; w < 5 && minEntityAllocated > 0L; w++) {
            long beforeEntityBytes = threadMx.getCurrentThreadAllocatedBytes();
            for (int t = 0; t < 200; t++) {
                runSyntheticEntityTick(overworld, pig, hopper);
            }
            minEntityAllocated = Math.min(minEntityAllocated, threadMx.getCurrentThreadAllocatedBytes() - beforeEntityBytes);
        }
        assertEquals(0L, minEntityAllocated, "Expected 0 B steady-state allocation across 200 /profile entities ticks");
        CarpetProfiler.cleanup_tick_report();
    }

    private static void runSyntheticHealthTick(Level overworld) {
        CarpetProfiler.start_tick_profiling();
        long s = CarpetProfiler.start_section();
        CarpetProfiler.end_global_section(CarpetProfiler.GlobalSection.NETWORK, s);
        for (int c = 0; c < 400; c++) {
            long env = CarpetProfiler.start_section();
            CarpetProfiler.end_world_section(overworld, CarpetProfiler.WorldSection.ENVIRONMENT, env);
            long rnd = CarpetProfiler.start_section();
            CarpetProfiler.end_world_section(overworld, CarpetProfiler.WorldSection.RANDOM_TICKS, rnd);
        }
        long ent = CarpetProfiler.start_section();
        CarpetProfiler.end_world_section(overworld, CarpetProfiler.WorldSection.ENTITIES, ent);
        CarpetProfiler.end_tick_work();
        CarpetProfiler.record_async_tasks_nanos(100_000L);
    }

    private static void runSyntheticEntityTick(Level overworld, Entity pig, BlockEntity hopper) {
        CarpetProfiler.start_tick_profiling();
        for (int i = 0; i < 1000; i++) {
            long s = CarpetProfiler.start_entity_tick();
            CarpetProfiler.end_entity_tick(overworld, pig, s);
        }
        for (int i = 0; i < 1000; i++) {
            long s = CarpetProfiler.start_entity_tick();
            CarpetProfiler.end_block_entity_tick(overworld, hopper, s);
        }
        CarpetProfiler.end_tick_work();
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static ServerLevel allocateTestLevel(ResourceKey<Level> dimension) throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);

        ServerLevel level = (ServerLevel) unsafe.allocateInstance(ServerLevel.class);
        Field dimField = Level.class.getDeclaredField("dimension");
        unsafe.putObject(level, unsafe.objectFieldOffset(dimField), dimension);
        Field clientField = Level.class.getDeclaredField("isClientSide");
        unsafe.putBoolean(level, unsafe.objectFieldOffset(clientField), false);
        Field regField = Level.class.getDeclaredField("registryAccess");
        unsafe.putObject(level, unsafe.objectFieldOffset(regField), BUILTIN_REGISTRIES);
        return level;
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static Pig allocateTestPig() throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);

        Pig pig = (Pig) unsafe.allocateInstance(Pig.class);
        Field entityTypeField = Entity.class.getDeclaredField("type");
        unsafe.putObject(pig, unsafe.objectFieldOffset(entityTypeField), EntityTypes.PIG);
        return pig;
    }

    @SuppressWarnings("unchecked")
    private static CommandSourceStack capturingRequester(List<Component> captured, List<Boolean> broadcasts) {
        CommandSourceStack requester = mock(CommandSourceStack.class);
        doAnswer(inv -> {
            Supplier<Component> supplier = inv.getArgument(0);
            Boolean broadcast = inv.getArgument(1);
            captured.add(supplier.get());
            broadcasts.add(broadcast);
            return null;
        }).when(requester).sendSuccess(any(Supplier.class), anyBoolean());
        return requester;
    }

    private static CommandSourceStack mockSourceStack(CommandSender sender, LevelBasedPermissionSet perms) throws Exception {
        CommandSourceStack stack = mock(CommandSourceStack.class);
        Field sourceField = CommandSourceStack.class.getDeclaredField("source");
        sourceField.setAccessible(true);
        sourceField.set(stack, sender == null ? CommandSource.NULL : mock(CommandSource.class));
        when(stack.permissions()).thenReturn(perms);
        if (sender != null) {
            when(stack.getBukkitSender()).thenReturn(sender);
        }
        return stack;
    }

    private static void setBukkitServer(Server server) throws Exception {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
    }
}
