package ru.yourserver.events.desertbr;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityUnleashEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import ru.yourserver.events.EventServerCore;

final class DesertTrader implements Listener {
    private static final int DURATION = 45;
    private static final int FINAL_NOTICE = 10;
    private static final int[][] CAMP_NEIGHBORS = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}};
    private static final ItemStack GOLD = new ItemStack(Material.GOLD_INGOT);

    private enum Offer {
        FOOD(10, "Дорожный паёк", Material.BREAD, 1, 5, "4 хлеба"),
        WATER(11, "Фляга каравана", Material.POTION, 1, 4, "Бутылка воды для колодца"),
        HEAL(12, "Лечебное зелье", Material.POTION, 2, 3, "Мгновенное лечение I"),
        TRAP(13, "Натяжная верёвка", Material.STRING, 2, 2, "Одна ловушка"),
        FILTER(14, "Амулет дюнного странника", Material.ECHO_SHARD, 3, 2, "9 секунд защиты от эффектов бури"),
        CAMEL(15, "Призыв верблюда", Material.LEAD, 4, 1, "Одноразовый призыв своего верблюда");

        final int slot;
        final String name;
        final Material icon;
        final int price;
        final int stock;
        final String details;

        Offer(int slot, String name, Material icon, int price, int stock, String details) {
            this.slot = slot;
            this.name = name;
            this.icon = icon;
            this.price = price;
            this.stock = stock;
            this.details = details;
        }

        ItemStack item() {
            return switch (this) {
                case FOOD -> new ItemStack(Material.BREAD, 4);
                case WATER, HEAL -> {
                    var potion = new ItemStack(Material.POTION);
                    potion.editMeta(PotionMeta.class, meta -> meta.setBasePotionType(this == WATER ? PotionType.WATER : PotionType.HEALING));
                    yield potion;
                }
                case TRAP -> DesertFeatures.TrapType.WIRE.item();
                case FILTER -> DesertItems.Artifact.FILTER.item();
                case CAMEL -> DesertItems.Artifact.CAMEL.item();
            };
        }
    }

    private static final class Shop implements InventoryHolder {
        final UUID visit;
        final Inventory inventory;
        Shop(UUID visit, boolean finalStop) {
            this.visit = visit;
            inventory = Bukkit.createInventory(this, 27,
                DesertMenu.text(finalStop ? "Последний караван" : "Странник-торговец", DesertMenu.GOLD));
        }
        public Inventory getInventory() { return inventory; }
    }

    private record Camp(Location trader, Location camel) {}
    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final DesertItems items;
    private final Map<Offer, Integer> stock = new EnumMap<>(Offer.class);
    private final Set<Chunk> tickets = new HashSet<>();
    private WanderingTrader trader;
    private Camel camel;
    private BukkitTask clock;
    private World world;
    private int seconds;
    private int returns;
    private int leaves;
    private int finalNoticeAt;
    private int finalArrivesAt;
    private int finalDuration;
    private Camp finalCamp;
    private Location cacheSite;
    private boolean finalStop;
    private Sandstorm storm;

    DesertTrader(EventServerCore plugin, DesertBrGame game, DesertItems items) {
        this.plugin = plugin;
        this.game = game;
        this.items = items;
    }

    void start(World arena, Sandstorm storm) {
        if (!plugin.getConfig().getBoolean("desert-br.trader.enabled", false)) return;
        world = arena;
        this.storm = storm;
        int end = (int) Math.ceil(storm.shrinkEndsAt());
        finalNoticeAt = Math.max(1, end - 55);
        finalArrivesAt = finalNoticeAt + Math.min(FINAL_NOTICE, Math.max(0, (end - finalNoticeAt) / 3));
        finalDuration = Math.min(25, Math.max(0, end - finalArrivesAt - 1));
        finalCamp = null;
        finalStop = false;
        seconds = 0;
        returns = ThreadLocalRandom.current().nextInt(23, 34);
        clock = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20, 20);
    }

    private void tick() {
        seconds++;
        items.updateCaravanCache();
        if (seconds == finalNoticeAt) {
            if (trader != null) depart();
            if (finalDuration > 0) finalCamp = findCamp(true);
            if (finalCamp == null) {
                tellPlayers("Последний караван ушёл с арены · безопасной стоянки нет.");
            } else {
                tellPlayers("Последний караван · прибытие через " + (finalArrivesAt - seconds) + " с · "
                    + coordinates(finalCamp.trader) + " · приготовь золото.");
            }
        }
        if (seconds == finalArrivesAt && finalCamp != null) {
            finalStop = true;
            if (!arrive(finalCamp)) tellPlayers("Последний караван не смог остановиться.");
            finalCamp = null;
        }
        if (trader != null) {
            if (!trader.isValid() || camel == null || !camel.isValid() || seconds >= leaves
                || !game.inSafeZone(trader.getLocation(), 3)) {
                boolean leaveCache = finalStop && seconds >= leaves && cacheSite != null;
                depart();
                tellPlayers(finalStop ? "Последний караван покинул арену." : "Странник-торговец отправился дальше.");
                if (leaveCache && items.spawnCaravanCache(cacheSite)) {
                    tellPlayers("Караван оставил тайник · " + coordinates(cacheSite) + " · ищи бочку над песком.");
                }
                cacheSite = null;
                returns = seconds + ThreadLocalRandom.current().nextInt(45, 76);
            } else {
                if (finalStop && seconds == leaves - 5 && cacheSite != null) {
                    tellPlayers("Последний караван оставит припасы через 5 с · " + coordinates(cacheSite) + ".");
                }
                if (seconds % 3 == 0) {
                    Location marker = trader.getLocation().add(0, 2.3, 0);
                    world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, marker, 8, .25, .9, .25, .01);
                    if (finalStop) world.spawnParticle(Particle.DUST, marker, 14, .4, .9, .4, 0, Sandstorm.SAND);
                }
                for (Player player : game.players()) {
                    if (player.getOpenInventory().getTopInventory().getHolder() instanceof Shop shop) {
                        if (!canTrade(player, shop.visit)) player.closeInventory();
                        else render(shop.inventory, player);
                    }
                }
            }
        } else if (seconds < finalNoticeAt && seconds >= returns) {
            Camp camp = findCamp(false);
            if (camp == null || !arrive(camp)) returns = seconds + 10;
        }
    }

    private Camp findCamp(boolean finalVisit) {
        var cfg = plugin.getConfig();
        double x = cfg.getDouble("desert-br.border.center-x");
        double z = cfg.getDouble("desert-br.border.center-z");
        var random = ThreadLocalRandom.current();
        int attempts = finalVisit ? 120 : 24;
        for (int i = 0; i < attempts; i++) {
            double angle = random.nextDouble(Math.TAU);
            double distance = finalVisit ? random.nextDouble(8, 38) : random.nextDouble(24, i < 12 ? 105 : 56);
            int bx = (int)Math.floor(x + Math.cos(angle) * distance);
            int bz = (int)Math.floor(z + Math.sin(angle) * distance);
            if (finalVisit && !storm.containsAt(new Location(world, bx + .5, 0, bz + .5), 4, finalArrivesAt + finalDuration))
                continue;
            Location at = ground(bx, bz, finalVisit);
            if (at == null || !game.inSafeZone(at, finalVisit ? 4 : 9)
                || !finalVisit && game.players().stream().anyMatch(player -> player.getLocation().distanceSquared(at) < 64)) continue;
            for (int[] shift : CAMP_NEIGHBORS) {
                Location escort = ground(bx + shift[0], bz + shift[1], finalVisit);
                if (escort != null && Math.abs(at.getY() - escort.getY()) <= 1
                    && (!finalVisit || storm.containsAt(escort, 3, finalArrivesAt + finalDuration))) return new Camp(at, escort);
            }
        }
        return null;
    }

    private Location ground(int x, int z, boolean finalVisit) {
        var block = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Material floor = block.getType();
        if (floor != Material.SAND && floor != Material.RED_SAND
            && !(finalVisit && floor.name().endsWith("SANDSTONE"))) return null;
        if (finalVisit) {
            // Keep the approach level so the last stop does not land on a terrace or rooftop.
            for (int[] neighbor : CAMP_NEIGHBORS) {
                int height = world.getHighestBlockYAt(x + neighbor[0], z + neighbor[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (Math.abs(block.getY() - height) > 1) return null;
            }
        }
        Location at = block.getLocation().add(.5, 1, .5);
        for (int h = 0; h < 3; h++) if (!at.clone().add(0, h, 0).getBlock().isEmpty()) return null;
        return at;
    }

    private boolean arrive(Camp camp) {
        keepLoaded(camp.trader);
        keepLoaded(camp.camel);
        trader = world.spawn(camp.trader, WanderingTrader.class, entity -> {
            entity.setAI(false);
            entity.setPersistent(false);
            entity.setRemoveWhenFarAway(false);
            entity.setInvulnerable(true);
            entity.setCollidable(false);
            entity.setDespawnDelay(0);
            entity.customName(DesertMenu.text(finalStop ? "Последний караван" : "Странник-торговец", DesertMenu.GOLD));
            entity.setCustomNameVisible(true);
            entity.setRecipes(List.of());
        });
        camel = world.spawn(camp.camel, Camel.class, entity -> {
            entity.setAI(false);
            entity.setPersistent(false);
            entity.setInvulnerable(true);
            entity.setCollidable(false);
            entity.setAdult();
            entity.setSitting(false);
        });
        if (!trader.isValid() || !camel.isValid() || !camel.setLeashHolder(trader)) {
            depart();
            return false;
        }
        for (Offer offer : Offer.values()) stock.put(offer, offer.stock);
        int duration = finalStop ? finalDuration : DURATION;
        leaves = seconds + duration;
        if (finalStop) cacheSite = pickCacheSite(camp.trader);
        tellPlayers((finalStop ? "Последний караван" : "Странник-торговец")
            + " · стоянка " + duration + " с · " + coordinates(camp.trader) + " · торговля за золото.");
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, camp.trader.clone().add(0, 2, 0), 14, .3, 1.35, .3, .02);
        return true;
    }

    private Location pickCacheSite(Location camp) {
        // Look toward the center so the cache remains useful as the circle closes.
        var config = plugin.getConfig();
        var direction = new org.bukkit.util.Vector(config.getDouble("desert-br.border.center-x") - camp.getX(), 0,
            config.getDouble("desert-br.border.center-z") - camp.getZ());
        if (direction.lengthSquared() < .01) return camp;
        direction.normalize();
        for (int distance : new int[]{7, 5, 3}) {
            Location candidate = camp.clone().add(direction.clone().multiply(distance));
            Location ground = ground(candidate.getBlockX(), candidate.getBlockZ(), true);
            if (ground != null && Math.abs(ground.getY() - camp.getY()) <= 2 && storm.containsAt(ground, 1, leaves + 8)) return ground;
        }
        return camp;
    }

    private String coordinates(Location at) {
        return "X " + at.getBlockX() + ", Z " + at.getBlockZ();
    }

    private void keepLoaded(Location at) {
        Chunk chunk = at.getChunk();
        if (chunk.addPluginChunkTicket(plugin)) tickets.add(chunk);
    }

    private void tellPlayers(String text) {
        for (Player player : List.copyOf(game.players())) if (game.active(player)) {
            player.sendMessage(DesertMenu.text(text, DesertMenu.GOLD));
            player.playSound(player.getLocation(), Sound.BLOCK_BELL_USE, .5f, 1.25f);
        }
    }

    private boolean canTrade(Player player, UUID visit) {
        return trader != null && trader.isValid() && trader.getUniqueId().equals(visit)
            && game.active(player) && !player.isDead() && player.getLocation().distanceSquared(trader.getLocation()) <= 36
            && player.hasLineOfSight(trader);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        Entity target = event.getRightClicked();
        if (target != trader && target != camel) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (target != trader || event.getHand() != EquipmentSlot.HAND || !canTrade(player, target.getUniqueId())) return;
        Shop shop = new Shop(target.getUniqueId(), finalStop);
        render(shop.inventory, player);
        player.openInventory(shop.inventory);
    }

    private void render(Inventory inventory, Player player) {
        int balance = 0;
        for (ItemStack item : player.getInventory().getStorageContents())
            if (item != null && item.isSimilar(GOLD)) balance += item.getAmount();
        inventory.setItem(4, DesertMenu.icon(Material.GOLD_INGOT, "Золото · " + balance, DesertMenu.GOLD,
            Component.text("Торговец уйдёт через " + Math.max(0, leaves - seconds) + " с", DesertMenu.LIGHT)));
        for (Offer offer : Offer.values()) {
            int left = stock.getOrDefault(offer, 0);
            inventory.setItem(offer.slot, DesertMenu.icon(left == 0 ? Material.GRAY_DYE : offer.icon, offer.name, DesertMenu.GOLD,
                Component.text(offer.details, DesertMenu.LIGHT),
                Component.text("Цена · " + offer.price + " зол. · " + (left == 0 ? "распродано" : "осталось " + left), DesertMenu.LIGHT)));
        }
        inventory.setItem(26, DesertMenu.icon(Material.BARRIER, "Закрыть", DesertMenu.RED));
    }

    private void buy(Player player, Shop shop, Offer offer) {
        if (stock.getOrDefault(offer, 0) <= 0) {
            player.sendMessage(Component.text("Этот товар распродан.", DesertMenu.RED));
            return;
        }
        var inventory = player.getInventory();
        ItemStack[] items = inventory.getStorageContents();
        int remaining = offer.price;
        for (int i = 0; i < items.length; i++) {
            if (items[i] == null) continue;
            items[i] = items[i].clone();
            if (remaining == 0 || !items[i].isSimilar(GOLD)) continue;
            int cost = Math.min(remaining, items[i].getAmount());
            remaining -= cost;
            if (items[i].getAmount() == cost) items[i] = null;
            else items[i].setAmount(items[i].getAmount() - cost);
        }
        if (remaining != 0) {
            player.sendMessage(Component.text("Не хватает золотых слитков.", DesertMenu.RED));
            return;
        }
        Inventory plan = Bukkit.createInventory(null, items.length);
        plan.setStorageContents(items);
        if (!plan.addItem(offer.item()).isEmpty()) {
            player.sendMessage(Component.text("Освободи место в инвентаре.", DesertMenu.RED));
            return;
        }
        inventory.setStorageContents(plan.getStorageContents());
        stock.computeIfPresent(offer, (key, left) -> left - 1);
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, .65f, 1.1f);
        render(shop.inventory, player);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Shop shop)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClick() != ClickType.LEFT
            || event.getClickedInventory() != shop.inventory) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory() != shop.inventory) return;
            if (slot == 26 || !canTrade(player, shop.visit)) {
                player.closeInventory();
                return;
            }
            for (Offer offer : Offer.values()) if (offer.slot == slot) buy(player, shop, offer);
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Shop) event.setCancelled(true);
    }

    @EventHandler public void damage(EntityDamageEvent event) {
        if (event.getEntity() == trader || event.getEntity() == camel) event.setCancelled(true);
    }

    @EventHandler public void unleash(EntityUnleashEvent event) {
        if (event.getEntity() == camel) event.setDropLeash(false);
    }

    private void depart() {
        for (Player player : game.players())
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Shop) player.closeInventory();
        if (camel != null) {
            camel.setLeashHolder(null);
            camel.remove();
        }
        if (trader != null) trader.remove();
        trader = null;
        camel = null;
        stock.clear();
        tickets.forEach(chunk -> chunk.removePluginChunkTicket(plugin));
        tickets.clear();
    }

    void stop() {
        if (clock != null) clock.cancel();
        clock = null;
        depart();
        finalCamp = null;
        cacheSite = null;
        storm = null;
        world = null;
    }
}
