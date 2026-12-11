package ru.nexaplay.chimes;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import net.kyori.adventure.title.Title;

final class ChimeMatch {
    enum State { WAITING, STARTING, RUNNING, ENDING, RESETTING }

    record Spot(Location at, boolean gift, Set<UUID> claimed) {}
    enum Phase { TRIAL, WARNING, REST }
    record Frame(Phase phase, int strike, int seconds, String event, int alive, int round, float progress) {}

    static final class IceTile {
        final Location at;
        final long breaks;
        volatile boolean cancelled;
        private BlockData original;
        boolean started;
        volatile boolean restored;

        IceTile(Location at, long breaks) {
            this.at = at;
            this.breaks = breaks;
        }

        synchronized void crumble() {
            if (cancelled) return;
            Material type = at.getBlock().getType();
            if (type != Material.PACKED_ICE && type != Material.BLUE_ICE && type != Material.ICE) return;
            original = at.getBlock().getBlockData();
            at.getBlock().setType(Material.AIR, false);
            Location center = at.clone().add(.5, .8, .5);
            at.getWorld().spawnParticle(Particle.BLOCK, center, 12, .35, .25, .35, original);
            at.getWorld().playSound(center, "minecraft:block.glass.break", .8f, 1.15f);
        }

        synchronized void restore() {
            cancelled = true;
            if (original != null) at.getBlock().setBlockData(original, false);
            original = null;
            restored = true;
        }
    }

    static final class EventRun {
        final ChimeMatch match;
        final ChimeEvent event;
        final ConfigurationSection config;
        final ConfigurationSection defaults;
        final Random random;
        final int duration, strike;
        final long at;
        final UUID sharedClaim = UUID.randomUUID();
        final List<Spot> spots = new ArrayList<>();
        final List<IceTile> iceTiles = new ArrayList<>();
        final Map<UUID, Location> targets = new ConcurrentHashMap<>();
        final Set<UUID> initialized = ConcurrentHashMap.newKeySet();
        final Map<Location, BlockData> temporary = new ConcurrentHashMap<>();
        final TrialGames.State game = new TrialGames.State();
        final TimeThief.State time = new TimeThief.State();
        final Set<org.bukkit.entity.Entity> entities = ConcurrentHashMap.newKeySet();
        final Set<org.bukkit.entity.Snowball> projectiles = ConcurrentHashMap.newKeySet();
        volatile boolean closed;

        synchronized void block(Location at, Material material) {
            if (closed) return;
            var block = at.getBlock();
            temporary.putIfAbsent(at, block.getBlockData());
            block.setType(material, false);
        }

        org.bukkit.entity.ItemDisplay display(Location at, Material material) {
            var display = at.getWorld().spawn(at, org.bukkit.entity.ItemDisplay.class, entity -> {
                entity.setItemStack(new org.bukkit.inventory.ItemStack(material));
                entity.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                entity.setGlowing(true);
                entity.setPersistent(false);
            });
            entities.add(display);
            return display;
        }

        void removeEntity(org.bukkit.entity.Entity entity) {
            if (entities.remove(entity)) entity.getScheduler().execute(match.plugin, entity::remove, null, 1);
        }

        EventRun(ChimeMatch match, ChimeEvent event, long at, int strike) {
            this.match = match;
            this.event = event;
            this.at = at;
            this.strike = strike;
            String path = "events." + event.id();
            var settings = match.plugin.getConfig();
            config = settings.getConfigurationSection(path);
            defaults = settings.getDefaults() == null ? null : settings.getDefaults().getConfigurationSection(path);
            random = new Random(match.random.nextLong());
            duration = switch (event.id()) {
                case "freeze" -> 100;
                case "snowman" -> 140;
                default -> integer("duration-seconds", 35, 1, 180) * 20;
            };
        }

        long endsAt() { return at + duration; }

        double value(String name, double fallback) {
            double standard = defaults == null ? fallback : defaults.getDouble(name, fallback);
            return config == null ? standard : config.getDouble(name, standard);
        }

        int integer(String name, int fallback, int min, int max) {
            return Math.max(min, Math.min(max, (int) value(name, fallback)));
        }

        Location randomPoint() {
            return randomPoint(0);
        }

