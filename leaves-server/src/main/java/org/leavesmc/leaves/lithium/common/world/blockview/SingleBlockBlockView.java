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

package org.leavesmc.leaves.lithium.common.world.blockview;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

public record SingleBlockBlockView(BlockState state, BlockPos blockPos) implements BlockGetter, CollisionGetter {
    public static SingleBlockBlockView of(BlockState blockState, BlockPos blockPos) {
        return new SingleBlockBlockView(blockState, blockPos.immutable());
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state();
        }
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public @Nullable BlockState getBlockStateIfLoaded(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state();
        }
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state().getFluidState();
        }
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public @Nullable FluidState getFluidIfLoaded(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state().getFluidState();
        }
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public int getHeight() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public int getMinY() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public WorldBorder getWorldBorder() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public @Nullable BlockGetter getChunkForCollisions(int chunkX, int chunkZ) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(@Nullable Entity except, VoxelShape shape) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(BlockState state, BlockPos pos, CollisionContext context) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(Entity entity) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean noCollision(@Nullable Entity entity, AABB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public List<VoxelShape> getEntityCollisions(@Nullable Entity entity, AABB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Iterable<VoxelShape> getCollisions(@Nullable Entity entity, AABB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Iterable<VoxelShape> getBlockCollisions(@Nullable Entity entity, AABB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean collidesWithSuffocatingBlock(@Nullable Entity entity, AABB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Optional<Vec3> findFreePosition(@Nullable Entity entity, VoxelShape shape, Vec3 target, double x, double y, double z) {
        throw SingleBlockViewException.INSTANCE;
    }

    public static class SingleBlockViewException extends RuntimeException {
        public static final SingleBlockViewException INSTANCE = new SingleBlockViewException();

        private SingleBlockViewException() {
            this.setStackTrace(new StackTraceElement[0]);
        }

        @Override
        public synchronized Throwable fillInStackTrace() {
            this.setStackTrace(new StackTraceElement[0]);
            return this;
        }
    }
}
