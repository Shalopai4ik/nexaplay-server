package ru.nexaplay.chimes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.inventory.ItemStack;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

final class FloorAndGift {
    private FloorAndGift() {}

    record Colors() implements ChimeEvent {
        private static final Material[] PALETTE = {
            Material.RED_CONCRETE, Material.BLUE_CONCRETE, Material.LIME_CONCRETE, Material.YELLOW_CONCRETE
        };

        public String id() { return "colors"; }

        private int cycle(ChimeMatch.EventRun run) {
            return run.integer("cycle-seconds", 5, 1, 30) * 20;
        }

        public int afterTicks(ChimeMatch.EventRun run) {
            return run.integer("collapse-ticks", 8, 2, 18);
        }

        public void start(ChimeMatch.EventRun run) {
            run.game.colorOffset = run.random.nextInt(PALETTE.length);
            double radius = run.match.safeRadius();
            int reach = (int) Math.ceil(radius);
            Map<Location, Map<Location, Integer>> chunks = new HashMap<>();
            for (int x = -reach; x <= reach; x++) {
                for (int z = -reach; z <= reach; z++) {
                    double distance = Math.hypot(x, z);
                    if (distance > radius) continue;
                    Location tile = run.match.arena.point(x, 0, z).toBlockLocation();
                    Location chunk = new Location(tile.getWorld(), tile.getBlockX() & ~15, 0, tile.getBlockZ() & ~15);
                    int color = Math.floorMod(Math.floorDiv(x, 3) + 2 * Math.floorDiv(z, 3), PALETTE.length);
                    chunks.computeIfAbsent(chunk, ignored -> new HashMap<>()).put(tile, color);
                }
            }
            chunks.forEach((chunk, tiles) -> run.match.plugin.scheduler.region(chunk, () -> {
                synchronized (run) {
                    if (run.closed) return;
                    tiles.forEach((tile, color) -> {
                        if (!tile.getBlock().getType().isSolid() || !tile.clone().add(0, 1, 0).getBlock().isEmpty()) return;
                        run.block(tile, PALETTE[color]);
                        run.game.floor.put(tile, color);
                    });
                }
            }));
            run.game.colorChunks.putAll(chunks);
        }

        private int target(ChimeMatch.EventRun run, int elapsed) {
            return (run.game.colorOffset + elapsed / cycle(run)) % PALETTE.length;
        }

        public void advance(ChimeMatch.EventRun run, int tick) {
            if (tick == 0) return;
            boolean collapse = tick == run.duration || tick % cycle(run) == 0;
            boolean restore = !collapse && tick < run.duration && tick % cycle(run) == afterTicks(run);
            if (!collapse && !restore) return;
            int chosen = target(run, tick - 1);
            run.game.colorChunks.forEach((chunk, tiles) -> run.match.plugin.scheduler.region(chunk, () -> {
                synchronized (run) {
                    if (run.closed) return;
                    tiles.forEach((tile, color) -> {
                        if (!run.game.floor.containsKey(tile)) return;
                        if (collapse && color != chosen) run.block(tile, Material.AIR);
                        if (restore) run.block(tile, PALETTE[color]);
                    });
                }
            }));
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            if (tick > run.duration) return;
            if (tick > 0 && (tick == run.duration || tick % cycle(run) == 0)) {
                Location below = member.player.getLocation().toBlockLocation();
                below.setY(run.match.arena.y);
                if (run.game.floor.getOrDefault(below, -1) != target(run, tick - 1)
                        || member.player.getLocation().getY() > run.match.arena.y + 1.6) {
                    run.game.progress.merge(member.id, 1, Integer::sum);
                    member.hit(run.value("failure-damage", 4), null, 0);
                }
            }
            if (tick >= run.duration || tick % 5 != 0) return;
            int elapsed = tick % cycle(run);
            int left = Math.min(run.duration - tick, cycle(run) - elapsed);
            var name = member.plugin.message("trial.color-" + target(run, tick));
            TrialGames.tell(member, "colors", "target", PlainTextComponentSerializer.plainText().serialize(name),
                "seconds", (left + 19) / 20);
        }

        public void end(ChimeMatch.EventRun run, ChimePlayer member) {
            if (!run.game.progress.containsKey(member.id)) TrialGames.passObjective(run, member);
        }
    }

    record Delivery() implements ChimeEvent {
        private static final Material CRYSTAL = Material.AMETHYST_SHARD;
        private static final Particle.DustOptions RECEIVER_LIGHT = new Particle.DustOptions(Color.LIME, 1.8f);

        public String id() { return "delivery"; }

        public void start(ChimeMatch.EventRun run) {
            double direction = run.random.nextBoolean() ? 1 : -1;
            run.game.pickup = run.match.arena.point(direction * 5, 1, -4);
            run.game.receivers = List.of(run.match.arena.point(-direction * 5, 1, 4),
                run.match.arena.point(direction * 5, 1, 4), run.match.arena.point(-direction * 5, 1, -4));
            run.game.dropoff = run.game.receivers.getFirst();
            marker(run, run.game.pickup, Material.GOLD_BLOCK);
            showGift(run);
        }

        private void marker(ChimeMatch.EventRun run, Location at, Material material) {
            Location floor = at.clone().subtract(0, 1, 0).toBlockLocation();
            run.match.plugin.scheduler.region(floor, () -> run.block(floor, material));
        }

        private void showGift(ChimeMatch.EventRun run) {
            Location at = run.game.pickup.clone().add(0, .65, 0);
            run.match.plugin.scheduler.region(at, () -> {
                synchronized (run) {
                    if (run.closed || run.game.carrier != null || run.game.giftDisplay != null) return;
                    run.game.giftDisplay = run.display(at, CRYSTAL);
                }
            });
        }