        Location randomPoint(int firstSpot) {
            double reach = Math.max(3, match.safeRadius() - 1);
            for (int attempt = 0; attempt < 50; attempt++) {
                int dx = random.nextInt((int) reach * 2 + 1) - (int) reach;
                int dz = random.nextInt((int) reach * 2 + 1) - (int) reach;
                if (Math.hypot(dx, dz) > reach || Math.hypot(dx, dz) < 3
                        || (Math.abs(dx) == 7 && Math.abs(dz) == 7)) continue;
                Location point = match.arena.point(dx, 1.2, dz);
                if (event.id().equals("ice") && (dx == 0 || dz == 0 || Math.abs(dx) == Math.abs(dz)
                        || match.gift != null && match.gift.at.distanceSquared(point) < 1)) continue;
                if (spots.subList(firstSpot, spots.size()).stream().noneMatch(spot -> spot.at().equals(point))) return point;
            }
            return match.arena.point(2, 1.2, 3);
        }

        int randomGift(UUID player) { return Math.floorMod(player.hashCode() ^ sharedClaim.hashCode(), 4); }

        boolean isGiftColumn(Location at) {
            var gift = match.gift;
            return gift != null && gift.at.getBlockX() == at.getBlockX() && gift.at.getBlockZ() == at.getBlockZ();
        }
    }

    final ChimesPlugin plugin;
    final ChimeArena arena;
    final int rounds, capacity;
    final double baseZoneDamage;
    final Random random = new Random();
    final List<IceTile> ice = new ArrayList<>();
    final List<CompletableFuture<Void>> iceRestores = new ArrayList<>();
    final List<ChimeEvent> events = ChimeEvent.standard();
    final Map<UUID, ChimePlayer> roster = new LinkedHashMap<>();
    final Set<UUID> alive = new LinkedHashSet<>();
    final List<ChimePlayer> placement = new ArrayList<>();
    volatile UUID id = UUID.randomUUID();
    volatile boolean test;
    volatile State state = State.WAITING;
    final int minimum;
    private final int countdown, warning, between, pause, giftStrike, giftLifetime;
    private final int fastStrike, fastAfter, fastPause, fastWarning, fastShrink;
    private int plannedWarning, plannedPause;
    private long runningSince;
    private final List<Integer> scores;
    private List<ChimeEvent> rotation = List.of();
    private List<ChimeEvent> previousRotation = List.of();
    volatile EventRun current;
    private EventRun restoringTrial;
    volatile long now;
    private long deadline, next;
    private int round, strike;
    private boolean loading, stopped;
    private ChimeEvent nextEvent;
    private ContestedGift gift;
    private CompletableFuture<Location> giftSpot;
    private boolean giftAnnounced;
    private final boolean shrinkEnabled;
    private final int shrinkInterval, shrinkLayers, shrinkWidth, shrinkWarn, shrinkPerTick;
    private volatile int shrinkLayer;
    private long shrinkAt, nextShrink;
    private boolean shrinkPending;
    private final Map<Location, BlockData> broken = new ConcurrentHashMap<>();
    private final List<CompletableFuture<Void>> ringJobs = new ArrayList<>();

