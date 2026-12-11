package ru.nexaplay.chimes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.persistence.PersistentDataType;

final class ChimeArena {
    private final ChimesPlugin plugin;
    final String worldName;
    final int x, y, z, radius;
    private final List<int[]> spawns = new ArrayList<>();
    private World world;
    private final NamespacedKey buildKey;
    private boolean building;
    private boolean ready;

    ChimeArena(ChimesPlugin plugin, ConfigurationSection config) {
        this.plugin = plugin;
        buildKey = new NamespacedKey(plugin, "arena_layout");
        worldName = config.getString("world", "world_chimes");
        x = config.getInt("center-x");
        y = config.getInt("floor-y", 96);
        z = config.getInt("center-z");
        radius = Math.max(12, Math.min(48, config.getInt("radius", 23)));
        for (String entry : config.getStringList("spawns")) {
            String[] pair = entry.split(",");
            if (pair.length != 2) throw new IllegalArgumentException("Invalid arena spawn: " + entry);
            int dx = Integer.parseInt(pair[0].trim());
            int dz = Integer.parseInt(pair[1].trim());
            if (Math.hypot(dx, dz) > radius - 1 || Math.hypot(dx, dz) < 4) {
                throw new IllegalArgumentException("Arena spawn outside the playable floor: " + entry);
            }
            if (spawns.stream().anyMatch(point -> point[0] == dx && point[1] == dz)) {
                throw new IllegalArgumentException("Duplicate arena spawn: " + entry);
            }
            spawns.add(new int[]{dx, dz});
        }
        if (spawns.size() < 2) throw new IllegalArgumentException("Configure at least two Chimes spawns");
    }

    boolean open() {
        world = plugin.getServer().getWorld(worldName);
        if (world == null && !plugin.folia && plugin.getConfig().getBoolean("arena.create-world")) {
            world = plugin.getServer().createWorld(new WorldCreator(worldName).generateStructures(false)
                .generator(new ChunkGenerator() {
                    @Override public Location getFixedSpawnLocation(World arenaWorld, Random random) {
                        int[] start = spawns.get(0);
                        return new Location(arenaWorld, x + start[0] + .5, y + 1, z + start[1] + .5);
                    }
                    @Override public boolean shouldGenerateNoise() { return false; }
                    @Override public boolean shouldGenerateSurface() { return false; }
                    @Override public boolean shouldGenerateBedrock() { return false; }
                    @Override public boolean shouldGenerateCaves() { return false; }
                    @Override public boolean shouldGenerateDecorations() { return false; }
                    @Override public boolean shouldGenerateMobs() { return false; }
                    @Override public boolean shouldGenerateStructures() { return false; }
                }));
        }
        return world != null && y - 8 >= world.getMinHeight() && y + 15 < world.getMaxHeight();
    }

    boolean ready() { return ready && !building; }
    int capacity() { return spawns.size(); }
    World world() { return world; }

    Location spawn(int index) {
        int[] offset = spawns.get(index % spawns.size());
        return new Location(world, x + offset[0] + .5, y + 1, z + offset[1] + .5,
            (float) Math.toDegrees(Math.atan2(offset[0], -offset[1])), 0);
    }

    Location viewingPoint() {
        return new Location(world, x + .5, y + 13, z + .5, 0, 55);
    }

    Location point(double dx, double dy, double dz) {
        return new Location(world, x + .5 + dx, y + dy, z + .5 + dz);
    }

    boolean contains(Location loc) { return loc.getWorld() == world; }

    double distance(Location loc) {
        return Math.hypot(loc.getX() - x - .5, loc.getZ() - z - .5);
    }

