package ru.nexaplay.chimes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

final class TrialGames {
    private TrialGames() {}

    static final class State {
        final Map<UUID, Integer> progress = new ConcurrentHashMap<>();
        final Set<UUID> passed = ConcurrentHashMap.newKeySet();
        final Map<UUID, Long> holders = new ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicBoolean firstSnowman = new java.util.concurrent.atomic.AtomicBoolean();
        int desiredHolders;
        int colorOffset;
        final Map<Location, Integer> floor = new ConcurrentHashMap<>();
        final Map<Location, Map<Location, Integer>> colorChunks = new ConcurrentHashMap<>();
        Location pickup;
        List<Location> receivers = List.of();
        Location dropoff, carrierPosition;
        UUID carrier;
        String carrierName;
        long stealAfter;
        org.bukkit.entity.ItemDisplay giftDisplay;
    }

    static void tell(ChimePlayer member, String key, Object... values) {
        member.player.sendActionBar(member.plugin.message("trial." + key, values));
    }

    static boolean near(Location left, Location right, double radius) {
        return left.getWorld() == right.getWorld() && left.distanceSquared(right) <= radius * radius;
    }

    static void passObjective(ChimeMatch.EventRun run, ChimePlayer member) {
        if (run.game.passed.add(member.id)) {
            member.trialsWon++;
            tell(member, "success");
            member.player.playSound(member.player.getLocation(), "minecraft:block.note_block.chime", .6f, 1.4f);
        }
    }

    static void missedObjective(ChimeMatch.EventRun run, ChimePlayer member) {
        if (run.game.passed.contains(member.id)) return;
        tell(member, "missed");
        member.hit(run.value("failure-damage", 4), null, 0);
    }

    static void clearItems(ChimePlayer member) {
        member.player.getInventory().remove(Material.WHITE_WOOL);
        member.player.getInventory().remove(Material.PUMPKIN);
        member.player.getInventory().remove(Material.CARVED_PUMPKIN);
        member.player.getInventory().remove(Material.CHARCOAL);
        member.player.getInventory().remove(Material.AMETHYST_SHARD);
    }

    record Snowman() implements ChimeEvent {
        private static final Particle.DustOptions PAD_LIGHT = new Particle.DustOptions(Color.AQUA, 1.7f);

        public String id() { return "snowman"; }

        private Material head(ChimeMatch.EventRun run) {
            return run.config != null && !run.config.getBoolean("carved-pumpkin", true) ? Material.PUMPKIN : Material.CARVED_PUMPKIN;
        }

        public void start(ChimeMatch.EventRun run) {
            var players = run.match.livePlayers();
            for (int index = 0; index < players.size(); index++) {
                ChimePlayer member = players.get(index);
                double angle = 2 * Math.PI * index / players.size();
                Location pad = run.match.arena.point(Math.round(5 * Math.cos(angle)), 0,
                    Math.round(5 * Math.sin(angle))).toBlockLocation();
                run.targets.put(member.id, pad);
                run.match.plugin.scheduler.region(pad, () -> run.block(pad, Material.SEA_LANTERN));
            }
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            Location pad = run.targets.get(member.id);
            if (pad == null || run.game.passed.contains(member.id)) return;
            if (run.game.progress.putIfAbsent(member.id, 0) == null) {
                member.player.getInventory().addItem(new ItemStack(Material.WHITE_WOOL, 2), new ItemStack(head(run)));
            }
            if (tick % 5 == 0) {
                tell(member, "pad", "x", pad.getBlockX(), "z", pad.getBlockZ(),
                    "step", run.game.progress.get(member.id));
                Location center = pad.clone().add(.5, 1.08, .5);
                for (int corner = 0; corner < 4; corner++) {
                    double x = corner < 2 ? -.48 : .48;
                    double z = corner % 2 == 0 ? -.48 : .48;
                    member.player.spawnParticle(Particle.DUST, center.clone().add(x, 0, z),
                        4, .06, .05, .06, 0, PAD_LIGHT);
                }
                member.player.spawnParticle(Particle.END_ROD, center.clone().add(0, 1.6, 0),
                    18, .18, 1.25, .18, .015);
            }
        }

        public boolean click(ChimeMatch.EventRun run, ChimePlayer member, Block clicked, ItemStack item) {
            if (clicked == null || item == null) return false;
            Location pad = run.targets.get(member.id);
            int step = run.game.progress.getOrDefault(member.id, -1);
            if (pad == null || step < 0 || step >= 3) return false;
            Material expected = step < 2 ? Material.WHITE_WOOL : head(run);
            if (item.getType() != expected || !clicked.getLocation().equals(pad.clone().add(0, step, 0))) return false;
            Location next = pad.clone().add(0, step + 1, 0);
            synchronized (run) {
                if (run.closed || !next.getBlock().isEmpty()) return true;
                if (clicked.getType() != (step == 0 ? Material.SEA_LANTERN : Material.WHITE_WOOL)) return true;
                run.block(next, expected);
                var hand = member.player.getInventory().getItemInMainHand();
                hand.setAmount(hand.getAmount() - 1);
                member.player.getInventory().setItemInMainHand(hand);
                run.game.progress.put(member.id, step + 1);
            }
            if (step == 2) {
                passObjective(run, member);
                double heal = Math.max(0, run.value("first-finish-heal", 2));
                if (heal > 0 && run.game.firstSnowman.compareAndSet(false, true)) {
                    member.player.setHealth(Math.min(member.player.getMaxHealth(), member.player.getHealth() + heal));
                    member.player.sendMessage(member.plugin.notice("trial.snowman-first"));
                }
            }
            return true;
        }