    ChimeMatch(ChimesPlugin plugin, ChimeArena arena) {
        this.plugin = plugin;
        this.arena = arena;
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("match");
        capacity = Math.max(2, Math.min(arena.capacity(), config.getInt("maximum-players", 12)));
        minimum = Math.max(2, Math.min(capacity, config.getInt("minimum-players", 2)));
        rounds = Math.max(1, Math.min(3, config.getInt("rounds", 1)));
        countdown = Math.max(1, config.getInt("countdown-seconds", 8)) * 20;
        warning = (int) Math.round(Math.max(1, Math.min(30, config.getInt("announcement-seconds", 5))) * 20);
        between = Math.max(2, config.getInt("between-rounds-seconds", 5)) * 20;
        baseZoneDamage = config.getDouble("base-zone-damage", 2);
        pause = Math.max(1, config.getInt("between-trials-seconds", 5)) * 20;
        fastStrike = Math.clamp(config.getInt("pacing.final-strike", 9), 1, 12);
        fastAfter = Math.clamp(config.getInt("pacing.elapsed-seconds", 150), 20, 3600) * 20;
        fastPause = Math.clamp(config.getInt("pacing.minimum-rest-seconds", 2), 1, 30) * 20;
        fastWarning = Math.clamp(config.getInt("pacing.minimum-announcement-seconds", 3), 1, 30) * 20;
        fastShrink = Math.clamp(config.getInt("pacing.shrink-interval-seconds", 20), 5, 120) * 20;
        scores = config.getIntegerList("points");
        int configuredGiftStrike = config.getInt("contested-gift.strike", 5);
        giftStrike = Math.max(0, Math.min(11, configuredGiftStrike));
        giftLifetime = Math.max(1, Math.min(15, config.getInt("contested-gift.pickup-seconds", 5))) * 20;
        ConfigurationSection shrink = plugin.getConfig().getConfigurationSection("arena.shrink");
        shrinkEnabled = shrink == null || shrink.getBoolean("enabled", true);
        shrinkInterval = Math.max(10, plugin.getConfig().getInt("arena.shrink.interval-seconds", 65)) * 20;
        shrinkLayers = Math.max(0, Math.min(12, shrink == null ? 8 : shrink.getInt("max-layers", 8)));
        shrinkWidth = Math.max(1, Math.min(5, shrink == null ? 2 : shrink.getInt("layer-width", 2)));
        shrinkWarn = Math.max(1, Math.min(10, shrink == null ? 3 : shrink.getInt("warn-seconds", 3))) * 20;
        shrinkPerTick = Math.max(4, Math.min(256, shrink == null ? 48 : shrink.getInt("blocks-per-tick", 48)));
    }

    Vector limitKnockback(Vector velocity) {
        double max = clampKnockback(Double.POSITIVE_INFINITY);
        double y = Math.min(velocity.getY(), plugin.getConfig().getDouble("match.knockback.max-vertical", .24));
        Vector horizontal = velocity.clone().setY(0);
        if (horizontal.lengthSquared() > max * max) horizontal.normalize().multiply(max);
        return horizontal.setY(y);
    }

    double clampKnockback(double force) {
        return Math.max(0, Math.min(force, plugin.getConfig().getDouble("match.knockback.max-force", .44)));
    }

    void join(ChimePlayer member) {
        if (roster.containsKey(member.id)) {
            tell(member, "joined");
            return;
        }
        if (!arena.ready() || !(state == State.WAITING || state == State.STARTING && round == 0)) {
            tell(member, "unavailable");
            return;
        }
        if (roster.size() >= capacity) {
            tell(member, "full");
            return;
        }
        roster.put(member.id, member);
        plugin.members.put(member.id, member);
        tell(member, "joined");
        if (state == State.WAITING && roster.size() >= minimum) start(false);
    }

    boolean start(boolean inspect) {
        if (events.stream().filter(event -> weight(event) > 0).count() < 12) {
            for (ChimePlayer member : roster.values()) tell(member, "pool-too-small");
            return false;
        }
        if (!arena.ready() || roster.size() < (inspect ? 1 : minimum) ||
                !(state == State.WAITING || state == State.STARTING && round == 0 && !loading)) return false;
        test = inspect;
        state = State.STARTING;
        deadline = now + (inspect ? 40 : countdown);
        return true;
    }

    void remove(UUID player) {
        ChimePlayer member = roster.remove(player);
        if (member == null) return;
        alive.remove(player);
        placement.remove(member);
        if (current != null) {
            cleanup(current, false);
            next = now + plannedPause + plannedWarning + 1;
        }
        release(member);
        if (state == State.STARTING && round == 0 && roster.size() < (test ? 1 : minimum)) state = State.WAITING;
        if (roster.isEmpty() && state != State.WAITING && state != State.RESETTING) stop();
    }

    private void release(ChimePlayer member) {
        plugin.scheduler.player(member.player, () -> {
            member.finish(true);
            plugin.members.remove(member.id, member);
        }, () -> plugin.members.remove(member.id, member));
    }

    void eliminated(ChimePlayer member) {
        if (state == State.RUNNING && alive.remove(member.id)) placement.add(member);
    }

    List<ChimePlayer> livePlayers() {
        return alive.stream().map(roster::get).filter(member -> member != null && member.active).toList();
    }

    int secondsToStart() {
        return state == State.STARTING ? (int) Math.max(0, (deadline - now + 19) / 20) : -1;
    }

