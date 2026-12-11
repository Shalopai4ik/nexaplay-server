package ru.nexaplay.chimes;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.potion.PotionEffectType;

final class TimeThief implements ChimeEvent {
    private record Pair(UUID attacker, UUID target) {}
    record Hourglass(Location at, ItemDisplay display, long expires) {}

    static final class State {
        final Map<UUID, Long> deadlines = new HashMap<>();
        final Map<Pair, Long> cooldowns = new HashMap<>();
        volatile Hourglass hourglass;
    }

    public String id() { return "time-thief"; }

    public void start(ChimeMatch.EventRun run) {
        long deadline = run.at + run.integer("starting-seconds", 27, 1, 180) * 20L;
        for (ChimePlayer member : run.match.livePlayers()) run.time.deadlines.put(member.id, deadline);
    }

    public void advance(ChimeMatch.EventRun run, int tick) {
        int interval = run.integer("hourglass-interval-seconds", 5, 1, 60) * 20;
        synchronized (run) {
            Hourglass old = run.time.hourglass;
            if (old != null && run.at + tick >= old.expires()) {
                run.time.hourglass = null;
                run.removeEntity(old.display());
            }
        }
        if (tick == 0 || tick % interval != 0) return;
        for (int attempt = 0; attempt < 5; attempt++) {
            Location at = run.randomPoint();
            run.match.plugin.scheduler.region(at, () -> {
                synchronized (run) {
                    if (run.closed || run.time.hourglass != null || !at.getBlock().isEmpty()
                            || !at.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) return;
                    var display = run.display(at.clone().add(0, .5, 0), Material.CLOCK);
                    run.time.hourglass = new Hourglass(at, display, run.at + tick + interval);
                }
            });
        }
    }

    public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
        var player = member.player;
        long now = run.at + tick;
        long left;
        boolean pickedUp = false;
        Hourglass hourglass;
        synchronized (run) {
            if (run.closed) return;
            left = run.time.deadlines.getOrDefault(member.id, now) - now;
            hourglass = run.time.hourglass;
            if (left > 0 && hourglass != null && now < hourglass.expires()
                    && TrialGames.near(player.getLocation(), hourglass.at(), 1.35)) {
                left += run.integer("hourglass-seconds", 5, 1, 60) * 20L;
                run.time.deadlines.put(member.id, now + left);
                run.time.hourglass = null;
                run.removeEntity(hourglass.display());
                pickedUp = true;
            }
        }
        if (left <= 0) {
            if (run.game.progress.putIfAbsent(member.id, 1) == null) member.eliminate(false);
            return;
        }
        if (pickedUp) {
            member.effect(PotionEffectType.GLOWING, run.integer("glowing-seconds", 2, 1, 15) * 20, 0);
            player.playSound(player.getLocation(), "minecraft:block.amethyst_block.chime", .9f, 1.4f);
        }
        if (tick % 4 != 0 && !pickedUp) return;
        int seconds = (int) ((left + 19) / 20);
        TrialGames.tell(member, "time-thief", "seconds", seconds);
        Component label = Component.text(seconds + " с", seconds <= 5 ? NamedTextColor.RED : NamedTextColor.GOLD);
        if (member.timeLabel == null) {
            synchronized (run) {
                if (run.closed) return;
                TextDisplay display = player.getWorld().spawn(player.getLocation(), TextDisplay.class, entity -> {
                    entity.setBillboard(Display.Billboard.CENTER);
                    entity.setShadowed(true);
                    entity.setPersistent(false);
                    entity.text(label);
                    entity.setTransformation(new org.bukkit.util.Transformation(
                        new org.joml.Vector3f(0, 1.25f, 0), new org.joml.Quaternionf(),
                        new org.joml.Vector3f(1, 1, 1), new org.joml.Quaternionf()));
                });
                player.addPassenger(display);
                member.timeLabel = display;
                run.entities.add(display);
            }
        } else {
            member.timeLabel.text(label);
        }
        if (hourglass != null && !pickedUp && tick % 8 == 0) {
            player.spawnParticle(Particle.END_ROD, hourglass.at().clone().add(0, .6, 0), 9, .45, .6, .45, .025);
        }
    }

    public void end(ChimeMatch.EventRun run, ChimePlayer member) {
        if (!run.game.progress.containsKey(member.id)) TrialGames.passObjective(run, member);
    }

    public void cleanup(ChimeMatch.EventRun run) {
        run.time.hourglass = null;
    }

    void steal(ChimeMatch.EventRun run, ChimePlayer attacker, ChimePlayer target, Location source) {
        if (attacker == target || !attacker.active || !target.active || attacker.teleporting || target.teleporting) return;
        long now = run.match.now;
        int stolen;
        synchronized (run) {
            if (run.closed || now >= run.endsAt()) return;
            long available = run.time.deadlines.getOrDefault(target.id, now) - now;
            long own = run.time.deadlines.getOrDefault(attacker.id, now);
            Pair pair = new Pair(attacker.id, target.id);
            if (available <= 0 || own <= now || run.time.cooldowns.getOrDefault(pair, now) > now) return;
            stolen = (int) Math.min(available, run.integer("steal-seconds", 4, 1, 20) * 20L);
            run.time.deadlines.put(target.id, now + available - stolen);
            run.time.deadlines.put(attacker.id, own + stolen);
            run.time.cooldowns.put(pair, now + run.integer("steal-cooldown-ticks", 20, 4, 120));
        }
        var at = target.player.getLocation();
        target.player.spawnParticle(Particle.ENCHANT, at.clone().add(0, 1, 0), 18, .55, .5, .55, .2);
        target.player.playSound(at, "minecraft:block.amethyst_block.hit", .8f, 1.3f);
        if (stolen > 0) target.hit(0, source, run.value("knockback", .30));
        run.match.plugin.scheduler.player(attacker.player, () -> {
            if (run.closed || !attacker.active) return;
            TrialGames.tell(attacker, "time-steal", "seconds", (stolen + 19) / 20);
            attacker.player.playSound(attacker.player.getLocation(), "minecraft:block.amethyst_block.chime", .7f, 1.6f);
        }, null);
    }
}
