package dev.warpinvite;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class PositionTest {
    private final UUID world = UUID.randomUUID();
    private final Position start = new Position(world, 0, 0);

    @Test
    void unchangedHorizontalCoordinatesAllowVerticalMovementAndLooking() {
        assertFalse(start.movedTo(new Position(world, 0, 0), 0));
    }

    @Test
    void horizontalDisplacementUsesRadiusFromWarmupStart() {
        assertFalse(start.movedTo(new Position(world, 0.05, 0), 0.05));
        assertTrue(start.movedTo(new Position(world, 0.04, 0.04), 0.05));
        assertTrue(start.movedTo(new Position(world, 0, -0.001), 0));
    }

    @Test
    void worldChangeCancelsEvenAtTheSameCoordinates() {
        assertTrue(start.movedTo(new Position(UUID.randomUUID(), 0, 0), 0.05));
    }
}
