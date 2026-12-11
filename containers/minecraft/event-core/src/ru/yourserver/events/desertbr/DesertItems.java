package ru.yourserver.events.desertbr;

import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Container;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Interaction;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import ru.yourserver.events.EventServerCore;

final class DesertItems implements Listener {
    private static final NamespacedKey ARTIFACT = new NamespacedKey("event-server-core", "desert_artifact");

    enum Artifact {
        STAFF(Material.BLAZE_ROD, "Посох песчаного вихря", "Подбрасывает и отталкивает врагов поблизости", 12),
        CAMEL(Material.LEAD, "Призыв верблюда", "Верблюд на двоих · до 35 с, до удара или спешивания", 35),
        BOTTLE(Material.HONEY_BOTTLE, "Буря в бутылке", "Ослабляет обзор и замедляет преследователей", 10),
        FILTER(Material.ECHO_SHARD, "Амулет дюнного странника", "9 с без дебаффов бури. Урон сохраняется", 15),
        DASH(Material.RABBIT_FOOT, "Песчаный рывок", "Рывок вперёд между укрытиями", 8),
        GUST(Material.WIND_CHARGE, "Порыв дюны", "Рывок и отталкивание без урона · один заряд", 12),
        BEACON(Material.PAPER, "Свиток песчаного маяка", "Кольцо-ориентир и подсветка на 4 с", 15);

        final Material icon;
        final String title;
        final String effect;
        final int cooldown;

        Artifact(Material icon, String title, String effect, int cooldown) {
            this.icon = icon;
            this.title = title;
            this.effect = effect;
            this.cooldown = cooldown;
        }

        ItemStack item() {
            ItemStack item = new ItemStack(icon);
            item.editMeta(meta -> {
                meta.displayName(DesertMenu.text(title, DesertMenu.GOLD));
                meta.lore(List.of(DesertMenu.text(effect, DesertMenu.LIGHT),
                    Component.text("ПКМ · один заряд · перезарядка " + cooldown + " с")));
                meta.setMaxStackSize(1);
                meta.getPersistentDataContainer().set(ARTIFACT, PersistentDataType.STRING, name());
            });
            return item;
        }

        static Artifact read(ItemStack stack) {
            if (stack == null || !stack.hasItemMeta()) return null;
            String name = stack.getItemMeta().getPersistentDataContainer().get(ARTIFACT, PersistentDataType.STRING);
            if (name == null) return null;
            for (Artifact artifact : values()) if (artifact.name().equals(name)) return artifact;
            return null;
        }
    }

    private record ChestPosition(int x, int y, int z) {}
    private record Mount(Camel camel, int expires) {}
    private record Store(Block chest, Block lever, List<Block> bars) {}
    private record Cache(BlockDisplay display, Interaction target, Loot loot, boolean ticket, int spawned) {}
    private Store store;
    private boolean storeOpened;
    private Cache cache;

    private static final class Loot implements InventoryHolder {
        final Location location;
        final Inventory inventory;

        Loot(Location location, String title) {
            this.location = location;
            inventory = Bukkit.createInventory(this, 27, DesertMenu.text(title, DesertMenu.GOLD));
        }

        public Inventory getInventory() { return inventory; }
    }

    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final Map<ChestPosition, Loot> chests = new HashMap<>();
    private final Map<Location, org.bukkit.block.BrushableBlock> brushedSites = new HashMap<>();
    private final Map<UUID, Mount> mounts = new HashMap<>();
    private final Map<UUID, EnumMap<Artifact, Integer>> cooldowns = new HashMap<>();

    DesertItems(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
        Bukkit.getScheduler().runTaskTimer(plugin, this::checkMounts, 20, 20);
    }

