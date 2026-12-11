package ru.nexaplay.chimes;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Firework;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

interface ChimeEvent {
    Particle GIFT_PARTICLE = particle("HAPPY_VILLAGER", "VILLAGER_HAPPY");
    Particle FIREWORK_PARTICLE = particle("FIREWORK", "FIREWORKS_SPARK");
    Particle SIGNAL_DUST = particle("DUST", "REDSTONE");

    private static Particle particle(String name, String legacy) {
        try {
            return Particle.valueOf(name);
        } catch (IllegalArgumentException unavailable) {
            return Particle.valueOf(legacy);
        }
    }

    String id();

    default Color signalColor() {
        return Color.fromRGB(switch (id()) {
            case "freeze" -> 0x61E7FF;
            case "hail" -> 0xF3FAFF;
            case "wind" -> 0x89E9BE;
            case "ice" -> 0x4C8FFF;
            case "fireworks" -> 0xFFAC52;
            case "skating" -> 0xFF92D7;
            case "arsenal" -> 0xFFE066;
            case "ember" -> 0xFF753C;
            case "colors" -> 0xEA8359;
            default -> 0xEAF2FF;
        });
    }
    default void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {}
    default void start(ChimeMatch.EventRun run) {}
    default void advance(ChimeMatch.EventRun run, int tick) {}
    default void cleanup(ChimeMatch.EventRun run) {}
    default int afterTicks(ChimeMatch.EventRun run) { return 0; }

    enum Category { CONTACT, REACTION, HAZARD, OBJECTIVE }

    default Category category() {
        return switch (id()) {
            case "arsenal", "ember", "time-thief" -> Category.CONTACT;
            case "freeze", "skating", "colors" -> Category.REACTION;
            case "hail", "wind", "ice", "fireworks" -> Category.HAZARD;
            default -> Category.OBJECTIVE;
        };
    }
    default void end(ChimeMatch.EventRun run, ChimePlayer member) {
        TrialGames.passObjective(run, member);
    }
    default boolean click(ChimeMatch.EventRun run, ChimePlayer member, org.bukkit.block.Block block, ItemStack item) {
        return false;
    }

    static List<ChimeEvent> standard() {
        return List.of(new Freeze(), new Scatter("hail", true), new Wind(),
            new Ice(), new Scatter("fireworks", false), new Skating(), new Arsenal(),
            new TrialGames.Snowman(), new TrialGames.Ember(), new FloorAndGift.Colors(),
            new FloorAndGift.Delivery(), new TimeThief());
    }

    record Freeze() implements ChimeEvent {
        public String id() { return "freeze"; }

