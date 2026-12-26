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

package org.leavesmc.leaves.lithium.common.ai.pathing;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.lithium.common.world.ChunkView;

public abstract class PathNodeCache {
    private static volatile int PATH_CACHE_EPOCH = 1;

    public static int getEpoch() {
        return PATH_CACHE_EPOCH;
    }

    public static void invalidateCache() {
        PATH_CACHE_EPOCH++;
    }

    public static boolean isChunkSectionDangerousNeighbor(LevelChunkSection section) {
        return section.getStates()
            .maybeHas(state -> getNeighborPathNodeType(state) != PathType.OPEN);
    }

    public static @Nullable PathType getPathNodeType(BlockState state) {
        return ((BlockStatePathingCache) state).lithium$getPathNodeType();
    }

    public static @Nullable PathType getNeighborPathNodeType(BlockBehaviour.BlockStateBase state) {
        return ((BlockStatePathingCache) state).lithium$getNeighborPathNodeType();
    }

    public static boolean isSectionSafeAsNeighbor(LevelChunkSection section) {
        if (section.hasOnlyAir()) {
            return true;
        }
        if (section instanceof SectionPathingCache cache) {
            return cache.lithium$isSafeAsNeighbor();
        }
        return !isChunkSectionDangerousNeighbor(section);
    }

    private static boolean areNeighborsWithinSameChunkSection(int x, int y, int z) {
        int localX = x & 15;
        int localY = y & 15;
        int localZ = z & 15;
        return localX > 0 && localX < 15 && localY > 0 && localY < 15 && localZ > 0 && localZ < 15;
    }

    public static PathType getNodeTypeFromNeighbors(
        PathfindingContext context,
        BlockPos.MutableBlockPos scratchPos,
        int x,
        int y,
        int z,
        PathType fallback
    ) {
        BlockGetter world = context.level();
        LevelChunkSection section = null;

        if (world instanceof ChunkView chunkView && areNeighborsWithinSameChunkSection(x, y, z)) {
            if (!world.isOutsideBuildHeight(y)) {
                ChunkAccess chunk = chunkView.lithium$getLoadedChunk(x >> 4, z >> 4);
                if (chunk != null) {
                    section = chunk.getSections()[world.getSectionIndex(y)];
                }
            }

            if (section == null || isSectionSafeAsNeighbor(section)) {
                return fallback;
            }
        }

        int xStart = x - 1;
        int yStart = y - 1;
        int zStart = z - 1;
        int xEnd = x + 1;
        int yEnd = y + 1;
        int zEnd = z + 1;

        for (int adjX = xStart; adjX <= xEnd; adjX++) {
            for (int adjY = yStart; adjY <= yEnd; adjY++) {
                for (int adjZ = zStart; adjZ <= zEnd; adjZ++) {
                    if (adjX == x && adjZ == z) {
                        continue;
                    }

                    BlockState state;
                    if (section != null) {
                        state = section.getBlockState(adjX & 15, adjY & 15, adjZ & 15);
                    } else {
                        // Paper: do not load chunks during pathfinding (unloaded returns BLOCKED, which is not a neighbor hazard)
                        state = world.getBlockStateIfLoaded(scratchPos.set(adjX, adjY, adjZ));
                    }

                    if (state == null || state.isAir()) {
                        continue;
                    }

                    PathType neighborType = getNeighborPathNodeType(state);
                    if (neighborType == null) {
                        neighborType = WalkNodeEvaluator.checkNeighbourBlocks(context, adjX + 1, adjY + 1, adjZ + 1, null);
                        if (neighborType == null) {
                            neighborType = PathType.OPEN;
                        }
                    }
                    if (neighborType != PathType.OPEN) {
                        return neighborType;
                    }
                }
            }
        }

        return fallback;
    }
}
