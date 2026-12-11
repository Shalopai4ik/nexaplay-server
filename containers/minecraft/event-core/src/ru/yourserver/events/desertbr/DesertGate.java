package ru.yourserver.events.desertbr;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class DesertGate {
    private final World world;
    private final BlockFace direction;
    private final BlockFace across;
    private final List<BlockDisplay> bars = new ArrayList<>();
    private final List<BlockDisplay> levers = new ArrayList<>();
    private final BoundingBox bounds;
    private final Location center;
    private int closes;
    private int opens;
    private int ready;

    DesertGate(World world, BlockFace direction) {
        this.world = world;
        this.direction = direction;
        across = switch (direction) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            case WEST -> BlockFace.NORTH;
            default -> throw new IllegalArgumentException("Expected cardinal entrance");
        };
        center = block(19, 0, 67).add(.5, 0, .5);
        bounds = BoundingBox.of(center.clone().add(0, 1, 0), across.getModX() != 0 ? 2.5 : .1, 2,
            across.getModZ() != 0 ? 2.5 : .1);
    }

    Location block(int distance, int lateral, int y) {
        return new Location(world, distance * direction.getModX() + lateral * across.getModX(), y,
            distance * direction.getModZ() + lateral * across.getModZ());
    }

    BlockDisplay lever(int distance, int side) {
        Switch lever = (Switch) Material.LEVER.createBlockData();
        lever.setAttachedFace(FaceAttachable.AttachedFace.WALL);
        BlockFace facing = side < 0 ? across : across.getOppositeFace();
        lever.setFacing(facing);
        BlockDisplay display = world.spawn(block(distance, side * 2, 67), BlockDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setBlock(lever);
        });
        levers.add(display);
        return display;
    }

    boolean pull(int tick) {
        if (tick < ready) return false;
        closes = tick + 10;
        opens = closes + 60;
        ready = opens + 200;
        setPowered(true);
        world.playSound(center, Sound.BLOCK_LEVER_CLICK, 1.3f, .65f);
        world.spawnParticle(Particle.DUST, center, 25, across.getModX() != 0 ? 2.1 : .12, .8,
            across.getModZ() != 0 ? 2.1 : .12, 0, Sandstorm.SAND);
        return true;
    }

    private void setPowered(boolean powered) {
        for (BlockDisplay lever : levers) {
            Switch data = (Switch) lever.getBlock();
            data.setPowered(powered);
            lever.setBlock(data);
        }
    }

    void update(int tick) {
        if (tick == closes) {
            for (int lateral = -2; lateral <= 2; lateral++) {
                MultipleFacing mesh = (MultipleFacing) Material.IRON_BARS.createBlockData();
                mesh.setFace(across, true);
                mesh.setFace(across.getOppositeFace(), true);
                for (int y = 66; y < 70; y++) {
                    bars.add(world.spawn(block(19, lateral, y), BlockDisplay.class, entity -> {
                        entity.setPersistent(false);
                        entity.setBlock(mesh);
                    }));
                }
            }
            world.playSound(center, Sound.BLOCK_IRON_DOOR_CLOSE, 1, .7f);
        } else if (tick == opens) {
            bars.forEach(Entity::remove);
            bars.clear();
            setPowered(false);
            world.playSound(center, Sound.BLOCK_IRON_DOOR_OPEN, 1, .8f);
        }
    }

    boolean overlaps(BoundingBox box) { return bounds.overlaps(box); }

    boolean blocks(Location from, Location to, double margin) {
        if (bars.isEmpty() || from.getWorld() != world || to.getWorld() != world) return false;
        BoundingBox wall = bounds.clone().expand(margin, 0, margin);
        Vector start = from.toVector();
        Vector direction = to.toVector().subtract(start);
        return !wall.contains(start) && direction.lengthSquared() > 0
            && wall.rayTrace(start, direction, direction.length()) != null;
    }

    void stop() {
        levers.forEach(Entity::remove);
        bars.forEach(Entity::remove);
    }
}
