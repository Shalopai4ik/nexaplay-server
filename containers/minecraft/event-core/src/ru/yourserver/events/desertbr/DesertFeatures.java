package ru.yourserver.events.desertbr;

import io.papermc.paper.entity.TeleportFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.yourserver.events.EventServerCore;

final class DesertFeatures implements Listener {
    private static final NamespacedKey TRAP = new NamespacedKey("event-server-core", "desert_trap");

    enum TrapType {
        WIRE(Material.STRING, "Натяжная верёвка", "Замедляет на 2 с. Можно перепрыгнуть или обезвредить."),
        POT(Material.BRICK, "Рассыпанные черепки", "Сбивают спринт на 1 с. Горшок можно разбить стрелой.");

        final Material material;
        final String title;
        final String help;

        TrapType(Material material, String title, String help) {
            this.material = material;
            this.title = title;
            this.help = help;
        }

        ItemStack item() {
            ItemStack item = DesertMenu.icon(material, title, DesertMenu.GOLD, DesertMenu.text(help, DesertMenu.LIGHT),
                DesertMenu.text("ПКМ по полу · поставить ловушку", DesertMenu.LIGHT));
            item.editMeta(meta -> meta.getPersistentDataContainer().set(TRAP, PersistentDataType.STRING, name()));
            return item;
        }

        static TrapType read(ItemStack item) {
            if (item == null || !item.hasItemMeta()) return null;
            String name = item.getItemMeta().getPersistentDataContainer().get(TRAP, PersistentDataType.STRING);
            for (TrapType type : values()) if (type.name().equals(name)) return type;
            return null;
        }
    }

    private record Trap(TrapType type, UUID owner, Location at, BoundingBox bounds, List<Entity> parts, int expires) {
        void remove() { parts.forEach(Entity::remove); }
    }
    private record Offering(Location from, int completes) {}
    private enum Station { ALTAR, WELL }
    private final EventServerCore plugin;
    private final DesertBrGame game;
    private final Map<UUID, Station> stations = new HashMap<>();
    private final List<Entity> fixtures = new ArrayList<>();
    private final List<DesertGate> gates = new ArrayList<>();
    private final Map<UUID, DesertGate> gateControls = new HashMap<>();
    private final List<Trap> traps = new ArrayList<>();
    private final Set<Chunk> tickets = new HashSet<>();
    private final Map<Player, Offering> offerings = new HashMap<>();
    private final Set<UUID> blessed = new HashSet<>();
    private final Map<UUID, Integer> trapGrace = new HashMap<>();
    private final Map<UUID, Integer> noSprint = new HashMap<>();
    private final Map<UUID, Integer> wellReady = new HashMap<>();
    private final Map<AbstractArrow, Location> arrows = new HashMap<>();
    private BukkitTask loop;
    private World world;
    private Location altar;
    private int tick;

    DesertFeatures(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    void start(World arena) {
        world = arena;
        altar = new Location(world, 2.5, 66, -2.5);
        Location well = new Location(world, -110.5, 67, 71.5);
        station(altar, Station.ALTAR, "Алтарь рассвета", "2 золотых слитка · Скорость I на 8 с", Material.GOLD_BLOCK);
        station(well, Station.WELL, "Колодец каравана", "Бутылка воды · защита от дебаффов бури на 10 с", Material.CAULDRON);
        for (BlockFace direction : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            DesertGate gate = new DesertGate(world, direction);
            gates.add(gate);
            control(gate, 17, -1);
            control(gate, 20, 1);
        }
        plugin.getLogger().info("Desert features ready: altar, well and four gates in " + world.getName());
        loop = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 1, 1);
    }

    private void station(Location at, Station station, String title, String details, Material icon) {
        keepLoaded(at);
        Interaction target = hitbox(at, .9f, 1.1f);
        fixtures.add(target);
        stations.put(target.getUniqueId(), station);
        fixtures.add(model(at.clone().add(-.4, 0, -.4), icon, .8f, .8f, .8f));
        label(at.clone().add(0, 1.2, 0), title, details);
    }

    private void control(DesertGate gate, int distance, int side) {
        Location at = gate.block(distance, side * 2, 67);
        keepLoaded(at);
        BlockDisplay lever = gate.lever(distance, side);
        var facing = ((org.bukkit.block.data.type.Switch) lever.getBlock()).getFacing();
        Location targetAt = at.clone().add(.5 - facing.getModX() * .29, .21, .5 - facing.getModZ() * .29);
        Interaction target = hitbox(targetAt, .52f, .62f);
        fixtures.add(target);
        gateControls.put(target.getUniqueId(), gate);
        label(targetAt.clone().add(0, 1, 0), "Песчаный затвор", "ПКМ · 3 с");
    }

