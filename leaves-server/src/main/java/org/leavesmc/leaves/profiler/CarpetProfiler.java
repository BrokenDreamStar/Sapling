// Ported from fabric-carpet @9c1bec181eebae1cd8fbab3e1872bb6cd8139071 (MIT)
// https://github.com/gnembon/fabric-carpet/blob/26.1/src/main/java/carpet/utils/CarpetProfiler.java
// Sapling: refactored hot-path sampling to primitive timestamps, enum-indexed arrays, and
// per-level identity accumulators for 0 B/tick steady-state allocation while preserving Carpet output.
package org.leavesmc.leaves.profiler;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.Messenger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class CarpetProfiler {

    public enum TYPE {
        NONE,
        GENERAL,
        ENTITY,
        TILEENTITY
    }

    public enum GlobalSection {
        NETWORK("Network", "Packet sending, player logins, disconnects, kicks, anti-cheat check for player movement, etc."),
        AUTOSAVE("Autosave", "Autosave"),
        ASYNC_TASKS("Async Tasks", "Various asynchronous tasks on the server. Mainly chunk generation, chunk saving, etc."),
        DATAPACKS("Datapacks", "Datapack tick function execution. Load function execution if reload was performed."),
        CARPET("Carpet", "Player hud, scripts, and extensions (If they choose to use carpet's onTick).");

        static final GlobalSection[] VALUES = values();

        private final String displayName;
        private final String description;
        private final String formattedLabel;
        private final String formattedHover;

        GlobalSection(String displayName, String description) {
            this.displayName = displayName;
            this.description = description;
            this.formattedLabel = "w " + displayName + ": ";
            this.formattedHover = "^ " + description;
        }

        public String displayName() {
            return this.displayName;
        }

        public String description() {
            return this.description;
        }
    }

    public enum WorldSection {
        SPAWNING("Spawning", "Spawning of various things. Natural mobs, cats, patrols, wandering traders, phantoms, skeleton horses, etc.", false),
        RANDOM_TICKS("Random Ticks", "Random ticks. Both block random ticks and fluid random ticks.", false),
        TICKET_MANAGER("Ticket Manager", "Chunk ticket manager. Assigning tickets, removing tickets, etc.", false),
        UNLOADING("Unloading", "POI ticking and chunk unloading.", false),
        SCHEDULE_TICKS("Schedule Ticks", "Scheduled ticks. Repeaters, observers, redstone torch, water, lava, etc.", false),
        BLOCK_EVENTS("Block Events", "Scheduled Block events. Pistons, comparators, noteblocks, block entity events (chests opening/closing), etc.", false),
        ENTITIES("Entities", "All the entities in the server. Ticking, removing, despawning, dragon fight (if active), etc.", false),
        BLOCK_ENTITIES("Block Entities", "All the block entities in the server. Removal, ticking, etc.", false),
        ENTITIES_CLIENT("Entities (Client)", "Entity lag client side. Mostly rendering.", true),
        BLOCK_ENTITIES_CLIENT("Block Entities (Client)", "Block entity lag client side. Mostly rendering.", true),
        RAID("Raid", "Raid ticking, stopping, etc.", false),
        ENVIRONMENT("Environment", "Weather, time, waking up players, water freezing, cauldron filling, snow layers, etc.", false);

        static final WorldSection[] VALUES = values();

        private final String displayName;
        private final String description;
        private final boolean clientSide;
        private final String formattedLabel;
        private final String formattedHover;

        WorldSection(String displayName, String description, boolean clientSide) {
            this.displayName = displayName;
            this.description = description;
            this.clientSide = clientSide;
            this.formattedLabel = String.format(Locale.ROOT, "%s - %s: ", clientSide ? "gi" : "w", displayName);
            this.formattedHover = "^ " + description;
        }

        public String displayName() {
            return this.displayName;
        }

        public String description() {
            return this.description;
        }

        public boolean isClientSide() {
            return this.clientSide;
        }

        WorldSection resolveForLevel(Level world) {
            if (!world.isClientSide()) {
                return this;
            }
            return switch (this) {
                case ENTITIES -> ENTITIES_CLIENT;
                case BLOCK_ENTITIES -> BLOCK_ENTITIES_CLIENT;
                default -> this;
            };
        }
    }

    private static final class TypeAccumulator {
        long count;
        long nanos;
    }

    private record EntityReportRow(Level level, Object type, long count, long nanos) {
    }

    private static final long[] GLOBAL_SECTION_NANOS = new long[GlobalSection.VALUES.length];
    private static final Object2ObjectOpenHashMap<ResourceKey<Level>, long[]> WORLD_SECTION_NANOS = new Object2ObjectOpenHashMap<>();
    private static final Reference2ObjectLinkedOpenHashMap<Level, Reference2ObjectOpenHashMap<Object, TypeAccumulator>> ENTITY_STATS =
        new Reference2ObjectLinkedOpenHashMap<>();

    // Single-slot L1 caches: ServerLevel ticks all chunks/entities of one dimension consecutively,
    // turning 99.9%+ of lookups into a single pointer `==` check with zero hashing or allocation.
    private static @Nullable ResourceKey<Level> cachedWorldKey = null;
    private static long @Nullable [] cachedWorldNanos = null;
    private static @Nullable Level cachedEntityLevel = null;
    private static @Nullable Reference2ObjectOpenHashMap<Object, TypeAccumulator> cachedEntityMap = null;

    private static @Nullable CommandSourceStack currentRequester = null;
    public static int tick_health_requested = 0;
    private static int tick_health_elapsed = 0;
    private static TYPE test_type = TYPE.NONE;
    private static long total_tick_nanos = 0L;
    private static long current_tick_start = 0L;
    private static boolean current_tick_active = false;

    private CarpetProfiler() {
    }

    private static long nonZeroNow() {
        long now = System.nanoTime();
        return now == 0L ? 1L : now;
    }

    public static void prepare_tick_report(CommandSourceStack source, int ticks) {
        resetAccumulators();
        test_type = TYPE.GENERAL;
        tick_health_elapsed = ticks;
        tick_health_requested = ticks;
        current_tick_start = 0L;
        current_tick_active = false;
        currentRequester = source;
    }

    public static void prepare_entity_report(CommandSourceStack source, int ticks) {
        resetAccumulators();
        test_type = TYPE.ENTITY;
        tick_health_elapsed = ticks;
        tick_health_requested = ticks;
        current_tick_start = 0L;
        current_tick_active = false;
        currentRequester = source;
    }

    /**
     * Starts timing a general/world section when {@code /profile health} is active.
     * Returns {@code 0L} when inactive; zero heap allocations.
     */
    public static long start_section() {
        if (tick_health_requested == 0 || test_type != TYPE.GENERAL || !current_tick_active) {
            return 0L;
        }
        return nonZeroNow();
    }

    public static void end_global_section(GlobalSection section, long startNanos) {
        if (startNanos == 0L || tick_health_requested == 0 || test_type != TYPE.GENERAL || !current_tick_active) {
            return;
        }
        long elapsed = System.nanoTime() - startNanos;
        if (elapsed > 0L) {
            GLOBAL_SECTION_NANOS[section.ordinal()] += elapsed;
        }
    }

    public static void end_world_section(Level world, WorldSection section, long startNanos) {
        if (startNanos == 0L || tick_health_requested == 0 || test_type != TYPE.GENERAL || !current_tick_active) {
            return;
        }
        long elapsed = System.nanoTime() - startNanos;
        if (elapsed > 0L) {
            WorldSection resolved = section.resolveForLevel(world);
            worldNanosFor(world.dimension())[resolved.ordinal()] += elapsed;
        }
    }

    /**
     * Starts timing an entity or block-entity tick when {@code /profile entities} is active.
     * Returns {@code 0L} when inactive; zero heap allocations.
     */
    public static long start_entity_tick() {
        if (tick_health_requested == 0 || test_type != TYPE.ENTITY || !current_tick_active) {
            return 0L;
        }
        return nonZeroNow();
    }

    public static void end_entity_tick(Level world, Entity entity, long startNanos) {
        if (startNanos == 0L || tick_health_requested == 0 || test_type != TYPE.ENTITY || !current_tick_active) {
            return;
        }
        recordEntitySample(world, entity.getType(), System.nanoTime() - startNanos);
    }

    public static void end_block_entity_tick(Level world, BlockEntity blockEntity, long startNanos) {
        if (startNanos == 0L || tick_health_requested == 0 || test_type != TYPE.ENTITY || !current_tick_active) {
            return;
        }
        recordEntitySample(world, blockEntity.getType(), System.nanoTime() - startNanos);
    }

    private static long[] worldNanosFor(ResourceKey<Level> dimension) {
        long[] cached = cachedWorldNanos;
        if (dimension == cachedWorldKey && cached != null) {
            return cached;
        }
        long[] arr = WORLD_SECTION_NANOS.get(dimension);
        if (arr == null) {
            arr = new long[WorldSection.VALUES.length];
            WORLD_SECTION_NANOS.put(dimension, arr);
        }
        cachedWorldKey = dimension;
        cachedWorldNanos = arr;
        return arr;
    }

    private static void recordEntitySample(Level world, Object type, long elapsed) {
        Reference2ObjectOpenHashMap<Object, TypeAccumulator> byType = cachedEntityMap;
        if (world != cachedEntityLevel || byType == null) {
            byType = ENTITY_STATS.get(world);
            if (byType == null) {
                byType = new Reference2ObjectOpenHashMap<>(32);
                ENTITY_STATS.put(world, byType);
            }
            cachedEntityLevel = world;
            cachedEntityMap = byType;
        }
        TypeAccumulator acc = byType.get(type);
        if (acc == null) {
            acc = new TypeAccumulator();
            byType.put(type, acc);
        }
        acc.count++;
        if (elapsed > 0L) {
            acc.nanos += elapsed;
        }
    }

    public static void start_tick_profiling() {
        if (tick_health_requested == 0) {
            return;
        }
        current_tick_start = nonZeroNow();
        current_tick_active = true;
    }

    public static void end_tick_work() {
        if (!current_tick_active || current_tick_start == 0L) {
            return;
        }
        long elapsed = System.nanoTime() - current_tick_start;
        if (elapsed > 0L) {
            total_tick_nanos += elapsed;
        }
        current_tick_start = 0L;
    }

    public static void record_async_tasks_nanos(long nanos) {
        if (!current_tick_active || nanos <= 0L) {
            return;
        }
        total_tick_nanos += nanos;
        if (test_type == TYPE.GENERAL) {
            GLOBAL_SECTION_NANOS[GlobalSection.ASYNC_TASKS.ordinal()] += nanos;
        }
    }

    public static void end_tick_profiling(MinecraftServer server) {
        if (!current_tick_active) {
            return;
        }
        if (current_tick_start != 0L) {
            long elapsed = System.nanoTime() - current_tick_start;
            if (elapsed > 0L) {
                total_tick_nanos += elapsed;
            }
            current_tick_start = 0L;
        }
        current_tick_active = false;
        tick_health_elapsed--;
        if (tick_health_elapsed <= 0) {
            finalize_tick_report(server);
        }
    }

    public static void finalize_tick_report(MinecraftServer server) {
        if (test_type == TYPE.GENERAL) {
            finalize_tick_report_for_time(server);
        }
        if (test_type == TYPE.ENTITY) {
            finalize_tick_report_for_entities(server);
        }
        cleanup_tick_report();
    }

    private static void resetAccumulators() {
        Arrays.fill(GLOBAL_SECTION_NANOS, 0L);
        WORLD_SECTION_NANOS.clear();
        ENTITY_STATS.clear();
        cachedWorldKey = null;
        cachedWorldNanos = null;
        cachedEntityLevel = null;
        cachedEntityMap = null;
        total_tick_nanos = 0L;
    }

    public static void cleanup_tick_report() {
        resetAccumulators();
        test_type = TYPE.NONE;
        tick_health_elapsed = 0;
        tick_health_requested = 0;
        current_tick_start = 0L;
        current_tick_active = false;
        currentRequester = null;
    }

    private static void send(@Nullable CommandSourceStack source, Object... fields) {
        if (source != null) {
            source.sendSuccess(() -> Messenger.c(fields), false);
        }
    }

    public static void finalize_tick_report_for_time(MinecraftServer server) {
        if (currentRequester == null) {
            return;
        }
        long total_tick_time = total_tick_nanos;
        double divider = 1.0D / tick_health_requested / 1000000;
        send(currentRequester, "w ");
        send(currentRequester, "wb Average tick time: ", String.format(Locale.ROOT, "yb %.3fms", divider * total_tick_time));
        long accumulated = 0L;

        for (GlobalSection section : GlobalSection.VALUES) {
            long nanos = GLOBAL_SECTION_NANOS[section.ordinal()];
            double amount = divider * nanos;
            if (amount > 0.01) {
                accumulated += nanos;
                send(
                    currentRequester,
                    section.formattedLabel,
                    section.formattedHover,
                    String.format(Locale.ROOT, "y %.3fms", amount)
                );
            }
        }

        for (ResourceKey<Level> dim : server.levelKeys()) {
            long[] dimNanos = WORLD_SECTION_NANOS.get(dim);
            if (dimNanos == null) {
                continue;
            }
            boolean hasSomethin = false;
            for (WorldSection section : WorldSection.VALUES) {
                double amount = divider * dimNanos[section.ordinal()];
                if (amount > 0.01) {
                    hasSomethin = true;
                    break;
                }
            }
            if (!hasSomethin) {
                continue;
            }
            Identifier dimensionId = dim.identifier();
            send(currentRequester, "wb " + (dimensionId.getNamespace().equals("minecraft") ? dimensionId.getPath() : dimensionId.toString()) + ":");
            for (WorldSection section : WorldSection.VALUES) {
                long nanos = dimNanos[section.ordinal()];
                double amount = divider * nanos;
                if (amount > 0.01) {
                    boolean cli = section.isClientSide();
                    if (!cli) {
                        accumulated += nanos;
                    }
                    send(
                        currentRequester,
                        section.formattedLabel,
                        section.formattedHover,
                        String.format(Locale.ROOT, "%s %.3fms", cli ? "di" : "y", amount)
                    );
                }
            }
        }

        long rest = total_tick_time - accumulated;
        send(currentRequester, String.format(Locale.ROOT, "gi The Rest, whatever that might be: %.3fms", divider * rest));
    }

    private static String sectionName(Level level, Object type) {
        Identifier id;
        final RegistryAccess regs = level.registryAccess();
        if (type instanceof EntityType<?> entityType) {
            id = regs.lookupOrThrow(Registries.ENTITY_TYPE).getKey(entityType);
        } else {
            id = regs.lookupOrThrow(Registries.BLOCK_ENTITY_TYPE).getKey((BlockEntityType<?>) type);
        }
        String name = id == null ? String.valueOf(type) : ("minecraft".equals(id.getNamespace()) ? id.getPath() : id.toString());
        if (level.isClientSide()) {
            name += " (client)";
        }
        Identifier dimkey = level.dimension().identifier();
        String dim = "minecraft".equals(dimkey.getNamespace()) ? dimkey.getPath() : dimkey.toString();
        return name + " in " + dim;
    }

    public static void finalize_tick_report_for_entities(MinecraftServer server) {
        if (currentRequester == null) {
            return;
        }
        long total_tick_time = total_tick_nanos;
        double divider = 1.0D / tick_health_requested / 1000000;
        double divider_1 = 1.0D / (tick_health_requested - 1) / 1000000;
        send(currentRequester, "w ");
        send(currentRequester, "wb Average tick time: ", String.format(Locale.ROOT, "yb %.3fms", divider * total_tick_time));

        List<EntityReportRow> rows = new ArrayList<>();
        for (Reference2ObjectMap.Entry<Level, Reference2ObjectOpenHashMap<Object, TypeAccumulator>> levelEntry : ENTITY_STATS.reference2ObjectEntrySet()) {
            Level level = levelEntry.getKey();
            for (Reference2ObjectMap.Entry<Object, TypeAccumulator> typeEntry : levelEntry.getValue().reference2ObjectEntrySet()) {
                TypeAccumulator acc = typeEntry.getValue();
                rows.add(new EntityReportRow(level, typeEntry.getKey(), acc.count, acc.nanos));
            }
        }

        send(currentRequester, "wb Top 10 counts:");
        rows.sort(Comparator.comparingLong(EntityReportRow::count).reversed());
        int limit = Math.min(10, rows.size());
        for (int i = 0; i < limit; i++) {
            EntityReportRow row = rows.get(i);
            boolean cli = row.level().isClientSide();
            send(
                currentRequester,
                String.format(Locale.ROOT, "%s - %s: ", cli ? "gi" : "w", sectionName(row.level(), row.type())),
                String.format(Locale.ROOT, "%s %.1f", cli ? "di" : "y", 1.0D * row.count() / (tick_health_requested - (cli ? 1 : 0)))
            );
        }

        send(currentRequester, "wb Top 10 CPU hogs:");
        rows.sort(Comparator.comparingLong(EntityReportRow::nanos).reversed());
        for (int i = 0; i < limit; i++) {
            EntityReportRow row = rows.get(i);
            boolean cli = row.level().isClientSide();
            send(
                currentRequester,
                String.format(Locale.ROOT, "%s - %s: ", cli ? "gi" : "w", sectionName(row.level(), row.type())),
                String.format(Locale.ROOT, "%s %.2fms", cli ? "di" : "y", (cli ? divider : divider_1) * row.nanos())
            );
        }
    }
}
