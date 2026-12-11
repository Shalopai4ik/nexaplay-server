import fr.xephi.authme.api.v3.AuthMeApi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Banner;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;
import ru.yourserver.events.EventServerCore;

import java.util.*;

public final class NexaWinterLobby extends JavaPlugin implements Listener {
    private static final String WORLD = "world_lobby";
    private static final int FLOOR = 63;
    private static final int RADIUS = 42;
    private static final String CHIMES = "chimes";
    private static final Map<UUID, String> BUILDERS = Map.of(
        UUID.fromString("66d6228d-79e6-320c-bbfa-786795465ab4"), "Anikey",
        UUID.fromString("e08f9244-3949-37f0-ba75-1cc5cea2e598"), "dmk_nya"
    );
    private final Map<UUID, Particle> trails = new HashMap<>();
    private final List<Runnable> restoreBuildHandlers = new ArrayList<>();
    private NamespacedKey landmark;
    private final List<org.bukkit.entity.BlockDisplay> festiveLights = new ArrayList<>();
    private final List<org.bukkit.entity.BlockDisplay> festiveFixtures = new ArrayList<>();
    private int festiveFrame;

    @Override public void onEnable() {
        landmark = new NamespacedKey(this, "landmark");
        getServer().getPluginManager().registerEvents(this, this);
        allowCoreBuilders(BlockBreakEvent.getHandlerList());
        allowCoreBuilders(BlockPlaceEvent.getHandlerList());
        if (restoreBuildHandlers.size() == 2) {
            getLogger().info("Authenticated lobby building enabled for Anikey and dmk_nya");
        } else {
            getLogger().warning("Expected two event-core lobby build handlers");
        }
        getCommand("winter").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player && ready(player)) openGadgets(player);
            return true;
        });
        getServer().getScheduler().runTaskLater(this, this::prepare, 20);
        getServer().getScheduler().runTaskTimer(this, this::effects, 40, 12);
    }

    @Override public void onDisable() {
        festiveLights.forEach(Entity::remove);
        festiveFixtures.forEach(Entity::remove);
        restoreBuildHandlers.forEach(Runnable::run);
        restoreBuildHandlers.clear();
    }

    private void allowCoreBuilders(HandlerList handlers) {
        var core = EventServerCore.get();
        for (RegisteredListener original : handlers.getRegisteredListeners()) {
            if (original.getPlugin() != core || original.getListener() != core.lobby()) continue;
            RegisteredListener replacement = new RegisteredListener(
                original.getListener(),
                (listener, event) -> {
                    BlockEvent change = (BlockEvent) event;
                    Player player = change instanceof BlockBreakEvent breaking
                        ? breaking.getPlayer() : ((BlockPlaceEvent) change).getPlayer();
                    if (!canBuild(change, player)) original.callEvent(event);
                },
                original.getPriority(), core, original.isIgnoringCancelled()
            );
            handlers.unregister(original);
            handlers.register(replacement);
            restoreBuildHandlers.add(() -> {
                handlers.unregister(replacement);
                if (core.isEnabled()) handlers.register(original);
            });
        }
    }

    private boolean externalMap() {
        return new java.io.File(getDataFolder(), "external-map").isFile();
    }

    private void prepare() {
        if (externalMap()) {
            World imported = Bukkit.getWorld(WORLD);
            if (imported == null) {
                getLogger().warning("Imported NexaPlay lobby world is missing");
                return;
            }
            imported.setSpawnLocation(EventServerCore.get().lobby().spawn());
            imported.setPVP(false);
            imported.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            imported.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            imported.setStorm(false);
            WinterDecor.apply(this, imported);
            WinterDecor.sculptures(this, imported);
            installGarlands(imported, true);
            if (getServer().getPluginManager().isPluginEnabled("Citizens")) ModeNpc.install(this, imported);
            getLogger().info("Using the imported NexaPlay lobby map");
            return;
        }
        World world = Bukkit.getWorld(WORLD);
        if (world == null) {
            getLogger().warning("Lobby world is missing");
            return;
        }
        NamespacedKey built = new NamespacedKey(this, "winter_plaza_v1");
        if (world.getPersistentDataContainer().has(built, PersistentDataType.BYTE)) {
            prepareChimesNpc(world);
            installGarlands(world, false);
            return;
        }
        for (Entity entity : world.getEntities()) {
            if (entity.getPersistentDataContainer().has(landmark, PersistentDataType.STRING)) entity.remove();
        }
        plaza(world);
        tree(world, 0, 12, 11);
        for (int side : new int[]{-1, 1}) {
            portal(world, side * 18, 10, side < 0);
            chalet(world, side * 29, 24);
            for (int z : new int[]{-25, -8, 28}) tree(world, side * 32, z, 5);
            for (int z : new int[]{-16, -3, 21}) lanternPost(world, side * 7, z);
            for (int z : new int[]{-1, 5, 19}) banner(world, side * 10, z, side < 0);
        }
        sign(world);
        text(world, 0, 69, 5, "❄  Новогоднее лобби  ❄", NamedTextColor.AQUA);
        text(world, 0, 68, 5, "Выбери режим у NPC или открой /winter", NamedTextColor.WHITE);
        npc(world, 0, -12, EntityType.SNOW_GOLEM, "gadgets", "Праздничные гаджеты", NamedTextColor.AQUA);
        world.setSpawnLocation(new Location(world, 0.5, 64, 0.5));
        world.setPVP(false);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setTime(12500);
        world.setStorm(false);
        world.setThundering(false);
        world.getPersistentDataContainer().set(built, PersistentDataType.BYTE, (byte)1);
        prepareChimesNpc(world);
        installGarlands(world, false);
        world.save();
        getLogger().info("Winter plaza ready with three NPCs");
    }

    private void installGarlands(World world, boolean imported) {
        festiveLights.addAll(WinterDecor.garlands(world, imported, festiveFixtures));
        getLogger().info("Winter plaza garlands ready: " + festiveLights.size() + " suspended lights");
    }

    void trackFixture(org.bukkit.entity.BlockDisplay fixture) {
        festiveFixtures.add(fixture);
    }

    private void prepareChimesNpc(World world) {
        Location[] spots = {
            new Location(world, 6.5, FLOOR + 1, 4.5, 150, 0),
            new Location(world, -5.5, FLOOR + 1, 4.5, -150, 0),
            new Location(world, 4.5, FLOOR + 1, 7.5, 150, 0)
        };
        Villager model = null;
        TextDisplay sign = null;
        Set<Chunk> chunks = new HashSet<>();
        for (Location spot : spots) chunks.add(spot.getChunk());
        for (Chunk chunk : chunks) {
            for (Entity entity : chunk.getEntities()) {
                String id = entity.getPersistentDataContainer().get(landmark, PersistentDataType.STRING);
                if (CHIMES.equals(id) && entity instanceof Villager villager) model = villager;
                else if ("chimes-label".equals(id) && entity instanceof TextDisplay display) sign = display;
            }
        }
        if (model == null) {
            Location spot = Arrays.stream(spots).filter(at -> at.getBlock().isPassable()
                && at.clone().add(0, 1, 0).getBlock().isPassable()
                && at.clone().subtract(0, 1, 0).getBlock().getType().isSolid()).findFirst().orElse(null);
            if (spot == null) {
                getLogger().warning("No clear position for the Chimes NPC near the lobby spawn");
                return;
            }
            model = world.spawn(spot, Villager.class, villager -> {
                villager.setProfession(Villager.Profession.LIBRARIAN);
                villager.setVillagerType(Villager.Type.SNOW);
                villager.setAI(false);
                villager.setInvulnerable(true);
                villager.setSilent(true);
                villager.setCollidable(false);
                villager.setPersistent(true);
                villager.getPersistentDataContainer().set(landmark, PersistentDataType.STRING, CHIMES);
            });
        }
        Location above = model.getLocation().add(0, 2.5, 0);
        if (sign == null) {
            world.spawn(above, TextDisplay.class, display -> {
                display.text(Component.text("Бой курантов", NamedTextColor.AQUA)
                    .append(Component.newline()).append(Component.text("ПКМ • открыть меню", NamedTextColor.WHITE)));
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setPersistent(true);
                display.getPersistentDataContainer().set(landmark, PersistentDataType.STRING, "chimes-label");
            });
        }
        Location at = model.getLocation();
        getLogger().info("Chimes lobby NPC ready at " + at.getX() + ", " + at.getY() + ", " + at.getZ());
    }

    private void plaza(World world) {
        for (int x = -RADIUS; x <= RADIUS; x++) for (int z = -RADIUS; z <= RADIUS; z++) {
            if (Math.abs(x) + Math.abs(z) > 72) continue;
            boolean edge = Math.max(Math.abs(x), Math.abs(z)) == RADIUS || Math.abs(x) + Math.abs(z) == 72;
            boolean radial = Math.abs(x) <= 4 || Math.abs(z - 10) <= 3;
            boolean circle = x * x + (z - 10) * (z - 10) <= 19 * 19;
            Material paving = edge ? Material.POLISHED_DEEPSLATE
                : radial ? (Math.floorMod(x + z, 4) == 0 ? Material.SEA_LANTERN : Material.SMOOTH_QUARTZ)
                : circle ? (Math.floorMod(x - z, 5) == 0 ? Material.PACKED_ICE : Material.POLISHED_DIORITE)
                : Material.SNOW_BLOCK;
            set(world, x, FLOOR - 1, z, Material.POLISHED_DEEPSLATE);
            set(world, x, FLOOR, z, paving);
            if (edge) set(world, x, FLOOR + 1, z, Material.DEEPSLATE_BRICK_WALL);
        }
        for (int x = -24; x <= -13; x++) for (int z = -24; z <= -14; z++) {
            double oval = Math.pow((x + 18.5) / 5.5, 2) + Math.pow((z + 19) / 5.0, 2);
            if (oval <= 1)
                set(world, x, FLOOR, z, oval > .69 ? Material.BLUE_ICE : Material.PACKED_ICE);
        }
        for (int x : new int[]{-24, 24}) {
            for (int i = -2; i <= 2; i++) {
                gift(world, x + i, 6 + Math.abs(i), (i & 1) == 0);
            }
        }
    }

    private void tree(World world, int x, int z, int height) {
        for (int y = 1; y <= height; y++) set(world, x, FLOOR + y, z, Material.SPRUCE_LOG);
        for (int y = 3; y <= height; y++) {
            int tier = height - y;
            int radius = Math.min(5, (tier + 2) / 2 - (y % 3 == 0 ? 0 : 1));
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if ((dx == 0 && dz == 0) || Math.abs(dx) + Math.abs(dz) > radius + 1) continue;
                int ornament = Math.floorMod(dx * 7 + dz * 13 + y * 17, 17);
                Material material = switch (ornament) {
                    case 0 -> Material.RED_CONCRETE;
                    case 1 -> Material.SHROOMLIGHT;
                    case 2 -> Material.CYAN_CONCRETE;
                    case 3 -> Material.SNOW_BLOCK;
                    default -> Material.SPRUCE_LEAVES;
                };
                if (material == Material.SPRUCE_LEAVES) {
                    var leaves = (org.bukkit.block.data.type.Leaves) material.createBlockData();
                    leaves.setPersistent(true);
                    world.getBlockAt(x + dx, FLOOR + y, z + dz).setBlockData(leaves, false);
                } else set(world, x + dx, FLOOR + y, z + dz, material);
            }
        }
        int top = FLOOR + height + 1;
        set(world, x, top, z, Material.SHROOMLIGHT);
        set(world, x, top + 1, z, Material.GOLD_BLOCK);
        if (height > 5) {
            for (int direction : new int[]{-1, 1}) {
                set(world, x + direction, top, z, Material.GOLD_BLOCK);
                set(world, x, top, z + direction, Material.GOLD_BLOCK);
                gift(world, x + direction * 3, z - 3, direction > 0);
                gift(world, x + direction * 2, z + 4, direction < 0);
            }
        }
    }

    private void gift(World world, int x, int z, boolean red) {
        set(world, x, FLOOR + 1, z, red ? Material.RED_WOOL : Material.CYAN_WOOL);
        set(world, x, FLOOR + 2, z, red ? Material.YELLOW_CARPET : Material.WHITE_CARPET);
    }

    private void portal(World world, int x, int z, boolean desert) {
        Material wall = desert ? Material.CUT_SANDSTONE : Material.POLISHED_BLACKSTONE_BRICKS;
        Material trim = desert ? Material.ORANGE_TERRACOTTA : Material.CRIMSON_PLANKS;
        for (int dx = -4; dx <= 4; dx++) for (int dz = -3; dz <= 4; dz++)
            set(world, x + dx, FLOOR, z + dz, Math.abs(dx) == 4 ? trim : wall);
        for (int side : new int[]{-1, 1}) {
            for (int y = 1; y <= 6; y++) {
                set(world, x + side * 4, FLOOR + y, z + 3, y == 3 ? trim : wall);
                if (y < 5) set(world, x + side * 3, FLOOR + y, z + 3, trim);
            }
            set(world, x + side * 4, FLOOR + 7, z + 3, Material.LANTERN);
        }
        for (int dx = -3; dx <= 3; dx++) {
            set(world, x + dx, FLOOR + 6, z + 3, wall);
            set(world, x + dx, FLOOR + 7, z + 3, Material.SNOW_BLOCK);
        }
        set(world, x, FLOOR + 6, z + 2, desert ? Material.SHROOMLIGHT : Material.REDSTONE_LAMP);
        npc(world, x, z, desert ? EntityType.HUSK : EntityType.SKELETON,
            desert ? "desert" : "blood", desert ? "Королевская битва" : "Кровавая луна",
            desert ? NamedTextColor.GOLD : NamedTextColor.RED);
    }

    private void chalet(World world, int x, int z) {
        for (int dx = -5; dx <= 5; dx++) for (int dz = -4; dz <= 4; dz++) {
            set(world, x + dx, FLOOR, z + dz, Material.SPRUCE_PLANKS);
            if (Math.abs(dx) != 5 && Math.abs(dz) != 4) continue;
            for (int y = 1; y <= 4; y++) {
                if (dz == -4 && Math.abs(dx) <= 1 && y <= 3) continue;
                boolean windows = (y == 2 || y == 3) && (Math.abs(dx) == 3 || Math.abs(dz) == 2);
                set(world, x + dx, FLOOR + y, z + dz, windows ? Material.LIGHT_BLUE_STAINED_GLASS
                    : Math.abs(dx) == 5 && Math.abs(dz) == 4 ? Material.STRIPPED_SPRUCE_LOG : Material.SPRUCE_PLANKS);
            }
        }
        for (int dx = -6; dx <= 6; dx++) for (int dz = -5; dz <= 5; dz++) {
            int y = FLOOR + 5 + (6 - Math.abs(dx)) / 2;
            set(world, x + dx, y, z + dz, Material.DARK_OAK_PLANKS);
            set(world, x + dx, y + 1, z + dz, Material.SNOW_BLOCK);
        }
        for (int y = 5; y <= 9; y++) set(world, x + 2, FLOOR + y, z + 2, Material.BRICKS);
        set(world, x + 2, FLOOR + 10, z + 2, Material.CAMPFIRE);
        for (int dx : new int[]{-2, 2}) set(world, x + dx, FLOOR + 1, z - 5, Material.LANTERN);
    }

    private void banner(World world, int x, int z, boolean blue) {
        set(world, x, FLOOR + 1, z, blue ? Material.CYAN_BANNER : Material.RED_BANNER);
        Banner banner = (Banner)world.getBlockAt(x, FLOOR + 1, z).getState();
        banner.addPattern(new Pattern(DyeColor.WHITE, PatternType.RHOMBUS));
        banner.addPattern(new Pattern(blue ? DyeColor.BLUE : DyeColor.BROWN, PatternType.BORDER));
        banner.update(true, false);
    }

    private void lanternPost(World world, int x, int z) {
        set(world, x, FLOOR + 1, z, Material.POLISHED_DEEPSLATE);
        for (int y = 2; y <= 4; y++) set(world, x, FLOOR + y, z, Material.DARK_OAK_FENCE);
        set(world, x, FLOOR + 5, z, Material.LANTERN);
    }

    private void sign(World world) {
        String[][] letters = {
            {"#...#","##..#","#.#.#","#..##","#...#"},
            {"#####","#....","####.","#....","#####"},
            {"#...#",".#.#.","..#..",".#.#.","#...#"},
            {".###.","#...#","#####","#...#","#...#"},
            {"####.","#...#","####.","#....","#...."},
            {"#....","#....","#....","#....","#####"},
            {".###.","#...#","#####","#...#","#...#"},
            {"#...#",".#.#.","..#..","..#..","..#.."}
        };
        for (int x = -25; x <= 25; x++) for (int y = 10; y <= 16; y++)
            set(world, x, FLOOR + y, 33, (Math.abs(x) == 25 || y == 10 || y == 16)
                ? Material.PACKED_ICE : Material.CYAN_TERRACOTTA);
        for (int t = 0; t < letters.length; t++) for (int row = 0; row < 5; row++) for (int column = 0; column < 5; column++) {
            if (letters[t][row].charAt(column) == '#')
                set(world, 23 - t * 6 - column, FLOOR + 15 - row, 32,
                    t < 4 ? Material.SEA_LANTERN : Material.SHROOMLIGHT);
        }
        for (int x : new int[]{-25,25}) for (int y = 1; y <= 9; y++)
            set(world, x, FLOOR + y, 33, Material.POLISHED_DEEPSLATE);
    }

    private void npc(World world, int x, int z, EntityType type, String id, String title, NamedTextColor color) {
        Location location = new Location(world, x + .5, FLOOR + 1, z + .5, z > 0 ? 180 : 0, 0);
        LivingEntity model = (LivingEntity)world.spawnEntity(location, type);
        model.setAI(false);
        model.setSilent(true);
        model.setInvulnerable(true);
        model.setPersistent(true);
        model.setRemoveWhenFarAway(false);
        model.setCollidable(false);
        model.setVisualFire(false);
        model.getPersistentDataContainer().set(landmark, PersistentDataType.STRING, id);
        if (model instanceof Mob mob) {
            mob.getEquipment().setHelmet(new ItemStack(id.equals("gadgets") ? Material.CARVED_PUMPKIN : Material.LEATHER_HELMET));
            if (!id.equals("gadgets")) mob.getEquipment().setItemInMainHand(new ItemStack(
                id.equals("desert") ? Material.GOLDEN_SWORD : Material.BOW));
        }
        text(world, x, FLOOR + 4.1, z, title, color);
        text(world, x, FLOOR + 3.15, z, "ПКМ • " + (id.equals("gadgets") ? "открыть" : "играть"), NamedTextColor.WHITE);
    }

    private void text(World world, int x, double y, int z, String value, NamedTextColor color) {
        world.spawn(new Location(world, x + .5, y, z + .5), TextDisplay.class, display -> {
            display.text(Component.text(value, color));
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.getPersistentDataContainer().set(landmark, PersistentDataType.STRING, "label");
        });
    }

    private boolean ready(Player player) {
        return player.getWorld().getName().equals(WORLD) && AuthMeApi.getInstance().isAuthenticated(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void clickNpc(PlayerInteractEntityEvent event) {
        String id = event.getRightClicked().getPersistentDataContainer().get(landmark, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND) return;
        useMode(player, id);
    }

    void useMode(Player player, String id) {
        if (!ready(player)) return;
        if (id.equals("gadgets")) {
            openGadgets(player);
        } else if (id.equals(CHIMES)) {
            player.playSound(player.getLocation(), Sound.BLOCK_BELL_USE, .55f, 1.2f);
            player.performCommand("nexaextras:chimesmenu");
        } else if (id.equals("desert") || id.equals("blood")) {
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .7f, 1.2f);
            if (id.equals("desert")) EventServerCore.get().games().desert().openMenu(player, false);
            else ru.yourserver.events.desertbr.EventParties.enterBlood(player);
        }
    }

    private static final class GadgetMenu implements InventoryHolder {
        private final Inventory inventory = Bukkit.createInventory(this, 9, Component.text("NexaPlay • Зимние гаджеты"));
        @Override public Inventory getInventory() { return inventory; }
    }

    private void openGadgets(Player player) {
        Inventory menu = new GadgetMenu().getInventory();
        menu.setItem(1, icon(Material.SNOWBALL, "След из снежинок"));
        menu.setItem(3, icon(Material.AMETHYST_SHARD, "След из искр"));
        menu.setItem(5, icon(Material.FIREWORK_STAR, "Праздничное конфетти"));
        menu.setItem(7, icon(Material.BARRIER, "Выключить след"));
        player.openInventory(menu);
    }

    private ItemStack icon(Material material, String name) {
        ItemStack item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.AQUA));
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void gadgetClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof GadgetMenu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !ready(player)) return;
        switch (event.getRawSlot()) {
            case 1 -> trails.put(player.getUniqueId(), Particle.SNOWFLAKE);
            case 3 -> trails.put(player.getUniqueId(), Particle.END_ROD);
            case 5 -> {
                player.getWorld().spawnParticle(Particle.FIREWORK, player.getLocation().add(0, 1.5, 0), 24, .4, .4, .4, .08);
                player.playSound(player.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, .6f, 1.2f);
            }
            case 7 -> trails.remove(player.getUniqueId());
            default -> { return; }
        }
        player.closeInventory();
    }

    @EventHandler
    public void gadgetDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof GadgetMenu) event.setCancelled(true);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) { trails.remove(event.getPlayer().getUniqueId()); }

    @EventHandler
    public void move(PlayerMoveEvent event) {
        if (!event.getPlayer().getWorld().getName().equals(WORLD) || event.getTo().getY() >= FLOOR - 5 || !ready(event.getPlayer())) return;
        event.setTo(externalMap() ? EventServerCore.get().lobby().spawn()
            : new Location(event.getPlayer().getWorld(), .5, 64, .5));
    }

    @EventHandler
    public void breaks(BlockBreakEvent event) {
        if (event.getBlock().getWorld().getName().equals(WORLD) && !canBuild(event, event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void places(BlockPlaceEvent event) {
        if (event.getBlock().getWorld().getName().equals(WORLD) && !canBuild(event, event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    private boolean canBuild(BlockEvent event, Player player) {
        return event.getBlock().getWorld().getName().equals(WORLD)
            && player.getName().equalsIgnoreCase(BUILDERS.get(player.getUniqueId()))
            && ready(player);
    }

    @EventHandler
    public void damage(EntityDamageEvent event) {
        if (event.getEntity().getWorld().getName().equals(WORLD)) event.setCancelled(true);
    }

    private void effects() {
        World world = Bukkit.getWorld(WORLD);
        if (world == null || world.getPlayers().isEmpty()) return;
        if (!externalMap()) {
            world.spawnParticle(Particle.SNOWFLAKE, new Location(world, 0, 72, 9), 36, 12, 3, 12, .01);
            world.spawnParticle(Particle.END_ROD, new Location(world, .5, 76, 12.5), 5, .4, .4, .4, .01);
        }
        if (externalMap()) WinterDecor.particles(this, world);
        festiveFrame++;
        boolean midnight = world.hasMetadata("nexaplay-midnight");
        if (midnight || festiveFrame % 3 == 0) WinterDecor.twinkle(festiveLights, festiveFrame, midnight);
        if (festiveFrame % 5 == 0) {
            Location tree = externalMap() ? new Location(world, 10.5, 114.5, 16.5)
                : new Location(world, .5, 76.5, 12.5);
            for (Player player : world.getPlayers()) {
                if (player.getLocation().distanceSquared(tree) < 28 * 28) {
                    player.spawnParticle(Particle.END_ROD, tree, 5, .55, .45, .55, .012);
                }
            }
        }
        for (Player player : world.getPlayers()) {
            Particle trail = trails.get(player.getUniqueId());
            if (trail != null && ready(player))
                world.spawnParticle(trail, player.getLocation().add(0, .35, 0), 5, .2, .25, .2, .01);
        }
    }

    private void set(World world, int x, int y, int z, Material material) {
        world.getBlockAt(x, y, z).setType(material, false);
    }
}