        public void end(ChimeMatch.EventRun run, ChimePlayer member) {
            TrialGames.passObjective(run, member);
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            Player player = member.player;
            Location at = player.getLocation();
            member.movement(at, at);
            if (player.getFreezeTicks() > 0 && tick % 8 == 0) {
                player.spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, .6, 0), 9, .42, .5, .42, .01);
            }
        }
    }

    record Scatter(String id, boolean hail) implements ChimeEvent {
        static final String VISUAL_ROCKET = "nexachimes.visual_rocket";
        private static final List<Color> ROCKET_COLORS = List.of(Color.AQUA, Color.FUCHSIA, Color.LIME,
            Color.ORANGE, Color.RED, Color.PURPLE, Color.YELLOW);

        public void start(ChimeMatch.EventRun run) {
            int interval = interval(run);
            int count = (1 + Math.max(0, run.duration - firstImpact(run) - 5) / interval) * waveSize(run);
            for (int index = 0; index < count; index++) {
                boolean gift = hail && run.random.nextDouble() < run.value("gift-chance", .24);
                run.spots.add(new ChimeMatch.Spot(run.randomPoint(index / waveSize(run) * waveSize(run)),
                    gift, ConcurrentHashMap.newKeySet()));
            }
        }

        private int impact(ChimeMatch.EventRun run, int index) {
            return firstImpact(run) + index / waveSize(run) * interval(run);
        }

        private int firstImpact(ChimeMatch.EventRun run) {
            return run.integer("warning-ticks", 20, 16, Math.max(16, run.duration - 2));
        }

        private int interval(ChimeMatch.EventRun run) {
            return run.integer("wave-interval-ticks", hail ? 18 : 20, 8, 200);
        }

        private int waveSize(ChimeMatch.EventRun run) {
            return run.integer(hail ? "blocks-per-wave" : "rockets-per-wave", hail ? 5 : 4, 1, 12);
        }

        public void advance(ChimeMatch.EventRun run, int tick) {
            for (int index = 0; index < run.spots.size(); index++) {
                var spot = run.spots.get(index);
                int remaining = impact(run, index) - tick;
                if (remaining != (hail ? 14 : 10)) continue;
                var ground = spot.at();
                if (!hail) {
                    launch(run, ground, index);
                    continue;
                }
                var high = ground.clone().add(0, 6, 0);
                run.match.plugin.scheduler.region(high, () -> {
                    synchronized (run) {
                        if (run.closed) return;
                        var shard = high.getWorld().spawn(high, BlockDisplay.class, display -> {
                            display.setBlock(Material.BLUE_ICE.createBlockData());
                            display.setTransformation(new Transformation(new Vector3f(-.5f, 0, -.5f),
                                new Quaternionf(), new Vector3f(1, 1, 1), new Quaternionf()));
                            display.setTeleportDuration(12);
                            display.setPersistent(false);
                        });
                        run.entities.add(shard);
                        shard.getScheduler().execute(run.match.plugin, () -> shard.teleportAsync(ground), null, 1);
                        shard.getScheduler().execute(run.match.plugin, () -> run.removeEntity(shard), null, 14);
                    }
                });
            }
        }

        private void launch(ChimeMatch.EventRun run, Location at, int index) {
            run.match.plugin.scheduler.region(at, () -> {
                synchronized (run) {
                    if (run.closed) return;
                    var rocket = at.getWorld().spawn(at, Firework.class, entity -> {
                        entity.addScoreboardTag(VISUAL_ROCKET);
                        entity.setPersistent(false);
                        var meta = entity.getFireworkMeta();
                        meta.setPower(0);
                        meta.addEffect(FireworkEffect.builder()
                            .with(index % 2 == 0 ? FireworkEffect.Type.BALL_LARGE : FireworkEffect.Type.STAR)
                            .withColor(ROCKET_COLORS.get(index % ROCKET_COLORS.size()),
                                ROCKET_COLORS.get((index + 3) % ROCKET_COLORS.size()))
                            .withFade(Color.WHITE).withTrail().withFlicker().build());
                        entity.setFireworkMeta(meta);
                        entity.setTicksToDetonate(9);
                    });
                    run.entities.add(rocket);
                    rocket.getScheduler().execute(run.match.plugin, () -> run.entities.remove(rocket),
                        () -> run.entities.remove(rocket), 16);
                }
            });
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            Player player = member.player;
            int warning = firstImpact(run);
            double radius = run.value("radius", 2.3);
            Location pos = player.getLocation();
            for (int index = 0; index < run.spots.size(); index++) {
                ChimeMatch.Spot spot = run.spots.get(index);
                int strikeAt = impact(run, index);
                int until = strikeAt - tick;
                Location at = spot.at();
                double distance = pos.distanceSquared(at);
                if (distance > 34 * 34) continue;
                if (until > 0 && until <= warning && tick % 4 == 0) {
                    player.spawnParticle(spot.gift() ? GIFT_PARTICLE : Particle.END_ROD,
                        at, 5, .8, .12, .8, 0);
                    double height = Math.min(9, until * .21);
                    player.spawnParticle(hail ? Particle.SNOWFLAKE : FIREWORK_PARTICLE,
                        at.clone().add(0, height, 0), 7, .24, .25, .24, .025);
                }
                if (until == warning || hail && until == 14) {
                    player.playSound(at, hail && until == 14 ? "minecraft:entity.snowball.throw"
                        : hail ? "minecraft:block.glass.hit" : "minecraft:block.note_block.hat", .65f, 1.6f);
                }
                if (until == 0) {
                    if (hail) player.spawnParticle(Particle.BLOCK, at, 24, .6, .45, .6, .07,
                        Material.BLUE_ICE.createBlockData());
                    else player.spawnParticle(FIREWORK_PARTICLE, at, 14, .6, .45, .6, .07);
                    if (hail) player.playSound(at, "minecraft:block.glass.break", .6f, .85f);
                    if (hail && distance <= radius * radius && !sheltered(player, at)) {
                        member.hit(run.value("damage", 3), at, run.value("impact-knockback", .24));
                    }
                }
                if (spot.gift() && until <= 0 && until > -80 && tick % 4 == 0 && spot.claimed().isEmpty()) {
                    player.spawnParticle(GIFT_PARTICLE, at, 4, .24, .4, .24, 0);
                    if (distance <= 2.25 && spot.claimed().add(run.sharedClaim)) {
                        switch (run.randomGift(member.id)) {
                            case 0 -> member.give(ChimePlayer.Tool.SNOWBALL, 2, run.endsAt());
                            case 1 -> member.effect(PotionEffectType.SPEED, 60, 0);
                            case 2 -> member.effect(PotionEffectType.getByKey(NamespacedKey.minecraft("jump_boost")), 60, 0);
                            default -> player.setHealth(Math.min(player.getMaxHealth(), player.getHealth() + 4));
                        }
                        player.sendActionBar(run.match.plugin.notice("gift"));
                    }
                }
            }
        }

        void blast(ChimeMatch.EventRun run, Location at) {
            var scheduler = run.match.plugin.scheduler;
            double radius = run.value("radius", 3.4);
            scheduler.global(() -> {
                if (run.closed) return;
                for (ChimePlayer member : run.match.livePlayers()) {
                    scheduler.player(member.player, () -> {
                        if (run.closed || !member.active) return;
                        Location target = member.player.getLocation().add(0, .9, 0);
                        if (target.getWorld() == at.getWorld() && target.distanceSquared(at) <= radius * radius
                                && !sheltered(member.player, at)) {
                            member.hit(run.value("damage", 3), at, run.value("impact-knockback", .2));
                        }
                    }, null);
                }
            });
        }
    }

    private static boolean sheltered(Player player, Location source) {
        Location origin = player.getEyeLocation();
        Vector direction = source.toVector().subtract(origin.toVector());
        int steps = (int) Math.ceil(direction.length() * 4);
        for (int step = 1; step < steps; step++) {
            Location sample = origin.clone().add(direction.clone().multiply((double) step / steps));
            if (player.getServer().isOwnedByCurrentRegion(sample) && sample.getBlock().getType().isOccluding()) return true;
        }
        return false;
    }

    record Wind() implements ChimeEvent {
        public String id() { return "wind"; }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            if (tick % 12 != 0) return;
            Player player = member.player;
            Location loc = player.getLocation();
            Location source = run.match.arena.point(0, 1, 0);
            Vector wind = loc.toVector().subtract(source.toVector()).setY(0);
            if (wind.lengthSquared() < .01) wind.setX(1);
            wind.normalize();
            boolean sheltered = sheltered(player, source);
            double strength = run.value("knockback", .55);
            if (player.isSneaking()) strength *= run.value("crouch-multiplier", .25);
            if (sheltered) strength *= run.value("shelter-multiplier", .15);
            strength = run.match.clampKnockback(strength);
            player.spawnParticle(Particle.CLOUD, loc.add(0, .45, 0), 9, 1.1, .4, 1.1, .06);
            for (int step = 0; step < 5; step++) {
                player.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(wind.clone().multiply(step - 2)),
                    3, .25, .3, .25, .05);
            }
            player.playSound(player.getLocation(), "minecraft:weather.rain.above", .42f, .63f);
            Vector velocity = player.getVelocity().multiply(run.value("velocity-retention", .48))
                .add(wind.multiply(strength)).setY(run.value("vertical", .09));
            player.setVelocity(run.match.limitKnockback(velocity));
        }
    }

    record Ice() implements ChimeEvent {
        public String id() { return "ice"; }

        public void start(ChimeMatch.EventRun run) {
            int count = run.integer("count", 13, 1, 40);
            int delay = run.integer("delay-ticks", 60, 4, run.duration - 10);
            int min = run.integer("island-min-blocks", 3, 3, 5);
            int max = run.integer("island-max-blocks", 5, min, 5);
            int reach = (int) run.match.safeRadius() - 1;
            var available = new HashSet<Location>();
            var seeds = new ArrayList<Location>();
            for (int x = -reach; x <= reach; x++) {
                for (int z = -reach; z <= reach; z++) {
                    double radius = Math.hypot(x, z);
                    if (radius < 3 || radius > reach || x == 0 || z == 0 || Math.abs(x) == Math.abs(z)) continue;
                    Location at = run.match.arena.point(x, 0, z).toBlockLocation();
                    if (run.isGiftColumn(at)) continue;
                    available.add(at);
                    seeds.add(at);
                }
            }
            Collections.shuffle(seeds, run.random);
            int islands = 0;
            for (Location seed : seeds) {
                if (!available.contains(seed)) continue;
                if (islands == count) break;
                int size = min + run.random.nextInt(max - min + 1);
                var group = new ArrayList<Location>();
                group.add(seed);
                for (int i = 0; i < group.size() && group.size() < size; i++) {
                    Location at = group.get(i);
                    var neighbors = new ArrayList<>(List.of(at.clone().add(1, 0, 0), at.clone().add(-1, 0, 0),
                        at.clone().add(0, 0, 1), at.clone().add(0, 0, -1)));
                    Collections.shuffle(neighbors, run.random);
                    for (Location next : neighbors) {
                        if (available.contains(next) && !group.contains(next)) group.add(next);
                        if (group.size() == size) break;
                    }
                }
                if (group.size() < size) continue;
                long breaks = run.at + delay + islands++ * Math.max(0, run.duration - delay - 10) / count;
                for (Location at : group) {
                    available.remove(at);
                    var tile = new ChimeMatch.IceTile(at, breaks);
                    run.iceTiles.add(tile);
                    run.match.ice.add(tile);
                }
            }
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            int delay = run.integer("delay-ticks", 60, 4, run.duration - 10);
            if (tick % 4 != 0) return;
            for (int index = 0; index < run.iceTiles.size(); index++) {
                var ice = run.iceTiles.get(index);
                int until = (int) (ice.breaks - run.at) - tick;
                if (until < -3 || until > delay) continue;
                Location tile = ice.at;
                if (member.player.getLocation().distanceSquared(tile) < 24 * 24) {
                    member.player.sendBlockDamage(tile, until <= 0 ? 0 : 1f - (float) until / delay,
                        10000 + index);
                    if (until >= delay - 3 || until <= 3) {
                        member.player.playSound(tile, "minecraft:block.glass.hit", .6f, .85f);
                    }
                    member.player.spawnParticle(Particle.SNOWFLAKE, tile.clone().add(.5, 1.1, .5), 5, .36, .15, .36, .025);
                }
            }
        }
    }

    record Skating() implements ChimeEvent {
        public String id() { return "skating"; }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            Player player = member.player;
            if (run.initialized.add(member.id)) {
                member.effect(PotionEffectType.SPEED, run.duration - tick, run.integer("speed-amplifier", 0, 0, 3));
                player.setFreezeTicks(Math.max(player.getFreezeTicks(), run.integer("freeze-ticks", 40, 0, 120)));
            }
            if (tick % 4 == 0) {
                Vector velocity = player.getVelocity();
                double glide = run.value("glide", 1.13);
                player.setVelocity(run.match.limitKnockback(
                    new Vector(velocity.getX() * glide, velocity.getY(), velocity.getZ() * glide)));
                player.spawnParticle(Particle.SNOWFLAKE, player.getLocation(), 5, .4, .12, .4, 0);
            }
        }
    }

    record Arsenal() implements ChimeEvent {
        public String id() { return "arsenal"; }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            if (!run.initialized.add(member.id)) return;
            member.throwForce = run.match.clampKnockback(run.value("knockback", .5));
            member.dashForce = run.match.clampKnockback(run.value("dash", .42));
            member.give(ChimePlayer.Tool.SNOWBALL, run.integer("snowballs", 5, 1, 16), run.endsAt());
            member.give(ChimePlayer.Tool.DASH, 1, run.endsAt());
        }
    }

}