        public void advance(ChimeMatch.EventRun run, int tick) {
            synchronized (run) {
                run.game.dropoff = run.game.receivers.get(tick / receiverInterval(run) % run.game.receivers.size());
                if (run.game.carrier == null) return;
                var carrier = run.match.roster.get(run.game.carrier);
                if (carrier != null && carrier.active) return;
                clearCarrier(run);
                showGift(run);
            }
        }

        private int receiverInterval(ChimeMatch.EventRun run) {
            return run.integer("receiver-interval-seconds", 5, 3, 15) * 20;
        }

        private void claim(ChimeMatch.EventRun run, ChimePlayer member, Location at, long now) {
            run.game.carrier = member.id;
            run.game.carrierName = member.name;
            run.game.carrierPosition = at;
            run.game.stealAfter = now + run.integer("steal-grace-ticks", 16, 1, 60);
        }

        private void clearCarrier(ChimeMatch.EventRun run) {
            run.game.carrier = null;
            run.game.carrierName = null;
            run.game.carrierPosition = null;
            run.game.stealAfter = 0;
        }

        void steal(ChimeMatch.EventRun run, ChimePlayer attacker, ChimePlayer victim) {
            synchronized (run) {
                if (run.closed || !attacker.active || !victim.active || attacker.teleporting || victim.teleporting
                        || !victim.id.equals(run.game.carrier) || run.game.passed.contains(attacker.id)
                        || victim.clock < run.game.stealAfter || attacker.position == null) return;
                claim(run, attacker, attacker.position, victim.clock);
                victim.player.getInventory().remove(CRYSTAL);
                TrialGames.tell(victim, "delivery-stolen", "name", attacker.name);
                victim.player.playSound(victim.player.getLocation(), "minecraft:block.amethyst_block.break", .8f, .9f);
            }
        }

        private void pickupEffect(ChimePlayer member, Location at) {
            var crystal = new ItemStack(CRYSTAL);
            crystal.editMeta(meta -> {
                meta.displayName(member.plugin.message("trial.delivery-crystal"));
                meta.setEnchantmentGlintOverride(true);
            });
            member.player.getInventory().addItem(crystal);
            member.player.playSound(at, "minecraft:block.amethyst_block.chime", .9f, 1.2f);
            member.player.getWorld().spawnParticle(Particle.END_ROD, at.clone().add(0, 1, 0), 24, .4, .6, .4, .05);
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            if (run.game.passed.contains(member.id) || tick % 4 != 0) return;
            Location at = member.player.getLocation();
            Location pickup = run.game.pickup;
            Location dropoff, carrierAt;
            boolean carrying;
            String carrierName;
            synchronized (run) {
                if (run.closed) return;
                dropoff = run.game.dropoff;
                if (run.game.carrier == null && run.game.giftDisplay != null && TrialGames.near(at, pickup, 1.45)) {
                    claim(run, member, at, run.at + tick);
                    run.removeEntity(run.game.giftDisplay);
                    run.game.giftDisplay = null;
                }
                carrying = member.id.equals(run.game.carrier);
                if (carrying) {
                    if (!member.player.getInventory().contains(CRYSTAL)) pickupEffect(member, at);
                    run.game.carrierPosition = at;
                }
                if (carrying && TrialGames.near(at, dropoff, 1.45)) {
                    clearCarrier(run);
                    member.player.getInventory().remove(CRYSTAL);
                    TrialGames.passObjective(run, member);
                    member.player.setHealth(Math.min(member.player.getMaxHealth(),
                        member.player.getHealth() + Math.max(0, run.value("delivery-heal", 2))));
                    member.player.getWorld().spawnParticle(Particle.END_ROD, dropoff.clone().add(0, 1.2, 0),
                        45, .7, .9, .7, .09);
                    member.player.playSound(dropoff, "minecraft:block.amethyst_cluster.break", .8f, 1.4f);
                    showGift(run);
                    return;
                }
                carrierAt = run.game.carrierPosition;
                carrierName = run.game.carrierName;
            }
            if (carrying) {
                member.player.getWorld().spawnParticle(Particle.END_ROD, at.clone().add(0, 2, 0),
                    14, .25, .55, .25, .025);
            }
            if (tick % 8 == 0) {
                Location target = carrying ? dropoff : carrierAt == null ? pickup : carrierAt;
                int untilMove = receiverInterval(run) - tick % receiverInterval(run);
                TrialGames.tell(member, carrying ? "delivery-carry" : carrierAt == null ? "delivery-pickup" : "delivery-chase",
                    "x", target.getBlockX(), "z", target.getBlockZ(), "seconds", (untilMove + 19) / 20,
                    "name", carrierName == null ? "" : carrierName);
                member.player.spawnParticle(Particle.DUST, dropoff.clone().add(0, .2, 0),
                    28, .55, .18, .55, 0, RECEIVER_LIGHT);
                member.player.spawnParticle(Particle.END_ROD, dropoff.clone().add(0, 1.7, 0), 15, .3, 1.2, .3, .01);
                if (carrierAt == null) {
                    member.player.spawnParticle(ChimeEvent.GIFT_PARTICLE, pickup.clone().add(0, 1.5, 0), 12, .3, 1.3, .3, .02);
                }
            }
        }

        public void cleanup(ChimeMatch.EventRun run) {
            clearCarrier(run);
            run.game.giftDisplay = null;
            run.game.dropoff = null;
            run.game.receivers = List.of();
        }

        public void end(ChimeMatch.EventRun run, ChimePlayer member) {
            TrialGames.missedObjective(run, member);
        }
    }
}