    private void prepareStore(org.bukkit.World world) {
        String raw = world.getPersistentDataContainer().get(
            new NamespacedKey("desertarena", "desert_br_refuge_12"), PersistentDataType.STRING);
        if (raw == null) return;
        String[] xyz = raw.split(",");
        if (xyz.length != 3) return;
        int x, y, z;
        try {
            x = Integer.parseInt(xyz[0]);
            y = Integer.parseInt(xyz[1]);
            z = Integer.parseInt(xyz[2]);
        } catch (NumberFormatException e) {
            plugin.getLogger().warning("Invalid coordinates for the desert storeroom: " + raw);
            return;
        }
        Block chest = world.getBlockAt(x + 2, y, z + 1);
        Block lever = world.getBlockAt(x - 2, y + 1, z);
        List<Block> bars = List.of(world.getBlockAt(x + 1, y, z + 1), world.getBlockAt(x + 1, y + 1, z + 1));
        // Remove the previous managed fixtures if Paper stopped mid-round.
        if (lever.getBlockData() instanceof Switch handle && handle.getFacing() == BlockFace.EAST
            && handle.getAttachedFace() == Switch.AttachedFace.WALL
            && bars.stream().allMatch(block -> block.isEmpty() || block.getType() == Material.IRON_BARS)) {
            lever.setType(Material.AIR, false);
            bars.stream().filter(block -> block.getType() == Material.IRON_BARS)
                .forEach(block -> block.setType(Material.AIR, false));
        }
        if (!(chest.getState() instanceof Chest) || !lever.isEmpty()
            || !lever.getRelative(BlockFace.WEST).getType().isSolid() || bars.stream().anyMatch(block -> !block.isEmpty())) {
            plugin.getLogger().warning("Desert storeroom is obstructed at " + raw);
            return;
        }
        store = new Store(chest, lever, bars);
        storeOpened = false;
        var handle = (Switch) Material.LEVER.createBlockData();
        handle.setAttachedFace(Switch.AttachedFace.WALL);
        handle.setFacing(BlockFace.EAST);
        lever.setBlockData(handle, false);
        var grille = (org.bukkit.block.data.MultipleFacing) Material.IRON_BARS.createBlockData();
        grille.setFace(BlockFace.NORTH, true);
        grille.setFace(BlockFace.SOUTH, true);
        bars.forEach(block -> block.setBlockData(grille, false));
        var notice = DesertMenu.text("Запертая кладовая · X " + x + ", Z " + z
            + " · рычаг внутри укрытия", DesertMenu.GOLD);
        game.players().forEach(player -> player.sendMessage(notice));
    }

    private void openStore(Player player) {
        if (storeOpened) return;
        storeOpened = true;
        store.bars.forEach(block -> block.setType(Material.AIR, false));
        if (store.lever.getBlockData() instanceof Switch handle) {
            handle.setPowered(true);
            store.lever.setBlockData(handle, false);
        }
        Location at = store.lever.getLocation().add(.5, .5, .5);
        at.getWorld().playSound(at, Sound.BLOCK_BELL_USE, 2.4f, .8f);
        at.getWorld().playSound(at, Sound.BLOCK_IRON_DOOR_OPEN, 1.5f, .85f);
        player.sendActionBar(DesertMenu.text("Кладовая открыта · звон слышен поблизости", DesertMenu.GOLD));
    }

    boolean spawnCaravanCache(Location at) {
        if (cache != null || !game.inSafeZone(at, 0)) return false;
        Loot loot = new Loot(at, "Тайник последнего каравана");
        loot.inventory.setItem(10, new ItemStack(Material.COOKED_BEEF, 4));
        loot.inventory.setItem(13, Artifact.FILTER.item());
        loot.inventory.setItem(16, Artifact.DASH.item());
        var display = at.getWorld().spawn(at.clone().add(-.5, 0, -.5), BlockDisplay.class, entity -> {
            entity.setBlock(Material.BARREL.createBlockData());
            entity.setPersistent(false);
        });
        var target = at.getWorld().spawn(at, Interaction.class, entity -> {
            entity.setInteractionHeight(1);
            entity.setInteractionWidth(1);
            entity.setResponsive(true);
            entity.setPersistent(false);
        });
        cache = new Cache(display, target, loot, at.getChunk().addPluginChunkTicket(plugin), Bukkit.getCurrentTick());
        return true;
    }

    void updateCaravanCache() {
        if (cache != null && (!game.inSafeZone(cache.loot.location, 0) || Bukkit.getCurrentTick() - cache.spawned >= 700))
            removeCaravanCache();
    }

