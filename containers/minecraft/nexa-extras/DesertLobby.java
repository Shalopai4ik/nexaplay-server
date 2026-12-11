import fr.xephi.authme.api.v3.AuthMeApi;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.desertbr.DesertRank;
import ru.yourserver.events.desertbr.EventParties;

final class DesertLobby implements Listener {
    private final NexaExtras plugin;
    private final Set<UUID> flight = new HashSet<>();
    private final Map<UUID, LivingEntity> pets = new HashMap<>();
    private final Map<Projectile, Player> trails = new HashMap<>();
    private final Map<UUID, Boolean> votes = new HashMap<>();
    private TextDisplay hall;

    DesertLobby(NexaExtras plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::effects, 10, 10);
        Bukkit.getScheduler().runTaskTimer(plugin, this::updateHall, 60, 200);
    }

    boolean inLobby(Player player) {
        return AuthMeApi.getInstance().isAuthenticated(player) && EventServerCore.get().lobby().isInLobby(player);
    }

    void fly(Player player) {
        if (!inLobby(player) || !DesertRank.of(player).includes(DesertRank.PULSE)) {
            player.sendMessage(Component.text("Полёт с PULSE доступен в лобби.", NamedTextColor.GOLD));
            return;
        }
        if (flight.contains(player.getUniqueId())) {
            stopFlight(player);
            player.sendActionBar(Component.text("Полёт выключен", NamedTextColor.GOLD));
        } else {
            flight.add(player.getUniqueId());
            player.setAllowFlight(true);
            player.sendActionBar(Component.text("Полёт в лобби включён", NamedTextColor.GOLD));
        }
    }

    private void stopFlight(Player player) {
        if (!flight.remove(player.getUniqueId())) return;
        if (player.getGameMode() == org.bukkit.GameMode.SURVIVAL || player.getGameMode() == org.bukkit.GameMode.ADVENTURE) {
            player.setFlying(false);
            player.setAllowFlight(false);
            player.setFallDistance(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void login(PlayerLoginEvent event) {
        if (event.getResult() == PlayerLoginEvent.Result.KICK_FULL
            && DesertRank.of(event.getPlayer()).includes(DesertRank.SPARK)
            && Bukkit.getOnlinePlayers().size() < Bukkit.getMaxPlayers() + 2) event.allow();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void flightCommand(PlayerCommandPreprocessEvent event) {
        String command = event.getMessage().split(" ", 2)[0];
        if (!command.equalsIgnoreCase("/fly") || !DesertRank.of(event.getPlayer()).includes(DesertRank.PULSE)) return;
        event.setCancelled(true);
        fly(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        if (flight.contains(event.getPlayer().getUniqueId()) && !inLobby(event.getPlayer())) stopFlight(event.getPlayer());
    }

    @EventHandler
    public void world(PlayerChangedWorldEvent event) { clear(event.getPlayer()); }

    @EventHandler
    public void quit(PlayerQuitEvent event) { clear(event.getPlayer()); }

    private void clear(Player player) {
        stopFlight(player);
        removePet(player.getUniqueId());
        votes.remove(player.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void protectPet(EntityDamageByEntityEvent event) {
        if (pets.containsValue(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void projectile(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player && !inLobby(player)
            && DesertRank.of(player).includes(DesertRank.PRISM)
            && Set.of("world_desert", "world_blood").contains(player.getWorld().getName())) trails.put(event.getEntity(), player);
    }

    private String settings(Player player, String field) {
        return "players." + player.getUniqueId() + ".desert-style." + field;
    }

    void toggleEffect(Player player) {
        if (!DesertRank.of(player).includes(DesertRank.SHARD)) return;
        plugin.getConfig().set(settings(player, "effect"), !effectEnabled(player));
        plugin.saveConfig();
    }

    boolean effectEnabled(Player player) {
        return plugin.getConfig().getBoolean(settings(player, "effect"), true);
    }

    boolean pet(Player player, EntityType type) {
        DesertRank required = type == EntityType.ALLAY ? DesertRank.VORTEX : DesertRank.ZENITH;
        if (!inLobby(player) || !DesertRank.of(player).includes(required)) return false;
        LivingEntity current = pets.get(player.getUniqueId());
        removePet(player.getUniqueId());
        if (current == null || current.getType() != type) {
            LivingEntity pet = (LivingEntity) player.getWorld().spawnEntity(petSpot(player), type);
            pet.setPersistent(false);
            pet.setInvulnerable(true);
            pet.setAI(false);
            pet.setSilent(true);
            pet.setCollidable(false);
            pets.put(player.getUniqueId(), pet);
        }
        return true;
    }

    private Location petSpot(Player player) {
        Location at = player.getLocation();
        return at.add(at.getDirection().setY(0).multiply(-1.25)).add(.55, .25, 0);
    }

    private void removePet(UUID id) {
        LivingEntity pet = pets.remove(id);
        if (pet != null) pet.remove();
    }

    private void effects() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            DesertRank rank = DesertRank.of(player);
            if (!inLobby(player)) {
                if (flight.contains(player.getUniqueId())) stopFlight(player);
                if (pets.containsKey(player.getUniqueId())) removePet(player.getUniqueId());
                continue;
            }
            if (!rank.includes(DesertRank.PULSE)) stopFlight(player);
            LivingEntity pet = pets.get(player.getUniqueId());
            if (pet != null) {
                DesertRank minimum = pet.getType() == EntityType.ALLAY ? DesertRank.VORTEX : DesertRank.ZENITH;
                if (!pet.isValid() || !rank.includes(minimum)) removePet(player.getUniqueId());
                else pet.teleport(petSpot(player));
            }
            if (rank.includes(DesertRank.SHARD) && effectEnabled(player)) {
                boolean aura = rank.includes(DesertRank.GLOW);
                Location at = player.getLocation().add(0, aura ? 1.05 : .2, 0);
                if (rank.includes(DesertRank.AETHER))
                    at.getWorld().spawnParticle(Particle.DUST, at, 5, .45, .35, .45, 0, DesertRank.sand(player));
                else at.getWorld().spawnParticle(rank.particle, at, aura ? 5 : 2, .45, .35, .45, .01);
            }
        }
        trails.entrySet().removeIf(entry -> {
            Projectile projectile = entry.getKey();
            Player owner = entry.getValue();
            if (!projectile.isValid() || projectile.isOnGround() || !owner.isOnline()
                || !DesertRank.of(owner).includes(DesertRank.PRISM)) return true;
            Location at = projectile.getLocation();
            at.getWorld().spawnParticle(Particle.DUST, at, 3, .12, .12, .12, 0, DesertRank.sand(owner));
            return false;
        });
    }

    void vote(Player player, boolean desert) {
        votes.put(player.getUniqueId(), desert);
        player.sendActionBar(Component.text("Голос ×" + DesertRank.of(player).votes
            + (desert ? " · Королевская битва" : " · Кровавая луна"), DesertRank.accentColor(player)));
    }

    int score(boolean desert) {
        return votes.entrySet().stream().filter(entry -> entry.getValue() == desert)
            .map(entry -> Bukkit.getPlayer(entry.getKey())).filter(player -> player != null && inLobby(player))
            .mapToInt(player -> DesertRank.of(player).votes).sum();
    }

    void joinVotedMode(Player player) {
        int desert = score(true);
        int blood = score(false);
        if (desert == blood) {
            player.sendMessage(Component.text("Выбери режим. При равном счёте решение за игроком.", NamedTextColor.GOLD));
            return;
        }
        var games = EventServerCore.get().games();
        if (desert > blood) games.desert().openMenu(player, false);
        else EventParties.enterBlood(player);
    }

    void updateHall() {
        Location spawn = EventServerCore.get().lobby().spawn();
        if (spawn.getWorld() == null) return;
        boolean changed = false;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!inLobby(player)) continue;
            String path = "hall." + player.getUniqueId();
            String name = DesertRank.of(player) == DesertRank.NEXUS ? player.getName() : null;
            if (!java.util.Objects.equals(plugin.getConfig().getString(path), name)) {
                plugin.getConfig().set(path, name);
                changed = true;
            }
        }
        if (changed) plugin.saveConfig();
        if (hall == null || !hall.isValid()) {
            hall = spawn.getWorld().spawn(spawn.add(-4, 2.7, -3), TextDisplay.class, display -> {
                display.setPersistent(false);
                display.setBillboard(Display.Billboard.CENTER);
                display.setShadowed(true);
                display.setSeeThrough(false);
                display.setViewRange(.45f);
            });
        }
        var section = plugin.getConfig().getConfigurationSection("hall");
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text("ЗАЛ СЛАВЫ NEXA", NamedTextColor.GOLD));
        if (section != null) section.getValues(false).values().stream().map(String::valueOf).sorted().limit(10)
            .forEach(name -> lines.add(Component.text("[NEXUS] ", DesertRank.NEXUS.color).append(DesertRank.NEXUS.nickname(name))));
        hall.text(Component.join(net.kyori.adventure.text.JoinConfiguration.separator(Component.newline()), lines));
    }

    void stop() {
        Bukkit.getOnlinePlayers().forEach(this::clear);
        for (UUID id : List.copyOf(pets.keySet())) removePet(id);
        if (hall != null) hall.remove();
        trails.clear();
    }
}
