package ru.yourserver.events.desertbr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.MatchWonEvent;
import ru.yourserver.events.Util;
import ru.yourserver.events.donations.DonateManager;
import ru.yourserver.events.game.Game;
import ru.yourserver.events.lobby.LobbyManager;

public final class DesertBrGame implements Game, Listener {
    private static final int COUNTDOWN = 20;
    private final EventServerCore plugin;
    private final LobbyManager lobby;
    private final String worldName;
    private final Sandstorm storm;
    private final DesertItems items;
    private final DesertMenu menu;
    private final DesertFeatures features;
    private final DesertWildlife wildlife;
    private final DesertSpectators spectators;
    private final DesertTrader trader;
    private final Set<Player> queue = new LinkedHashSet<>();
    private final Map<Player, List<Player>> reservations = new HashMap<>();
    private final Set<Player> players = new LinkedHashSet<>();
    private static final org.bukkit.NamespacedKey TITLES = new org.bukkit.NamespacedKey("event-server-core", "desert_titles");

    private static final class RoundStats {
        int outsideTicks;
        int waves;
        int eliminations;
        String result = "Матч завершён";
        final Map<DesertItems.Artifact, Integer> artifacts = new java.util.EnumMap<>(DesertItems.Artifact.class);

        String unlock(Player player) {
            int earned = (waves >= 3 ? 1 : 0) | (artifacts.size() >= 3 ? 2 : 0);
            var data = player.getPersistentDataContainer();
            var type = org.bukkit.persistence.PersistentDataType.INTEGER;
            int old = data.getOrDefault(TITLES, type, 0);
            int unlocked = earned & ~old;
            if (unlocked == 0) return "";
            data.set(TITLES, type, old | unlocked);
            player.saveData();
            return "Новый титул · " + switch (unlocked) {
                case 1 -> "Дитя бури";
                case 2 -> "Знаток артефактов";
                default -> "Дитя бури, Знаток артефактов";
            };
        }
    }

    private final Map<Player, RoundStats> roundStats = new LinkedHashMap<>();
    private final Set<UUID> drops = new HashSet<>();
    private BukkitTask countdown;
    private boolean running;
    private boolean launching;
    private int remaining = COUNTDOWN;

    public DesertBrGame(EventServerCore plugin, LobbyManager lobby) {
        this.plugin = plugin;
        this.lobby = lobby;
        worldName = plugin.getConfig().getString("desert-br.world", "world_desert");
        storm = new Sandstorm(plugin, this);
        items = new DesertItems(plugin, this);
        menu = new DesertMenu(plugin, this);
        features = new DesertFeatures(plugin, this);
        wildlife = new DesertWildlife(plugin, this);
        spectators = new DesertSpectators(plugin, this);
        trader = new DesertTrader(plugin, this, items);
        Bukkit.getPluginManager().registerEvents(features, plugin);
        Bukkit.getPluginManager().registerEvents(items, plugin);
        Bukkit.getPluginManager().registerEvents(menu, plugin);
        Bukkit.getPluginManager().registerEvents(spectators, plugin);
        Bukkit.getPluginManager().registerEvents(trader, plugin);
        Bukkit.getPluginManager().registerEvents(wildlife, plugin);
    }

    public World world() { return Bukkit.getWorld(worldName); }
    public String id() { return "desert-br"; }
    public String name() { return "Королевская битва в пустыне"; }
    public boolean running() { return running; }
    public Set<Player> players() { return Collections.unmodifiableSet(players); }
    public int population() { return running ? players.size() : queue.size(); }
    boolean queued(Player player) { return queue.contains(player); }
    public boolean inLobby(Player player) { return lobby.isInLobby(player); }
    boolean arena(World world) { return world.getName().equals(worldName); }
    boolean active(Player player) { return running && players.contains(player) && arena(player.getWorld()); }
    boolean inSafeZone(Location at, double margin) { return storm.contains(at, margin); }
    public boolean isWatching(Player player) { return spectators.watching(player); }
    public void watchNext(Player player) { spectators.cycle(player); }
    public Component status() {
        if (running) return DesertMenu.text("В бою · " + players.size(), DesertMenu.GOLD);
        String waiting = queue.size() < 2 ? "Очередь" : "Старт через " + remaining + " с";
        return DesertMenu.text(waiting + " · " + queue.size(), DesertMenu.GOLD);
    }

    public void start(Player player) { join(player); }
    public void join(Player player) { openMenu(player, false); }
    public void openMenu(Player player, boolean kits) {
        if (inLobby(player)) menu.open(player, kits ? DesertMenu.Page.KITS : DesertMenu.Page.HOME, null);
    }

