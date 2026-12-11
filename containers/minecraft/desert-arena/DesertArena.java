import java.util.Random;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BrushableBlock;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.event.*;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.loot.LootTables;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

public final class DesertArena extends JavaPlugin implements Listener {
    private static final String WORLD = "world_desert";
    private static final int LIMIT = 200;
    private static final int CHUNK_RADIUS = 13;
    private static final int CHUNK_WIDTH = 2 * CHUNK_RADIUS;
    private static final int CHUNKS = CHUNK_WIDTH * CHUNK_WIDTH;
    private static final int[][] STARTS = {{0,68,-48}, {16,66,-48}, {-16,69,-48}, {0,67,-64}, {0,68,-32}};
    private static final int[][] SUPPLIES = {{16,71,-64}, {-16,68,-64}};
    private static final Site DIG = new Site(-94, -77, 70, 8, ArenaPlans.DIG);
    private static final Site STABLE = new Site(91, -114, 70, 8, ArenaPlans.STABLE);
    private static final Site OASIS = new Site(-110, 70, 67, 13, ArenaPlans.OASIS);
    private static final Site MINE = new Site(120, 12, 73, 13, ArenaPlans.MINE);
    private static final Site FORT = new Site(-70, 129, 77, 11, ArenaPlans.FORT);
    private static final Site OBELISK = new Site(122, -83, 72, 13, ArenaPlans.OBELISK);
    private static final Site CARAVAN = new Site(74, 108, 69, 13, null);
    private static final Site KILN = new Site(-144, -12, 71, 10, null);
    private static final Site MARKET = new Site(4, 137, 71, 11, null);
    private static final Site OBSERVATORY = new Site(132, 117, 79, 9, null);
    private static final int[][] REFUGES = {
        {7, -82}, {58, -61}, {79, 0}, {61, 61},
        {0, 80}, {-57, 59}, {-84, 16}, {-61, -55}
    };
    private enum BuildingType { WORKSHOP, WATCHTOWER, CAMP, SHRINE, HOUSE, STOREHOUSE, GATE }

    private record Building(Site site, BuildingType type, Material masonry, Material accent) {}

    private static final Building[] BUILDINGS = {
        new Building(new Site(0,-102,71,8,null), BuildingType.WATCHTOWER, Material.CUT_SANDSTONE, Material.BLUE_TERRACOTTA),
        new Building(new Site(-42,-150,72,8,null), BuildingType.WORKSHOP, Material.CUT_SANDSTONE, Material.YELLOW_TERRACOTTA),
        new Building(new Site(40,-153,72,8,null), BuildingType.CAMP, Material.SMOOTH_SANDSTONE, Material.CYAN_WOOL),
        new Building(new Site(144,-146,72,8,null), BuildingType.SHRINE, Material.CHISELED_SANDSTONE, Material.ORANGE_TERRACOTTA),
        new Building(new Site(159,-38,74,8,null), BuildingType.HOUSE, Material.SMOOTH_RED_SANDSTONE, Material.WHITE_TERRACOTTA),
        new Building(new Site(156,48,75,8,null), BuildingType.STOREHOUSE, Material.PACKED_MUD, Material.RED_TERRACOTTA),
        new Building(new Site(142,171,74,8,null), BuildingType.GATE, Material.CUT_RED_SANDSTONE, Material.CYAN_TERRACOTTA),
        new Building(new Site(-26,92,70,8,null), BuildingType.CAMP, Material.CHISELED_SANDSTONE, Material.RED_WOOL),
        new Building(new Site(41,165,72,8,null), BuildingType.HOUSE, Material.CUT_SANDSTONE, Material.BLUE_TERRACOTTA),
        new Building(new Site(-145,149,70,8,null), BuildingType.WORKSHOP, Material.CUT_RED_SANDSTONE, Material.ORANGE_TERRACOTTA),
        new Building(new Site(-79,-8,67,8,null), BuildingType.GATE, Material.SMOOTH_SANDSTONE, Material.YELLOW_TERRACOTTA),
        new Building(new Site(-152,31,69,8,null), BuildingType.STOREHOUSE, Material.SANDSTONE, Material.BROWN_TERRACOTTA),
        new Building(new Site(-91,-135,73,8,null), BuildingType.SHRINE, Material.CHISELED_SANDSTONE, Material.CYAN_TERRACOTTA),
        new Building(new Site(-153,-111,75,8,null), BuildingType.WATCHTOWER, Material.RED_SANDSTONE, Material.WHITE_TERRACOTTA)
    };
    private static final Site[] ORIGINAL_SITES = {DIG, STABLE, OASIS, MINE, FORT, OBELISK, CARAVAN, KILN, MARKET, OBSERVATORY};
    private static final Site[] SITES = java.util.stream.Stream.concat(java.util.Arrays.stream(ORIGINAL_SITES),
        java.util.Arrays.stream(BUILDINGS).map(Building::site)).toArray(Site[]::new);
    private static final String[] SECTORS = {"Север", "Северо-восток", "Восток", "Юго-восток",
        "Юг", "Юго-запад", "Запад", "Северо-запад"};
    private static final BlockFace[] CARDINALS = {BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH};
    private boolean preparing;

    private record Site(int x, int z, int y, int radius, String[][] plan) {}

