import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Snow;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

final class WinterDecor {
    private static final String MARKER = "imported_winter_decor_v1";
    private static final int X = 10, Y = 98, Z = 16;
    private static final Set<Material> GARDEN = Set.of(
        Material.GRASS_BLOCK, Material.COARSE_DIRT, Material.PODZOL, Material.MOSS_BLOCK);
    private static final Set<Material> PAVING = Set.of(
        Material.COBBLESTONE, Material.STONE, Material.ANDESITE, Material.DIORITE, Material.STONE_BRICKS);

    private WinterDecor() {}

    private record Cell(int x, int y, int z) {}

    static void apply(JavaPlugin plugin, World world) {
        var marker = new NamespacedKey(plugin, MARKER);
        if (world.getPersistentDataContainer().has(marker, PersistentDataType.BYTE)) return;
        var decor = new LinkedHashMap<Cell, BlockData>();
        tree(decor);
        gift(decor, 6, 13, Material.RED_WOOL, Material.YELLOW_CARPET);
        gift(decor, 7, 20, Material.CYAN_WOOL, Material.WHITE_CARPET);
        gift(decor, 12, 21, Material.GREEN_WOOL, Material.YELLOW_CARPET);
        gift(decor, 14, 13, Material.RED_WOOL, Material.WHITE_CARPET);
        gift(decor, 15, 18, Material.CYAN_WOOL, Material.YELLOW_CARPET);
        snowman(decor, 15, 20);
        snowman(decor, -8, 20);
        lantern(decor, 6, 10);
        lantern(decor, 14, 22);
        lantern(decor, -10, 20);

        for (Cell cell : decor.keySet()) {
            if (!world.getBlockAt(cell.x(), cell.y(), cell.z()).isEmpty()) {
                plugin.getLogger().warning("Winter decoration site occupied at " + cell);
                return;
            }
            if (cell.y() == Y + 1 && !world.getBlockAt(cell.x(), Y, cell.z()).getType().isSolid()) {
                plugin.getLogger().warning("Winter decoration site has no floor at " + cell);
                return;
            }
        }
        int snow = laySnow(world, decor);
        decor.forEach((cell, data) -> world.getBlockAt(cell.x(), cell.y(), cell.z()).setBlockData(data, false));
        world.getPersistentDataContainer().set(marker, PersistentDataType.BYTE, (byte) 1);
        world.save();
        plugin.getLogger().info("Winter lobby installed: tree at 10, 98, 16, " + decor.size()
            + " decoration blocks and " + snow + " snow layers");
    }

    private static int laySnow(World world, Map<Cell, BlockData> decor) {
        int placed = 0;
        for (int x = -30; x <= 30; x++) {
            for (int z = -11; z <= 39; z++) {
                boolean shoulder = z >= 10 && z <= 23 && Math.abs(x) >= 11 && Math.abs(x) <= 17;
                boolean underTree = Math.hypot(x - X, z - Z) < 4.8;
                for (int y = 104; y >= 92; y--) {
                    var ground = world.getBlockAt(x, y, z);
                    boolean garden = GARDEN.contains(ground.getType());
                    if (!garden && !(y == Y && (shoulder || underTree) && PAVING.contains(ground.getType()))) continue;
                    var above = ground.getRelative(0, 1, 0);
                    if (!above.isEmpty() || !ground.getRelative(0, 2, 0).isEmpty()
                        || decor.containsKey(new Cell(x, y + 1, z))) continue;
                    double drift = Math.sin(x * .39 + z * .16) + Math.cos(z * .47 - x * .12);
                    if (!garden && drift < -.15) continue;
                    Snow layer = (Snow) Material.SNOW.createBlockData();
                    layer.setLayers(drift > 1.25 ? 3 : drift > .25 ? 2 : 1);
                    above.setBlockData(layer, false);
                    placed++;
                    break;
                }
            }
        }
        return placed;
    }

