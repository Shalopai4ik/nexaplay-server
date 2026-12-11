package ru.nexaplay.chimes;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.FireworkExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class ChimesPlugin extends JavaPlugin implements Listener {
    final ConcurrentMap<UUID, ChimePlayer> members = new ConcurrentHashMap<>();
    private final MiniMessage mini = MiniMessage.miniMessage();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacyAmpersand();
    ChimeScheduler scheduler;
    ChimeArena arena;
    ChimeMatch match;
    NamespacedKey toolKey, shotKey, forceKey;
    private NamespacedKey snapshotKey, returnKey, pointsKey;
    private YamlConfiguration messages;
    private ScheduledTask clock;
    boolean folia;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        boolean migrated = migrateConfiguration();
        File messageFile = new File(getDataFolder(), "messages.yml");
        if (!messageFile.isFile()) saveResource("messages.yml", false);
        messages = YamlConfiguration.loadConfiguration(messageFile);
        messages.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(
            Objects.requireNonNull(getResource("messages.yml")), StandardCharsets.UTF_8)));
        if (migrated) {
            for (String group : List.of("events", "hints", "trial")) {
                for (String removed : List.of("swap", "beacons", "balance", "runes", "jump")) {
                    messages.set(group + "." + removed, null);
                }
            }
            for (String changed : List.of("events.delivery", "hints.delivery", "trial.delivery-pickup",
                    "trial.delivery-carry", "trial.delivery-wait")) {
                messages.set(changed, null);
            }
            try {
                messages.save(messageFile);
            } catch (java.io.IOException error) {
                getLogger().log(java.util.logging.Level.WARNING, "Cannot save migrated chime messages", error);
            }
        }
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, getClassLoader());
            folia = true;
        } catch (ClassNotFoundException ignored) {
            folia = false;
        }
        toolKey = new NamespacedKey(this, "tool");
        shotKey = new NamespacedKey(this, "snowball");
        forceKey = new NamespacedKey(this, "snowball_force");
        snapshotKey = new NamespacedKey(this, "player_snapshot");
        returnKey = new NamespacedKey(this, "return_location");
        pointsKey = new NamespacedKey(this, "match_points");
        loadLobbyRecords();
        scheduler = new ChimeScheduler(this);
        arena = new ChimeArena(this, Objects.requireNonNull(getConfig().getConfigurationSection("arena")));
        match = new ChimeMatch(this, arena);
        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("chimes")).setTabCompleter((sender, command, alias, args) -> {
            if (args.length != 1) return List.of();
            List<String> options = new ArrayList<>(List.of("join", "leave", "status"));
            if (sender.hasPermission("nexachimes.admin")) options.addAll(List.of("build", "start", "test", "stop"));
            return options.stream().filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        });
        scheduler.global(() -> setup(!folia && getConfig().getBoolean("arena.auto-build"), null));
        clock = scheduler.clock(match::tick);
    }

    private boolean migrateConfiguration() {
        var config = getConfig();
        int revision = config.getInt("chimes-revision", 0);
        if (config.contains("chimes-revision", true) && revision >= 3) return false;
        var defaults = config.getDefaults();
        if (!config.contains("chimes-revision", true) || revision < 2) {
            for (String removed : List.of("swap", "beacons", "balance", "runes", "jump")) {
                config.set("events." + removed, null);
            }
            for (ChimeEvent event : ChimeEvent.standard()) {
                String path = "events." + event.id() + ".duration-seconds";
                config.set(path, defaults.getInt(path));
            }
            for (String key : List.of("freeze.threshold", "ice.delay-ticks", "ice.count", "fireworks.damage")) {
                config.set("events." + key, null);
            }
        }
        config.set("events.freeze.duration-seconds", 5);
        config.set("events.snowman.duration-seconds", 7);
        config.set("chimes-revision", 3);
        saveConfig();
        return true;
    }

    @Override
    public void onDisable() {
        if (clock != null) clock.cancel();
        if (!folia) {
            if (match != null) match.restoreOnDisable();
            for (ChimePlayer member : members.values()) member.finish(false);
            if (match != null) for (ChimeMatch.IceTile tile : match.ice) tile.restore();
        }
        members.clear();
    }

    private void setup(boolean build, CommandSender sender) {
        arena.prepare(build, sender != null || getConfig().getBoolean("arena.rebuild-on-start", true), ok -> {
            if (ok) getLogger().info("Chimes arena ready in " + arena.worldName);
            else getLogger().warning("Chimes arena is unavailable in " + arena.worldName);
            if (sender != null) reply(sender, ok ? "built" : "build-failed");
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "join" -> {
                if (!(sender instanceof Player player)) return false;
                if (!allowedOrigin(player)) {
                    reply(sender, "other-mode");
                    return true;
                }
                if (hasReturn(player)) {
                    restorePlayer(player, true);
                    reply(sender, "unavailable");
                    return true;
                }
                ChimePlayer member = new ChimePlayer(match, player);
                scheduler.global(() -> {
                    if (player.isOnline()) match.join(member);
                });
            }
            case "leave" -> {
                if (!(sender instanceof Player player)) return false;
                UUID id = player.getUniqueId();
                scheduler.global(() -> {
                    boolean joined = match.roster.containsKey(id);
                    if (joined) match.remove(id);
                    reply(sender, joined ? "left" : "not-queued");
                });
            }
            case "status" -> scheduler.global(() -> {
                String state = legacy.serialize(message(match.state.name().toLowerCase(Locale.ROOT)));
                reply(sender, "status", "state", state, "players", match.roster.size(), "max", match.capacity);
            });
            case "start", "test", "stop", "build" -> {
                if (!sender.hasPermission("nexachimes.admin")) {
                    reply(sender, "admin-only");
                    return true;
                }
                scheduler.global(() -> {
                    switch (action) {
                        case "build" -> {
                            if (match.state != ChimeMatch.State.WAITING || !match.roster.isEmpty()) {
                                reply(sender, "unavailable");
                                return;
                            }
                            reply(sender, "building");
                            setup(true, sender);
                        }
                        case "stop" -> match.stop();
                        default -> {
                            if (!match.start(action.equals("test"))) reply(sender, "insufficient");
                        }
                    }
                });
            }
            default -> reply(sender, "usage");
        }
        return true;
    }

    private void reply(CommandSender sender, String key, Object... values) {
        Component message = notice(key, values);
        if (sender instanceof Player player) scheduler.player(player, () -> player.sendMessage(message), null);
        else sender.sendMessage(message);
    }

    Component message(String key, Object... values) {
        return messageWithEvent(key, Component.empty(), values);
    }

    Component notice(String key, Object... values) {
        return message("prefix").append(message(key, values));
    }

    Component messageWithEvent(String key, Component event, Object... values) {
        String source = Objects.requireNonNullElse(messages.getString(key), key);
        if (source.indexOf('&') >= 0) {
            for (int i = 0; i < values.length; i += 2) {
                source = source.replace("{" + values[i] + "}", String.valueOf(values[i + 1]));
            }
            return legacy.deserialize(source);
        }
        TagResolver.Builder tags = TagResolver.builder().resolver(Placeholder.component("event", event));
        source = source.replace("{event}", "<event>");
        for (int i = 0; i < values.length; i += 2) {
            String name = String.valueOf(values[i]);
            source = source.replace("{" + name + "}", "<" + name + ">");
            tags.resolver(Placeholder.unparsed(name, String.valueOf(values[i + 1])));
        }
        return mini.deserialize(source, tags.build());
    }

    private static final LegacyComponentSerializer PANEL_LEGACY = LegacyComponentSerializer.builder()
        .character('?').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    String legacy(String key, Object... values) {
        return PANEL_LEGACY.serialize(message(key, values));
    }

    Component legacyComponent(String text) { return PANEL_LEGACY.deserialize(text); }

    public record LobbyStatus(String state, int players, int capacity, int minimum, int secondsToStart) {}
    public record LobbyRecord(String player, int points) {}

    public LobbyStatus lobbyStatus() {
        ChimeMatch game = match;
        return game == null ? new LobbyStatus("WAITING", 0, 0, 2, -1)
            : new LobbyStatus(game.state.name(), game.roster.size(), game.capacity, game.minimum, game.secondsToStart());
    }

    public synchronized java.util.List<LobbyRecord> lobbyRecords() {
        return recordScores.values().stream().sorted(java.util.Comparator.comparingInt(LobbyRecord::points).reversed()
            .thenComparing(LobbyRecord::player)).limit(3).toList();
    }

    private final java.util.Map<UUID, LobbyRecord> recordScores = new java.util.HashMap<>();

    private void loadLobbyRecords() {
        var scores = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "records.yml"));
        for (String key : scores.getKeys(false)) {
            try {
                recordScores.put(UUID.fromString(key), new LobbyRecord(scores.getString(key + ".name", key),
                    scores.getInt(key + ".points")));
            } catch (IllegalArgumentException ignored) {
                getLogger().warning("Invalid Chimes record ID " + key);
            }
        }
    }

    private synchronized void recordPoints(Player player, int points) {
        if (points <= 0) return;
        var record = new LobbyRecord(player.getName(), points);
        if (record.equals(recordScores.put(player.getUniqueId(), record))) return;
        var scores = new YamlConfiguration();
        recordScores.forEach((id, entry) -> {
            scores.set(id + ".name", entry.player());
            scores.set(id + ".points", entry.points());
        });
        try {
            scores.save(new File(getDataFolder(), "records.yml"));
        } catch (java.io.IOException error) {
            getLogger().log(java.util.logging.Level.WARNING, "Cannot save Chimes records", error);
        }
    }

    void addPoints(Player player, int points) {
        var data = player.getPersistentDataContainer();
        int prior = data.getOrDefault(pointsKey, PersistentDataType.INTEGER, 0);
        int total = (int) Math.min(Integer.MAX_VALUE, (long) prior + points);
        data.set(pointsKey, PersistentDataType.INTEGER, total);
        recordPoints(player, total);
    }

    void savePlayer(Player player) {
        YamlConfiguration snapshot = new YamlConfiguration();
        snapshot.set("location", player.getLocation());
        snapshot.set("inventory", java.util.Arrays.asList(player.getInventory().getContents()));
        snapshot.set("mode", player.getGameMode().name());
        snapshot.set("effects", List.copyOf(player.getActivePotionEffects()));
        snapshot.set("health", player.getHealth());
        snapshot.set("food", player.getFoodLevel());
        snapshot.set("saturation", player.getSaturation());
        snapshot.set("exhaustion", player.getExhaustion());
        snapshot.set("freeze", player.getFreezeTicks());
        snapshot.set("fire", player.getFireTicks());
        snapshot.set("flight", player.getAllowFlight());
        snapshot.set("flying", player.isFlying());
        snapshot.set("invulnerable", player.isInvulnerable());
        var data = player.getPersistentDataContainer();
        data.set(snapshotKey, PersistentDataType.STRING, snapshot.saveToString());
        YamlConfiguration origin = new YamlConfiguration();
        origin.set("location", player.getLocation());
        data.set(returnKey, PersistentDataType.STRING, origin.saveToString());
        player.getInventory().clear();
    }

    private boolean hasReturn(Player player) {
        return player.getPersistentDataContainer().has(returnKey, PersistentDataType.STRING);
    }

    boolean allowedOrigin(Player player) {
        return !getConfig().getStringList("match.excluded-origin-worlds").contains(player.getWorld().getName());
    }

    void restorePlayer(Player player, boolean teleport) {
        var data = player.getPersistentDataContainer();
        try {
            String saved = data.get(snapshotKey, PersistentDataType.STRING);
            if (saved != null && !player.isDead()) {
                YamlConfiguration snapshot = new YamlConfiguration();
                snapshot.loadFromString(saved);
                List<?> savedInventory = Objects.requireNonNull(snapshot.getList("inventory"));
                ItemStack[] items = savedInventory.stream().map(item -> (ItemStack) item).toArray(ItemStack[]::new);
                player.getInventory().setContents(items);
                player.setGameMode(GameMode.valueOf(snapshot.getString("mode")));
                for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
                for (Object effect : Objects.requireNonNull(snapshot.getList("effects"))) player.addPotionEffect((PotionEffect) effect);
                player.setHealth(Math.min(player.getMaxHealth(), Math.max(.1, snapshot.getDouble("health"))));
                player.setFoodLevel(snapshot.getInt("food"));
                player.setSaturation((float) snapshot.getDouble("saturation"));
                player.setExhaustion((float) snapshot.getDouble("exhaustion"));
                player.setFreezeTicks(snapshot.getInt("freeze"));
                player.setFireTicks(snapshot.getInt("fire"));
                player.setAllowFlight(snapshot.getBoolean("flight"));
                if (player.getAllowFlight()) player.setFlying(snapshot.getBoolean("flying"));
                player.setInvulnerable(snapshot.getBoolean("invulnerable"));
                data.remove(snapshotKey);
            }
            String origin = data.get(returnKey, PersistentDataType.STRING);
            if (teleport && origin != null && !player.isDead()) {
                YamlConfiguration savedLocation = new YamlConfiguration();
                savedLocation.loadFromString(origin);
                Location target = savedLocation.getLocation("location");
                if (target != null && target.getWorld() != null) {
                    player.teleportAsync(target).whenComplete((result, error) -> {
                        if (Boolean.TRUE.equals(result)) scheduler.player(player, () -> {
                            if (origin.equals(player.getPersistentDataContainer().get(returnKey, PersistentDataType.STRING))) {
                                player.setFallDistance(0);
                                player.getPersistentDataContainer().remove(returnKey);
                            }
                        }, null);
                    });
                }
            }
        } catch (Exception error) {
            getLogger().log(java.util.logging.Level.SEVERE, "Cannot restore Chimes inventory for " + player.getUniqueId(), error);
        }
    }

    private ChimePlayer playing(Player player) {
        ChimePlayer member = members.get(player.getUniqueId());
        return member != null && member.round > 0 ? member : null;
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        ChimePlayer member = members.remove(id);
        if (member != null) {
            member.finish(false);
            scheduler.global(() -> match.remove(id));
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        recordPoints(player, player.getPersistentDataContainer().getOrDefault(pointsKey, PersistentDataType.INTEGER, 0));
        if (hasReturn(player)) scheduler.player(player, () -> restorePlayer(player, true), null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void damage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent attack
                && attack.getDamager() instanceof org.bukkit.entity.Firework rocket
                && rocket.getScoreboardTags().contains(ChimeEvent.Scatter.VISUAL_ROCKET)) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player player)) return;
        ChimePlayer member = playing(player);
        if (member == null) return;
        event.setCancelled(true);
        ChimeMatch.EventRun run = match.current;
        if (run != null && event instanceof EntityDamageByEntityEvent attack
                && attack.getDamager() instanceof Player playerAttacker && event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            ChimePlayer attacker = playing(playerAttacker);
            if (attacker != null) {
                if (run.event instanceof TimeThief thief && attacker.position != null) {
                    thief.steal(run, attacker, member, attacker.position);
                }
                if (run.event instanceof FloorAndGift.Delivery delivery) delivery.steal(run, attacker, member);
            }
            return;
        }
        if (member.active && !member.teleporting) {
            switch (event.getCause()) {
                case VOID, LAVA, DROWNING -> member.eliminate(false);
                case FALL -> member.hit(event.getFinalDamage(), null, 0);
                default -> {}
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void chimesFirework(FireworkExplodeEvent event) {
        ChimeMatch.EventRun run = match.current;
        if (run != null && run.event instanceof ChimeEvent.Scatter scatter && !scatter.hail()
                && run.entities.contains(event.getEntity())) {
            scatter.blast(run, event.getEntity().getLocation());
        }
    }

    @EventHandler
    public void heal(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player && playing(player) != null) event.setCancelled(true);
    }

    @EventHandler
    public void mobs(CreatureSpawnEvent event) {
        if (event.getLocation().getWorld().getName().equals(arena.worldName)
                && arena.distance(event.getLocation()) <= arena.radius + 12) event.setCancelled(true);
    }

    @EventHandler
    public void die(PlayerDeathEvent event) {
        ChimePlayer member = playing(event.getEntity());
        if (member != null) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            member.eliminate(true);
        }
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent event) {
        ChimePlayer member = playing(event.getPlayer());
        if (member != null) {
            event.setRespawnLocation(arena.viewingPoint());
            scheduler.player(member.player, () -> {
                if (playing(member.player) != null) member.player.setGameMode(GameMode.SPECTATOR);
                else restorePlayer(member.player, true);
            }, null);
        } else if (hasReturn(event.getPlayer())) {
            scheduler.player(event.getPlayer(), () -> restorePlayer(event.getPlayer(), true), null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        ChimePlayer member = playing(event.getPlayer());
        if (member != null && event.getTo() != null && member.movement(event.getFrom(), event.getTo())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        ChimePlayer member = playing(event.getPlayer());
        if (member == null) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND || !event.getAction().isRightClick()) return;
        var run = match.current;
        if (run != null && !run.closed && member.active &&
                run.event.click(run, member, event.getClickedBlock(), event.getItem())) return;
        member.use(event.getItem());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void passEmber(PlayerInteractEntityEvent event) {
        ChimePlayer sender = playing(event.getPlayer());
        if (sender == null) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof Player player)) return;
        var run = match.current;
        ChimePlayer recipient = playing(player);
        if (run != null && !run.closed && run.event instanceof TrialGames.Ember && recipient != null) {
            TrialGames.pass(run, sender, recipient);
        }
    }

    @EventHandler
    public void projectile(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball ball)) return;
        var data = ball.getPersistentDataContainer();
        String matchId = data.get(shotKey, PersistentDataType.STRING);
        if (matchId == null) return;
        event.setCancelled(true);
        Location from = ball.getLocation().subtract(ball.getVelocity());
        double force = data.getOrDefault(forceKey, PersistentDataType.DOUBLE, 1.2);
        var run = match.current;
        if (run != null && !run.closed && run.projectiles.remove(ball)
                && match.id.toString().equals(matchId) && event.getHitEntity() instanceof Player player) {
            ChimePlayer target = playing(player);
            if (target != null && ball.getShooter() != player) {
                scheduler.player(player, () -> {
                    if (!run.closed) target.hit(0, from, force);
                }, null);
            }
        }
        ball.remove();
    }

    @EventHandler
    public void command(PlayerCommandPreprocessEvent event) {
        if (playing(event.getPlayer()) == null) return;
        String label = event.getMessage().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        if (!List.of("/chimes", "/nexachimes:chimes", "/music", "/nexabackgroundmusic:music").contains(label)) {
            event.setCancelled(true);
        }
    }

    @EventHandler public void drop(PlayerDropItemEvent event) {
        if (playing(event.getPlayer()) != null) event.setCancelled(true);
    }
    @EventHandler public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && playing(player) != null) event.setCancelled(true);
    }
    @EventHandler public void click(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && playing(player) != null) event.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && playing(player) != null) event.setCancelled(true);
    }
    @EventHandler public void hands(PlayerSwapHandItemsEvent event) {
        if (playing(event.getPlayer()) != null) event.setCancelled(true);
    }
    @EventHandler public void place(BlockPlaceEvent event) {
        if (playing(event.getPlayer()) != null) event.setCancelled(true);
    }
    @EventHandler public void breakBlock(BlockBreakEvent event) {
        if (playing(event.getPlayer()) != null) event.setCancelled(true);
    }
}