    void tick() {
        now++;
        switch (state) {
            case WAITING, RESETTING -> {}
            case STARTING -> starting();
            case RUNNING -> running();
            case ENDING -> {
                if (now >= deadline && iceRestores.stream().allMatch(CompletableFuture::isDone)) {
                    if (!stopped && round < rounds && (test || roster.size() >= minimum)) {
                        state = State.STARTING;
                        deadline = now + 1;
                    } else {
                        reset();
                    }
                }
            }
        }
    }

    private void starting() {
        if (!loading && now < deadline && (deadline - now) % 20 == 0) {
            var message = plugin.notice("countdown", "seconds", (deadline - now) / 20);
            for (ChimePlayer member : roster.values()) {
                plugin.scheduler.player(member.player, () -> member.player.sendActionBar(message), null);
            }
        }
        if (!loading && now >= deadline) {
            loading = true;
            deadline = now + 160;
            round++;
            List<ChimePlayer> players = new ArrayList<>(roster.values());
            Collections.shuffle(players, random);
            for (int index = 0; index < players.size(); index++) {
                ChimePlayer member = players.get(index);
                int spawn = index;
                int currentRound = round;
                plugin.scheduler.player(member.player, () -> member.enter(currentRound, spawn), null);
            }
            return;
        }
        if (!loading || (now < deadline && roster.values().stream().anyMatch(p -> !p.active || p.round != round))) return;
        for (ChimePlayer member : new ArrayList<>(roster.values())) {
            if (!member.active || member.round != round) remove(member.id);
        }
        if (roster.size() < (test ? 1 : minimum)) {
            stop();
            return;
        }
        alive.addAll(roster.keySet());
        roster.values().forEach(member -> member.trialsWon = 0);
        loading = false;
        state = State.RUNNING;
        strike = 0;
        runningSince = now;
        rotation = selectRotation();
        nextEvent = rotation.getFirst();
        planTiming(nextEvent);
        next = now + plannedWarning + 1;
        giftAnnounced = false;
        shrinkLayer = 0;
        shrinkPending = false;
        shrinkAt = 0;
        nextShrink = now + shrinkInterval;
        giftSpot = giftStrike == 0 ? null : arena.contestedGiftSpot(random);
    }