    void enqueue(Player player) {
        if (!inLobby(player) || running) return;
        if (world() == null) {
            Util.tell(player, "<red>Карта пустыни сейчас недоступна.</red>");
            return;
        }
        List<Player> entrants = EventParties.forEntry(player);
        if (entrants.isEmpty()) return;
        if (queue.size() + entrants.stream().filter(member -> !queue.contains(member)).count() > 12) {
            Util.tell(player, "<red>В матче не хватает мест для всей группы.</red>");
            return;
        }
        queue.addAll(entrants);
        for (Player member : entrants) reservations.put(member, entrants);
        if (countdown == null)
            countdown = Bukkit.getScheduler().runTaskTimer(plugin, this::queueTick, 1, 20);
        for (Player member : entrants) Util.tell(member, entrants.size() > 1
            ? "<gold>Ваша группа в очереди пустыни.</gold>"
            : "<gold>Ты в очереди. Старт после набора двух игроков.</gold>");
    }

    private void queueTick() {
        for (Player player : List.copyOf(queue))
            if (!player.isOnline() || !inLobby(player)) leaveQueue(player);
        if (queue.isEmpty()) {
            cancelCountdown();
            return;
        }
        if (queue.size() < 2) {
            remaining = COUNTDOWN;
            queue.forEach(player -> player.sendActionBar(DesertMenu.text("Пустыня · ожидаем соперника", DesertMenu.GOLD)));
        } else if (remaining == 0) {
            launch();
        } else {
            queue.forEach(player -> player.sendActionBar(DesertMenu.text(
                "Пустыня · " + queue.size() + " игроков · старт через " + remaining + " с", DesertMenu.GOLD)));
            remaining--;
        }
        menu.refreshQueue();
    }

    private void cancelCountdown() {
        if (countdown != null) countdown.cancel();
        countdown = null;
        remaining = COUNTDOWN;
    }

    private void launch() {
        cancelCountdown();
        World arena = world();
        if (arena == null) {
            queue.forEach(player -> Util.tell(player, "<red>Карта пустыни сейчас недоступна.</red>"));
            queue.clear();
            reservations.clear();
            return;
        }
        var migration = org.bukkit.NamespacedKey.fromString("desertarena:desert_br_v2");
        if (arena.getName().equals("world_desert") && Bukkit.getPluginManager().isPluginEnabled("DesertArena")
            && !arena.getPersistentDataContainer().has(migration, org.bukkit.persistence.PersistentDataType.BYTE)) {
            queue.forEach(player -> Util.tell(player, "<gold>Арена обновляется. Попробуй снова через минуту.</gold>"));
            queue.clear();
            reservations.clear();
            return;
        }
        var entrants = new ArrayList<>(queue);
        var batches = new LinkedHashSet<>(entrants.stream().map(reservations::get).toList());
        var config = plugin.getConfig();
        var border = arena.getWorldBorder();
        double cx = config.getDouble("desert-br.border.center-x");
        double cz = config.getDouble("desert-br.border.center-z");
        double radius = Sandstorm.startRadius(config);
        border.setCenter(cx, cz);
        border.setSize(radius * 2);
        var spawns = perimeterSpawns(arena, cx, cz, radius);
        queue.clear();
        reservations.clear();
        if (spawns.size() < entrants.size()) {
            entrants.forEach(player -> Util.tell(player, "<red>На периметре пустыни не хватает безопасных точек старта.</red>"));
            plugin.getLogger().warning("Desert perimeter spawn validation failed: " + spawns.size() + " safe points");
            return;
        }
        running = true;
        launching = true;
        Collections.shuffle(spawns);
        int index = 0;
        for (List<Player> batch : batches) {
            List<Player> arrived = new ArrayList<>();
            for (Player player : batch) {
                player.closeInventory();
                if (!player.teleport(spawns.get(index++))) break;
                arrived.add(player);
            }
            if (arrived.size() == batch.size()) {
                for (Player player : arrived) preparePlayer(player);
            } else {
                arrived.forEach(player -> player.teleport(lobby.spawn()));
                batch.forEach(player -> Util.tell(player, "<red>Не удалось перенести всю группу в пустыню.</red>"));
            }
        }
        launching = false;
        if (players.size() < 2) {
            stop();
            return;
        }
        players.forEach(player -> roundStats.put(player, new RoundStats()));
        storm.start();
        items.prepareLoot(arena);
        spectators.start();
        features.start(arena);
        wildlife.start(arena);
        trader.start(arena, storm);
        for (Player player : players) {
            DesertKit cosmetic = DesertKit.cosmetic(player);
            if (cosmetic != null) items.celebrate(player.getLocation(), cosmetic.rank, 24);
            player.showTitle(Title.title(DesertMenu.text("КАРАВАННАЯ ВПАДИНА", DesertMenu.GOLD),
                Component.text("Буря через " + storm.interval() + " с · ищи добычу")));
        }
    }