    private static void tree(Map<Cell, BlockData> plan) {
        int[] tiers = {2, 3, 4, 4, 3, 2, 4, 3, 3, 2, 3, 2, 1, 1};
        Leaves leaves = (Leaves) Material.SPRUCE_LEAVES.createBlockData();
        leaves.setPersistent(true);
        for (int h = 1; h <= 15; h++) put(plan, X, Y + h, Z, Material.SPRUCE_LOG);
        for (int i = 0; i < tiers.length; i++) {
            int radius = tiers[i];
            int y = Y + i + 2;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    double distance = Math.hypot(dx, dz);
                    if (distance == 0 || distance > radius + .45) continue;
                    int pattern = Math.floorMod(dx * 13 + dz * 29 + i * 17, 23);
                    if (distance > radius - 1 && pattern < 7) {
                        Material accent = switch (pattern) {
                            case 0, 1 -> Material.SHROOMLIGHT;
                            case 2, 3 -> Material.RED_CONCRETE;
                            case 4, 5 -> Material.CYAN_CONCRETE;
                            default -> Material.YELLOW_CONCRETE;
                        };
                        put(plan, X + dx, y, Z + dz, accent);
                    } else {
                        plan.put(new Cell(X + dx, y, Z + dz), leaves);
                    }
                }
            }
        }
        put(plan, X, Y + 16, Z, Material.SHROOMLIGHT);
        put(plan, X, Y + 17, Z, Material.GOLD_BLOCK);
        for (int side : new int[]{-1, 1}) {
            put(plan, X + side, Y + 16, Z, Material.GOLD_BLOCK);
            put(plan, X, Y + 16, Z + side, Material.GOLD_BLOCK);
        }
    }

    private static void gift(Map<Cell, BlockData> plan, int x, int z, Material box, Material bow) {
        put(plan, x, Y + 1, z, box);
        put(plan, x, Y + 2, z, bow);
    }

    private static void snowman(Map<Cell, BlockData> plan, int x, int z) {
        put(plan, x, Y + 1, z, Material.SNOW_BLOCK);
        put(plan, x, Y + 2, z, Material.SNOW_BLOCK);
        put(plan, x, Y + 3, z, Material.CARVED_PUMPKIN);
    }

    private static void lantern(Map<Cell, BlockData> plan, int x, int z) {
        put(plan, x, Y + 1, z, Material.SPRUCE_FENCE);
        put(plan, x, Y + 2, z, Material.LANTERN);
    }

    private static void put(Map<Cell, BlockData> plan, int x, int y, int z, Material material) {
        plan.put(new Cell(x, y, z), material.createBlockData());
    }

    static void sculptures(JavaPlugin plugin, World world) {
        var marker = new NamespacedKey(plugin, "winter_sculpture_facing_plaza");
        if (world.getPersistentDataContainer().has(marker, PersistentDataType.BYTE)) return;
        var previous = new LinkedHashMap<Cell, BlockData>();
        sculpture(previous, -9, 12, Material.RED_WOOL);
        sculpture(previous, -8, 17, Material.LIGHT_BLUE_WOOL);
        var unrotated = new LinkedHashMap<Cell, BlockData>();
        sculpture(unrotated, -8, 17, Material.LIGHT_BLUE_WOOL);
        var plan = new LinkedHashMap<Cell, BlockData>();
        unrotated.forEach((cell, data) -> plan.put(
            new Cell(-8 - (cell.z() - 17), cell.y(), 17 + (cell.x() + 8)), data));
        boolean migrating = world.getPersistentDataContainer().has(
            new NamespacedKey(plugin, "winter_sculptures_v1"), PersistentDataType.BYTE);
        for (Cell cell : plan.keySet()) {
            var block = world.getBlockAt(cell.x(), cell.y(), cell.z());
            BlockData old = previous.get(cell);
            if (old != null && migrating && block.getBlockData().equals(old)) continue;
            if (!block.isEmpty() && block.getType() != Material.SNOW) {
                plugin.getLogger().warning("Snow sculpture site occupied at " + cell);
                return;
            }
        }
        if (migrating) {
            previous.forEach((cell, old) -> {
                var block = world.getBlockAt(cell.x(), cell.y(), cell.z());
                if (block.getBlockData().equals(old)) block.setType(Material.AIR, false);
            });
        }
        plan.forEach((cell, data) -> world.getBlockAt(cell.x(), cell.y(), cell.z()).setBlockData(data, false));
        world.getPersistentDataContainer().set(marker, PersistentDataType.BYTE, (byte) 1);
        world.save();
        plugin.getLogger().info("One large winter snowman facing the plaza at -8, 98, 17");
    }

    private static void sculpture(Map<Cell, BlockData> plan, int x, int z, Material scarf) {
        int[] radii = {2, 2, 2, 1, 2, 1, 1, 1};
        for (int i = 0; i < radii.length; i++) {
            int radius = radii[i];
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz <= radius * radius + 1) {
                        put(plan, x + dx, Y + i + 1, z + dz, Material.SNOW_BLOCK);
                    }
                }
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            put(plan, x + dx, Y + 6, z - 1, scarf);
        }
        put(plan, x + 1, Y + 5, z - 2, scarf);
        put(plan, x + 1, Y + 4, z - 2, scarf);
        put(plan, x - 1, Y + 8, z - 1, Material.BLACK_CONCRETE);
        put(plan, x + 1, Y + 8, z - 1, Material.BLACK_CONCRETE);
        put(plan, x, Y + 7, z - 2, Material.ORANGE_CONCRETE);
        put(plan, x, Y + 2, z - 2, Material.BLACK_CONCRETE);
        put(plan, x, Y + 4, z - 1, Material.BLACK_CONCRETE);
        for (int side : new int[]{-1, 1}) {
            put(plan, x + side * 2, Y + 5, z, Material.SPRUCE_FENCE);
            put(plan, x + side * 3, Y + 6, z, Material.SPRUCE_FENCE);
            put(plan, x + side * 3, Y + 5, z, Material.SPRUCE_FENCE);
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx * dx + dz * dz <= 5) {
                    put(plan, x + dx, Y + 9, z + dz, Material.BLACK_CONCRETE);
                }
                if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                    put(plan, x + dx, Y + 10, z + dz, scarf);
                    put(plan, x + dx, Y + 11, z + dz, Material.BLACK_CONCRETE);
                }
            }
        }
    }

    private static final Material[] LIGHTS = {
        Material.LIGHT_BLUE_STAINED_GLASS, Material.YELLOW_STAINED_GLASS,
        Material.RED_STAINED_GLASS, Material.LIME_STAINED_GLASS
    };

    static java.util.List<org.bukkit.entity.BlockDisplay> garlands(World world, boolean imported,
            java.util.List<org.bukkit.entity.BlockDisplay> fixtures) {
        var bulbs = new java.util.ArrayList<org.bukkit.entity.BlockDisplay>();
        int base = imported ? 99 : 64;
        int[] depths = imported ? new int[]{10, 19, 23} : new int[]{-6, 4, 16};
        for (int z : depths) {
            boolean firstImportedSpan = imported && z == depths[0];
            Location left = postSite(world, base, z, -1, firstImportedSpan);
            Location right = postSite(world, base, z, 1, false);
            if (left == null || right == null) continue;
            double leftHeight = firstImportedSpan ? 4.2 : 5.16;
            double rightHeight = 5.16;
            for (Location post : java.util.List.of(left, right)) {
                double height = post == left ? leftHeight : rightHeight;
                fixtures.add(display(post.clone().add(-.36, 0, -.36), Material.POLISHED_DEEPSLATE, .72f, .36f, .72f));
                fixtures.add(display(post.clone().add(-.19, .36, -.19), Material.STRIPPED_DARK_OAK_LOG, .38f, (float) height - .36f, .38f));
                fixtures.add(display(post.clone().add(-.29, height - .08, -.29), Material.CUT_COPPER, .58f, .25f, .58f));
                fixtures.add(display(post.clone().add(-.2, height + .18, -.2), Material.LANTERN, .40f, .45f, .40f));
            }
            int segments = (int) Math.ceil(right.getX() - left.getX());
            Location leftAnchor = left.clone().add(0, leftHeight, 0);
            Location rightAnchor = right.clone().add(0, rightHeight, 0);
            Location prev = leftAnchor;
            for (int index = 1; index <= segments; index++) {
                Location next = cable(leftAnchor, rightAnchor, (double) index / segments);
                var direction = next.toVector().subtract(prev.toVector());
                var rotation = new org.joml.Quaternionf().rotateZ((float) Math.atan2(-direction.getX(), direction.getY()));
                fixtures.add(display(prev.clone().add(0, 0, -.035), Material.DARK_OAK_PLANKS,
                    .07f, (float) direction.length() + .025f, .07f, rotation));
                if (index < segments) {
                    fixtures.add(display(next.clone().add(-.03, -.18, -.03), Material.IRON_BLOCK, .06f, .18f, .06f));
                    var bulb = display(next.clone().add(-.15, -.43, -.15), LIGHTS[bulbs.size() % LIGHTS.length],
                        .30f, .29f, .30f);
                    bulb.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                    bulbs.add(bulb);
                }
                prev = next;
            }
        }
        return bulbs;
    }

    private static Location postSite(World world, int base, int z, int side, boolean firstLeft) {
        int[] widths = firstLeft ? new int[]{7, 8, 6, 5} : new int[]{6, 7, 5, 8};
        for (int dy : new int[]{0, -1, 1, -2, 2}) {
            for (int width : widths) {
                var at = new Location(world, side * width + .5, base + dy, z + .5);
                if (!at.clone().subtract(0, 1, 0).getBlock().getType().isOccluding()) continue;
                boolean clear = true;
                for (int y = 0; y <= 5; y++) {
                    var block = at.clone().add(0, y, 0).getBlock();
                    if ((!block.isEmpty() && !(y == 0 && block.getType() == Material.SNOW)) || block.isLiquid()) {
                        clear = false;
                        break;
                    }
                }
                if (clear) return at;
            }
        }
        return null;
    }

    private static Location cable(Location left, Location right, double progress) {
        return left.clone().add((right.getX() - left.getX()) * progress,
            (right.getY() - left.getY()) * progress - 3.2 * progress * (1 - progress), 0);
    }

    static org.bukkit.entity.BlockDisplay display(Location at, Material material, float width, float height, float depth) {
        return display(at, material, width, height, depth, new org.joml.Quaternionf());
    }

    private static org.bukkit.entity.BlockDisplay display(Location at, Material material, float width, float height,
            float depth, org.joml.Quaternionf rotation) {
        Location origin = at.clone();
        origin.setYaw(0);
        origin.setPitch(0);
        return origin.getWorld().spawn(origin, org.bukkit.entity.BlockDisplay.class, entity -> {
            entity.setBlock(material.createBlockData());
            entity.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), rotation,
                new org.joml.Vector3f(width, height, depth), new org.joml.Quaternionf()));
            entity.setViewRange(.85f);
            entity.setPersistent(false);
        });
    }

    static void twinkle(java.util.List<org.bukkit.entity.BlockDisplay> bulbs, int frame, boolean midnight) {
        for (int index = 0; index < bulbs.size(); index++) {
            var bulb = bulbs.get(index);
            if (!bulb.isValid()) continue;
            if (midnight) {
                Material glass = switch (Math.floorMod(index + frame, 3)) {
                    case 0 -> Material.CYAN_STAINED_GLASS;
                    case 1 -> Material.LIME_STAINED_GLASS;
                    default -> Material.PURPLE_STAINED_GLASS;
                };
                bulb.setBlock(glass.createBlockData());
                continue;
            }
            if ((index + frame / 3) % 3 != 0) continue;
            bulb.setBlock(LIGHTS[Math.floorMod(index + frame / 3, LIGHTS.length)].createBlockData());
        }
    }

    static void particles(JavaPlugin plugin, World world) {
        if (!world.getPersistentDataContainer().has(new NamespacedKey(plugin, MARKER), PersistentDataType.BYTE)) return;
        Location canopy = new Location(world, X + .5, Y + 10, Z + .5);
        for (var player : world.getPlayers()) {
            if (player.getLocation().distanceSquared(canopy) <= 34 * 34) {
                player.spawnParticle(Particle.SNOWFLAKE, canopy, 32, 6, 5, 6, .018);
            }
        }
    }
}
