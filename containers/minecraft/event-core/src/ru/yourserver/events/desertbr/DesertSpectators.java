package ru.yourserver.events.desertbr;

import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.Util;

final class DesertSpectators implements Listener {
    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final Map<UUID, Integer> pending = new HashMap<>();
    private final Map<UUID, UUID> cameras = new ConcurrentHashMap<>();
    private BukkitTask refresh;
    private int round;

    DesertSpectators(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    void start() {
        round++;
        refresh = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshCameras, 5, 5);
    }

    void knockout(Player player) {
        pending.put(player.getUniqueId(), round);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.isDead() && pending.containsKey(player.getUniqueId())) player.spigot().respawn();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Integer deathRound = pending.remove(player.getUniqueId());
        if (deathRound == null) return;
        Player target = game.running() && deathRound == round ? next(null) : null;
        event.setRespawnLocation(target == null ? plugin.lobby().spawn() : target.getLocation());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead()) return;
            Player alive = game.running() && deathRound == round ? next(null) : null;
            if (alive == null) {
                game.sendHome(player);
                return;
            }
            player.getInventory().clear();
            player.setGameMode(GameMode.SPECTATOR);
            focus(player, alive);
            Util.tell(player, "<gold>Наблюдение · /dunes watch — сменить игрока, /leaveevent — вернуться в лобби.</gold>");
        });
    }

    boolean watching(Player player) { return cameras.containsKey(player.getUniqueId()); }

    void cycle(Player viewer) {
        UUID current = cameras.get(viewer.getUniqueId());
        if (current == null) return;
        Player target = next(current);
        if (target != null) focus(viewer, target);
    }

    private Player next(UUID current) {
        List<Player> alive = game.players().stream().filter(player -> game.active(player) && !player.isDead()).toList();
        if (alive.isEmpty()) return null;
        for (int i = 0; i < alive.size(); i++) {
            if (alive.get(i).getUniqueId().equals(current)) return alive.get((i + 1) % alive.size());
        }
        return alive.getFirst();
    }

    private void focus(Player viewer, Player target) {
        cameras.put(viewer.getUniqueId(), target.getUniqueId());
        viewer.setSpectatorTarget(target);
        viewer.sendActionBar(DesertMenu.text("Наблюдение · " + target.getName(), DesertMenu.GOLD));
    }

    private void refreshCameras() {
        for (var entry : cameras.entrySet()) {
            Player viewer = Bukkit.getPlayer(entry.getKey());
            if (viewer == null || !viewer.isOnline()) {
                cameras.remove(entry.getKey());
                continue;
            }
            if (viewer.getGameMode() != GameMode.SPECTATOR) viewer.setGameMode(GameMode.SPECTATOR);
            Player target = Bukkit.getPlayer(entry.getValue());
            if (target == null || !game.active(target) || target.isDead()) {
                Player alive = next(null);
                if (alive == null) leave(viewer);
                else focus(viewer, alive);
            } else if (viewer.getSpectatorTarget() != target) {
                focus(viewer, target);
            }
        }
    }

    boolean leave(Player player) {
        if (cameras.remove(player.getUniqueId()) == null) return false;
        game.sendHome(player);
        return true;
    }

    void quit(Player player) {
        pending.remove(player.getUniqueId());
        if (cameras.remove(player.getUniqueId()) != null) {
            player.setSpectatorTarget(null);
            player.setGameMode(GameMode.SURVIVAL);
        }
    }

    void stop() {
        if (refresh != null) refresh.cancel();
        refresh = null;
        for (UUID id : List.copyOf(cameras.keySet())) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null) leave(viewer);
        }
        cameras.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void startCamera(PlayerStartSpectatingEntityEvent event) {
        UUID current = cameras.get(event.getPlayer().getUniqueId());
        if (current != null && !event.getNewSpectatorTarget().getUniqueId().equals(current)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void stopCamera(PlayerStopSpectatingEntityEvent event) {
        UUID assigned = cameras.get(event.getPlayer().getUniqueId());
        if (event.getSpectatorTarget() instanceof Player target && target.getUniqueId().equals(assigned)
            && game.active(target) && !target.isDead()) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void teleport(PlayerTeleportEvent event) {
        if (!watching(event.getPlayer()) || event.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        Player target = Bukkit.getPlayer(cameras.get(event.getPlayer().getUniqueId()));
        if (target == null || event.getTo() == null || event.getTo().getWorld() != target.getWorld()
            || event.getTo().distanceSquared(target.getLocation()) > 4) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void commands(PlayerCommandPreprocessEvent event) {
        if (!watching(event.getPlayer())) return;
        String command = event.getMessage().strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (List.of("/leaveevent", "/nexaextras:leaveevent", "/dunes watch", "/nexaextras:dunes watch").contains(command)) return;
        event.setCancelled(true);
        Util.tell(event.getPlayer(), "<gray>Наблюдение · /dunes watch или /leaveevent.</gray>");
    }
}