    @Override public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskLater(this, this::prepareArena, 40);
    }

    @EventHandler public void loadWorld(WorldLoadEvent event) {
        if (WORLD.equals(event.getWorld().getName()))
            getServer().getScheduler().runTaskLater(this, this::prepareArena, 40);
    }

    @Override public ChunkGenerator getDefaultWorldGenerator(String world, String id) {
        if (!WORLD.equals(world)) return null;
        return new ChunkGenerator() {
            @Override public void generateNoise(WorldInfo info, Random random, int cx, int cz, ChunkData chunk) {
                for (int a = 0; a < 16; a++) for (int b = 0; b < 16; b++) {
                    int x = cx * 16 + a, z = cz * 16 + b;
                    // Continue the dunes beyond the playable border.
                    int y = surface(x, z);
                    boolean red = x > 66 && (z > 13 || x > 135);
                    chunk.setRegion(a, chunk.getMinHeight(), b, a + 1, y, b + 1,
                        red ? Material.RED_SANDSTONE : Material.SANDSTONE);
                    chunk.setRegion(a, chunk.getMinHeight(), b, a + 1, chunk.getMinHeight() + 1, b + 1, Material.BEDROCK);
                    chunk.setRegion(a, y - 2, b, a + 1, y, b + 1, red ? Material.RED_SAND : Material.SAND);
                    int height = cactusHeight(x, z);
                    if (height > 0) chunk.setRegion(a, y, b, a + 1, y + height, b + 1, Material.CACTUS);
                    else if (height == -1) chunk.setBlock(a, y, b, Material.DEAD_BUSH);
                }
            }
        };
    }

    private static int surface(int x, int z) {
        double bank = Math.abs(x - (26 + 23 * Math.sin(z * .024)));
        double channel = 5.5 * Math.exp(-Math.pow(bank / 14, 2));
        double terrace = x > 76 && z > 0 ? 5 * Math.min(1, (x - 76) / 37.0) : 0;
        double y = 72 + 5 * Math.sin(x * .041 + 1.2 * Math.sin(z * .025))
            + 5 * Math.cos(z * .034) + 2 * Math.sin((x + z) * .071) - channel + terrace;
        y = blend(y, x, z, 0, 0, 66, 25, 23);
        for (Site site : SITES) {
            int distance = Math.max(Math.abs(x - site.x), Math.abs(z - site.z));
            if (distance <= site.radius) return site.y;
            y = blend(y, x, z, site.x, site.z, site.y, site.radius, 14);
        }
        for (int[] point : STARTS) y = blend(y, x, z, point[0], point[2], point[1], 2, 6);
        for (int[] point : SUPPLIES) y = blend(y, x, z, point[0], point[2], point[1], 1, 6);
        return (int)Math.round(y);
    }

    private static double blend(double y, int x, int z, int px, int pz, int height, int radius, int slope) {
        int distance = Math.max(Math.abs(x - px), Math.abs(z - pz));
        double t = Math.clamp((distance - radius) / (double)slope, 0, 1);
        return height + (y - height) * t * t * (3 - 2 * t);
    }

    private static int cactusHeight(int x, int z) {
        if (Math.abs(x) >= LIMIT - 3 || Math.abs(z) >= LIMIT - 3 || (Math.abs(x) < 30 && Math.abs(z) < 72))
            return 0;
        for (Site site : SITES)
            if (Math.max(Math.abs(x - site.x), Math.abs(z - site.z)) < site.radius + 3) return 0;
        // A fixed three-block spacing prevents adjacent cactus columns, including across chunk seams.
        if (Math.floorMod(x, 3) != 0 || Math.floorMod(z, 3) != 0) return 0;
        int hash = Integer.rotateLeft(x * 0x85ebca6b, 11) ^ z * 0xc2b2ae35;
        hash ^= hash >>> 16;
        double cluster = Math.sin(x * .063 + z * .028) * Math.cos(z * .081 - x * .021);
        int pick = Math.floorMod(hash, 100);
        if (pick >= (cluster > .38 ? 18 : 3)) return pick > 96 ? -1 : 0;
        int y = surface(x,z);
        for (BlockFace side : CARDINALS)
            if (surface(x + side.getModX(), z + side.getModZ()) > y) return 0;
        return 1 + Math.floorMod(hash >>> 8, 3);
    }

    private void prepareArena() {
        World world = Bukkit.getWorld(WORLD);
        if (world == null || preparing) return;
        NamespacedKey revision = new NamespacedKey(this, "caravan_basin_v7");
        if (world.getPersistentDataContainer().has(revision, PersistentDataType.BYTE)) {
            upgradeArena(world);
            return;
        }
        if (world.getPersistentDataContainer().has(new NamespacedKey(this, "solid_routes_v4"), PersistentDataType.BYTE)
            || world.getPersistentDataContainer().has(new NamespacedKey(this, "caravan_basin_v6"), PersistentDataType.BYTE)) {
            getLogger().warning("Caravan Basin requires a newly generated world; existing builds were left intact");
            return;
        }
        preparing = true;
        world.getWorldBorder().setCenter(0, 0);
        world.getWorldBorder().setSize(400);
        world.setSpawnLocation(new Location(world, 0.5, 68, -47.5));
        pyramid(world);
        for (Site site : SITES) if (site.plan != null) placePlan(world, site);
        dressSites(world);
        caravan(world);
        courtyardDetails(world);
        for (Building building : BUILDINGS) buildSectorSite(world, building);
        sectorSigns(world);
        routeMarkers(world);
        for (int[] point : STARTS) {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) == 2 || Math.abs(dz) == 2)
                    block(world, point[0] + dx, point[1] - 1, point[2] + dz, Material.CUT_SANDSTONE);
            }
        }
        for (int[] point : SUPPLIES) loot(world, point[0], point[1], point[2], LootTables.VILLAGE_DESERT_HOUSE);
        pregen(world, revision);
    }

    private void upgradeArena(World world) {
        preparing = true;
        addStormRefuges(world);
        var data = world.getPersistentDataContainer();
        var revision = new NamespacedKey(this, "desert_br_v2");
        if (data.has(revision, PersistentDataType.BYTE)) {
            installWindFlags(world);
            getLogger().info("Desert BR v2 ready");
            return;
        }
        var replacements = new java.util.EnumMap<Material, Material>(Material.class);
        for (Material type : Material.values()) {
            String name = type.name();
            if (type.isLegacy() || !name.contains("BRICK") || !type.isBlock()) continue;
            boolean red = name.startsWith("RED_") || name.startsWith("NETHER_");
            String sand = red ? "RED_SANDSTONE" : "SANDSTONE";
            Material replacement = name.endsWith("_STAIRS") ? Material.valueOf(sand + "_STAIRS")
                : name.endsWith("_SLAB") ? Material.valueOf(sand + "_SLAB")
                : name.endsWith("_WALL") ? Material.valueOf(sand + "_WALL")
                : name.endsWith("_FENCE") ? Material.RED_SANDSTONE_WALL
                : Material.valueOf((name.contains("CHISELED") ? "CHISELED_" : name.contains("MUD") ? "CUT_" : "SMOOTH_") + sand);
            replacements.put(type, replacement);
        }
        new BukkitRunnable() {
            private int index;
            private int replaced;

            @Override public void run() {
                for (int batch = 0; batch < 4 && index < CHUNKS; batch++, index++) {
                    int cx = index / CHUNK_WIDTH - CHUNK_RADIUS, cz = index % CHUNK_WIDTH - CHUNK_RADIUS;
                    Chunk chunk = world.getChunkAt(cx, cz);
                    ChunkSnapshot snapshot = chunk.getChunkSnapshot(true, false, false);
                    for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                        int top = snapshot.getHighestBlockYAt(x, z);
                        for (int y = world.getMinHeight(); y <= top; y++) {
                            var replacement = replacements.get(snapshot.getBlockType(x, y, z));
                            if (replacement == null) continue;
                            var block = chunk.getBlock(x, y, z);
                            var old = block.getBlockData();
                            var next = replacement.createBlockData();
                            if (old instanceof Stairs from && next instanceof Stairs to) {
                                to.setFacing(from.getFacing());
                                to.setHalf(from.getHalf());
                                to.setShape(from.getShape());
                            } else if (old instanceof Slab from && next instanceof Slab to) {
                                to.setType(from.getType());
                            } else if (old instanceof org.bukkit.block.data.type.Wall from
                                && next instanceof org.bukkit.block.data.type.Wall to) {
                                to.setUp(from.isUp());
                                for (BlockFace face : CARDINALS) to.setHeight(face, from.getHeight(face));
                            }
                            if (old instanceof Waterlogged from && next instanceof Waterlogged to)
                                to.setWaterlogged(from.isWaterlogged());
                            block.setBlockData(next, false);
                            replaced++;
                        }
                    }
                }
                if (index < CHUNKS) return;
                cancel();
                if (!buildAdditionalRefuges(world)) return;
                data.set(revision, PersistentDataType.BYTE, (byte) 1);
                installWindFlags(world);
                world.save();
                getLogger().info("Desert BR v2 ready (brick blocks replaced: " + replaced + ")");
            }
        }.runTaskTimer(this, 1, 1);
    }

    private void installWindFlags(World world) {
        var data = world.getPersistentDataContainer();
        var revision = new NamespacedKey(this, "wind_flags_v1");
        if (data.has(revision, PersistentDataType.BYTE)) {
            getLogger().info("Desert wind flags ready");
            return;
        }
        boolean complete = true;
        for (int i = 0; i < 32; i++) {
            var placed = new NamespacedKey(this, "wind_flag_" + i);
            if (data.has(placed, PersistentDataType.BYTE)) continue;
            boolean built;
            if (i < SECTORS.length) {
                double angle = i * Math.PI / 4;
                int x = (int) Math.round(55 * Math.sin(angle)) + 3;
                int z = (int) Math.round(-55 * Math.cos(angle));
                built = false;
                for (int[] offset : new int[][]{{1, 0}, {-2, 0}, {0, -2}, {0, 2}}) {
                    int bx = x + offset[0], bz = z + offset[1];
                    int by = world.getHighestBlockYAt(bx, bz) + 1;
                    if (Math.abs(by - surface(x, z)) <= 3 && placeWindFlag(world, bx, by, bz, i)) {
                        built = true;
                        break;
                    }
                }
            } else {
                String name = i < 16 ? "storm_refuge_" + (i - 8) : "desert_br_refuge_" + (i - 16);
                String position = data.get(new NamespacedKey(this, name), PersistentDataType.STRING);
                built = false;
                if (position != null) {
                    String[] xyz = position.split(",");
                    int x = Integer.parseInt(xyz[0]), y = Integer.parseInt(xyz[1]) + 5, z = Integer.parseInt(xyz[2]);
                    for (int dx = -1; dx <= 1; dx++) {
                        if (placeWindFlag(world, x + dx, y, z, i)) {
                            built = true;
                            break;
                        }
                    }
                }
            }
            if (built) data.set(placed, PersistentDataType.BYTE, (byte) 1);
            else {
                getLogger().warning("No clear mounting point for desert wind flag " + i);
                complete = false;
            }
        }
        if (complete) {
            data.set(revision, PersistentDataType.BYTE, (byte) 1);
            getLogger().info("Desert wind flags ready");
        }
        world.save();
    }

    private boolean placeWindFlag(World world, int x, int y, int z, int index) {
        if (!world.getBlockAt(x, y - 1, z).getType().isSolid()) return false;
        for (int h = 0; h <= 3; h++) if (!world.getBlockAt(x, y + h, z).isEmpty()) return false;
        if (!world.getBlockAt(x + 1, y + 2, z).isEmpty() || !world.getBlockAt(x + 1, y + 2, z + 1).isEmpty()) return false;
        for (int h = 0; h <= 2; h++) block(world, x, y + h, z, Material.CUT_SANDSTONE);
        block(world, x, y + 3, z, Material.CHISELED_SANDSTONE);
        // The arm points east and the cloth hangs on its south side, matching the ESE storm wind.
        boolean amber = index % 2 == 0;
        block(world, x + 1, y + 2, z, amber ? Material.YELLOW_WOOL : Material.ORANGE_WOOL);
        var banner = (org.bukkit.block.data.Directional) (amber ? Material.ORANGE_WALL_BANNER
            : Material.YELLOW_WALL_BANNER).createBlockData();
        banner.setFacing(BlockFace.SOUTH);
        world.getBlockAt(x + 1, y + 2, z + 1).setBlockData(banner, false);
        return true;
    }

    private boolean buildAdditionalRefuges(World world) {
        int[][] inner = {{-41, -22}, {43, -20}, {42, 24}, {-39, 32}};
        boolean complete = true;
        for (int i = 0; i < 16; i++) {
            var key = new NamespacedKey(this, "desert_br_refuge_" + i);
            if (world.getPersistentDataContainer().has(key, PersistentDataType.STRING)) continue;
            int side = i / 3, along = (i % 3 - 1) * 124;
            int x = i < 12 ? (side % 2 == 0 ? along : side == 1 ? 169 : -169) : inner[i - 12][0];
            int z = i < 12 ? (side % 2 != 0 ? along : side == 0 ? -169 : 169) : inner[i - 12][1];
            Site site = refugeSite(world, x, z);
            if (site == null) {
                getLogger().warning("No clear ground for Desert BR shelter at " + x + ", " + z);
                complete = false;
                continue;
            }
            if (i % 3 == 2) site = new Site(site.x, site.z, site.y - 1, site.radius, null);
            buildRefuge(world, site, i);
            if (i % 3 == 0) {
                // Beams and a covered gallery between the two openings.
                for (int sideX : new int[]{-3, 3}) {
                    for (int dz : new int[]{-2, 2}) {
                        block(world, site.x + sideX, site.y + 1, site.z + dz, Material.AIR);
                        block(world, site.x + sideX, site.y + 2, site.z + dz, Material.AIR);
                    }
                }
            } else if (i % 3 == 1) {
                // A ruined upper storey over an intact ceiling.
                for (int dx : new int[]{-3, 3}) for (int dz = -3; dz <= 3; dz++) {
                    if (Math.floorMod(dx + dz, 3) != 0)
                        block(world, site.x + dx, site.y + 5, site.z + dz, Material.CHISELED_SANDSTONE);
                }
            }
            world.getPersistentDataContainer().set(key, PersistentDataType.STRING, site.x + "," + site.y + "," + site.z);
        }
        if (!complete) world.save();
        return complete;
    }

    private void addStormRefuges(World world) {
        var data = world.getPersistentDataContainer();
        var revision = new NamespacedKey(this, "storm_refuges_v1");
        if (data.has(revision, PersistentDataType.BYTE)) {
            getLogger().info("Storm refuges ready: " + REFUGES.length);
            return;
        }
        int built = 0;
        for (int i = 0; i < REFUGES.length; i++) {
            var placement = new NamespacedKey(this, "storm_refuge_" + i);
            if (data.has(placement, PersistentDataType.STRING)) {
                built++;
                continue;
            }
            Site site = refugeSite(world, REFUGES[i][0], REFUGES[i][1]);
            if (site == null) {
                getLogger().warning("Could not find clear ground for storm refuge in sector " + SECTORS[i]);
                continue;
            }
            buildRefuge(world, site, i);
            String position = site.x + "," + site.y + "," + site.z;
            data.set(placement, PersistentDataType.STRING, position);
            getLogger().info("Storm refuge " + SECTORS[i] + " at " + position);
            built++;
        }
        if (built == REFUGES.length) {
            data.set(revision, PersistentDataType.BYTE, (byte) 1);
        }
        world.save();
        if (built == REFUGES.length) getLogger().info("Storm refuges ready: " + built);
    }

    private Site refugeSite(World world, int fromX, int fromZ) {
        for (int[] offset : new int[][]{{0,0}, {9,0}, {-9,0}, {0,9}, {0,-9}, {9,9}, {-9,-9}, {13,-11}, {-13,11}, {17,0}, {-17,0}, {0,17}, {0,-17}, {13,13}, {-13,-13}}) {
            int x = fromX + offset[0], z = fromZ + offset[1], y = surface(x, z);
            boolean clear = true;
            for (int dx = -4; dx <= 4 && clear; dx++) for (int dz = -4; dz <= 4 && clear; dz++) {
                int top = world.getHighestBlockYAt(x + dx, z + dz);
                if (top > y + 5 || top < y - 6) {
                    clear = false;
                    break;
                }
                for (int h = Math.min(top, y - 1); h <= Math.max(top, y + 4); h++) {
                    Material type = world.getBlockAt(x + dx, h, z + dz).getType();
                    if (!type.isAir() && type != Material.SAND && type != Material.RED_SAND
                        && type != Material.SANDSTONE && type != Material.RED_SANDSTONE
                        && type != Material.DEAD_BUSH && type != Material.CACTUS) {
                        clear = false;
                        break;
                    }
                }
            }
            if (clear) return new Site(x, z, y, 4, null);
        }
        return null;
    }

    private void buildRefuge(World world, Site site, int index) {
        int x = site.x, y = site.y, z = site.z;
        Material trim = index % 2 == 0 ? Material.CUT_SANDSTONE : Material.CUT_RED_SANDSTONE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int top = world.getHighestBlockYAt(x + dx, z + dz);
            for (int h = Math.min(top + 1, y - 1); h < y; h++) block(world, x + dx, h, z + dz, Material.SANDSTONE);
            for (int h = 0; h <= Math.max(4, top - y); h++) block(world, x + dx, y + h, z + dz, Material.AIR);
            boolean wall = Math.abs(dx) == 3 || Math.abs(dz) == 3;
            boolean entrance = dz == -3 && dx == -1 || dz == 3 && dx == 1;
            for (int h = 0; h < 4; h++) {
                if (!wall || entrance && h < 3) continue;
                Material masonry = h == 2 && Math.abs(dx) == 3 && dz == 0 ? Material.ORANGE_STAINED_GLASS
                    : h == 0 || h == 3 ? trim : Material.SMOOTH_SANDSTONE;
                block(world, x + dx, y + h, z + dz, masonry);
            }
            block(world, x + dx, y + 4, z + dz, trim);
        }
        for (int side : new int[]{-1, 1}) {
            int approach = z + side * 4;
            int top = world.getHighestBlockYAt(x + side, approach);
            for (int h = y + 1; h <= Math.max(y + 2, top); h++) block(world, x + side, h, approach, Material.AIR);
            stairs(world, x + side, y, approach, side < 0 ? BlockFace.NORTH : BlockFace.SOUTH);
            block(world, x + side, y + 4, z + side * 4, trim);
            var lamp = (org.bukkit.block.data.type.Lantern) Material.LANTERN.createBlockData();
            lamp.setHanging(true);
            world.getBlockAt(x + side, y + 3, z + side * 4).setBlockData(lamp, false);
        }
        block(world, x, y, z - 2, Material.SANDSTONE);
        block(world, x, y + 1, z - 2, Material.LANTERN);
        loot(world, x + 2, y, z + 1, LootTables.VILLAGE_DESERT_HOUSE);
    }

    private void placePlan(World world, Site site) {
        String[][] layers = site.plan;
        int depth = layers[0].length, width = layers[0][0].length();
        for (int layer = 0; layer < layers.length; layer++) {
            if (layers[layer].length != depth) throw new IllegalArgumentException("Blueprint depth differs between layers");
            for (int row = 0; row < depth; row++) {
                if (layers[layer][row].length() != width) throw new IllegalArgumentException("Blueprint row width differs");
                for (int column = 0; column < width; column++) {
                    char cell = layers[layer][row].charAt(column);
                    if (cell == '.') continue;
                    int x = site.x + column - width / 2, z = site.z + row - depth / 2;
                    int y = site.y - 1 + layer;
                    placeCell(world, site, x, y, z, cell);
                }
            }
        }
    }

    private void placeCell(World world, Site site, int x, int y, int z, char cell) {
        switch (cell) {
            case 'C' -> loot(world, x, y, z, site == MINE ? LootTables.ABANDONED_MINESHAFT
                : site == DIG ? LootTables.VILLAGE_DESERT_HOUSE : LootTables.DESERT_PYRAMID);
            case 'u' -> {
                block(world, x, y, z, Material.SUSPICIOUS_SAND);
                BrushableBlock sand = (BrushableBlock)world.getBlockAt(x, y, z).getState();
                sand.setLootTable(Bukkit.getLootTable(NamespacedKey.minecraft("archaeology/desert_pyramid")));
                sand.update(true, false);
            }
            case 'l' -> {
                Leaves leaves = (Leaves)Material.JUNGLE_LEAVES.createBlockData();
                leaves.setPersistent(true);
                world.getBlockAt(x, y, z).setBlockData(leaves, false);
            }
            case 'a' -> {
                Ladder ladder = (Ladder)Material.LADDER.createBlockData();
                ladder.setFacing(BlockFace.WEST);
                world.getBlockAt(x, y, z).setBlockData(ladder, false);
            }
            case 'p', 'P' -> {
                Slab slab = (Slab)Material.SMOOTH_SANDSTONE_SLAB.createBlockData();
                slab.setType(cell == 'P' ? Slab.Type.TOP : Slab.Type.BOTTOM);
                world.getBlockAt(x, y, z).setBlockData(slab, false);
            }
            case '+' -> stairs(world, x, y, z, BlockFace.NORTH);
            default -> block(world, x, y, z, switch (cell) {
                case 'S' -> Material.SAND;
                case 'm' -> Material.SMOOTH_SANDSTONE;
                case 'c' -> Material.CUT_SANDSTONE;
                case 'h' -> Material.CHISELED_SANDSTONE;
                case 't' -> Material.SMOOTH_SANDSTONE;
                case 'g' -> Material.GRANITE;
                case 'J' -> Material.JUNGLE_LOG;
                case 'f' -> Material.JUNGLE_FENCE;
                case 'b' -> Material.DEAD_BUSH;
                case 'w' -> site == STABLE ? Material.CUT_SANDSTONE : Material.WATER;
                case 'W' -> site == OASIS ? Material.CYAN_TERRACOTTA : Material.WHITE_TERRACOTTA;
                case 'o' -> site == OASIS ? Material.LIGHT_BLUE_TERRACOTTA : Material.ORANGE_TERRACOTTA;
                case 'H' -> Material.HAY_BLOCK;
                case 'B' -> Material.BLAST_FURNACE;
                case 'T' -> Material.TORCH;
                case 'x' -> Material.SANDSTONE_WALL;
                case 'Q' -> Material.QUARTZ_PILLAR;
                case 'N' -> Material.GOLD_BLOCK;
                case 'E' -> Material.END_ROD;
                case 'V' -> Material.BARREL;
                case 'r' -> Material.RED_SANDSTONE;
                case 'y' -> Material.CUT_RED_SANDSTONE;
                case 'z' -> Material.ORANGE_GLAZED_TERRACOTTA;
                default -> throw new IllegalArgumentException("Unmapped blueprint block " + cell);
            });
        }
    }

    private void pyramid(World w) {
        int y=66;
        for(int x=-22;x<=22;x++) for(int z=-22;z<=22;z++) {
            int terrain=w.getHighestBlockYAt(x,z);
            for(int h=Math.min(y-1,terrain);h<y;h++) block(w,x,h,z,Material.SANDSTONE);
        }
        for(int tier=0;tier<20;tier++) {
            int span=20-tier;
            for(int x=-span;x<=span;x++) for(int z=-span;z<=span;z++) {
                int edge=Math.max(Math.abs(x),Math.abs(z));
                if(edge!=span) {
                    block(w,x,y+tier,z,Material.SANDSTONE);
                    continue;
                }
                boolean stripe=(x==0 || z==0);
                block(w,x,y+tier,z,stripe?Material.CUT_SANDSTONE:
                    tier%4==0?Material.SMOOTH_SANDSTONE:Material.SANDSTONE);
            }
        }
        for(int x=-8;x<=8;x++) for(int z=-8;z<=8;z++) {
            block(w,x,y-1,z,(x+z)%2==0?Material.CUT_SANDSTONE:Material.SMOOTH_SANDSTONE);
            for(int h=0;h<7;h++) block(w,x,y+h,z,Material.AIR);
            block(w,x,y+7,z,Material.SMOOTH_SANDSTONE);
            if(Math.abs(x)==8 || Math.abs(z)==8) for(int h=0;h<7;h++)
                block(w,x,y+h,z,h==5?Material.ORANGE_TERRACOTTA:Material.SANDSTONE);
        }
        for(int arm=0;arm<4;arm++) {
            for(int d=7;d<=24;d++) for(int a=-2;a<=2;a++) {
                put(w,0,y-1,0,d,a,arm,Material.CUT_SANDSTONE);
                for(int h=0;h<4;h++) put(w,0,y+h,0,d,a,arm,Material.AIR);
            }
            for(int a:new int[]{-3,3}) {
                for(int h=0;h<=4;h++) put(w,0,y+h,0,20,a,arm,Material.CHISELED_SANDSTONE);
                put(w,0,y+5,0,20,a,arm,Material.LANTERN);
            }
            for(int a=-2;a<=2;a++) put(w,0,y+4,0,19,a,arm,Material.CUT_SANDSTONE);
        }
        for(int x:new int[]{-5,5}) for(int z:new int[]{-5,5}) {
            for(int h=0;h<7;h++) block(w,x,y+h,z,Material.CHISELED_SANDSTONE);
            block(w,x,y+4,z+1,Material.CHISELED_SANDSTONE);
            block(w,x,y+5,z+1,Material.LANTERN);
        }
        for(int d=-2;d<=2;d++) {
            block(w,d,y-1,0,Material.CYAN_TERRACOTTA);
            block(w,0,y-1,d,Material.CYAN_TERRACOTTA);
        }
        loot(w,0,y,0,LootTables.DESERT_PYRAMID); loot(w,-4,y,-4,LootTables.DESERT_PYRAMID); loot(w,4,y,4,LootTables.DESERT_PYRAMID);
        block(w,0,y+20,0,Material.GOLD_BLOCK);
        getLogger().info("Central pyramid at 0, "+y+", 0");
    }

    private void put(World w,int x,int y,int z,int a,int b,int turn,Material m) {
        int dx=switch(turn){case 0->a;case 1->-b;case 2->-a;default->b;};
        int dz=switch(turn){case 0->b;case 1->a;case 2->-b;default->-a;};
        w.getBlockAt(x+dx,y,z+dz).setType(m,false);
    }

    private void dressSites(World world) {
        // The dig is shallow and its brushes require no proprietary artifact plugin.
        for (int dx = -2; dx <= 2; dx++) {
            block(world, DIG.x + dx, DIG.y, DIG.z + 4, Material.SPRUCE_SLAB);
            if ((dx & 1) == 0) block(world, DIG.x + dx, DIG.y + 1, DIG.z + 4, Material.DECORATED_POT);
        }
        if (world.getBlockAt(DIG.x + 2, DIG.y, DIG.z + 1).getState() instanceof Chest tools) {
            tools.setLootTable(null);
            tools.getSnapshotInventory().setItem(1, new org.bukkit.inventory.ItemStack(Material.BRUSH, 3));
            tools.getSnapshotInventory().setItem(4, new org.bukkit.inventory.ItemStack(Material.BREAD, 2));
            tools.update(true, false);
        }
        block(world, STABLE.x, STABLE.y, STABLE.z - 1, Material.WATER_CAULDRON);
        loot(world, STABLE.x + 2, STABLE.y, STABLE.z + 2, LootTables.VILLAGE_DESERT_HOUSE);
        palm(world, OASIS.x - 6, OASIS.y, OASIS.z + 3, 6);
        palm(world, OASIS.x + 6, OASIS.y, OASIS.z - 3, 7);
        for (int x : new int[]{OASIS.x - 7, OASIS.x + 7}) {
            block(world, x, OASIS.y, OASIS.z + 2, Material.LANTERN);
            block(world, x, OASIS.y, OASIS.z + 3, Material.FLOWER_POT);
        }
        mineGallery(world);
        for (int dx = -3; dx <= 3; dx++) {
            // Close the western half for shelter and leave the eastern ladder open.
            block(world, FORT.x + dx, FORT.y + 3, FORT.z - 3, Material.GRANITE);
            if (dx < 0) for (int dz = -2; dz <= 1; dz++)
                block(world, FORT.x + dx, FORT.y + 3, FORT.z + dz, Material.CUT_SANDSTONE);
        }
        for (int side : new int[]{-1,1}) {
            for (int d = 4; d <= 7; d++) for (int dz = -2; dz <= 2; dz++)
                block(world, OBELISK.x + side * d, OBELISK.y + 3, OBELISK.z + dz, Material.QUARTZ_BLOCK);
            for (int dz : new int[]{-2,2}) for (int h = 0; h < 3; h++)
                block(world, OBELISK.x + side * 7, OBELISK.y + h, OBELISK.z + dz, Material.QUARTZ_PILLAR);
            block(world, OBELISK.x + side * 7, OBELISK.y, OBELISK.z, Material.LANTERN);
        }
        for (int h = 7; h <= 11; h++)
            block(world, OBELISK.x, OBELISK.y + h, OBELISK.z, h == 11 ? Material.GOLD_BLOCK : Material.QUARTZ_PILLAR);
    }

    private void courtyardDetails(World w) {
        // Three different silhouettes: tapered kiln, textile bazaar and open sundial.
        for (int h = 0; h <= 6; h++) {
            int radius = h < 3 ? 3 : h < 5 ? 2 : 1;
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if (Math.abs(dx) + Math.abs(dz) > radius + 1) continue;
                if (h < 2 && dx == 0 && dz > 0) continue;
                block(w,KILN.x+dx,KILN.y+h,KILN.z+dz,h == 3 ? Material.TERRACOTTA : Material.SMOOTH_RED_SANDSTONE);
            }
        }
        block(w,KILN.x,KILN.y,KILN.z+1,Material.CAMPFIRE);
        block(w,KILN.x,KILN.y+7,KILN.z,Material.CAMPFIRE);
        for (int i = -2; i <= 2; i++) {
            block(w,KILN.x+i,KILN.y,KILN.z+6,Material.SMOOTH_RED_SANDSTONE);
            if (i % 2 == 0) block(w,KILN.x+i,KILN.y+1,KILN.z+6,Material.DECORATED_POT);
        }
        for (int side : new int[]{-1,1}) {
            int x = MARKET.x + side*5;
            for (int dx : new int[]{-2,2}) for (int dz : new int[]{-4,4})
                for (int h=0; h<4; h++) block(w,x+dx,MARKET.y+h,MARKET.z+dz,Material.STRIPPED_ACACIA_LOG);
            for (int dx=-2; dx<=2; dx++) for (int dz=-4; dz<=4; dz++)
                block(w,x+dx,MARKET.y+4,MARKET.z+dz,dz%2==0 ? Material.WHITE_WOOL :
                    side<0 ? Material.CYAN_WOOL : Material.ORANGE_WOOL);
            for (int dz=-2; dz<=2; dz++) block(w,x,MARKET.y,MARKET.z+dz,Material.BARREL);
            block(w,x,MARKET.y+1,MARKET.z,side<0 ? Material.LOOM : Material.CARTOGRAPHY_TABLE);
            block(w,x,MARKET.y+1,MARKET.z+2,Material.LANTERN);
        }
        for (int dx=-6; dx<=6; dx++) for (int dz=-6; dz<=6; dz++) {
            int r=dx*dx+dz*dz;
            if (r<=36) block(w,OBSERVATORY.x+dx,OBSERVATORY.y-1,OBSERVATORY.z+dz,
                r>=25 || dx==0 || dz==0 ? Material.CUT_COPPER : Material.SMOOTH_SANDSTONE);
        }
        for (BlockFace side : CARDINALS) {
            int x=OBSERVATORY.x+side.getModX()*5, z=OBSERVATORY.z+side.getModZ()*5;
            block(w,x,OBSERVATORY.y,z,Material.CHISELED_SANDSTONE);
            block(w,x,OBSERVATORY.y+1,z,Material.LANTERN);
        }
        for (int h=0; h<4; h++) block(w,OBSERVATORY.x,OBSERVATORY.y+h,OBSERVATORY.z,Material.OXIDIZED_COPPER);
        block(w,OBSERVATORY.x,OBSERVATORY.y+4,OBSERVATORY.z,Material.LIGHTNING_ROD);
        loot(w,OBSERVATORY.x+2,OBSERVATORY.y,OBSERVATORY.z+2,LootTables.VILLAGE_DESERT_HOUSE);
        // Brace the awning, furnish the forge, hitching yard, portico and mine entrance.
        for (int x : new int[]{-3,2}) for (int h=0; h<2; h++)
            block(w,DIG.x+x,DIG.y+h,DIG.z-1,Material.JUNGLE_FENCE);
        for (int dz=-2; dz<=2; dz++) block(w,STABLE.x+5,STABLE.y,STABLE.z+dz,Material.ACACIA_FENCE);
        block(w,STABLE.x+6,STABLE.y,STABLE.z-2,Material.HAY_BLOCK);
        block(w,FORT.x-2,FORT.y,FORT.z-1,Material.ANVIL);
        block(w,FORT.x-3,FORT.y,FORT.z,Material.GRINDSTONE);
        for (int x : new int[]{-3,3}) {
            block(w,MINE.x+x,MINE.y,MINE.z+5,Material.BARREL);
            block(w,MINE.x+x,MINE.y+1,MINE.z+5,Material.LANTERN);
            block(w,OBELISK.x+x,OBELISK.y-1,OBELISK.z+5,Material.ORANGE_GLAZED_TERRACOTTA);
        }
        block(w,OASIS.x-3,OASIS.y,OASIS.z+6,Material.JUNGLE_STAIRS);
        block(w,OASIS.x-4,OASIS.y,OASIS.z+6,Material.JUNGLE_STAIRS);
        block(w,CARAVAN.x+2,CARAVAN.y,CARAVAN.z,Material.CRAFTING_TABLE);
    }

    private void mineGallery(World world) {
        for (int d = 3; d <= 11; d++) {
            int y = MINE.y - Math.min(4, d - 3);
            int z = MINE.z - d;
            for (int dx = -2; dx <= 2; dx++) {
                boolean side = Math.abs(dx) == 2;
                for (int h = 0; h <= 3; h++) block(world, MINE.x + dx, y + h, z,
                    side || h == 3 ? (d % 3 == 0 ? Material.DARK_OAK_LOG : Material.RED_SANDSTONE) : Material.AIR);
                if (!side && d >= 4 && d <= 7) stairs(world, MINE.x + dx, y - 1, z, BlockFace.SOUTH);
                else if (!side) block(world, MINE.x + dx, y - 1, z, Material.CUT_RED_SANDSTONE);
            }
            if (d == 7 || d == 10) block(world, MINE.x + 1, y, z, Material.LANTERN);
        }
        loot(world, MINE.x, MINE.y - 4, MINE.z - 11, LootTables.ABANDONED_MINESHAFT);
    }

    private void palm(World world, int x, int y, int z, int height) {
        for (int h = 0; h < height; h++) block(world, x, y + h, z, Material.JUNGLE_LOG);
        for (BlockFace side : CARDINALS) for (int len = 1; len <= 4; len++)
            placeCell(world, OASIS, x + side.getModX() * len, y + height - (len == 4 ? 1 : 0),
                z + side.getModZ() * len, 'l');
        placeCell(world, OASIS, x, y + height, z, 'l');
    }

    private void caravan(World world) {
        for (int wagon : new int[]{-1, 1}) {
            int x = CARAVAN.x + wagon * 5, z = CARAVAN.z + wagon * 3, y = CARAVAN.y;
            for (int dx = -3; dx <= 3; dx++) for (int dz = -1; dz <= 1; dz++)
                block(world, x + dx, y + 1, z + dz, Material.ACACIA_PLANKS);
            for (int dx : new int[]{-2,2}) for (int dz : new int[]{-2,2})
                block(world, x + dx, y, z + dz, Material.POLISHED_BLACKSTONE);
            for (int dx = -2; dx <= 2; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (wagon == 1 && dx < 0) continue;
                block(world, x + dx, y + 4, z + dz, dx % 2 == 0 ? Material.RED_WOOL : Material.YELLOW_WOOL);
                if (Math.abs(dz) == 1 && dx % 2 == 0)
                    for (int h = 2; h < 4; h++) block(world, x + dx, y + h, z + dz, Material.ACACIA_FENCE);
            }
            block(world, x + 4, y + 1, z, Material.ACACIA_FENCE);
            stairs(world, x - 4, y, z, BlockFace.EAST);
            loot(world, x, y + 2, z, LootTables.VILLAGE_DESERT_HOUSE);
            block(world, x, y, z + 3, Material.HAY_BLOCK);
        }
        block(world, CARAVAN.x, CARAVAN.y, CARAVAN.z, Material.CAMPFIRE);
    }

    private void buildSectorSite(World w, Building building) {
        Site site = building.site;
        Material stone = building.masonry, accent = building.accent;
        int x = site.x, y = site.y, z = site.z;
        for (int dx = -5; dx <= 5; dx++) for (int dz = -4; dz <= 4; dz++) {
            if (Math.abs(dx) + Math.abs(dz) > 8) continue;
            block(w, x+dx, y-1, z+dz, Math.abs(dx)+Math.abs(dz)>6 ? stone : Material.CUT_SANDSTONE);
        }
        switch (building.type) {
            case WORKSHOP -> {
                shelter(w, site, stone, accent, 5, 3, 4, false);
                block(w,x-3,y,z+1,Material.STONECUTTER);
                block(w,x+3,y,z+1,Material.SMOKER);
                block(w,x+3,y+4,z-1,Material.SMOOTH_RED_SANDSTONE);
                block(w,x+3,y+5,z-1,Material.CAMPFIRE);
            }
            case WATCHTOWER -> {
                shelter(w, site, stone, accent, 3, 3, 6, false);
                for (int h=0; h<=6; h++) {
                    block(w,x-3,y+h,z-1,stone);
                    var ladder = (Ladder) Material.LADDER.createBlockData();
                    ladder.setFacing(BlockFace.EAST);
                    w.getBlockAt(x-2,y+h,z-1).setBlockData(ladder,false);
                }
                for (int side : new int[]{-3,3}) for (int n=-3; n<=3; n++) {
                    block(w,x+side,y+7,z+n,Material.SANDSTONE_WALL);
                    block(w,x+n,y+7,z+side,Material.SANDSTONE_WALL);
                }
                block(w,x+2,y+7,z+2,Material.LANTERN);
            }
            case CAMP -> {
                shelter(w, site, stone, accent, 4, 2, 3, false);
                block(w,x-4,y,z+3,Material.HAY_BLOCK);
                block(w,x+4,y,z+3,Material.BARREL);
                block(w,x,y,z+4,Material.CAMPFIRE);
                block(w,x+3,y,z+1,Material.LANTERN);
            }
            case SHRINE -> {
                shelter(w, site, stone, accent, 3, 3, 4, false);
                block(w,x-2,y,z+1,Material.DECORATED_POT);
                block(w,x+2,y,z+1,Material.DECORATED_POT);
                block(w,x,y+5,z,Material.GOLD_BLOCK);
            }
            case HOUSE -> {
                shelter(w, site, stone, accent, 4, 3, 4, true);
                for (int dx=-2; dx<=2; dx++) for (int dz=-2; dz<=2; dz++)
                    block(w,x+dx,y+5,z+dz,stone);
                block(w,x+2,y,z-1,Material.CARTOGRAPHY_TABLE);
                block(w,x+2,y+1,z-1,Material.LANTERN);
                block(w,x-2,y,z-1,Material.BOOKSHELF);
            }
            case STOREHOUSE -> {
                shelter(w, site, stone, accent, 5, 3, 4, true);
                for (int dz=-1; dz<=1; dz++) {
                    block(w,x-3,y,z+dz,Material.BARREL);
                    block(w,x+3,y,z+dz,Material.HAY_BLOCK);
                }
                block(w,x+3,y+1,z,Material.LANTERN);
            }
            case GATE -> {
                for (int dx : new int[]{-4,4}) for (int h=0; h<6; h++) {
                    block(w,x+dx,y+h,z,stone);
                    block(w,x+dx,y+h,z+1,stone);
                }
                for (int dx=-4; dx<=4; dx++) {
                    int height=Math.abs(dx)<=2 ? 6 : 5;
                    for (int dz=0; dz<=1; dz++) block(w,x+dx,y+height,z+dz,accent);
                }
                for (int dx : new int[]{-3,3}) {
                    block(w,x+dx,y,z+1,stone);
                    block(w,x+dx,y+1,z+1,Material.LANTERN);
                }
            }
        }
        loot(w,x,y,z-2,LootTables.VILLAGE_DESERT_HOUSE);
    }

    private void shelter(World w, Site site, Material stone, Material accent, int width, int depth, int height, boolean walls) {
        for (int dx=-width; dx<=width; dx++) for (int dz=-depth; dz<=depth; dz++) {
            boolean side = Math.abs(dx)==width, end = Math.abs(dz)==depth;
            if (side && end || walls && (side || end && Math.abs(dx)>1)) {
                for (int h=0; h<height; h++) {
                    Material material = walls && side && dz==0 && h==2
                        ? Material.ORANGE_STAINED_GLASS : h==2 ? accent : stone;
                    block(w,site.x+dx,site.y+h,site.z+dz,material);
                }
            }
            Material roof = side || end ? stone : (dx%2==0 ? accent : Material.SMOOTH_SANDSTONE);
            block(w,site.x+dx,site.y+height,site.z+dz,roof);
        }
    }

    private static int sector(int x, int z) {
        return Math.floorMod((int)Math.floor((Math.atan2(x,-z) + Math.PI / 8) / (Math.PI / 4)), SECTORS.length);
    }

    private void sectorSigns(World w) {
        for (int i=0; i<SECTORS.length; i++) {
            double angle=i*Math.PI/4;
            int x=(int)Math.round(55*Math.sin(angle))+3, z=(int)Math.round(-55*Math.cos(angle));
            int y=surface(x,z);
            block(w,x,y,z,Material.CUT_SANDSTONE);
            block(w,x,y+1,z,Material.ACACIA_SIGN);
            var sign=(org.bukkit.block.Sign) w.getBlockAt(x,y+1,z).getState();
            for (var side : org.bukkit.block.sign.Side.values()) {
                var face=sign.getSide(side);
                face.line(0,net.kyori.adventure.text.Component.text("NexaPlay"));
                face.line(1,net.kyori.adventure.text.Component.text(SECTORS[i]));
                face.line(2,net.kyori.adventure.text.Component.text("3 постройки"));
                face.setGlowingText(true);
            }
            sign.setWaxed(true);
            sign.update(true,false);
        }
    }

    private void verifySectors(World world) {
        int[] counts = new int[SECTORS.length];
        for (Site site : SITES) {
            int direction = sector(site.x,site.z);
            counts[direction]++;
            for (int dx : new int[]{-site.radius,site.radius}) for (int dz : new int[]{-site.radius,site.radius}) {
                int x=site.x+dx, z=site.z+dz;
                if (sector(x,z)!=direction || Math.abs(x)>=LIMIT || Math.abs(z)>=LIMIT)
                    throw new IllegalStateException("Sector overlap at " + x + ", " + z);
                if (!world.getBlockAt(x,site.y-1,z).getType().isSolid())
                    throw new IllegalStateException("Missing foundation at " + x + ", " + z);
            }
        }
        for (int count : counts) if (count<3) throw new IllegalStateException("Sector has fewer than three sites");
        for (Building building : BUILDINGS) {
            Site site=building.site;
            requireBlock(world,site.x,site.y,site.z-2,Material.CHEST);
        }
        getLogger().info("Arena sector buildings: " + java.util.Arrays.toString(counts));
    }
    private void routeMarkers(World world) {
        for (Site site : SITES) {
            double angle = Math.atan2(site.z, site.x);
            for (int distance : new int[]{17, 24}) {
                int x = site.x - (int)Math.round(Math.cos(angle) * distance);
                int z = site.z - (int)Math.round(Math.sin(angle) * distance);
                int y = surface(x,z);
                if (!world.getBlockAt(x, y, z).getType().isAir()) continue;
                block(world, x, y, z, Material.SANDSTONE_WALL);
                block(world, x, y + 1, z, Material.LANTERN);
            }
        }
    }

    private void stairs(World world, int x, int y, int z, BlockFace facing) {
        Stairs stairs = (Stairs)Material.SMOOTH_SANDSTONE_STAIRS.createBlockData();
        stairs.setFacing(facing);
        world.getBlockAt(x, y, z).setBlockData(stairs, false);
    }

    private void block(World world, int x, int y, int z, Material material) {
        world.getBlockAt(x, y, z).setType(material, false);
    }

    private void loot(World world, int x, int y, int z, LootTables table) {
        block(world, x, y, z, Material.CHEST);
        Chest chest = (Chest)world.getBlockAt(x, y, z).getState();
        chest.setLootTable(table.getLootTable());
        chest.setSeed(world.getSeed() ^ x ^ ((long)z << 32) ^ y);
        chest.update(true, false);
    }

    private void verifyLandmarks(World world) {
        requireBlock(world, 0, 86, 0, Material.GOLD_BLOCK);
        for (BlockFace side : CARDINALS) {
            int x = side.getModX() * (LIMIT + 16), z = side.getModZ() * (LIMIT + 16);
            if (!world.getBlockAt(x, surface(x,z)-1, z).getType().isSolid())
                throw new IllegalStateException("Missing terrain beyond border");
            for (int d=7; d<=24; d++) {
                x=side.getModX()*d;
                z=side.getModZ()*d;
                requireBlock(world,x,66,z,Material.AIR);
                requireBlock(world,x,67,z,Material.AIR);
            }
        }
        requireBlock(world,KILN.x,KILN.y+7,KILN.z,Material.CAMPFIRE);
        requireBlock(world,MARKET.x-5,MARKET.y+1,MARKET.z,Material.LOOM);
        requireBlock(world,OBSERVATORY.x,OBSERVATORY.y+4,OBSERVATORY.z,Material.LIGHTNING_ROD);
        requireBlock(world, DIG.x - 2, DIG.y - 1, DIG.z - 1, Material.SUSPICIOUS_SAND);
        requireBlock(world, STABLE.x, STABLE.y, STABLE.z - 1, Material.WATER_CAULDRON);
        requireBlock(world, OASIS.x, OASIS.y - 1, OASIS.z, Material.WATER);
        requireBlock(world, MINE.x, MINE.y - 4, MINE.z - 11, Material.CHEST);
        requireBlock(world, FORT.x + 3, FORT.y + 2, FORT.z + 1, Material.LADDER);
        requireBlock(world, OBELISK.x, OBELISK.y + 11, OBELISK.z, Material.GOLD_BLOCK);
        requireBlock(world, CARAVAN.x, CARAVAN.y, CARAVAN.z, Material.CAMPFIRE);
    }

    private void requireBlock(World world, int x, int y, int z, Material expected) {
        Material actual = world.getBlockAt(x, y, z).getType();
        if (actual != expected)
            throw new IllegalStateException("Expected " + expected + " at " + x + ", " + y + ", " + z + "; found " + actual);
    }

    private void pregen(World world, NamespacedKey revision) {
        new BukkitRunnable() {
            private int index;
            private int cacti;

            @Override public void run() {
                for (int batch = 0; batch < 4 && index < CHUNKS; batch++, index++) {
                    int cx = index / CHUNK_WIDTH - CHUNK_RADIUS, cz = index % CHUNK_WIDTH - CHUNK_RADIUS;
                    Chunk chunk = world.getChunkAt(cx, cz);
                    ChunkSnapshot snapshot = chunk.getChunkSnapshot(false, false, false);
                    for (int a = 0; a < 16; a++) for (int b = 0; b < 16; b++) {
                        int x = cx * 16 + a, z = cz * 16 + b;
                        // Continue the dunes beyond the playable border.
                        if (snapshot.getBlockType(a, surface(x,z), b) == Material.CACTUS) cacti++;
                        if (snapshot.getBlockType(a, 40, b).isAir())
                            throw new IllegalStateException("Unexpected terrain cavity under " + x + ", " + z);
                    }
                }
                if (index < CHUNKS) return;
                cancel();
                for (int[] spawn : STARTS) {
                    int x = spawn[0], y = spawn[1], z = spawn[2];
                    if (!world.getBlockAt(x, y - 1, z).getType().isSolid()
                        || !world.getBlockAt(x, y, z).getType().isAir()
                        || !world.getBlockAt(x, y + 1, z).getType().isAir())
                        throw new IllegalStateException("Unsafe starting position at " + x + ", " + y + ", " + z);
                }
                verifyLandmarks(world);
                verifySectors(world);
                if (cacti < 100) throw new IllegalStateException("Too few cactus columns: " + cacti);
                world.getPersistentDataContainer().set(revision, PersistentDataType.BYTE, (byte)1);
                upgradeArena(world);
                world.save();
                getLogger().info("Caravan Basin ready: " + index + " chunks, " + cacti + " cactus columns, 5 checked courtyard markers");
            }
        }.runTaskTimer(this, 1, 1);
    }
}