    private void running() {
        // Wait for the owning player regions to report elimination before scoring.
        if (!test && alive.size() <= 1 && livePlayers().size() == alive.size()) {
            stopped = true;
            finishRound();
            return;
        }
        if (strike == 12 && now >= next && current == null && cleanupDone()) {
            finishRound();
            return;
        }
        long remaining = next - now;
        int warningTicks = plannedWarning;
        int restTicks = plannedPause;
        boolean pending = current == null && strike < 12 && remaining > 0 && remaining <= warningTicks;
        boolean warn = pending && (remaining == warningTicks || remaining % 20 == 0);
        boolean signal = pending && (warn || remaining % 5 == 0);
        int secondsToStrike = (int) ((remaining + 19) / 20);
        int upcoming = strike + 1;
        ChimeEvent forecast = nextEvent;
        updateGift(pending, upcoming);
        EventRun fresh = null;
        boolean struck = remaining <= 0 && strike < 12 && cleanupDone()
            && (!protectsFloor(forecast) || ringJobs.stream().allMatch(CompletableFuture::isDone));
        if (struck) {
            strike++;
            ChimeEvent event = forecast;
            if (event != null && (test || livePlayers().size() >= minimumPlayers(event))) {
                EventRun candidate = new EventRun(this, event, now, strike);
                try {
                    event.start(candidate);
                    current = candidate;
                    fresh = candidate;
                } catch (RuntimeException error) {
                    cleanup(candidate, false);
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Cannot start chime " + event.id(), error);
                }
            }
            if (test) plugin.getLogger().info("Chimes test strike " + strike + "/12 " +
                (event == null ? "quiet" : event.id()));
            nextEvent = strike == 12 ? null : rotation.get(strike);
            planTiming(nextEvent);
            next = now + (fresh == null ? 20 : fresh.duration + fresh.event.afterTicks(fresh)) + plannedPause + plannedWarning;
        }
        EventRun active = current;
        if (active != null) {
            int elapsed = (int) (now - active.at);
            if (active.event instanceof TimeThief && !test && livePlayers().size() < minimumPlayers(active.event)) {
                cleanup(active, true);
                next = now + plannedPause + plannedWarning + 1;
            } else if (elapsed >= active.duration + active.event.afterTicks(active)) {
                if (active.event instanceof TrialGames.Ember ember) ember.refresh(active, elapsed);
                cleanup(active, true);
            } else {
                if (active.event instanceof TrialGames.Ember ember && elapsed % 10 == 0) ember.refresh(active, elapsed);
                if (elapsed <= active.duration) active.event.advance(active, elapsed);
            }
        }
        if (current == null && !cleanupDone() && strike < 12 && next - now <= plannedWarning) {
            next = now + plannedWarning + 1;
        }
        if (shrinkEnabled && accelerated()) nextShrink = Math.min(nextShrink, now + fastShrink);
        if (shrinkEnabled && now >= nextShrink && shrinkLayer < shrinkLayers && !shrinkPending
                && safeRadius() > minimumRadius() && !(current != null && protectsFloor(current.event))) {
            shrinkPending = true;
            shrinkAt = now + shrinkWarn;
            nextShrink = now + (accelerated() ? Math.min(fastShrink, shrinkInterval) : shrinkInterval);
            announceShrink(shrinkWarn / 20);
        }
        updateIce();
        updateShrink();
        EventRun snapshot = current;
        Phase phase = snapshot != null ? Phase.TRIAL : pending ? Phase.WARNING : Phase.REST;
        long displayEnd = switch (phase) {
            case TRIAL -> snapshot.endsAt();
            case WARNING -> next;
            case REST -> next - warningTicks;
        };
        int seconds = (int) ((Math.max(0, displayEnd - now) + 19) / 20);
        String label = snapshot != null ? snapshot.event.id() : pending && forecast != null ? forecast.id() : null;
        int phaseDuration = switch (phase) {
            case TRIAL -> snapshot.duration;
            case WARNING -> Math.max(1, warningTicks);
            case REST -> restTicks;
        };
        double progress = (displayEnd - now) / (double) phaseDuration;
        Frame frame = new Frame(phase, pending ? upcoming : strike, seconds, label, alive.size(), round,
            (float) Math.max(0, Math.min(1, progress)));
        long tick = now;
        ContestedGift present = gift;
        for (ChimePlayer member : roster.values()) {
            if (tick % 2 != 0 && snapshot == null && !signal && !struck
                    && (present == null || tick != present.landsAt)) continue;
            plugin.scheduler.player(member.player, () -> {
                member.pulse(tick, true);
                if (signal) member.warning(forecast, upcoming, secondsToStrike, warn, remaining == warningTicks);
                if (struck) member.notifyStrike(upcoming, forecast);
                if (present != null) present.pulse(member, tick);
                if (member.active && !member.teleporting && snapshot != null && !snapshot.closed
                        && tick <= snapshot.endsAt()) {
                    snapshot.event.pulse(snapshot, member, (int) (tick - snapshot.at));
                }
                if (tick % 10 == 0 || struck) member.render(frame);
            }, null);
        }
    }

    private boolean accelerated() {
        return strike + 1 >= fastStrike || now - runningSince >= fastAfter;
    }

    private void planTiming(ChimeEvent upcoming) {
        int announce = upcoming == null ? 0 : Math.clamp(plugin.getConfig().getInt(
            "events." + upcoming.id() + ".announcement-seconds", warning / 20), 1, 30) * 20;
        boolean fast = accelerated();
        plannedWarning = fast ? Math.min(announce, Math.max(fastWarning, announce - 40)) : announce;
        plannedPause = fast ? Math.min(pause, fastPause) : pause;
    }

    private int minimumPlayers(ChimeEvent event) {
        return Math.clamp(plugin.getConfig().getInt("events." + event.id() + ".minimum-players", 1), 1, capacity);
    }

    private List<ChimeEvent> selectRotation() {
        var pool = events.stream().filter(event -> weight(event) > 0).toList();
        var selected = new ArrayList<ChimeEvent>(12);
        if (!fillRotation(new ArrayList<>(pool), selected)) {
            throw new IllegalStateException("Cannot alternate categories across 12 chimes");
        }
        previousRotation = List.copyOf(selected);
        return previousRotation;
    }

