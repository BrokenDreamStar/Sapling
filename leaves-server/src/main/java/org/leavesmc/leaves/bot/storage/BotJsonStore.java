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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.LeavesLogger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Per-server JSON map store persisted under {@code <world>/serverconfig/sapling/<name>.json}.
 * Ported from GCA's {@code GcaConfig} with case-insensitive lookup helpers.
 */
public final class BotJsonStore<T extends BotJsonStore.Named> {

    public interface Named {
        String name();
    }

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<String, BotJsonStore<?>> STORES = new LinkedHashMap<>();

    private final Map<String, T> contents = new LinkedHashMap<>();
    private final String name;
    private final String filename;
    private final Codec<Map<String, T>> codec;
    @Nullable
    private MinecraftServer server;

    private BotJsonStore(String name, Codec<T> elementCodec) {
        this.name = name;
        this.filename = name + ".json";
        this.codec = Codec.unboundedMap(Codec.STRING, elementCodec);
    }

    public static <T extends Named> BotJsonStore<T> create(String name, Codec<T> codec) {
        return create(name, codec, true);
    }

    @SuppressWarnings("unchecked")
    public static synchronized <T extends Named> BotJsonStore<T> create(String name, Codec<T> codec, boolean global) {
        Supplier<BotJsonStore<T>> factory = () -> new BotJsonStore<>(name, codec);
        return global ? (BotJsonStore<T>) STORES.computeIfAbsent(name, key -> factory.get()) : factory.get();
    }

    public static synchronized void initAll(MinecraftServer server) {
        for (BotJsonStore<?> store : STORES.values()) {
            store.tryInit(server);
        }
    }

    public static synchronized void closeAll() {
        for (BotJsonStore<?> store : STORES.values()) {
            store.close();
        }
    }

    public void update(T value) {
        this.update(value, true);
    }

    public void update(T value, boolean dirty) {
        this.contents.put(value.name(), value);
        if (dirty) {
            this.setDirty();
        }
    }

    public void set(Collection<T> values) {
        this.contents.clear();
        for (T value : values) {
            this.contents.put(value.name(), value);
        }
        this.setDirty();
    }

    @Nullable
    public T remove(String name) {
        if (!this.contents.containsKey(name)) {
            return null;
        }
        T removed = this.contents.remove(name);
        this.setDirty();
        return removed;
    }

    @Nullable
    public T removeIgnoreCase(String name) {
        if (this.contents.containsKey(name)) {
            T removed = this.contents.remove(name);
            this.setDirty();
            return removed;
        }
        String matchedKey = findKeyIgnoreCase(name);
        if (matchedKey == null) {
            return null;
        }
        T removed = this.contents.remove(matchedKey);
        this.setDirty();
        return removed;
    }

    public boolean contains(String name) {
        return this.contents.containsKey(name);
    }

    public boolean containsIgnoreCase(String name) {
        return this.contents.containsKey(name) || findKeyIgnoreCase(name) != null;
    }

    @Nullable
    public T get(String name) {
        return this.contents.get(name);
    }

    @Nullable
    public T getIgnoreCase(String name) {
        T exact = this.contents.get(name);
        if (exact != null) {
            return exact;
        }
        String matchedKey = findKeyIgnoreCase(name);
        return matchedKey != null ? this.contents.get(matchedKey) : null;
    }

    @Nullable
    private String findKeyIgnoreCase(String name) {
        if (name == null) {
            return null;
        }
        for (String key : this.contents.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return key;
            }
        }
        return null;
    }

    public Collection<T> values() {
        return Collections.unmodifiableCollection(this.contents.values());
    }

    public Set<String> keys() {
        return Collections.unmodifiableSet(this.contents.keySet());
    }

    public void clear() {
        this.contents.clear();
        this.setDirty();
    }

    @Nullable
    public MinecraftServer getServer() {
        return this.server;
    }

    public String name() {
        return this.name;
    }

    public void tryInit(CommandContext<CommandSourceStack> context) {
        this.tryInit(context.getSource().getServer());
    }

    public void tryInit(MinecraftServer server) {
        if (server == null || server == this.server) {
            return;
        }
        this.server = server;
        this.contents.clear();

        Path path = this.getFilePath();
        try {
            String json = this.getOrCreateFile(path);
            JsonElement parsed = JsonParser.parseString(json.isBlank() ? "{}" : json);
            DataResult<Map<String, T>> decoded = this.codec.parse(JsonOps.INSTANCE, parsed);
            decoded.error().ifPresent(err ->
                LeavesLogger.LOGGER.error("Failed to decode bot storage {}: {}", this.filename, err.message())
            );
            decoded.resultOrPartial(err -> {}).ifPresent(this.contents::putAll);
        } catch (Exception e) {
            LeavesLogger.LOGGER.error("Failed to initialize bot storage file: {}", this.filename, e);
        }
    }

    public SuggestionProvider<CommandSourceStack> suggestKeys() {
        return SuggestionProviders.serverOnly((server, context, builder) -> {
            this.tryInit(server);
            return SuggestionContext.suggest(this.contents.keySet(), builder);
        });
    }

    private Path getFilePath() {
        return this.server.getWorldPath(LevelResource.ROOT)
            .resolve("serverconfig")
            .resolve("sapling")
            .resolve(this.filename);
    }

    public void close() {
        this.server = null;
        this.contents.clear();
    }

    private String getOrCreateFile(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, "{}", StandardCharsets.UTF_8);
            return "{}";
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    public void setDirty() {
        if (this.server == null) {
            return;
        }
        Path path = this.getFilePath();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            DataResult<JsonElement> result = this.codec.encodeStart(JsonOps.INSTANCE, this.contents);
            if (result.error().isPresent()) {
                LeavesLogger.LOGGER.error("Failed to encode bot storage {}: {}", this.filename, result.error().get().message());
                return;
            }
            JsonElement json = result.result().orElseThrow();
            Files.writeString(path, GSON.toJson(json), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LeavesLogger.LOGGER.error("Failed to save bot storage file: {}", this.filename, e);
        }
    }
}
