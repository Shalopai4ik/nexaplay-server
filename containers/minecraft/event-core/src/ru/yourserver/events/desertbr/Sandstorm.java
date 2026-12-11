package ru.yourserver.events.desertbr;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.time.Duration;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import ru.yourserver.events.EventServerCore;

final class Sandstorm {
    private double windX = .94;
    private double windZ = .34;
    private int shelterHeight = 10;
    private double outsideDamagePerBlock = .5;
    private double outsideDamageMax = 6;
    private int fogDarkness = 35;
    private int fogBlindness = 16;
    private int fogRefreshTicks;
    private int curtainLanes;
    private int curtainParticles;
    private double curtainReach;
    private double curtainStep;
    private Particle.DustTransition curtainDust;
    private int fogSlowness = 30;
    private int fogSlownessAmplifier = 1;
    private int fogDarknessAmplifier = 0;
    private int fogBlindnessAmplifier = 0;
    private static final Particle.DustTransition HAZE =
        new Particle.DustTransition(Color.fromRGB(191, 129, 65), Color.fromRGB(239, 196, 129), 2.1f);
    private static final Particle.DustOptions FINE_SAND =
        new Particle.DustOptions(Color.fromRGB(238, 194, 128), .8f);
    private static final Vector UP = new Vector(0, 1, 0);
    private static final double[][] ROOF_SAMPLES = {{0, 0}, {-.29, -.29}, {-.29, .29}, {.29, -.29}, {.29, .29}};
    private int interval;
    private int shrinkDelay;
    static final Particle.DustOptions SAND = new Particle.DustOptions(Color.fromRGB(224, 165, 89), 1.5f);
    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final BossBar bar = BossBar.bossBar(DesertMenu.text("Песчаная буря", DesertMenu.GOLD), 1,
        BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
    private final Map<UUID, Long> filters = new HashMap<>();
    private final Map<UUID, Set<PotionEffectType>> applied = new HashMap<>();
    private final Map<UUID, Boolean> shelter = new HashMap<>();
    private BukkitTask task;
    private long tick;
    private int duration;
    private int warning;
    private double centerX;
    private double centerZ;
    private double radius;
    private double firstRadius;
    private double lastRadius;
    private double shrinkSeconds;
    private double damage;
    private double particleDensity;
    private double visualRadius;
    private int visualPeriod;
    private double outsideBaseDamage;

    Sandstorm(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    static double startRadius(ConfigurationSection config) {
        return Math.max(25, config.getDouble("desert-br.border.start-size", 400) / 2);
    }

    int interval() { return interval; }

    void start() {
        var config = plugin.getConfig();
        centerX = config.getDouble("desert-br.border.center-x", 0);
        centerZ = config.getDouble("desert-br.border.center-z", 0);
        firstRadius = startRadius(config);
        lastRadius = Math.clamp(config.getDouble("desert-br.border.end-size", 40) / 2, 6, firstRadius);
        shrinkSeconds = Math.max(1, config.getDouble("desert-br.border.shrink-seconds", 300));
        interval = interval(config);
        shrinkDelay = shrinkDelay(config);
        duration = Math.clamp(config.getInt("desert-br.storm.duration-seconds", 12), 3, 20);
        warning = Math.clamp(config.getInt("desert-br.storm.warning-seconds", 5), 1, Math.min(15, interval - duration));
        damage = Math.max(.5, config.getDouble("desert-br.storm.damage", 2));
        double density = config.getDouble("desert-br.storm.particle-density", 1);
        particleDensity = Double.isFinite(density) ? Math.clamp(density, .25, 2) : 1;
        visualRadius = Math.clamp(config.getDouble("desert-br.storm.visual.radius", 30), 8, 48);
        visualPeriod = Math.max(5, config.getInt("desert-br.storm.visual.period-ticks", 5));
        visualPeriod = (visualPeriod + 4) / 5 * 5;
        outsideBaseDamage = Math.max(0, config.getDouble("desert-br.storm.outside-base-damage", 2));
        windX = config.getDouble("desert-br.storm.wind.x", .94);
        windZ = config.getDouble("desert-br.storm.wind.z", .34);
        shelterHeight = Math.clamp(config.getInt("desert-br.storm.shelter.scan-height", 10), 1, 32);
        outsideDamagePerBlock = Math.max(0, config.getDouble("desert-br.storm.outside-damage-per-block", .5));
        outsideDamageMax = Math.max(0, config.getDouble("desert-br.storm.outside-damage-max", 6));
        fogDarkness = Math.clamp(config.getInt("desert-br.storm.fog.darkness-ticks", 35), 0, 200);
        fogBlindness = Math.clamp(config.getInt("desert-br.storm.fog.blindness-ticks", 16), 0, 200);
        fogRefreshTicks = Math.max(5, config.getInt("desert-br.storm.fog.refresh-ticks", 10));
        fogRefreshTicks = (fogRefreshTicks + 4) / 5 * 5;
        var fog = config.getConfigurationSection("desert-br.storm.visual.curtain");
        curtainLanes = boundedInt(fog, "lanes", 7, 1, 11);
        curtainParticles = boundedInt(fog, "particles-per-lane", 10, 1, 24);
        curtainReach = fog == null ? 19 : Math.clamp(fog.getDouble("reach", 19), 6, visualRadius);
        curtainStep = fog == null ? 1.5 : Math.clamp(fog.getDouble("step", 1.5), 1, 4);
        int near = boundedInt(fog, "near-rgb", 0xC18750, 0, 0xFFFFFF);
        int far = boundedInt(fog, "far-rgb", 0xF1CC8D, 0, 0xFFFFFF);
        float size = (float) (fog == null ? 3.3 : Math.clamp(fog.getDouble("size", 3.3), .5, 4));
        curtainDust = new Particle.DustTransition(Color.fromRGB(near), Color.fromRGB(far), size);
        fogSlowness = Math.clamp(config.getInt("desert-br.storm.fog.slowness-ticks", 30), 0, 200);
        fogSlownessAmplifier = Math.clamp(config.getInt("desert-br.storm.fog.slowness-amplifier", 1), 0, 4);
        fogDarknessAmplifier = Math.clamp(config.getInt("desert-br.storm.fog.darkness-amplifier", 0), 0, 4);
        fogBlindnessAmplifier = Math.clamp(config.getInt("desert-br.storm.fog.blindness-amplifier", 0), 0, 4);
        tick = 0;
        radius = firstRadius;
        game.players().forEach(player -> player.showBossBar(bar));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 5, 5);
    }

    private static int boundedInt(ConfigurationSection config, String key, int fallback, int min, int max) {
        return Math.clamp(config == null ? fallback : config.getInt(key, fallback), min, max);
    }

    static int interval(ConfigurationSection config) {
        return Math.clamp(config.getInt("desert-br.storm.interval-seconds", 40), 25, 180);
    }

    static int shrinkDelay(ConfigurationSection config) {
        return Math.max(0, config.getInt("desert-br.border.shrink-delay-seconds", 60));
    }

    private void update() {
        tick += 5;
        double now = tick / 20.0;
        double phase = now % interval;
        boolean wave = now >= interval && phase < duration;
        boolean warningActive = phase >= interval - warning;
        boolean shrink = now >= shrinkDelay;
        radius = radiusAt(now);
        bar.color(wave ? BossBar.Color.RED : warningActive ? BossBar.Color.YELLOW : BossBar.Color.WHITE);
        bar.name(DesertMenu.text((wave ? "ПЕСЧАНАЯ БУРЯ · " + (int) Math.ceil(duration - phase) + " с"
            : "До бури " + (int) Math.ceil(interval - phase) + " с") + "   ·   Зона " + Math.round(radius * 2)
            + " м" + (shrink ? "" : "   ·   Сужение через " + (int) Math.ceil(shrinkDelay - now) + " с"),
            wave ? DesertMenu.RED : DesertMenu.GOLD));
        bar.progress((float) (wave ? 1 - phase / duration : 1 - phase / interval));

        for (Player player : List.copyOf(game.players())) {
            if (!game.active(player) || player.isDead()) continue;
            Location at = player.getLocation();
            double dx = at.getX() - centerX;
            double dz = at.getZ() - centerZ;
            double outside = Math.max(Math.abs(dx), Math.abs(dz)) - radius;
            game.recordStorm(player, outside > 0, now >= interval && phase == duration);
            UUID id = player.getUniqueId();
            if (tick % 10 == 0 || !shelter.containsKey(id)) shelter.put(id, covered(at));
            boolean sheltered = shelter.get(id);
            boolean exposed = !sheltered && (wave || outside > 0);
            if (tick % visualPeriod == 0 && (wave || warningActive || tick % 10 == 0)) {
                // The same wind passes through the arena before, during and after a wave.
                double intensity = wave || outside > 0 ? 1 : warningActive ? .52 : .21;
                outdoorStreams(player, at, intensity);
                if (wave) dustCurtain(player, sheltered);
                if (sheltered) {
                    if (wave || warningActive) doorwayStreams(player, intensity);
                } else {
                    nearbyGust(player, at, intensity);
                }
            }
            if (tick % visualPeriod == 0 && (wave || warningActive || shrink)) {
                edge(player, at, centerX + Math.copySign(radius, dx), true, Math.clamp(at.getZ(), centerZ - radius, centerZ + radius));
                edge(player, at, centerZ + Math.copySign(radius, dz), false, Math.clamp(at.getX(), centerX - radius, centerX + radius));
            }
            if (phase == 0 && wave) {
                banner(player, "ПЕСЧАНАЯ БУРЯ", sheltered ? "Ты в укрытии" : "Ищи сплошную крышу", sheltered);
                player.playSound(at, Sound.ENTITY_BREEZE_WIND_BURST, .9f, .65f);
            }
            if (tick % 10 == 0 && (wave || warningActive || outside > 0)) {
                player.sendActionBar(DesertMenu.text(outside > 0 ? "ЗА ЗОНОЙ · двигайся к центру"
                    : sheltered && wave ? "УКРЫТИЕ · буря снаружи"
                    : wave ? "НА ОТКРЫТОМ МЕСТЕ · буря наносит урон"
                    : "БУРЯ ЧЕРЕЗ " + (int)Math.ceil(interval - phase) + " С · найди укрытие",
                    sheltered ? NamedTextColor.GREEN : DesertMenu.GOLD));
            }
            if (!exposed) clearEffects(player);
            if (wave && !sheltered && fogBlindness > 0 && (phase == 0 || tick % fogRefreshTicks == 0)
                && filters.getOrDefault(id, 0L) <= tick) {
                effect(player, PotionEffectType.BLINDNESS, Math.max(fogBlindness, fogRefreshTicks + 10),
                    fogBlindnessAmplifier);
            }
            if (tick % 20 != 0) continue;
            if (warningActive && phase == interval - warning) {
                banner(player, "БУРЯ ЧЕРЕЗ " + warning + " С", "Ищи сплошную крышу", false);
                player.playSound(at, Sound.BLOCK_BELL_USE, .9f, .72f);
            } else if (warningActive && phase == interval - 3) {
                player.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASS, .9f, .65f);
            }
            if (wave || outside > 0) {
                player.playSound(at, Sound.ENTITY_BREEZE_IDLE_AIR, sheltered ? .22f : .55f, .75f);
                player.playSound(at, Sound.BLOCK_SAND_STEP, sheltered ? .15f : .4f, .65f);
                if (wave && phase % 4 == 2) {
                    player.playSound(at.clone().add(-windX * 6, 0, -windZ * 6),
                        Sound.ENTITY_BREEZE_WIND_BURST, sheltered ? .17f : .38f, .75f);
                }
            }
            if (exposed) {
                if (filters.getOrDefault(id, 0L) <= tick) {
                    if (fogDarkness > 0) effect(player, PotionEffectType.DARKNESS, fogDarkness, fogDarknessAmplifier);
                    if (fogSlowness > 0)
                        effect(player, PotionEffectType.SLOWNESS, fogSlowness, fogSlownessAmplifier);
                }
            }
            double directHit = wave && !sheltered ? damage : 0;
            double boundaryHit = outside > 0 ? outsideBaseDamage
                + Math.min(outsideDamageMax, outside * outsideDamagePerBlock) : 0;
            if (directHit + boundaryHit > 0) player.damage(directHit + boundaryHit);
        }
    }