    private void removeCaravanCache() {
        if (cache == null) return;
        for (var viewer : List.copyOf(cache.loot.inventory.getViewers())) viewer.closeInventory();
        cache.display.remove();
        cache.target.remove();
        if (cache.ticket) cache.loot.location.getChunk().removePluginChunkTicket(plugin);
        cache = null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void openCaravanCache(PlayerInteractEntityEvent event) {
        if (cache == null || !event.getRightClicked().equals(cache.target)) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND || !canLoot(player, cache.loot)) return;
        Location eyes = player.getEyeLocation();
        Vector towardCache = cache.loot.location.clone().add(0, .5, 0).toVector().subtract(eyes.toVector());
        if (towardCache.lengthSquared() > .0001 && eyes.getWorld().rayTraceBlocks(eyes, towardCache, towardCache.length(),
            org.bukkit.FluidCollisionMode.NEVER, true) != null) return;
        player.openInventory(cache.loot.inventory);
    }

    void prepareLoot(org.bukkit.World world) {
        prepareStore(world);
        var config = plugin.getConfig();
        double cx = config.getDouble("desert-br.border.center-x");
        double cz = config.getDouble("desert-br.border.center-z");
        double radius = Sandstorm.startRadius(config);
        for (int x = (int) Math.floor(cx - radius) >> 4; x <= ((int) Math.floor(cx + radius) >> 4); x++) {
            for (int z = (int) Math.floor(cz - radius) >> 4; z <= ((int) Math.floor(cz + radius) >> 4); z++) {
                if (!world.isChunkGenerated(x, z)) continue;
                for (var state : world.getChunkAt(x, z).getTileEntities()) {
                    if (state instanceof Chest || state.getType() == Material.BARREL)
                        lootAt(state.getBlock());
                }
            }
        }
    }

    private Loot lootAt(org.bukkit.block.Block block) {
        Location at = block.getLocation();
        boolean hasBrushes = false;
        if (block.getState() instanceof Chest chest) {
            if (chest.getInventory().getHolder() instanceof DoubleChest doubleChest
                && doubleChest.getLeftSide() instanceof Chest left) {
                at = left.getLocation();
                chest = left;
            }
            hasBrushes = chest.getLootTable() == null && chest.getSnapshotInventory().contains(Material.BRUSH);
        }
        Location origin = at.add(.5, .5, .5);
        var position = new ChestPosition(origin.getBlockX(), origin.getBlockY(), origin.getBlockZ());
        boolean digSupplies = hasBrushes;
        return chests.computeIfAbsent(position, key -> rollLoot(origin, digSupplies, store != null && store.chest.equals(block)));
    }

    private Loot rollLoot(Location at, boolean digSupplies, boolean storeroom) {
        var config = plugin.getConfig();
        double distance = Math.hypot(at.getX() - config.getDouble("desert-br.border.center-x"),
            at.getZ() - config.getDouble("desert-br.border.center-z"));
        DesertLoot.Tier tier = storeroom ? DesertLoot.Tier.PYRAMID : DesertLoot.Tier.at(distance, config);
        Loot loot = new Loot(at, storeroom ? "Кладовая укрытия" : tier.title);
        var slots = new java.util.ArrayList<Integer>();
        for (int slot = 0; slot < loot.inventory.getSize(); slot++) slots.add(slot);
        Collections.shuffle(slots);
        for (ItemStack item : DesertLoot.roll(tier, ThreadLocalRandom.current(), config))
            loot.inventory.setItem(slots.removeFirst(), item);
        if (digSupplies) {
            for (int i = 0; i < 3; i++) loot.inventory.setItem(slots.removeFirst(), new ItemStack(Material.BRUSH));
        }
        return loot;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void rememberDigSite(PlayerInteractEvent event) {
        if (!game.active(event.getPlayer()) || event.getAction() != Action.RIGHT_CLICK_BLOCK
            || event.useItemInHand() == Event.Result.DENY || event.useInteractedBlock() == Event.Result.DENY
            || event.getMaterial() != Material.BRUSH) return;
        var block = event.getClickedBlock();
        if (block != null && block.getState() instanceof org.bukkit.block.BrushableBlock sand)
            brushedSites.putIfAbsent(block.getLocation(), sand);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!game.active(player) || event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.RIGHT_CLICK_AIR) return;
        var block = event.getClickedBlock();
        if (store != null && block != null && block.equals(store.lever)) {
            if (event.useInteractedBlock() != Event.Result.DENY) {
                event.setCancelled(true);
                openStore(player);
            }
            return;
        }
        if (block != null && block.getState() instanceof Container) {
            if (event.useInteractedBlock() == Event.Result.DENY) return;
            event.setCancelled(true);
            if (store != null && block.equals(store.chest) && !storeOpened) {
                player.sendActionBar(DesertMenu.text("Кладовая заперта · рычаг на противоположной стене", DesertMenu.GOLD));
                return;
            }
            if (block.getType() != Material.CHEST && block.getType() != Material.TRAPPED_CHEST && block.getType() != Material.BARREL) return;
            if (block.getType() != Material.BARREL && block.getRelative(0, 1, 0).getType().isOccluding()) return;
            player.openInventory(lootAt(block).inventory);
            return;
        }
        if (block != null && event.useInteractedBlock() == Event.Result.DENY) return;
        Artifact artifact = Artifact.read(event.getItem());
        if (artifact == null) return;
        event.setCancelled(true);
        var personal = cooldowns.computeIfAbsent(player.getUniqueId(), key -> new EnumMap<>(Artifact.class));
        int now = Bukkit.getCurrentTick();
        int wait = personal.getOrDefault(artifact, now) - now;
        if (wait > 0) {
            player.sendActionBar(DesertMenu.text("Перезарядка · " + ((wait + 19) / 20) + " с", DesertMenu.GOLD));
            return;
        }
        if (!activate(player, artifact)) return;
        game.recordArtifact(player, artifact);
        player.getInventory().setItemInMainHand(null);
        personal.put(artifact, now + artifact.cooldown * 20);
        player.sendActionBar(DesertMenu.text(artifact.title + " · использовано", DesertMenu.GOLD));
    }

