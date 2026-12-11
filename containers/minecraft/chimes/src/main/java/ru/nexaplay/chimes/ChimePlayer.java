package ru.nexaplay.chimes;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;

final class ChimePlayer {
    enum Tool {
        SNOWBALL(Material.SNOWBALL, "snowball"),
        DASH(Material.FIREWORK_ROCKET, "dash");

        final Material material;
        final String message;

        Tool(Material material, String message) {
            this.material = material;
            this.message = message;
        }
    }

    final Player player;
    final UUID id;
    final String name;
    final ChimesPlugin plugin;
    final ChimeMatch match;
    final EnumMap<Tool, Long> expiries = new EnumMap<>(Tool.class);
    volatile Location position;
    volatile boolean active;
    volatile int round;
    volatile int points;
    volatile long clock;
    Location freezeAt;
    ChimeMatch.EventRun freezeRun;
    int trialsWon;
    org.bukkit.entity.TextDisplay timeLabel;

    void clearTrial() {
        if (!entered) return;
        freezeRun = null;
        freezeAt = null;
        if (timeLabel != null) {
            var display = timeLabel;
            timeLabel = null;
            if (plugin.getServer().isOwnedByCurrentRegion(display)) display.remove();
            else display.getScheduler().execute(plugin, display::remove, null, 1);
        }
        clearTools();
        TrialGames.clearItems(this);
        clearEffects();
        player.setFreezeTicks(0);
        player.setFireTicks(0);
        throwForce = dashForce = 0;
    }

    void edgePush(double radius, boolean collapsing) {
        if (!active || teleporting) return;
        Location at = player.getLocation();
        double distance = match.arena.distance(at);
        if (distance < radius - .9 || !match.arena.contains(at)) return;
        Location center = match.arena.point(0, 1, 0);
        Vector inward = center.toVector().subtract(at.toVector()).setY(0).normalize();
        if ((collapsing && distance >= radius - .25 || distance >= radius + .45)
                && at.getY() >= match.arena.y - 1) {
            Location safe = center.add(inward.clone().multiply(-(radius - 1.4)));
            safe.setDirection(at.getDirection());
            Location fallback = match.arena.point(0, 1, 0);
            fallback.setDirection(at.getDirection());
            swap(safe, fallback, 0);
        }
        player.setVelocity(match.limitKnockback(inward.multiply(.26).setY(.08)));
    }
    double throwForce = 1.15;
    double dashForce = 1.35;
    boolean teleporting;
    private boolean entered;
    private boolean retreat;
    private int spawnIndex;
    private long nextHit;
    private BossBar bar;
    private Scoreboard previousBoard;
    private Scoreboard board;
    private List<String> rows = List.of();

    ChimePlayer(ChimeMatch match, Player player) {
        this.match = match;
        this.plugin = match.plugin;
        this.player = player;
        id = player.getUniqueId();
        name = player.getName();
    }

    void enter(int currentRound, int index) {
        if (retreat || round >= currentRound) return;
        if (!entered && !plugin.allowedOrigin(player)) {
            player.sendMessage(plugin.notice("other-mode"));
            plugin.scheduler.global(() -> match.remove(id));
            return;
        }
        spawnIndex = index;
        Location spawn = match.arena.spawn(index);
        if (!entered) {
            player.closeInventory();
            plugin.savePlayer(player);
            entered = true;
        }
        active = false;
        round = currentRound;
        clearTools();
        nextHit = 0;
        clearEffects();
        player.setGameMode(GameMode.ADVENTURE);
        player.setInvulnerable(true);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setHealth(Math.min(20, player.getMaxHealth()));
        player.setFoodLevel(20);
        player.setSaturation(20);
        player.setFallDistance(0);
        player.setFireTicks(0);
        freezeRun = null;
        freezeAt = null;
        position = null;
        teleporting = true;
        player.teleportAsync(spawn).whenComplete((success, error) -> plugin.scheduler.player(player, () -> {
            teleporting = false;
            if (retreat) {
                plugin.restorePlayer(player, true);
                return;
            }
            if (error != null || !Boolean.TRUE.equals(success)) {
                plugin.scheduler.global(() -> match.remove(id));
                return;
            }
            player.setFallDistance(0);
            player.setInvulnerable(false);
            position = player.getLocation();
            active = true;
        }, null));
    }

    void finish(boolean teleport) {
        retreat = true;
        active = false;
        freezeRun = null;
        clearTrial();
        if (bar != null) player.hideBossBar(bar);
        if (board != null && player.getScoreboard() == board) player.setScoreboard(previousBoard);
        if (entered && !teleporting) plugin.restorePlayer(player, teleport);
        if (entered && teleporting && !teleport) plugin.restorePlayer(player, false);
    }

