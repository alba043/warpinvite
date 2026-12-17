package dev.warpinvite;

import java.util.UUID;

record Position(UUID world, double x, double z) {
    boolean movedTo(Position end, double tolerance) {
        return !world.equals(end.world)
                || Math.hypot(end.x - x, end.z - z) > tolerance;
    }
}