    private void keepLoaded(Location at) {
        Chunk chunk = at.getChunk();
        if (chunk.addPluginChunkTicket(plugin)) tickets.add(chunk);
    }

    private void label(Location at, String title, String details) {
        fixtures.add(world.spawn(at, TextDisplay.class, text -> {
            text.setPersistent(false);
            text.setBillboard(Display.Billboard.CENTER);
            text.setShadowed(true);
            text.setViewRange(.35f);
            text.text(DesertMenu.text(title, DesertMenu.GOLD).append(net.kyori.adventure.text.Component.newline())
                .append(DesertMenu.text(details, DesertMenu.LIGHT)));
        }));
    }

    private Interaction hitbox(Location at, float width, float height) {
        return world.spawn(at, Interaction.class, entity -> {
            entity.setPersistent(false);
            entity.setInteractionWidth(width);
            entity.setInteractionHeight(height);
            entity.setResponsive(true);
        });
    }

    private BlockDisplay model(Location at, Material material, float x, float y, float z) {
        return world.spawn(at, BlockDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setBlock(material.createBlockData());
            entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(x, y, z), new Quaternionf()));
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void use(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!game.active(player) || event.getHand() != EquipmentSlot.HAND) return;
        DesertGate gate = gateControls.get(event.getRightClicked().getUniqueId());
        if (gate != null) {
            event.setCancelled(true);
            if (canReach(player, event.getRightClicked()) && !gate.pull(tick))
                tell(player, "Затвор перезаряжается.");
            return;
        }
        Station station = stations.get(event.getRightClicked().getUniqueId());
        if (station != null) {
            event.setCancelled(true);
            if (!canReach(player, event.getRightClicked())) return;
            switch (station) {
                case ALTAR -> offer(player);
                case WELL -> drink(player);
            }
            return;
        }
        for (Trap trap : List.copyOf(traps)) if (trap.parts.contains(event.getRightClicked())) {
            event.setCancelled(true);
            if (canReach(player, event.getRightClicked())) disarm(trap, player);
            return;
        }
    }

    private boolean canReach(Player player, Entity target) {
        Location eyes = player.getEyeLocation();
        Vector direction = target.getBoundingBox().getCenter().subtract(eyes.toVector());
        double distance = direction.length();
        return distance <= 4 && (distance == 0
            || world.rayTraceBlocks(eyes, direction, distance, FluidCollisionMode.NEVER, true) == null);
    }

    private void offer(Player player) {
        if (blessed.contains(player.getUniqueId())) {
            tell(player, "Алтарь уже дал тебе благословение в этом матче.");
        } else if (!player.getInventory().containsAtLeast(new ItemStack(Material.GOLD_INGOT), 2)) {
            tell(player, "Алтарю нужны 2 золотых слитка.");
        } else if (!offerings.containsKey(player)) {
            offerings.put(player, new Offering(player.getLocation(), tick + 40));
            tell(player, "Останься у алтаря 2 секунды.");
            world.playSound(altar, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .8f, .8f);
        }
    }

    private void drink(Player player) {
        if (tick < wellReady.getOrDefault(player.getUniqueId(), 0)) {
            tell(player, "Колодец можно использовать снова через " + (wellReady.get(player.getUniqueId()) - tick + 19) / 20 + " с.");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held.getType() != Material.POTION || !(held.getItemMeta() instanceof PotionMeta meta)
            || meta.getBasePotionType() != PotionType.WATER || meta.hasCustomEffects()) {
            tell(player, "Возьми в руку бутылку воды.");
            return;
        }
        player.getInventory().setItemInMainHand(new ItemStack(Material.GLASS_BOTTLE));
        game.filter(player, 10);
        wellReady.put(player.getUniqueId(), tick + 20 * 20);
        world.playSound(player.getLocation(), Sound.ITEM_BOTTLE_EMPTY, .7f, 1.1f);
        tell(player, "Колодец · защита от слепоты и замедления на 10 с.");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void place(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!game.active(player) || event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK
            || event.useInteractedBlock() == Event.Result.DENY) return;
        TrapType type = TrapType.read(event.getItem());
        if (type == null || event.getBlockFace() != BlockFace.UP) return;
        Block floor = event.getClickedBlock();
        if (floor == null || floor.getState() instanceof org.bukkit.block.Container) return;
        event.setCancelled(true);
        Block first = floor.getRelative(BlockFace.UP);
        boolean alongX = Math.abs(player.getLocation().getDirection().getZ()) >= Math.abs(player.getLocation().getDirection().getX());
        Block next = first.getRelative(alongX ? BlockFace.EAST : BlockFace.SOUTH);
        boolean wire = type == TrapType.WIRE;
        if (!space(first) || wire && !space(next)) {
            tell(player, wire ? "Для верёвки нужны два соседних свободных блока пола." : "Поставь горшок на свободный блок пола.");
            return;
        }
        Location at = first.getLocation().add(.5, 0, .5);
        if (wire) at.add(alongX ? .5 : 0, 0, alongX ? 0 : .5);
        double x = wire && alongX ? .97 : wire ? .14 : .30;
        double z = wire && !alongX ? .97 : wire ? .14 : .30;
        BoundingBox bounds = BoundingBox.of(at, x, wire ? .21 : .42, z);
        UUID owner = player.getUniqueId();
        if (traps.size() >= 24 || traps.stream().filter(trap -> trap.owner.equals(owner)).count() >= 2
            || gates.stream().anyMatch(gate -> gate.overlaps(bounds))
            || traps.stream().anyMatch(trap -> trap.bounds.clone().expand(.3).overlaps(bounds))
            || fixtures.stream().filter(Interaction.class::isInstance).anyMatch(entity -> bounds.clone().expand(.65).overlaps(entity.getBoundingBox()))) {
            tell(player, "Освободи место. У игрока одновременно может быть до двух ловушек.");
            return;
        }
        List<Entity> parts = new ArrayList<>();
        if (wire) {
            parts.add(model(at.clone().add(alongX ? -.96 : -.035, .13, alongX ? -.035 : -.96), Material.BROWN_CONCRETE,
                alongX ? 1.92f : .07f, .055f, alongX ? .07f : 1.92f));
            parts.add(hitbox(first.getLocation().add(.5, 0, .5), .65f, .26f));
            parts.add(hitbox(next.getLocation().add(.5, 0, .5), .65f, .26f));
        } else {
            parts.add(model(at.clone().add(-.29, 0, -.29), Material.FLOWER_POT, 1.3f, 1.1f, 1.3f));
            parts.add(hitbox(at, .62f, .48f));
        }
        traps.add(new Trap(type, owner, at, bounds, parts, tick + 1800));
        ItemStack held = player.getInventory().getItemInMainHand();
        held.setAmount(held.getAmount() - 1);
        player.getInventory().setItemInMainHand(held.isEmpty() ? null : held);
        tell(player, type.title + " · установлено.");
    }

    private boolean space(Block block) {
        return block.isEmpty() && block.getRelative(BlockFace.DOWN).getType().isOccluding();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!game.active(player) || event instanceof PlayerTeleportEvent || !event.hasChangedPosition()) return;
        Location from = event.getFrom(), to = event.getTo();
        if (blocked(from, to, .26)) {
            event.setCancelled(true);
        } else {
            for (Trap trap : List.copyOf(traps)) if (crosses(trap.bounds, from, to) && trigger(trap, player)) break;
        }
    }

    @EventHandler
    public void ride(VehicleMoveEvent event) {
        if (event.getFrom().getWorld() == world && blocked(event.getFrom(), event.getTo(), .6)
            && event.getVehicle().getPassengers().stream().anyMatch(entity -> entity instanceof Player player && game.active(player))) {
            event.getVehicle().teleport(event.getFrom(), TeleportFlag.EntityState.RETAIN_PASSENGERS);
            event.getVehicle().setVelocity(new Vector());
        }
    }

    private boolean blocked(Location from, Location to, double margin) {
        return gates.stream().anyMatch(gate -> gate.blocks(from, to, margin));
    }

    private boolean crosses(BoundingBox bounds, Location from, Location to) {
        if (from.getWorld() != to.getWorld() || from.getWorld() != world) return false;
        Vector direction = to.toVector().subtract(from.toVector());
        double distance = direction.length();
        return bounds.contains(to.toVector()) || distance > 0 && bounds.rayTrace(from.toVector(), direction, distance) != null;
    }

    private boolean trigger(Trap trap, Player player) {
        UUID id = player.getUniqueId();
        if (id.equals(trap.owner) || player.isInsideVehicle() || trapGrace.getOrDefault(id, 0) > tick) return false;
        trapGrace.put(id, tick + 60);
        if (trap.type == TrapType.WIRE) {
            PotionEffect slow = player.getPotionEffect(PotionEffectType.SLOWNESS);
            if (slow == null || slow.getAmplifier() == 0 && slow.getDuration() < 40)
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 0));
            world.spawnParticle(Particle.DUST, trap.at.clone().add(0, .2, 0), 12, .3, .15, .3, 0, Sandstorm.SAND);
        } else {
            player.setSprinting(false);
            noSprint.put(id, tick + 20);
        }
        disarm(trap, null);
        tell(player, trap.type == TrapType.WIRE ? "Верёвка · замедление на 2 с." : "Черепки · спринт сбит на 1 с.");
        return true;
    }

    private void disarm(Trap trap, Player player) {
        if (!traps.remove(trap)) return;
        trap.remove();
        if (trap.type == TrapType.POT)
            world.spawnParticle(Particle.BLOCK, trap.at.clone().add(0, .25, 0), 24, .45, .18, .45, .03,
                Material.TERRACOTTA.createBlockData());
        world.playSound(trap.at, trap.type == TrapType.WIRE ? Sound.BLOCK_TRIPWIRE_DETACH : Sound.BLOCK_DECORATED_POT_SHATTER,
            trap.type == TrapType.WIRE ? .65f : 1.25f, 1);
        if (player != null) tell(player, "Ловушка обезврежена.");
    }

    @EventHandler(ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof AbstractArrow arrow && arrow.getShooter() instanceof Player player && game.active(player))
            arrows.put(arrow, arrow.getLocation());
    }

    @EventHandler(ignoreCancelled = true)
    public void sprint(PlayerToggleSprintEvent event) {
        if (event.isSprinting() && game.active(event.getPlayer()) && noSprint.getOrDefault(event.getPlayer().getUniqueId(), 0) > tick)
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getFinalDamage() > 0 && offerings.remove(player) != null)
            tell(player, "Подношение прервано.");
    }

    private void update() {
        tick++;
        updateOfferings();
        gates.forEach(gate -> gate.update(tick));
        for (Iterator<Trap> it = traps.iterator(); it.hasNext();) {
            Trap trap = it.next();
            if (tick < trap.expires && trap.parts.stream().allMatch(Entity::isValid)) continue;
            trap.remove();
            it.remove();
        }
        arrows.entrySet().removeIf(entry -> {
            AbstractArrow arrow = entry.getKey();
            Location to = arrow.getLocation();
            if (blocked(entry.getValue(), to, 0)) {
                arrow.remove();
                return true;
            }
            for (Trap trap : List.copyOf(traps)) if (trap.type == TrapType.POT && crosses(trap.bounds, entry.getValue(), to)) {
                disarm(trap, null);
                arrow.remove();
                return true;
            }
            entry.setValue(to);
            return !arrow.isValid() || arrow.isOnGround() || arrow.getTicksLived() > 120;
        });
    }

    private void updateOfferings() {
        for (Iterator<Map.Entry<Player, Offering>> it = offerings.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            Player player = entry.getKey();
            Offering offering = entry.getValue();
            if (!game.active(player) || player.getLocation().distanceSquared(offering.from) > .30
                || !player.getInventory().containsAtLeast(new ItemStack(Material.GOLD_INGOT), 2)) {
                it.remove();
                if (game.active(player)) tell(player, "Подношение прервано.");
            } else if (tick >= offering.completes) {
                it.remove();
                player.getInventory().removeItem(new ItemStack(Material.GOLD_INGOT, 2));
                blessed.add(player.getUniqueId());
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 160, 0));
                world.playSound(altar, Sound.BLOCK_BEACON_ACTIVATE, .7f, 1.4f);
                tell(player, "Благословение рассвета · Скорость I на 8 с.");
            } else if (tick % 8 == 0) {
                int progress = (40 - (offering.completes - tick)) * 100 / 40;
                tell(player, "Алтарь рассвета · " + progress + "%");
                world.spawnParticle(Particle.DUST, altar.clone().add(0, 1, 0), 12, .45, .3, .45, 0, Sandstorm.SAND);
            }
        }
    }

    void stop() {
        if (loop != null) loop.cancel();
        loop = null;
        fixtures.forEach(Entity::remove);
        gates.forEach(DesertGate::stop);
        traps.forEach(Trap::remove);
        tickets.forEach(chunk -> chunk.removePluginChunkTicket(plugin));
        fixtures.clear();
        gates.clear();
        gateControls.clear();
        traps.clear();
        tickets.clear();
        stations.clear();
        offerings.clear();
        blessed.clear();
        trapGrace.clear();
        noSprint.clear();
        wellReady.clear();
        arrows.clear();
        tick = 0;
    }

    private void tell(Player player, String message) {
        player.sendActionBar(DesertMenu.text(message, DesertMenu.GOLD));
    }
}
