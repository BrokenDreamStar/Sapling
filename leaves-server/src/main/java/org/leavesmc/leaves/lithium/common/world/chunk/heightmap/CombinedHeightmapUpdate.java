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

package org.leavesmc.leaves.lithium.common.world.chunk.heightmap;

import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

public class CombinedHeightmapUpdate {
    public static void updateHeightmaps(
        Heightmap heightmap0,
        Heightmap heightmap1,
        Heightmap heightmap2,
        Heightmap heightmap3,
        LevelChunk worldChunk,
        final int x,
        final int y,
        final int z,
        BlockState state
    ) {
        final int height0 = heightmap0.getFirstAvailable(x, z);
        final int height1 = heightmap1.getFirstAvailable(x, z);
        final int height2 = heightmap2.getFirstAvailable(x, z);
        final int height3 = heightmap3.getFirstAvailable(x, z);
        int heightmapsToUpdate = 4;
        if (y + 2 <= height0) {
            heightmap0 = null;
            heightmapsToUpdate--;
        }
        if (y + 2 <= height1) {
            heightmap1 = null;
            heightmapsToUpdate--;
        }
        if (y + 2 <= height2) {
            heightmap2 = null;
            heightmapsToUpdate--;
        }
        if (y + 2 <= height3) {
            heightmap3 = null;
            heightmapsToUpdate--;
        }

        if (heightmapsToUpdate == 0) {
            return;
        }

        Predicate<BlockState> blockPredicate0 = heightmap0 == null ? null : Objects.requireNonNull(((HeightmapAccess) heightmap0).lithium$getBlockPredicate());
        Predicate<BlockState> blockPredicate1 = heightmap1 == null ? null : Objects.requireNonNull(((HeightmapAccess) heightmap1).lithium$getBlockPredicate());
        Predicate<BlockState> blockPredicate2 = heightmap2 == null ? null : Objects.requireNonNull(((HeightmapAccess) heightmap2).lithium$getBlockPredicate());
        Predicate<BlockState> blockPredicate3 = heightmap3 == null ? null : Objects.requireNonNull(((HeightmapAccess) heightmap3).lithium$getBlockPredicate());

        if (heightmap0 != null) {
            if (blockPredicate0.test(state)) {
                if (y >= height0) {
                    ((HeightmapAccess) heightmap0).lithium$setHeight(x, z, y + 1);
                }
                heightmap0 = null;
                heightmapsToUpdate--;
            } else if (height0 != y + 1) {
                heightmap0 = null;
                heightmapsToUpdate--;
            }
        }
        if (heightmap1 != null) {
            if (blockPredicate1.test(state)) {
                if (y >= height1) {
                    ((HeightmapAccess) heightmap1).lithium$setHeight(x, z, y + 1);
                }
                heightmap1 = null;
                heightmapsToUpdate--;
            } else if (height1 != y + 1) {
                heightmap1 = null;
                heightmapsToUpdate--;
            }
        }
        if (heightmap2 != null) {
            if (blockPredicate2.test(state)) {
                if (y >= height2) {
                    ((HeightmapAccess) heightmap2).lithium$setHeight(x, z, y + 1);
                }
                heightmap2 = null;
                heightmapsToUpdate--;
            } else if (height2 != y + 1) {
                heightmap2 = null;
                heightmapsToUpdate--;
            }
        }
        if (heightmap3 != null) {
            if (blockPredicate3.test(state)) {
                if (y >= height3) {
                    ((HeightmapAccess) heightmap3).lithium$setHeight(x, z, y + 1);
                }
                heightmap3 = null;
                heightmapsToUpdate--;
            } else if (height3 != y + 1) {
                heightmap3 = null;
                heightmapsToUpdate--;
            }
        }

        if (heightmapsToUpdate == 0) {
            return;
        }

        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        int bottomY = worldChunk.getMinY();

        for (int searchY = y - 1; searchY >= bottomY && heightmapsToUpdate > 0; --searchY) {
            mutable.set(x, searchY, z);
            BlockState blockState = worldChunk.getBlockState(mutable);
            if (heightmap0 != null && blockPredicate0.test(blockState)) {
                ((HeightmapAccess) heightmap0).lithium$setHeight(x, z, searchY + 1);
                heightmap0 = null;
                heightmapsToUpdate--;
            }
            if (heightmap1 != null && blockPredicate1.test(blockState)) {
                ((HeightmapAccess) heightmap1).lithium$setHeight(x, z, searchY + 1);
                heightmap1 = null;
                heightmapsToUpdate--;
            }
            if (heightmap2 != null && blockPredicate2.test(blockState)) {
                ((HeightmapAccess) heightmap2).lithium$setHeight(x, z, searchY + 1);
                heightmap2 = null;
                heightmapsToUpdate--;
            }
            if (heightmap3 != null && blockPredicate3.test(blockState)) {
                ((HeightmapAccess) heightmap3).lithium$setHeight(x, z, searchY + 1);
                heightmap3 = null;
                heightmapsToUpdate--;
            }
        }
        if (heightmap0 != null) {
            ((HeightmapAccess) heightmap0).lithium$setHeight(x, z, bottomY);
        }
        if (heightmap1 != null) {
            ((HeightmapAccess) heightmap1).lithium$setHeight(x, z, bottomY);
        }
        if (heightmap2 != null) {
            ((HeightmapAccess) heightmap2).lithium$setHeight(x, z, bottomY);
        }
        if (heightmap3 != null) {
            ((HeightmapAccess) heightmap3).lithium$setHeight(x, z, bottomY);
        }
    }
}