    private void banner(Player player, String headline, String subtitle, boolean safe) {
        player.showTitle(Title.title(DesertMenu.text(headline, safe ? DesertMenu.GOLD : DesertMenu.RED),
            DesertMenu.text(subtitle, DesertMenu.LIGHT),
            Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1450), Duration.ofMillis(350))));
    }

    boolean covered(Location at) {
        Location eyes = at.clone().add(0, 1.38, 0);
        double distance = at.getWorld().getMaxHeight() - eyes.getY();
        if (distance <= 0) return false;
        for (double[] sample : ROOF_SAMPLES) {
            Location point = eyes.clone().add(sample[0], 0, sample[1]);
            if (!roofAbove(point)) return false;
        }
        return true;
    }

    private boolean roofAbove(Location point) {
        var world = point.getWorld();
        int limit = (int) Math.floor(point.getY() + shelterHeight);
        int top = Math.min(world.getHighestBlockYAt(point.getBlockX(), point.getBlockZ()), limit);
        while (point.getY() <= top + 1) {
            var hit = world.rayTraceBlocks(point, UP, top + 1 - point.getY(), FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitBlock() == null) return false;
            var block = hit.getHitBlock();
            if (block.getType().isSolid() && !block.getType().name().endsWith("_LEAVES")
                && block.getCollisionShape().getBoundingBoxes().stream()
                    .anyMatch(box -> box.getWidthX() >= 1 && box.getWidthZ() >= 1 && box.getHeight() >= .5)) return true;
            point.setY(block.getY() + 1.0001);
        }
        return false;
    }

    private void outdoorStreams(Player player, Location at, double intensity) {
        var world = at.getWorld();
        int lanes = intensity >= .5 ? 7 : 4;
        double drift = tick % 100 / 100.0;
        // Stagger the lines so they flow past the player instead of rotating around them.
        for (int lane = 0; lane < lanes; lane++) {
            double crosswind = (lane - (lanes - 1) / 2.0) * 5;
            double along = -14 + 28 * ((drift + lane * .38) % 1);
            for (int segment = 0; segment < 2; segment++) {
                var point = at.clone().add(
                    windX * (along - segment * 2.8) - windZ * crosswind, 0,
                    windZ * (along - segment * 2.8) + windX * crosswind);
                if (point.distanceSquared(at) > visualRadius * visualRadius
                    || !world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)) continue;
                int surface = world.getHighestBlockYAt(point.getBlockX(), point.getBlockZ());
                if (Math.abs(surface - at.getY()) > 12) continue;
                point.setY(surface + (segment == 0 ? 1.35 : 1.9));
                player.spawnParticle(Particle.DUST_COLOR_TRANSITION, point, particles(intensity * 6), 1.1, .6, .4, 0, HAZE);
                if (intensity >= .5 && segment == 0) movingGrain(player, point, .75 * intensity);
            }
        }
    }

    private void nearbyGust(Player player, Location at, double intensity) {
        for (int lane = -1; lane <= 1; lane++) {
            double across = lane * 2.15;
            double along = (tick % 40) / 10.0 - 2.8;
            var point = at.clone().add(windX * along - windZ * across, .9 + (lane + 1) * .35,
                windZ * along + windX * across);
            if (!point.getBlock().isPassable()) continue;
            player.spawnParticle(Particle.DUST, point, particles(7 * intensity), .85, .5, .35, 0, FINE_SAND);
            if (intensity >= .5) movingGrain(player, point, intensity);
        }
    }

    private void doorwayStreams(Player player, double intensity) {
        var eyes = player.getEyeLocation();
        var world = eyes.getWorld();
        var view = eyes.getDirection().setY(0);
        if (view.lengthSquared() < 0.001) return;
        view.normalize();
        for (int lane = -1; lane <= 1; lane++) {
            var direction = view.clone().rotateAroundY(lane * .24);
            double distance = 4 + Math.floorMod(tick / 5 + lane * 3, 12);
            var point = eyes.clone().add(direction.clone().multiply(distance));
            if (!world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)
                || point.getY() < world.getHighestBlockYAt(point.getBlockX(), point.getBlockZ()) + .5
                || world.rayTraceBlocks(eyes, direction, distance, FluidCollisionMode.NEVER, true) != null) continue;
            player.spawnParticle(Particle.DUST_COLOR_TRANSITION, point, particles(12 * intensity), 1.1, .55, .8, 0, HAZE);
            movingGrain(player, point, .75 * intensity);
        }
    }

    private void dustCurtain(Player player, boolean sheltered) {
        Location eyes = player.getEyeLocation();
        World world = eyes.getWorld();
        double yaw = Math.toRadians(eyes.getYaw());
        Vector forward = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        for (int lane = 0; lane < curtainLanes; lane++) {
            double offset = lane - (curtainLanes - 1) / 2.0;
            Vector direction = forward.clone().rotateAroundY(offset * .19);
            double first = sheltered ? 3 : 4 + Math.floorMod(tick / 5 + lane * 2, 7);
            for (double distance = first; distance <= curtainReach; distance += curtainStep) {
                Location sample = eyes.clone().add(direction.clone().multiply(distance));
                if (!world.isChunkLoaded(sample.getBlockX() >> 4, sample.getBlockZ() >> 4)) break;
                if (!sample.getBlock().isPassable() || roofAbove(sample.clone())) continue;
                if (sheltered && world.rayTraceBlocks(eyes, direction, distance, FluidCollisionMode.NEVER, true) != null)
                    break;
                // Voids between the broad dust plumes keep doors and nearby players readable.
                player.spawnParticle(Particle.DUST_COLOR_TRANSITION, sample, curtainParticles,
                    .85, .9, .85, 0, curtainDust);
                movingGrain(player, sample, .82);
                break;
            }
        }
    }

    private void movingGrain(Player player, Location point, double speed) {
        // A particle count of zero makes the offsets a velocity vector on the client.
        player.spawnParticle(Particle.ASH, point, 0, windX, .07, windZ, speed);
    }

    private int particles(double base) {
        return Math.max(1, (int) Math.round(base * particleDensity));
    }

    double shrinkEndsAt() {
        return shrinkDelay + shrinkSeconds;
    }

    private double radiusAt(double seconds) {
        return firstRadius - (firstRadius - lastRadius) * Math.clamp((seconds - shrinkDelay) / shrinkSeconds, 0, 1);
    }

    boolean containsAt(Location at, double margin, double seconds) {
        return Math.max(Math.abs(at.getX() - centerX), Math.abs(at.getZ() - centerZ)) + margin <= radiusAt(seconds);
    }

    boolean contains(Location at, double margin) {
        return Math.max(Math.abs(at.getX() - centerX), Math.abs(at.getZ() - centerZ)) + margin <= radius;
    }

    private void effect(Player player, PotionEffectType type, int duration, int amplifier) {
        PotionEffect existing = player.getPotionEffect(type);
        Set<PotionEffectType> owned = applied.computeIfAbsent(player.getUniqueId(), key -> new HashSet<>());
        if (existing != null && (!owned.contains(type) || existing.hasParticles() || existing.hasIcon())) return;
        player.addPotionEffect(new PotionEffect(type, duration, amplifier, false, false, false));
        owned.add(type);
    }

    private void clearEffects(Player player) {
        Set<PotionEffectType> owned = applied.remove(player.getUniqueId());
        if (owned == null) return;
        for (PotionEffectType type : owned) {
            PotionEffect active = player.getPotionEffect(type);
            if (active != null && !active.hasParticles() && !active.hasIcon()) player.removePotionEffect(type);
        }
    }

    private void edge(Player player, Location at, double fixed, boolean xEdge, double along) {
        for (int offset = -16; offset <= 16; offset += 4) {
            double slide = along + offset + (tick % 40) / 10.0;
            double center = xEdge ? centerZ : centerX;
            if (Math.abs(slide - center) > radius) continue;
            var point = new Location(at.getWorld(), xEdge ? fixed : slide, at.getY() + 2, xEdge ? slide : fixed);
            if (point.distanceSquared(at) > visualRadius * visualRadius
                || !at.getWorld().isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)
                || !point.getBlock().isPassable() || roofAbove(point.clone())) continue;
            double swirl = Math.sin(tick * .11 + offset) * 1.1;
            point.add(xEdge ? swirl : 0, 0, xEdge ? 0 : swirl);
            player.spawnParticle(Particle.DUST_COLOR_TRANSITION, point, particles(14), xEdge ? .65 : 1.2, 3.4, xEdge ? 1.2 : .65, 0, HAZE);
        }
    }

    void filter(Player player) {
        filter(player, 9);
    }

    void filter(Player player, int seconds) {
        filters.merge(player.getUniqueId(), tick + seconds * 20, Math::max);
        clearEffects(player);
    }

    void hide(Player player) {
        player.hideBossBar(bar);
        filters.remove(player.getUniqueId());
        shelter.remove(player.getUniqueId());
        clearEffects(player);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        game.players().forEach(this::hide);
        filters.clear();
        applied.clear();
        shelter.clear();
    }
}