    private boolean fillRotation(List<ChimeEvent> pool, List<ChimeEvent> selected) {
        if (selected.size() == 12) return !selected.equals(previousRotation);
        var candidates = new ArrayList<>(pool);
        if (!selected.isEmpty()) candidates.removeIf(event -> event.category() == selected.getLast().category());
        while (!candidates.isEmpty()) {
            int pick = random.nextInt(candidates.stream().mapToInt(this::weight).sum());
            ChimeEvent chosen = null;
            for (ChimeEvent candidate : candidates) {
                pick -= weight(candidate);
                if (pick < 0) {
                    chosen = candidate;
                    break;
                }
            }
            candidates.remove(chosen);
            pool.remove(chosen);
            selected.add(chosen);
            if (fillRotation(pool, selected)) return true;
            selected.removeLast();
            pool.add(chosen);
        }
        return false;
    }

    private boolean cleanupDone() {
        return iceRestores.stream().allMatch(CompletableFuture::isDone);
    }

    private void cleanup(EventRun run, boolean score) {
        synchronized (run) {
            if (run.closed) return;
            run.closed = true;
            run.event.cleanup(run);
            for (var entity : List.copyOf(run.entities)) run.removeEntity(entity);
        }
        for (var ball : run.projectiles) {
            ball.getScheduler().execute(plugin, ball::remove, null, 1);
        }
        current = null;
        for (ChimePlayer member : roster.values()) {
            var done = new CompletableFuture<Void>();
            iceRestores.add(done);
            Runnable retired = () -> done.complete(null);
            if (!plugin.scheduler.player(member.player, () -> {
                try {
                    if (run.event.id().equals("ice")) {
                        for (int i = 0; i < run.iceTiles.size(); i++) {
                            member.player.sendBlockDamage(run.iceTiles.get(i).at, 0, 10000 + i);
                        }
                    }
                    if (score && member.active) run.event.end(run, member);
                } finally {
                    try {
                        member.clearTrial();
                    } finally {
                        done.complete(null);
                    }
                }
            }, retired)) done.complete(null);
        }
        for (var tile : List.copyOf(ice)) restore(tile);
        for (var entry : run.temporary.entrySet()) {
            var done = new CompletableFuture<Void>();
            iceRestores.add(done);
            plugin.scheduler.region(entry.getKey(), () -> {
                try {
                    entry.getKey().getBlock().setBlockData(entry.getValue(), false);
                    run.temporary.remove(entry.getKey());
                } finally {
                    done.complete(null);
                }
            });
        }
        restoringTrial = run;
        if (gift != null) gift.close();
        gift = null;
    }

    double safeRadius() {
        return Math.max(minimumRadius(), arena.radius - shrinkWidth * shrinkLayer);
    }

    private double minimumRadius() {
        return Math.min(arena.radius, Math.max(9, plugin.getConfig().getInt("arena.shrink.minimum-radius", 9)));
    }

    void restoreOnDisable() {
        if (current != null) {
            current.projectiles.forEach(org.bukkit.entity.Entity::remove);
            current.entities.forEach(org.bukkit.entity.Entity::remove);
            current.closed = true;
            current.temporary.forEach((at, data) -> at.getBlock().setBlockData(data, false));
        }
        if (restoringTrial != null) restoringTrial.temporary.forEach((at, data) -> at.getBlock().setBlockData(data, false));
        ice.forEach(IceTile::restore);
        broken.forEach((at, data) -> at.getBlock().setBlockData(data, false));
    }

    private void updateGift(boolean pending, int upcoming) {
        if (gift != null) {
            String winner = gift.winner();
            if (winner != null) {
                for (ChimePlayer member : roster.values()) tell(member, "contested-gift-claimed", "name", winner);
                gift = null;
            } else if (gift.expired(now)) {
                gift.close();
                gift = null;
            }
        }
        if (!pending || upcoming != giftStrike || giftAnnounced || giftSpot == null) return;
        Location spot = giftSpot.getNow(null);
        if (spot == null || arena.distance(spot) >= safeRadius() - .5) return;
        gift = new ContestedGift(spot, next, giftLifetime);
        giftAnnounced = true;
        for (ChimePlayer member : roster.values()) {
            tell(member, "contested-gift-announced", "strike", upcoming, "x", spot.getBlockX(), "z", spot.getBlockZ());
        }
    }

