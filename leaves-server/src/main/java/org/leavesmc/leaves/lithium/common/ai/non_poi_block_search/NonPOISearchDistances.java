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

package org.leavesmc.leaves.lithium.common.ai.non_poi_block_search;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

public class NonPOISearchDistances {
    public static int getClosestBlockCoordInSection(final int centerBlockCoord, final int sectionCoord) {
        final int minBlock = SectionPos.sectionToBlockCoord(sectionCoord);
        return Mth.clamp(centerBlockCoord, minBlock, minBlock + 15);
    }

    public static class MoveToBlockGoalDistances {
        public static int getMinimumSortOrderOfChunk(BlockPos center, final long chunkPos) {
            return getMinimumSortOrderOfChunk(center, ChunkPos.getX(chunkPos), ChunkPos.getZ(chunkPos));
        }

        public static int getMinimumSortOrderOfChunk(BlockPos center, final int chunkX, final int chunkZ) {
            final int dX = getClosestBlockCoordInSection(center.getX(), chunkX) - center.getX();
            final int dZ = getClosestBlockCoordInSection(center.getZ(), chunkZ) - center.getZ();
            return getVanillaSortOrderInt(getRing(dX, dZ), dX, dZ);
        }

        public static int getRing(final int dX, final int dZ) {
            return Math.max(Math.abs(dX), Math.abs(dZ));
        }

        public static int getVanillaSortOrderInt(final int ring, final int dX, final int dZ) {
            return (ring << 16 | Math.abs(dX) << 9 | Math.abs(dZ) << 1) - ((dX > 0 ? 1 : 0) << 8 | (dZ > 0 ? 1 : 0));
        }
    }
}
