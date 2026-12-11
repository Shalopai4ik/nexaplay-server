package ru.yourserver.events.desertbr;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Silverfish;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.scheduler.BukkitTask;
import ru.yourserver.events.EventServerCore;

/**
 * Животный мир арены: только тушканчики и верблюды.
 * Остальные мобы удаляются при старте раунда, а естественный спавн запрещён.
 */
final class DesertWildlife implements Listener {
    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final List<LivingEntity> animals = new ArrayList<>();
    private BukkitTask task;
    private int jerboaLimit = 10;
    private int camelLimit = 3;
    private double radius = 14;
    private int interval = 5;
    private double jerboaDamage;
    private String jerboaName;

    DesertWildlife(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    void start(World world) {
        var config = plugin.getConfig();
        jerboaLimit = Math.max(0, config.getInt("desert-br.wildlife.jerboas", 10));
        jerboaDamage = Math.max(0, config.getDouble("desert-br.wildlife.jerboa-damage", 1));
        jerboaName = config.getString("desert-br.wildlife.jerboa-name", "Тушканчик");
        camelLimit = Math.max(0, config.getInt("desert-br.wildlife.camels", 3));
        radius = Math.max(4, config.getDouble("desert-br.wildlife.radius", 14));
        interval = Math.max(1, config.getInt("desert-br.wildlife.interval-seconds", 5));
        if (config.getBoolean("desert-br.wildlife.purge-extra-mobs", true)) purge(world);
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, () -> populate(world), 20, interval * 20L);
        }
    }

    private void purge(World world) {
        for (Entity entity : world.getEntities()) {
            if (entity instanceof Player || entity instanceof Silverfish || entity instanceof Camel) continue;
            if (entity instanceof LivingEntity) entity.remove();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void spawn(CreatureSpawnEvent event) {
        if (!game.arena(event.getLocation().getWorld())) return;
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM
            || !(event.getEntity() instanceof Camel || event.getEntity() instanceof Silverfish)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void burrow(org.bukkit.event.entity.EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Silverfish && game.arena(event.getBlock().getWorld()))
            event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void target(org.bukkit.event.entity.EntityTargetLivingEntityEvent event) {
        if (event.getEntity() instanceof Silverfish && event.getTarget() != null
            && game.arena(event.getEntity().getWorld()) && (!(event.getTarget() instanceof Player player) || !game.active(player))) event.setCancelled(true);
    }

    private void populate(World world) {
        animals.removeIf(animal -> !animal.isValid());
        long jerboas = animals.stream().filter(Silverfish.class::isInstance).count();
        long camels = animals.stream().filter(Camel.class::isInstance).count();
        if (jerboas >= jerboaLimit && camels >= camelLimit) return;
        var random = ThreadLocalRandom.current();
        for (var player : game.players()) {
            if (!game.active(player)) continue;
            Location at = player.getLocation();
            boolean wantCamel = camels < camelLimit
                && animals.stream().noneMatch(animal -> animal instanceof Camel
                    && animal.getLocation().distanceSquared(at) < 26 * 26);
            if (!wantCamel && animals.stream().anyMatch(animal -> animal instanceof Silverfish
                && animal.getLocation().distanceSquared(at) < 26 * 26)) continue;
            if (!wantCamel && jerboas >= jerboaLimit) continue;
            for (int attempt = 0; attempt < 5; attempt++) {
                double angle = random.nextDouble(Math.TAU);
                int x = at.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
                int z = at.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                var ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                Material material = ground.getType();
                if (material != Material.SAND && material != Material.RED_SAND) continue;
                Location spawn = ground.getLocation().add(.5, 1, .5);
                if (!spawn.getBlock().isEmpty() || Math.abs(spawn.getY() - at.getY()) > 8) continue;
                if (wantCamel) {
                    Camel camel = world.spawn(spawn, Camel.class, animal -> {
                        animal.setPersistent(false);
                        animal.setRemoveWhenFarAway(true);
                        animal.setAdult();
                        animal.customName(DesertMenu.text("Верблюд", DesertMenu.GOLD));
                    });
                    if (camel.isValid()) {
                        animals.add(camel);
                        camels++;
                    }
                } else {
                    Silverfish animal = world.spawn(spawn, Silverfish.class, jerboa -> {
                        jerboa.setPersistent(false);
                        jerboa.setRemoveWhenFarAway(true);
                        var attack = jerboa.getAttribute(org.bukkit.attribute.Attribute.ATTACK_DAMAGE);
                        if (attack != null) attack.setBaseValue(jerboaDamage);
                        jerboa.customName(DesertMenu.text(jerboaName, DesertMenu.GOLD));
                    });
                    if (animal.isValid()) {
                        animals.add(animal);
                        jerboas++;
                    }
                }
                break;
            }
        }
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        animals.forEach(LivingEntity::remove);
        animals.clear();
    }
}
