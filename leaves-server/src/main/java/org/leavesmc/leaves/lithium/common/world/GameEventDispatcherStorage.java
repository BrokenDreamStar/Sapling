/*
 * This file is part of Lithium
 *
 * Lithium is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Lithium is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Lithium. If not, see <https://www.gnu.org/licenses/>.
 */

package org.leavesmc.leaves.lithium.common.world;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import org.jspecify.annotations.Nullable;

public record GameEventDispatcherStorage(
    Long2ReferenceOpenHashMap<Int2ObjectMap<GameEventListenerRegistry>> storage,
    LongOpenHashSet loadedChunks
) {
    public GameEventDispatcherStorage() {
        this(new Long2ReferenceOpenHashMap<>(), new LongOpenHashSet());
    }

    public void addChunk(long pos, @Nullable Int2ObjectMap<GameEventListenerRegistry> dispatchers) {
        if (dispatchers != null) {
            this.storage.put(pos, dispatchers);
        }
        this.loadedChunks.add(pos);
    }

    public void removeChunk(long pos) {
        this.storage.remove(pos);
        this.loadedChunks.remove(pos);
    }

    public void replace(long pos, @Nullable Int2ObjectMap<GameEventListenerRegistry> dispatchers) {
        if (this.loadedChunks.contains(pos)) {
            if (dispatchers == null) {
                this.storage.remove(pos);
            } else {
                this.storage.put(pos, dispatchers);
            }
        }
    }

    public @Nullable Int2ObjectMap<GameEventListenerRegistry> get(long pos) {
        return this.storage.get(pos);
    }

    public boolean isEmpty() {
        return this.storage.isEmpty();
    }
}
