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

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;

public class CommonBlockSearchesCheckAndCache {
    public static boolean hasNoMatch(
        LevelReader levelReader,
        LivingEntity livingEntity,
        int horizontalRange,
        int verticalRange,
        Predicate<BlockState> blockStatePredicate,
        boolean shouldChunkLoad
    ) {
        BlockPos mobPos = livingEntity.blockPosition();
        CheckAndCacheBlockChecker checker = new CheckAndCacheBlockChecker(
            mobPos, horizontalRange, verticalRange, levelReader, blockStatePredicate, shouldChunkLoad
        );
        checker.initializeChunks();
        return checker.shouldStop();
    }
}