    CompletableFuture<Location> contestedGiftSpot(Random random) {
        List<Location> spots = new ArrayList<>();
        double ring = radius - 3;
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4 + Math.PI / 8;
            spots.add(point(Math.round(Math.cos(angle) * ring), 1, Math.round(Math.sin(angle) * ring)));
        }
        Collections.shuffle(spots, random);
        List<CompletableFuture<Boolean>> checked = spots.stream()
            .map(spot -> inChunk(spot.getBlockX() >> 4, spot.getBlockZ() >> 4, () -> safe(spot))).toList();
        return CompletableFuture.allOf(checked.toArray(CompletableFuture[]::new)).thenApply(ignored -> {
            for (int i = 0; i < spots.size(); i++) {
                if (checked.get(i).getNow(false)) return spots.get(i);
            }
            return null;
        });
    }

    void prepare(boolean build, boolean force, java.util.function.Consumer<Boolean> done) {
        if (building || !open()) {
            done.accept(false);
            return;
        }
        building = true;
        ready = false;
        String layout = "v1:" + x + "," + y + "," + z + "," + radius;
        boolean rebuild = build && (force || plugin.folia ||
            !layout.equals(world.getPersistentDataContainer().get(buildKey, PersistentDataType.STRING)));
        List<CompletableFuture<Boolean>> checks = new ArrayList<>();
        if (rebuild) {
            int reach = radius + 2;
            for (int cx = (x - reach) >> 4; cx <= (x + reach) >> 4; cx++) {
                for (int cz = (z - reach) >> 4; cz <= (z + reach) >> 4; cz++) {
                    int chunkX = cx, chunkZ = cz;
                    checks.add(inChunk(cx, cz, () -> buildChunk(chunkX, chunkZ, reach)));
                }
            }
        } else {
            for (int index = 0; index < spawns.size(); index++) {
                Location spot = spawn(index);
                checks.add(inChunk(spot.getBlockX() >> 4, spot.getBlockZ() >> 4, () -> safe(spot)));
            }
        }
        CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new)).thenRun(() -> {
            if (plugin.isEnabled()) plugin.scheduler.global(() -> {
                building = false;
                ready = checks.stream().allMatch(task -> task.getNow(false));
                if (ready && rebuild && !plugin.folia) {
                    world.getPersistentDataContainer().set(buildKey, PersistentDataType.STRING, layout);
                }
                done.accept(ready);
            });
        });
    }

    private CompletableFuture<Boolean> inChunk(int cx, int cz, java.util.function.BooleanSupplier task) {
        CompletableFuture<Boolean> check = new CompletableFuture<>();
        plugin.scheduler.load(world, cx, cz, () -> {
            try {
                check.complete(task.getAsBoolean());
            } catch (RuntimeException error) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Chimes arena chunk failed", error);
                check.complete(false);
            }
        }, () -> check.complete(false));
        return check;
    }

    static boolean safe(Location spot) {
        Block feet = spot.getBlock();
        return feet.getType().isAir() && feet.getRelative(0, 1, 0).getType().isAir()
            && feet.getRelative(0, -1, 0).getType().isSolid();
    }

    private boolean buildChunk(int cx, int cz, int reach) {
        for (int bx = Math.max(cx * 16, x - reach); bx <= Math.min(cx * 16 + 15, x + reach); bx++) {
            for (int bz = Math.max(cz * 16, z - reach); bz <= Math.min(cz * 16 + 15, z + reach); bz++) {
                int dx = bx - x, dz = bz - z;
                double distance = Math.hypot(dx, dz);
                if (distance > reach) continue;
                Material floor = distance > radius - 2 ? Material.PACKED_ICE
                    : Math.abs(dx) == Math.abs(dz) || dx == 0 || dz == 0 ? Material.SNOW_BLOCK
                    : (dx + dz) % 5 == 0 ? Material.BLUE_ICE : Material.PACKED_ICE;
                if (distance > radius) {
                    set(bx, y - 4, bz, Material.PACKED_ICE);
                    set(bx, y - 3, bz, Material.WATER);
                    continue;
                }
                set(bx, y, bz, floor);
                for (int height = 1; height <= 12; height++) {
                    Material material = decoration(dx, height, dz, distance);
                    set(bx, y + height, bz, material);
                }
            }
        }
        return true;
    }

    private Material decoration(int dx, int height, int dz, double distance) {
        if (distance <= 2.3 && height <= 10) {
            if (height > 6 && Math.abs(dx) == 2 && Math.abs(dz) <= 1) {
                return height == 8 || dz == 0 ? Material.GOLD_BLOCK : Material.WHITE_CONCRETE;
            }
            if (height > 6 && Math.abs(dz) == 2 && Math.abs(dx) <= 1) {
                return height == 8 || dx == 0 ? Material.GOLD_BLOCK : Material.WHITE_CONCRETE;
            }
            if (height == 10 || height == 6) return Material.DARK_PRISMARINE;
            if (Math.abs(dx) == 2 || Math.abs(dz) == 2) return Material.DEEPSLATE_BRICKS;
            if (height == 9 && dx == 0 && dz == 0) return Material.BELL;
        }
        if (Math.abs(dx) == 7 && Math.abs(dz) == 7 && height <= 4) {
            return height == 4 ? Material.SEA_LANTERN : Material.SPRUCE_LOG;
        }
        if (distance >= radius - 1 && distance < radius && (dx + 2 * dz) % 7 == 0 && height <= 2) {
            return height == 2 ? Material.SHROOMLIGHT : Material.SPRUCE_LOG;
        }
        return Material.AIR;
    }

    private void set(int bx, int by, int bz, Material material) {
        world.getBlockAt(bx, by, bz).setType(material, false);
    }
}