        public void end(ChimeMatch.EventRun run, ChimePlayer member) {
            missedObjective(run, member);
        }
    }

    record Ember() implements ChimeEvent {
        public String id() { return "ember"; }

        public void start(ChimeMatch.EventRun run) {
            int count = run.match.livePlayers().size();
            run.game.desiredHolders = (count + 4) / 5;
            refresh(run, 0);
        }

        void refresh(ChimeMatch.EventRun run, int tick) {
            var candidates = new ArrayList<>(run.match.livePlayers());
            synchronized (run) {
                if (run.closed) return;
                run.game.holders.keySet().removeIf(id -> candidates.stream().noneMatch(member -> member.id.equals(id)));
                int limit = Math.min(run.game.desiredHolders, Math.max(0, candidates.size() - 1));
                if (limit == 0) {
                    run.game.holders.clear();
                    return;
                }
                if (run.game.holders.size() > limit) {
                    var holders = new ArrayList<>(run.game.holders.keySet());
                    Collections.shuffle(holders, run.random);
                    holders.subList(limit, holders.size()).forEach(run.game.holders::remove);
                }
                if (tick > 0 && run.duration - tick <= 100) return;
                if (run.game.holders.size() >= limit) return;
                Collections.shuffle(candidates, run.random);
                for (ChimePlayer member : candidates) {
                    if (run.game.holders.size() >= limit) break;
                    run.game.holders.putIfAbsent(member.id, run.at + tick);
                }
            }
        }

        public void pulse(ChimeMatch.EventRun run, ChimePlayer member, int tick) {
            boolean holder = run.game.holders.containsKey(member.id);
            var inventory = member.player.getInventory();
            if (!holder) {
                inventory.remove(Material.CHARCOAL);
                return;
            }
            if (!inventory.contains(Material.CHARCOAL)) {
                var ember = new ItemStack(Material.CHARCOAL);
                ember.editMeta(meta -> {
                    meta.displayName(member.plugin.message("events.ember"));
                    meta.setEnchantmentGlintOverride(true);
                });
                inventory.setItem(0, ember);
                member.player.playSound(member.player.getLocation(), "minecraft:block.fire.ambient", .8f, 1.2f);
            }
            int remaining = run.duration - tick;
            if (tick % (remaining <= 100 ? 5 : 15) == 0) {
                member.player.getWorld().spawnParticle(Particle.FLAME, member.player.getLocation().add(0, 1.3, 0),
                    10, .35, .5, .35, .015);
                member.player.playSound(member.player.getLocation(), "minecraft:block.note_block.hat", .45f,
                    remaining <= 100 ? 1.7f : .8f);
                tell(member, "ember-hold", "seconds", (remaining + 19) / 20);
            }
        }

        public void end(ChimeMatch.EventRun run, ChimePlayer member) {
            if (!run.game.holders.containsKey(member.id)) {
                passObjective(run, member);
                return;
            }
            Location at = member.player.getLocation().add(0, 1, 0);
            at.getWorld().spawnParticle(ChimeEvent.FIREWORK_PARTICLE, at, 32, .45, .6, .45, .12);
            member.player.playSound(at, "minecraft:entity.lightning_bolt.impact", .55f, 1.35f);
            member.eliminate(false);
        }
    }

    static void pass(ChimeMatch.EventRun run, ChimePlayer sender, ChimePlayer recipient) {
        if (sender == recipient || !sender.active || !recipient.active || sender.teleporting || recipient.teleporting) return;
        double reach = Math.max(1, Math.min(5, run.value("distance", 4.5)));
        Location target = recipient.position;
        if (target == null || !near(sender.player.getLocation(), target, reach)) return;
        synchronized (run) {
            if (run.closed || sender.clock >= run.endsAt()) return;
            long readyAt = run.game.holders.getOrDefault(sender.id, Long.MAX_VALUE);
            if (sender.clock < readyAt || run.game.holders.containsKey(recipient.id)) return;
            run.game.holders.remove(sender.id);
            run.game.holders.put(recipient.id, sender.clock + run.integer("cooldown-ticks", 15, 10, 20));
        }
        sender.player.getInventory().remove(Material.CHARCOAL);
        sender.player.sendMessage(sender.plugin.notice("trial.ember-sent", "name", recipient.name));
        run.match.tell(recipient, "trial.ember-received", "name", sender.name);
    }

}
