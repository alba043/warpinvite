package dev.warpinvite;

import java.util.EnumSet;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class DestinationSafety {
    private static final EnumSet<Material> HAZARDS = EnumSet.of(
            Material.CACTUS, Material.MAGMA_BLOCK, Material.FIRE, Material.SOUL_FIRE,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.SWEET_BERRY_BUSH,
            Material.WITHER_ROSE, Material.POWDER_SNOW, Material.POINTED_DRIPSTONE,
            Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY, Material.BUBBLE_COLUMN);

    private DestinationSafety() {}

    static boolean safe(double moverWidth, double moverHeight, Location destination) {
        var world = destination.getWorld();
        double x = destination.getX();
        double y = destination.getY();
        double z = destination.getZ();
        double radius = Math.max(0.3, moverWidth / 2);
        double height = Math.max(1.8, moverHeight);
        if (y - 0.1 < world.getMinHeight() || y + height > world.getMaxHeight()) {
            return false;
        }
        var body = new BoundingBox(x - radius, y, z - radius, x + radius, y + height, z + radius);
        if (!ownsCollisionArea(world, body) || !clearFootprint(world, body) || world.hasCollisionsIn(body)) {
            return false;
        }
        var floor = world.rayTraceBlocks(destination.clone().add(0, 0.01, 0),
                new Vector(0, -1, 0), 0.11, FluidCollisionMode.NEVER, true);
        return floor != null && floor.getHitBlock() != null
                && floor.getHitBlock().getType().isSolid() && !hazardous(floor.getHitBlock());
    }

    private static boolean ownsCollisionArea(World world, BoundingBox body) {
        // The entity collision query can look beyond the player's own bounding box.
        int minX = Location.locToBlock(body.getMinX() - 2) >> 4;
        int minZ = Location.locToBlock(body.getMinZ() - 2) >> 4;
        int maxX = Location.locToBlock(body.getMaxX() + 2) >> 4;
        int maxZ = Location.locToBlock(body.getMaxZ() + 2) >> 4;
        return Bukkit.isOwnedByCurrentRegion(world, minX, minZ, maxX, maxZ);
    }

    private static boolean clearFootprint(World world, BoundingBox body) {
        int minX = Location.locToBlock(body.getMinX());
        int maxX = Location.locToBlock(Math.nextDown(body.getMaxX()));
        int minZ = Location.locToBlock(body.getMinZ());
        int maxZ = Location.locToBlock(Math.nextDown(body.getMaxZ()));
        int minY = Location.locToBlock(body.getMinY() - 0.1);
        int maxY = Location.locToBlock(Math.nextDown(body.getMaxY()));
        var border = world.getWorldBorder();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    return false;
                }
                for (int y = minY; y <= maxY; y++) {
                    if (hazardous(world.getBlockAt(x, y, z))) {
                        return false;
                    }
                }
            }
        }
        return border.isInside(new Location(world, body.getMinX(), body.getMinY(), body.getMinZ()))
                && border.isInside(new Location(world, body.getMaxX(), body.getMinY(), body.getMaxZ()));
    }

    private static boolean hazardous(Block block) {
        return block.isLiquid() || HAZARDS.contains(block.getType())
                || block.getBlockData() instanceof Waterlogged waterlogged && waterlogged.isWaterlogged();
    }
}
