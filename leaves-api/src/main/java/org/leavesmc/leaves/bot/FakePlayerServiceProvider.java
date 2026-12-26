package org.leavesmc.leaves.bot;

import org.jetbrains.annotations.Nullable;

final class FakePlayerServiceProvider {

    private static volatile @Nullable FakePlayerService instance;

    private FakePlayerServiceProvider() {
    }

    static @Nullable FakePlayerService instance() {
        return instance;
    }

    static void setInstance(@Nullable FakePlayerService service) {
        instance = service;
    }
}