    private int weight(ChimeEvent event) {
        String path = "events." + event.id();
        if (!plugin.getConfig().getBoolean(path + ".enabled", true)) return 0;
        return Math.max(0, Math.min(100000, plugin.getConfig().getInt(path + ".weight", 10)));
    }

    private void updateIce() {
        for (IceTile tile : List.copyOf(ice)) {
            if (!tile.cancelled && !tile.started && tile.breaks <= now) {
                tile.started = true;
                plugin.scheduler.region(tile.at, tile::crumble);
            }
        }
        ice.removeIf(tile -> tile.restored);
        iceRestores.removeIf(CompletableFuture::isDone);
    }

    private void restore(IceTile tile) {
        if (tile.cancelled) return;
        tile.cancelled = true;
        CompletableFuture<Void> restored = new CompletableFuture<>();
        iceRestores.add(restored);
        plugin.scheduler.region(tile.at, () -> {
            try {
                tile.restore();
            } finally {
                restored.complete(null);
            }
        });
    }

    private void announceShrink(int seconds) {
        for (ChimePlayer member : roster.values()) {
            tell(member, "shrink-warning", "seconds", seconds);
            plugin.scheduler.player(member.player, () -> {
                member.player.showTitle(Title.title(plugin.message("shrink-title"),
                    plugin.message("shrink-subtitle", "seconds", seconds)));
                member.player.playSound(member.player.getLocation(), "minecraft:block.bell.resonate", .85f, .62f);
                double outer = safeRadius();
                var dust = new Particle.DustOptions(org.bukkit.Color.fromRGB(0xEA8359), 1.4f);
                for (int index = 0; index < 64; index++) {
                    double angle = index * Math.PI / 32;
                    member.player.spawnParticle(Particle.DUST,
                        arena.point(outer * Math.cos(angle), 1.2, outer * Math.sin(angle)),
                        2, .25, .2, .25, 0, dust);
                }
            }, null);
        }
    }

    private boolean protectsFloor(ChimeEvent event) {
        return event instanceof FloorAndGift.Colors || event instanceof ChimeEvent.Ice
            || event instanceof TrialGames.Snowman || event instanceof FloorAndGift.Delivery;
    }

