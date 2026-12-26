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

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.leavesmc.leaves.lithium.common.util.collections.FixedChunkAccessSectionBitBuffer;

public class CheckAndCacheBlockChecker {
    private final FixedChunkAccessSectionBitBuffer chunkSections2MaybeContainsMatchingBlock;
    private final LevelReader levelReader;
    public final boolean shouldChunkLoad;
    public final Predicate<BlockState> blockStatePredicate;
    private int unloadedPossibleChunkSections = 0;
    public final int minSectionY;

    public CheckAndCacheBlockChecker(
        BlockPos origin,
        int horizontalRangeInclusive,
        int verticalRangeInclusive,
        LevelReader levelReader,
        Predicate<BlockState> blockStatePredicate,
        boolean shouldChunkLoad
    ) {
        this.chunkSections2MaybeContainsMatchingBlock = new FixedChunkAccessSectionBitBuffer(origin, horizontalRangeInclusive, verticalRangeInclusive);
        this.levelReader = levelReader;
        this.shouldChunkLoad = shouldChunkLoad;
        this.blockStatePredicate = blockStatePredicate;
        this.minSectionY = levelReader.getMinSectionY();
    }

    public void initializeChunks() {
        this.initializeChunks(null);
    }

    public void initializeChunks(Consumer<Long> chunkCollector) {
        final boolean nullChunkCollector = chunkCollector == null;
        for (long chunkPos : this.chunkSections2MaybeContainsMatchingBlock.getChunkPosInRange()) {
            int x = ChunkPos.getX(chunkPos);
            int z = ChunkPos.getZ(chunkPos);
            boolean chunkMaybeHas = false;

            // Paper / Moonrise: use getChunkIfLoadedImmediately to avoid blocking on in-progress chunk loads
            ChunkAccess chunkAccess = this.levelReader.getChunkIfLoadedImmediately(x, z);
            if (chunkAccess != null) {
                this.chunkSections2MaybeContainsMatchingBlock.setChunkAccess(chunkPos, chunkAccess);
                for (int y : this.chunkSections2MaybeContainsMatchingBlock.getSectionYInRange()) {
                    chunkMaybeHas = this.checkChunkSection(chunkAccess, x, y, z) || chunkMaybeHas;
                }
            } else if (this.shouldChunkLoad) {
                for (int y : this.chunkSections2MaybeContainsMatchingBlock.getSectionYInRange()) {
                    this.chunkSections2MaybeContainsMatchingBlock.setChunkSectionStatus(
                        SectionPos.asLong(x, y, z),
                        !this.levelReader.isOutsideBuildHeight(SectionPos.sectionToBlockCoord(y))
                    );
                    ++this.unloadedPossibleChunkSections;
                }
                chunkMaybeHas = true;
            }

            if (!nullChunkCollector && chunkMaybeHas) {
                chunkCollector.accept(chunkPos);
            }
        }
    }

    public int getChunkSize() {
        return this.chunkSections2MaybeContainsMatchingBlock.numChunks;
    }

    public boolean hasUnloadedPossibleChunks() {
        return this.unloadedPossibleChunkSections > 0;
    }

    private boolean checkChunkSection(ChunkAccess chunkAccess, int chunkX, int chunkY, int chunkZ) {
        final int chunkSectionYIndex = chunkY - this.minSectionY;
        LevelChunkSection[] chunkSections = chunkAccess.getSections();
        if (chunkSectionYIndex >= 0
            && chunkSectionYIndex < chunkSections.length
            && chunkSections[chunkSectionYIndex].maybeHas(this.blockStatePredicate)) {
            this.chunkSections2MaybeContainsMatchingBlock.setChunkSectionStatus(SectionPos.asLong(chunkX, chunkY, chunkZ), true);
            return true;
        }
        return false;
    }

    public boolean checkCachedSection(int chunkX, int chunkY, int chunkZ) {
        return this.chunkSections2MaybeContainsMatchingBlock.getChunkSectionBit(chunkX, chunkY, chunkZ);
    }

    public ChunkAccess getCachedChunkAccess(long chunkPos) {
        return this.chunkSections2MaybeContainsMatchingBlock.getChunkAccess(chunkPos);
    }

    public ChunkAccess getCachedChunkAccess(BlockPos blockPos) {
        return this.chunkSections2MaybeContainsMatchingBlock.getChunkAccess(blockPos);
    }

    public boolean shouldStop() {
        return this.chunkSections2MaybeContainsMatchingBlock.hasNoTrueChunkSections();
    }

    public boolean checkPosition(BlockPos blockPos) {
        if (!this.chunkSections2MaybeContainsMatchingBlock.getChunkSectionBit(blockPos)) {
            return false;
        }
        ChunkAccess chunkAccess = this.chunkSections2MaybeContainsMatchingBlock.getChunkAccess(blockPos);
        if (chunkAccess == null) {
            if (!this.shouldChunkLoad) {
                return false;
            }

            final int chunkX = SectionPos.blockToSectionCoord(blockPos.getX());
            final int chunkY = SectionPos.blockToSectionCoord(blockPos.getY());
            final int chunkZ = SectionPos.blockToSectionCoord(blockPos.getZ());
            chunkAccess = this.levelReader.getChunk(chunkX, chunkZ, ChunkStatus.FULL, true);
            assert chunkAccess != null;
            this.chunkSections2MaybeContainsMatchingBlock.setChunkAccess(blockPos, chunkAccess);
            if (!this.checkChunkSection(chunkAccess, chunkX, chunkY, chunkZ)) {
                --this.unloadedPossibleChunkSections;
                return false;
            }
        }

        return this.blockStatePredicate.test(chunkAccess.getBlockState(blockPos));
    }
}