    void pause() {
        active = false;
        freezeRun = null;
        freezeAt = null;
        clearTrial();
        if (!player.isDead()) {
            player.setInvulnerable(true);
        }
    }

    void notifyStrike(int strike, ChimeEvent event) {
        Component label = event == null ? plugin.message("quiet") : plugin.message("events." + event.id());
        player.showTitle(Title.title(label, plugin.notice("strike-subtitle", "strike", strike)));
        player.playSound(player.getLocation(), "minecraft:block.bell.use", .95f, .84f);
        if (strike == 12) player.playSound(player.getLocation(), "minecraft:block.bell.resonate", .9f, .72f);
    }

    void warning(ChimeEvent event, int strike, int seconds, boolean announce, boolean first) {
        if (!match.arena.contains(player.getLocation())) return;
        if (announce) {
            Component title = event == null ? plugin.notice("warning", "seconds", seconds, "strike", strike)
                : plugin.message("prefix").append(plugin.messageWithEvent("foreshadow", plugin.message("events." + event.id()),
                    "seconds", seconds, "strike", strike, "hint",
                    PlainTextComponentSerializer.plainText()
                        .serialize(plugin.message("hints." + event.id()))));
            player.sendActionBar(title);
            if (event != null && first) {
                player.sendMessage(title);
                player.showTitle(Title.title(plugin.message("events." + event.id()), plugin.message("hints." + event.id()),
                    Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofSeconds(2), java.time.Duration.ofMillis(250))));
            }
            player.playSound(player.getLocation(), "minecraft:block.bell.use", .22f, 1.45f);
        }
        if (event == null) return;
        var dust = new Particle.DustOptions(event.signalColor(), 1.5f);
        for (int index = 0; index < 12; index++) {
            double angle = index * Math.PI / 6;
            Location light = match.arena.point(3.1 * Math.cos(angle), 9.5 + (index % 2) * .85, 3.1 * Math.sin(angle));
            player.spawnParticle(ChimeEvent.SIGNAL_DUST, light, 3, .16, .32, .16, 0, dust);
        }
    }

    void render(ChimeMatch.Frame frame) {
        if (!entered || retreat || teleporting) return;
        Component label = frame.event() == null ? plugin.message("quiet") : plugin.message("events." + frame.event());
        String key = switch (frame.phase()) {
            case TRIAL -> "bar";
            case WARNING -> "bar-warning";
            case REST -> "bar-rest";
        };
        Component title = plugin.messageWithEvent(key, label, "strike", frame.strike(), "seconds", frame.seconds());
        BossBar.Color color = switch (frame.phase()) {
            case TRIAL -> BossBar.Color.BLUE;
            case WARNING -> BossBar.Color.YELLOW;
            case REST -> BossBar.Color.GREEN;
        };
        if (bar == null) {
            bar = BossBar.bossBar(title, 1, color, BossBar.Overlay.PROGRESS);
            player.showBossBar(bar);
        }
        bar.name(title).color(color).progress(frame.progress());
        String alive = plugin.legacy("panel-alive", "alive", frame.alive());
        String strike = plugin.legacy("panel-strike", "strike", frame.strike());
        if (plugin.folia) {
            if (frame.phase() == ChimeMatch.Phase.REST) {
                player.sendActionBar(plugin.legacyComponent(alive).append(Component.text("  ·  "))
                    .append(plugin.legacyComponent(strike)));
            }
            return;
        }
        if (board == null) {
            previousBoard = player.getScoreboard();
            board = plugin.getServer().getScoreboardManager().getNewScoreboard();
            var objective = board.registerNewObjective("chimes", Criteria.DUMMY, plugin.message("panel-title"));
            objective.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            player.setScoreboard(board);
        }
        boolean help = clock / 160 % 2 == 1;
        List<String> next = List.of(
            plugin.legacy("panel-mode"), alive, strike,
            help ? plugin.legacy("panel-help") : plugin.legacy("panel-successes", "wins", trialsWon),
            help ? plugin.legacy("panel-bossbar") : plugin.legacy("panel-points", "points", points),
            plugin.legacy("panel-leave"));
        if (!next.equals(rows)) {
            for (String old : rows) board.resetScores(old);
            for (int index = 0; index < next.size(); index++) {
                board.getObjective("chimes").getScore(next.get(index)).setScore(next.size() - index);
            }
            rows = next;
        }
    }

    void pulse(long now, boolean running) {
        clock = now;
        if (!active || retreat || teleporting || !running) return;
        position = player.getLocation();
        if (!match.arena.contains(position) || position.getY() < match.arena.y - 1.75
                || player.isInWater() || player.isInLava()) {
            eliminate(false);
            return;
        }
        if (now % 4 == 0) edgePush(match.safeRadius(), false);
        if (now % 20 == 0 && match.arena.distance(position) > match.arena.radius + .5) {
            hit(match.baseZoneDamage, null, 0);
        }
        if (freezeRun != null && now >= freezeRun.endsAt()) {
            freezeRun = null;
            freezeAt = null;
        }
        if (now % 2 == 0) {
            for (Tool tool : Tool.values()) {
                if (expiries.getOrDefault(tool, Long.MAX_VALUE) <= now) removeTool(tool);
            }
        }
    }

    boolean movement(Location origin, Location destination) {
        ChimeMatch.EventRun run = match.current;
        if (!active || teleporting || run == null || run.closed || !(run.event instanceof ChimeEvent.Freeze)
                || origin.getWorld() != destination.getWorld()) return false;
        if (freezeRun != run || freezeAt == null) {
            freezeRun = run;
            freezeAt = origin.clone();
        }
        double threshold = Math.clamp(run.value("threshold", .06), 0, .5);
        double yaw = Math.abs(Math.IEEEremainder(destination.getYaw() - freezeAt.getYaw(), 360));
        double pitch = Math.abs(destination.getPitch() - freezeAt.getPitch());
        double turnThreshold = Math.clamp(run.value("head-turn-threshold-degrees", 2), 0, 180);
        boolean moved = destination.distanceSquared(freezeAt) > threshold * threshold;
        boolean turned = run.config != null && !run.config.getBoolean("allow-head-turn", true)
            && Math.max(yaw, pitch) > turnThreshold;
        if (!moved && !turned) return false;
        if (!run.game.passed.add(id)) return true;
        player.setFreezeTicks(Math.max(player.getFreezeTicks(), run.integer("freeze-ticks", 60, 1, 160)));
        player.getWorld().spawnParticle(org.bukkit.Particle.SNOWFLAKE, origin, 18, .4, .6, .4, .025);
        player.playSound(origin, "minecraft:block.glass.break", .65f, .85f);
        if (!match.test) {
            double health = player.getHealth();
            double basis = run.config != null && "current".equalsIgnoreCase(run.config.getString("damage-basis"))
                ? health : player.getMaxHealth();
            double damage = basis / 3;
            if (damage >= health) eliminate(false);
            else player.setHealth(health - damage);
        }
        return true;
    }

    void hit(double damage, Location from, double force) {
        if (!active || teleporting) return;
        if (match.test) damage = 0;
        if (damage > 0 && clock >= nextHit) {
            nextHit = clock + 4;
            if (player.getHealth() <= damage) {
                eliminate(false);
                return;
            }
            player.setHealth(player.getHealth() - damage);
            player.playSound(player.getLocation(), "minecraft:entity.player.hurt_freeze", .65f, 1);
        }
        if (from != null && force > 0) {
            double maxForce = plugin.getConfig().getDouble("match.knockback.max-force", .44);
            double strength = Math.max(0, Math.min(force, maxForce));
            double vertical = Math.min(plugin.getConfig().getDouble("match.knockback.max-vertical", .24),
                plugin.getConfig().getDouble("match.knockback.vertical-base", .12)
                    + strength * plugin.getConfig().getDouble("match.knockback.vertical-per-force", .15));
            Vector away = player.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (away.lengthSquared() < .001) away.setX(1);
            player.setVelocity(away.normalize().multiply(strength).setY(vertical));
        }
    }

    void eliminate(boolean dead) {
        if (!active) return;
        if (match.test && !dead) {
            player.setFreezeTicks(0);
            swap(match.arena.spawn(spawnIndex), 18);
            return;
        }
        active = false;
        freezeRun = null;
        clearTrial();
        plugin.scheduler.global(() -> match.eliminated(this));
        if (dead) return;
        player.setFreezeTicks(0);
        player.setFireTicks(0);
        player.setGameMode(GameMode.SPECTATOR);
        player.sendMessage(plugin.notice("eliminated"));
        teleporting = true;
        player.teleportAsync(match.arena.viewingPoint()).whenComplete((result, error) ->
            plugin.scheduler.player(player, () -> {
                teleporting = false;
                if (retreat) plugin.restorePlayer(player, true);
            }, null));
    }

    void swap(Location target, int slowFallingTicks) {
        swap(target, null, slowFallingTicks);
    }

    private void swap(Location target, Location fallback, int slowFallingTicks) {
        if (teleporting || retreat) return;
        teleporting = true;
        ChimeMatch.EventRun source = match.current;
        prepareTeleport(target, fallback, slowFallingTicks, source);
    }

    private void prepareTeleport(Location target, Location fallback, int slowFallingTicks, ChimeMatch.EventRun source) {
        plugin.scheduler.region(target, () -> {
            boolean safe = ChimeArena.safe(target);
            if (!safe && fallback != null) {
                prepareTeleport(fallback, null, slowFallingTicks, source);
                return;
            }
            plugin.scheduler.player(player, () -> {
                if (!safe || !active || retreat || slowFallingTicks > 0 && source != null && source.closed) {
                    teleporting = false;
                    if (retreat) plugin.restorePlayer(player, true);
                    return;
                }
                if (slowFallingTicks > 0 && source == match.current) {
                    effect(PotionEffectType.SLOW_FALLING, slowFallingTicks + 10, 0);
                }
                player.setFallDistance(0);
                player.teleportAsync(target).whenComplete((result, error) ->
                    plugin.scheduler.player(player, () -> {
                        teleporting = false;
                        if (retreat) {
                            plugin.restorePlayer(player, true);
                        } else if (Boolean.TRUE.equals(result)) {
                            player.setFallDistance(0);
                            if (slowFallingTicks > 0 && source == match.current && source != null && !source.closed) {
                                effect(PotionEffectType.SLOW_FALLING, slowFallingTicks, 0);
                            }
                            if (freezeRun != null) freezeAt = player.getLocation();
                        }
                    }, null));
            }, null);
        });
    }

    void effect(PotionEffectType type, int duration, int strength) {
        player.addPotionEffect(new PotionEffect(type, duration, strength, false, true, true));
    }

    private void clearEffects() {
        for (PotionEffect effect : player.getActivePotionEffects()) player.removePotionEffect(effect.getType());
        player.setFreezeTicks(0);
    }

    void give(Tool tool, int quantity, long expires) {
        ItemStack item = new ItemStack(tool.material, quantity);
        item.editMeta(meta -> {
            meta.displayName(plugin.message(tool.message));
            meta.getPersistentDataContainer().set(plugin.toolKey, PersistentDataType.STRING, tool.name());
        });
        player.getInventory().addItem(item);
        expiries.merge(tool, expires, Math::max);
    }

    void use(ItemStack item) {
        if (!active || teleporting || item == null || !item.hasItemMeta()) return;
        String key = item.getItemMeta().getPersistentDataContainer().get(plugin.toolKey, PersistentDataType.STRING);
        if (key == null) return;
        Tool tool = Tool.valueOf(key);
        if (expiries.getOrDefault(tool, 0L) <= clock) return;
        ItemStack held = item.clone();
        held.setAmount(item.getAmount() - 1);
        player.getInventory().setItemInMainHand(held.getAmount() == 0 ? null : held);
        if (tool == Tool.DASH) {
            player.setVelocity(player.getLocation().getDirection().setY(0).normalize().multiply(dashForce)
                .setY(plugin.getConfig().getDouble("match.knockback.dash-vertical", .20)));
            player.playSound(player.getLocation(), "minecraft:entity.firework_rocket.launch", .65f, 1.3f);
            return;
        }
        Snowball ball = player.launchProjectile(Snowball.class, player.getLocation().getDirection().multiply(1.45));
        var run = match.current;
        if (run != null) {
            synchronized (run) {
                if (run.closed) {
                    ball.remove();
                    return;
                }
                run.projectiles.add(ball);
            }
        } else {
            ball.remove();
            return;
        }
        ball.setPersistent(false);
        ball.getPersistentDataContainer().set(plugin.shotKey, PersistentDataType.STRING, match.id.toString());
        ball.getPersistentDataContainer().set(plugin.forceKey, PersistentDataType.DOUBLE, throwForce);
        ball.getScheduler().runDelayed(plugin, task -> ball.remove(), null, 36);
    }

    private void removeTool(Tool tool) {
        expiries.remove(tool);
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item != null && item.hasItemMeta() && tool.name().equals(
                    item.getItemMeta().getPersistentDataContainer().get(plugin.toolKey, PersistentDataType.STRING))) {
                player.getInventory().setItem(slot, null);
            }
        }
    }

    private void clearTools() {
        for (Tool tool : new ArrayList<>(expiries.keySet())) removeTool(tool);
    }
}