    private List<Location> perimeterSpawns(World arena, double cx, double cz, double radius) {
        double ring = radius * .93;
        double spacing = radius / 3;
        var spawns = new ArrayList<Location>();
        // Three points on each side, leaving room between the points closest to each corner.
        for (int side = 0; side < 4; side++) {
            for (int slot = -1; slot <= 1; slot++) {
                double along = slot * ring * 2 / 3;
                double x = cx + (side % 2 == 0 ? along : side == 1 ? ring : -ring);
                double z = cz + (side % 2 != 0 ? along : side == 0 ? -ring : ring);
                for (int offset = 0; offset <= 6; offset++) {
                    int shift = offset % 2 == 0 ? offset / 2 : -(offset + 1) / 2;
                    int bx = (int) Math.floor(x) + (side % 2 == 0 ? shift : 0);
                    int bz = (int) Math.floor(z) + (side % 2 == 0 ? 0 : shift);
                    var floor = arena.getHighestBlockAt(bx, bz);
                    var at = floor.getLocation().add(.5, 1, .5);
                    Material ground = floor.getType();
                    if (!ground.isOccluding() || ground == Material.MAGMA_BLOCK
                        || ground.name().endsWith("_LEAVES")
                        || !at.getBlock().getType().isAir()
                        || !at.clone().add(0, 1, 0).getBlock().getType().isAir()
                        || !arena.getWorldBorder().isInside(at)
                        || spawns.stream().anyMatch(other -> Math.hypot(other.getX() - at.getX(), other.getZ() - at.getZ()) < spacing))
                        continue;
                    at.setDirection(new org.bukkit.util.Vector(cx - at.getX(), 0, cz - at.getZ()));
                    spawns.add(at);
                    break;
                }
            }
        }
        return spawns;
    }

    private void preparePlayer(Player player) {
        players.add(player);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setGameMode(GameMode.SURVIVAL);
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(8);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        player.getInventory().clear();
        DesertKit kit = DesertKit.selected(player);
        if (kit != null) kit.equip(player);
    }

    public void leaveQueue(Player player) {
        List<Player> group = reservations.get(player);
        if (group == null) return;
        for (Player member : group) {
            reservations.remove(member);
            queue.remove(member);
            if (member.isOnline()) Util.tell(member, group.size() == 1 ? "<gray>Ты вышел из очереди пустыни.</gray>"
                : "<gray>Запись вашей группы в очередь пустыни снята.</gray>");
        }
    }

    public void leave(Player player) {
        leaveQueue(player);
        if (spectators.leave(player)) return;
        if (players.remove(player)) {
            recordResult(player, "Выход из матча");
            storm.hide(player);
            items.removeMount(player);
            sendHome(player);
            checkWinner();
        }
    }

    void sendHome(Player player) {
        player.closeInventory();
        if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
        player.getInventory().clear();
        player.setFireTicks(0);
        player.setFallDistance(0);
        lobby.returnToLobby(player);
    }

    public void stop() {
        cancelCountdown();
        queue.clear();
        reservations.clear();
        if (!running) return;
        running = false;
        spectators.stop();
        trader.stop();
        storm.stop();
        features.stop();
        wildlife.stop();
        items.reset();
        roundStats.forEach(this::sendRoundSummary);
        roundStats.clear();
        for (Player player : List.copyOf(players)) if (player.isOnline() && !player.isDead()) sendHome(player);
        players.clear();
        for (UUID id : drops) {
            var entity = Bukkit.getEntity(id);
            if (entity != null) entity.remove();
        }
        drops.clear();
    }

    private void checkWinner() {
        if (!running || launching || players.size() > 1) return;
        if (!players.isEmpty()) {
            Player winner = players.iterator().next();
            recordResult(winner, "Победа");
            reward(winner, 100);
            DesertRank rank = DesertRank.of(winner);
            if (rank.includes(DesertRank.VORTEX)) items.celebrate(winner.getLocation(), rank, 42);
            winner.showTitle(Title.title(DesertMenu.text("ПОБЕДА", DesertMenu.GOLD), Component.text("Ты пережил пустыню")));
            Bukkit.broadcast(DesertMenu.text("Победитель пустыни · " + winner.getName(), DesertMenu.GOLD));
            MatchWonEvent.publish("desert", List.of(winner));
        }
        stop();
    }

