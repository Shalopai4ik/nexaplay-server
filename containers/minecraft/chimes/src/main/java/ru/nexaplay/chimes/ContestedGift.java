package ru.nexaplay.chimes;

import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

final class ContestedGift {
    private static final Particle.DustOptions GOLD = new Particle.DustOptions(Color.fromRGB(0xFFD45E), 1.55f);
    final Location at;
    final long landsAt;
    private final long expiresAt;
    private final AtomicReference<String> winner = new AtomicReference<>();

    ContestedGift(Location at, long landsAt, int lifetime) {
        this.at = at;
        this.landsAt = landsAt;
        expiresAt = landsAt + lifetime;
    }

    String winner() {
        String current = winner.get();
        return "".equals(current) ? null : current;
    }
    boolean expired(long tick) { return tick >= expiresAt; }
    void close() { winner.compareAndSet(null, ""); }

    void pulse(ChimePlayer member, long tick) {
        if (winner.get() != null || expired(tick)) return;
        Player player = member.player;
        Location pos = player.getLocation();
        if (pos.getWorld() != at.getWorld()) return;
        Location marker = at.clone().add(0, .16, 0);
        if (tick % 6 == 0) {
            player.spawnParticle(ChimeEvent.SIGNAL_DUST, marker, 12, .8, .1, .8, 0, GOLD);
            player.spawnParticle(Particle.END_ROD, marker.clone().add(0, 2.4, 0), 6, .12, 2.0, .12, 0);
            if (tick < landsAt) {
                double height = Math.min(6, (landsAt - tick) * .16);
                player.spawnParticle(ChimeEvent.SIGNAL_DUST, marker.clone().add(0, height, 0), 7, .28, .28, .28, 0, GOLD);
            } else {
                player.spawnParticle(ChimeEvent.FIREWORK_PARTICLE, marker.clone().add(0, .42, 0), 5, .28, .28, .28, .015);
            }
        }
        if (tick == landsAt) {
            player.playSound(marker, "minecraft:block.amethyst_block.chime", .8f, 1.3f);
        }
        if (tick >= landsAt && member.active && !member.teleporting && pos.distanceSquared(at) <= 2.25
                && winner.compareAndSet(null, member.name)) {
            member.give(ChimePlayer.Tool.SNOWBALL, 3, tick + 240);
            member.give(ChimePlayer.Tool.DASH, 1, tick + 240);
            player.setHealth(Math.min(player.getMaxHealth(), player.getHealth() + 4));
            player.sendActionBar(member.plugin.notice("contested-gift-reward"));
            player.playSound(player.getLocation(), "minecraft:entity.player.levelup", .65f, 1.35f);
        }
    }
}