    private boolean activate(Player player, Artifact artifact) {
        Location at = player.getLocation();
        switch (artifact) {
            case STAFF -> push(player, 7, 1.35);
            case GUST -> {
                push(player, 4, .95);
                dash(player);
            }
            case DASH -> dash(player);
            case FILTER -> game.filter(player);
            case BOTTLE -> {
                for (Player enemy : game.players()) {
                    if (enemy == player || !game.active(enemy) || !player.hasLineOfSight(enemy)
                        || enemy.getLocation().distanceSquared(at) > 49) continue;
                    enemy.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 45, 0));
                    enemy.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 55, 1));
                }
            }
            case CAMEL -> {
                if (player.isInsideVehicle() || !at.clone().add(0, 2, 0).getBlock().isPassable()) return false;
                Camel camel = at.getWorld().spawn(at, Camel.class, entity -> {
                    entity.setTamed(true);
                    entity.getInventory().setSaddle(new ItemStack(Material.SADDLE));
                    entity.setPersistent(false);
                });
                if (!camel.addPassenger(player)) {
                    camel.remove();
                    return false;
                }
                mounts.put(player.getUniqueId(), new Mount(camel, Bukkit.getCurrentTick() + 35 * 20));
            }
            case BEACON -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 80, 0, false, false));
                for (int i = 0; i < 4; i++) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (game.active(player)) for (int point = 0; point < 20; point++) {
                            double angle = point * Math.TAU / 20;
                            Location marker = at.clone().add(3 * Math.cos(angle), .2, 3 * Math.sin(angle));
                            marker.getWorld().spawnParticle(Particle.DUST, marker, 1, 0, 0, 0, 0, DesertRank.sand(player));
                        }
                    }, i * 20L);
                }
            }
        }
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1, 0), 54, 2, .9, 2, 0, DesertRank.sand(player));
        player.playSound(at, Sound.ENTITY_BREEZE_SHOOT, .85f, .85f);
        return true;
    }

    private void push(Player player, double radius, double strength) {
        Location at = player.getLocation();
        for (Player target : game.players()) {
            if (target == player || !game.active(target) || !player.hasLineOfSight(target)
                || at.distanceSquared(target.getLocation()) > radius * radius) continue;
            Vector direction = target.getLocation().subtract(at).toVector().setY(0);
            if (direction.lengthSquared() < .001) direction = at.getDirection().setY(0);
            target.setVelocity(direction.normalize().multiply(strength).setY(.51));
        }
    }

    private void dash(Player player) {
        Vector direction = player.getLocation().getDirection().setY(0);
        if (direction.lengthSquared() > .001) player.setVelocity(direction.normalize().multiply(1.5).setY(.27));
    }

    @EventHandler(ignoreCancelled = true)
    public void camelTreat(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!game.active(player) || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Camel camel)
            || player.getInventory().getItemInMainHand().getType() != Material.CARROT
            || mounts.values().stream().noneMatch(mount -> mount.camel == camel)) return;
        event.setCancelled(true);
        camel.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 8 * 20, 0));
        var carrot = player.getInventory().getItemInMainHand();
        carrot.setAmount(carrot.getAmount() - 1);
        player.getInventory().setItemInMainHand(carrot);
        player.sendActionBar(DesertMenu.text("Верблюд ускорился на 8 с", DesertMenu.GOLD));
    }

    @EventHandler(ignoreCancelled = true)
    public void snowball(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball snowball) || !(snowball.getShooter() instanceof Player source)
            || !(event.getHitEntity() instanceof Player target) || !game.active(source) || !game.active(target)) return;
        Vector direction = snowball.getVelocity().setY(0);
        if (direction.lengthSquared() > .001) target.setVelocity(direction.normalize().multiply(.48).setY(.23));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (event.getFinalDamage() <= 0) return;
        if (event.getEntity() instanceof Camel camel) dismissSoon(camel);
        if (event.getEntity() instanceof Player player && player.getVehicle() instanceof Camel camel) dismissSoon(camel);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dismount(EntityDismountEvent event) {
        if (event.getDismounted() instanceof Camel camel) dismissSoon(camel);
    }

    private void dismissSoon(Camel camel) {
        for (var entry : mounts.entrySet()) if (entry.getValue().camel == camel) {
            UUID owner = entry.getKey();
            Bukkit.getScheduler().runTask(plugin, () -> {
                Mount current = mounts.get(owner);
                if (current != null && current.camel == camel) removeMount(owner);
            });
            break;
        }
    }

    private void checkMounts() {
        for (UUID owner : List.copyOf(mounts.keySet())) {
            Mount mount = mounts.get(owner);
            if (!mount.camel.isValid() || Bukkit.getCurrentTick() - mount.expires >= 0) removeMount(owner);
        }
    }

    void removeMount(Player player) { removeMount(player.getUniqueId()); }

    private void removeMount(UUID owner) {
        Mount mount = mounts.remove(owner);
        if (mount == null) return;
        mount.camel.remove();
        Player player = Bukkit.getPlayer(owner);
        if (player != null && game.active(player)) player.sendActionBar(DesertMenu.text("Верблюд ушёл", DesertMenu.GOLD));
    }

    private boolean canLoot(Player player, Loot loot) {
        return game.active(player) && player.getLocation().distanceSquared(loot.location) <= 36
            && (cache == null || cache.loot != loot || game.inSafeZone(loot.location, 0));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventNativeLoot(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player) || !game.active(player)) return;
        var owner = event.getInventory().getHolder();
        if (owner instanceof Container || owner instanceof DoubleChest) event.setCancelled(true);
    }

    @EventHandler
    public void lootClick(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof Loot loot && event.getWhoClicked() instanceof Player player
            && !canLoot(player, loot)) event.setCancelled(true);
    }

    @EventHandler
    public void lootDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Loot loot && event.getWhoClicked() instanceof Player player
            && !canLoot(player, loot)) event.setCancelled(true);
    }

    void reset() {
        removeCaravanCache();
        if (store != null) {
            if (store.lever.getType() == Material.LEVER) store.lever.setType(Material.AIR, false);
            store.bars.stream().filter(block -> block.getType() == Material.IRON_BARS)
                .forEach(block -> block.setType(Material.AIR, false));
            store = null;
        }
        for (UUID owner : List.copyOf(mounts.keySet())) removeMount(owner);
        chests.clear();
        brushedSites.values().forEach(site -> site.update(true, false));
        brushedSites.clear();
        cooldowns.clear();
    }

    void celebrate(Location at, DesertRank rank, int count) {
        at.getWorld().spawnParticle(rank.particle, at.clone().add(0, 1, 0), count, .9, .8, .9, .02);
    }
}