    void recordStorm(Player player, boolean outside, boolean completedWave) {
        var stats = roundStats.get(player);
        if (stats == null) return;
        if (outside) stats.outsideTicks += 5;
        if (completedWave) stats.waves++;
    }

    void recordArtifact(Player player, DesertItems.Artifact artifact) {
        var stats = roundStats.get(player);
        if (stats != null) stats.artifacts.merge(artifact, 1, Integer::sum);
    }

    private void recordResult(Player player, String result) {
        var stats = roundStats.get(player);
        if (stats != null) stats.result = result;
    }

    static boolean hasTitle(Player player, int flag) {
        return (player.getPersistentDataContainer().getOrDefault(TITLES,
            org.bukkit.persistence.PersistentDataType.INTEGER, 0) & flag) != 0;
    }

    private void sendRoundSummary(Player player, RoundStats stats) {
        if (!player.isOnline()) return;
        String artifacts = stats.artifacts.entrySet().stream()
            .map(entry -> entry.getKey().title + " ×" + entry.getValue())
            .collect(java.util.stream.Collectors.joining(", "));
        player.sendMessage(DesertMenu.text("Итоги пустыни · " + stats.result, DesertMenu.GOLD));
        player.sendMessage(DesertMenu.text("Волн пережито " + stats.waves + " · за зоной " + (stats.outsideTicks / 20)
            + " с · устранений " + stats.eliminations, DesertMenu.LIGHT));
        player.sendMessage(DesertMenu.text("Артефакты · " + (artifacts.isEmpty() ? "0" : artifacts), DesertMenu.LIGHT));
        String title = stats.unlock(player);
        if (!title.isEmpty()) player.sendMessage(DesertMenu.text(title, DesertMenu.GOLD));
    }

    private void reward(Player player, int points) {
        DonateManager.addCoins(player, points);
        DesertKit.addMatchPoints(player, points);
        player.saveData();
        player.sendMessage(DesertMenu.text("Пустыня · +" + points + " очков", DesertMenu.GOLD));
    }

    void filter(Player player) { storm.filter(player); }
    void filter(Player player, int seconds) { storm.filter(player, seconds); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!players.remove(player)) return;
        recordResult(player, "Выбыл · место " + (players.size() + 1));
        event.getDrops().clear();
        event.setKeepInventory(false);
        event.setDroppedExp(0);
        spectators.knockout(player);
        storm.hide(player);
        items.removeMount(player);
        DesertRank rank = DesertRank.of(player);
        if (rank.includes(DesertRank.VORTEX)) items.celebrate(player.getLocation(), rank, 24);
        reward(player, 20);
        Player killer = player.getKiller();
        if (killer != null && players.contains(killer)) {
            var stats = roundStats.get(killer);
            if (stats != null) stats.eliminations++;
            reward(killer, 15);
        }
        Util.tell(player, "<red>Ты выбыл из пустыни.</red>");
        checkWinner();
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        spectators.quit(player);
        roundStats.remove(player);
        leaveQueue(player);
        if (players.remove(player)) {
            storm.hide(player);
            items.removeMount(player);
            player.getInventory().clear();
            checkWinner();
        }
    }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent event) {
        leaveQueue(event.getPlayer());
        if (arena(event.getFrom())) leave(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void combat(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player target) || !arena(target.getWorld())) return;
        Object attacker = event.getDamager() instanceof Projectile projectile ? projectile.getShooter() : event.getDamager();
        if (attacker instanceof Player source && (!active(source) || !active(target))) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void breakBlock(BlockBreakEvent event) {
        if (active(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void placeBlock(BlockPlaceEvent event) {
        if (active(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void emptyBucket(org.bukkit.event.player.PlayerBucketEmptyEvent event) {
        if (active(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void fillBucket(org.bukkit.event.player.PlayerBucketFillEvent event) {
        if (active(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void explode(org.bukkit.event.entity.EntityExplodeEvent event) {
        if (running && arena(event.getLocation().getWorld())) event.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void blockExplode(BlockExplodeEvent event) {
        if (running && arena(event.getBlock().getWorld())) event.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void changeBlock(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player player && active(player)
            && event.getBlock().getType() == Material.FARMLAND) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void ignite(org.bukkit.event.block.BlockIgniteEvent event) {
        if (running && arena(event.getBlock().getWorld())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void drop(ItemSpawnEvent event) {
        if (running && arena(event.getLocation().getWorld())) {
            event.getEntity().setPersistent(false);
            drops.add(event.getEntity().getUniqueId());
        }
    }
}
