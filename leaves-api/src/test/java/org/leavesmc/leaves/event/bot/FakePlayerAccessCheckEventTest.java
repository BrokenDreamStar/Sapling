package org.leavesmc.leaves.event.bot;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Event.Result;
import org.junit.jupiter.api.Test;
import org.leavesmc.leaves.event.bot.FakePlayerAccessCheckEvent.AccessAction;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class FakePlayerAccessCheckEventTest {

    @Test
    void defaultsToResultDefaultAndDefensivelyClonesLocation() {
        Player operator = mock(Player.class);
        Player fakeBukkit = mock(Player.class);
        World world = mock(World.class);
        Location original = new Location(world, 10.5, 64.0, -20.5, 90.0F, 0.0F);
        UUID botId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();

        FakePlayerAccessCheckEvent event = new FakePlayerAccessCheckEvent(
            operator,
            "bot_goldfarm",
            botId,
            creatorId,
            "Alice",
            original,
            fakeBukkit,
            AccessAction.CONTROL
        );

        assertSame(operator, event.getOperator());
        assertEquals("bot_goldfarm", event.getBotName());
        assertEquals(botId, event.getBotUuid());
        assertEquals(creatorId, event.getCreatorUuid());
        assertEquals("Alice", event.getCreatorName());
        assertTrue(event.isOnline());
        assertSame(fakeBukkit, event.getFakePlayer());
        assertEquals(AccessAction.CONTROL, event.getAction());
        assertEquals(Result.DEFAULT, event.getResult());

        // Mutating the caller's original location or the returned location must not mutate event state
        original.setX(999.0);
        Location firstRead = event.getBotLocation();
        assertNotNull(firstRead);
        assertEquals(10.5, firstRead.getX());
        firstRead.setY(200.0);
        Location secondRead = event.getBotLocation();
        assertNotNull(secondRead);
        assertNotSame(firstRead, secondRead);
        assertEquals(64.0, secondRead.getY());
    }

    @Test
    void supportsOfflineSavedBotContextAndResultOverrides() {
        Player operator = mock(Player.class);
        FakePlayerAccessCheckEvent event = new FakePlayerAccessCheckEvent(
            operator,
            "offline_bot",
            null,
            null,
            null,
            null,
            null,
            AccessAction.MANAGE
        );

        assertFalse(event.isOnline());
        assertNull(event.getFakePlayer());
        assertNull(event.getBotLocation());
        assertNull(event.getCreatorUuid());

        event.setResult(Result.ALLOW);
        assertEquals(Result.ALLOW, event.getResult());

        event.setResult(Result.DENY);
        assertEquals(Result.DENY, event.getResult());
    }
}