    private void updateShrink() {
        if (!shrinkPending || now < shrinkAt || current != null && protectsFloor(current.event)
                || restoringTrial != null && protectsFloor(restoringTrial.event) && !cleanupDone()) return;
        shrinkPending = false;
        double outer = safeRadius();
        shrinkLayer++;
        double inner = safeRadius();
        if (outer <= inner) return;
        for (ChimePlayer member : livePlayers()) {
            plugin.scheduler.player(member.player, () -> member.edgePush(inner, true), null);
        }
        int reach = (int) Math.ceil(outer);
        Map<Long, List<Location>> chunks = new HashMap<>();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                double distance = Math.hypot(dx, dz);
                if (distance < inner || distance > outer) continue;
                int x = arena.x + dx;
                int z = arena.z + dz;
                long key = ((long) (x >> 4) << 32) ^ (z >> 4);
                List<Location> columnBlocks = chunks.computeIfAbsent(key, ignored -> new ArrayList<>());
                for (int height = 4; height >= 0; height--) {
                    columnBlocks.add(new Location(arena.world(), x, arena.y + height, z));
                }
            }
        }
        for (List<Location> blocks : chunks.values()) {
            Location anchor = blocks.get(0);
            CompletableFuture<Void> job = new CompletableFuture<>();
            ringJobs.add(job);
            plugin.scheduler.load(arena.world(), anchor.getBlockX() >> 4, anchor.getBlockZ() >> 4, () -> {
                if (state != State.RUNNING) {
                    job.complete(null);
                    return;
                }
                var blocksLeft = blocks.iterator();
                plugin.getServer().getRegionScheduler().runAtFixedRate(plugin, anchor, task -> {
                    try {
                        int budget = shrinkPerTick;
                        while (state == State.RUNNING && blocksLeft.hasNext() && budget-- > 0) {
                            Location at = blocksLeft.next();
                            var block = at.getBlock();
                            if (block.getType().isAir()) continue;
                            BlockData original = block.getBlockData();
                            broken.putIfAbsent(at, original);
                            block.setType(Material.AIR, false);
                            at.getWorld().spawnParticle(Particle.BLOCK, at.clone().add(0, 1, 0), 6, .3, .2, .3, original);
                        }
                        if (state != State.RUNNING || !blocksLeft.hasNext()) {
                            task.cancel();
                            job.complete(null);
                        }
                    } catch (RuntimeException error) {
                        task.cancel();
                        plugin.getLogger().log(java.util.logging.Level.SEVERE, "Chimes ring collapse", error);
                        job.complete(null);
                    }
                }, 1, 1);
            }, () -> {
                plugin.getLogger().warning("Chimes ring chunk could not be loaded: " + anchor);
                job.complete(null);
            });
        }
    }

    private void restoreBroken() {
        if (broken.isEmpty()) return;
        Map<Long, List<Map.Entry<Location, BlockData>>> chunks = new HashMap<>();
        for (var entry : broken.entrySet()) {
            Location at = entry.getKey();
            long key = ((long) (at.getBlockX() >> 4) << 32) ^ (at.getBlockZ() >> 4);
            chunks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
        }
        for (List<Map.Entry<Location, BlockData>> entries : chunks.values()) {
            Location anchor = entries.get(0).getKey();
            CompletableFuture<Void> done = new CompletableFuture<>();
            iceRestores.add(done);
            plugin.scheduler.load(arena.world(), anchor.getBlockX() >> 4, anchor.getBlockZ() >> 4, () -> {
                try {
                    for (var entry : entries) {
                        var block = entry.getKey().getBlock();
                        block.setBlockData(entry.getValue(), false);
                        broken.remove(entry.getKey(), entry.getValue());
                    }
                } finally {
                    done.complete(null);
                }
            }, () -> done.complete(null));
        }
    }

    private void finishRound() {
        List<ChimePlayer> results = new ArrayList<>(livePlayers());
        results.sort(Comparator.comparingInt((ChimePlayer p) -> p.trialsWon).reversed()
            .thenComparingDouble(p -> p.position == null ? Double.MAX_VALUE : arena.distance(p.position)));
        for (int n = placement.size() - 1; n >= 0; n--) results.add(placement.get(n));
        for (int index = 0; index < results.size(); index++) {
            ChimePlayer member = results.get(index);
            int award = index < scores.size() ? Math.max(0, scores.get(index)) : 0;
            member.points += award;
            if (!test) plugin.scheduler.player(member.player, () -> plugin.addPoints(member.player, award), null);
            tell(member, "placement", "round", round, "place", index + 1, "points", award);
        }
        closeRound();
        if (stopped || round >= rounds || !test && roster.size() < minimum) {
            results.stream().max(Comparator.comparingInt(p -> p.points)).ifPresent(winner -> {
                for (ChimePlayer member : roster.values()) tell(member, "winner", "name", winner.name, "points", winner.points);
            });
        }
    }

    private void closeRound() {
        if (state == State.ENDING) return;
        for (ChimePlayer member : roster.values()) {
            plugin.scheduler.player(member.player, member::pause, null);
        }
        state = State.ENDING;
        deadline = now + between;
        loading = false;
        alive.clear();
        placement.clear();
        if (current != null) cleanup(current, false);
        if (gift != null) gift.close();
        gift = null;
        giftSpot = null;
        nextEvent = null;
        shrinkPending = false;
        shrinkLayer = 0;
        var finished = new CompletableFuture<Void>();
        iceRestores.add(finished);
        CompletableFuture.allOf(ringJobs.toArray(CompletableFuture[]::new)).thenRun(() -> plugin.scheduler.global(() -> {
            ringJobs.clear();
            restoreBroken();
            finished.complete(null);
        }));
        for (IceTile tile : List.copyOf(ice)) restore(tile);
    }

    void stop() {
        stopped = true;
        closeRound();
        deadline = now + 1;
    }

    private void reset() {
        state = State.RESETTING;
        for (ChimePlayer member : roster.values()) release(member);
        roster.clear();
        round = strike = 0;
        test = stopped = false;
        id = UUID.randomUUID();
        state = State.WAITING;
    }

    void tell(ChimePlayer member, String key, Object... values) {
        plugin.scheduler.player(member.player, () -> member.player.sendMessage(plugin.notice(key, values)), null);
    }
}
