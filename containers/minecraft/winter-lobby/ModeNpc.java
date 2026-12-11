import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.event.NPCRightClickEvent;
import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.Equipment;
import net.citizensnpcs.api.trait.trait.Equipment.EquipmentSlot;
import net.citizensnpcs.trait.LookClose;
import net.citizensnpcs.trait.SkinTrait;

final class ModeNpc implements Listener {
    private static final String MODE_KEY = "nexaplay-mode";
    private final NexaWinterLobby plugin;

    private ModeNpc(NexaWinterLobby plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void click(NPCRightClickEvent event) {
        String mode = event.getNPC().data().get(MODE_KEY);
        if (mode != null) plugin.useMode(event.getClicker(), mode);
    }

    private record Profile(String id, String title, String subtitle, NamedTextColor label, Color cloth,
                           double x, double y, double z, String skin, Material helmet, Material held, Material offHand) {}

    private static final Profile[] MODES = {
        new Profile("desert", "Королевская битва", "Пустыня • ПКМ открыть меню", NamedTextColor.GOLD,
            Color.fromRGB(0xBD863F), -5.5, 99.5, 25.5, "Notch", Material.GOLDEN_HELMET, Material.CROSSBOW, Material.COMPASS),
        new Profile("blood", "Кровавая луна", "Оборона ядра • ПКМ войти", NamedTextColor.RED,
            Color.fromRGB(0x8F1829), .5, 99, 24.5, "Searge", Material.NETHERITE_HELMET, Material.IRON_AXE, Material.SOUL_TORCH),
        new Profile("chimes", "Бой курантов", "12 испытаний • ПКМ открыть меню", NamedTextColor.AQUA,
            Color.fromRGB(0x46BBD3), 4.5, 99.5, 26.5, "jeb_", Material.IRON_HELMET, Material.BELL, Material.SNOWBALL)
    };

    static void install(NexaWinterLobby plugin, World world) {
        var registry = CitizensAPI.getNPCRegistry();
        var modelKey = new NamespacedKey(plugin, "mode-npc");
        var oldKey = new NamespacedKey("arenagames", "lobby-object");
        Set<String> replaced = Set.of("desert", "chimes", "blood");
        for (int x = -1; x <= 0; x++) {
            for (var entity : world.getChunkAt(x, 1).getEntities()) {
                String oldId = entity.getPersistentDataContainer().get(oldKey, PersistentDataType.STRING);
                if (entity.getPersistentDataContainer().has(modelKey)
                        || oldId != null && replaced.contains(oldId)) entity.remove();
            }
        }
        plugin.getServer().getPluginManager().registerEvents(new ModeNpc(plugin), plugin);
        for (Profile profile : MODES) {
            Location at = new Location(world, profile.x(), profile.y(), profile.z(), 180, 0);
            var support = at.getBlock();
            boolean podium = profile.id().equals("blood")
                && (support.isEmpty() || support.getType() == Material.SNOW || support.getType() == Material.POLISHED_BLACKSTONE)
                && at.clone().add(0, 1, 0).getBlock().isPassable() && at.clone().add(0, 2, 0).getBlock().isPassable();
            if (podium) at.add(0, 1, 0);
            NPC npc = null;
            for (NPC existing : registry) {
                if (profile.id().equals(existing.data().get(MODE_KEY))) {
                    npc = existing;
                    break;
                }
            }
            if (npc == null) {
                npc = registry.createNPC(EntityType.PLAYER, "Nexa_" + profile.id());
                npc.data().setPersistent(MODE_KEY, profile.id());
                npc.getOrAddTrait(SkinTrait.class).setSkinName(profile.skin(), true);
            }
            npc.setProtected(true);
            npc.data().setPersistent(NPC.Metadata.NAMEPLATE_VISIBLE, false);
            var look = npc.getOrAddTrait(LookClose.class);
            look.lookClose(true);
            look.setHeadOnly(true);
            look.setRange(8);
            look.setTargetNPCs(false);
            var equipment = npc.getOrAddTrait(Equipment.class);
            equipment.set(EquipmentSlot.HELMET, new ItemStack(profile.helmet()));
            equipment.set(EquipmentSlot.CHESTPLATE, dyed(Material.LEATHER_CHESTPLATE, profile.cloth()));
            equipment.set(EquipmentSlot.LEGGINGS, dyed(Material.LEATHER_LEGGINGS, profile.cloth()));
            equipment.set(EquipmentSlot.BOOTS, dyed(Material.LEATHER_BOOTS, profile.cloth()));
            equipment.set(EquipmentSlot.HAND, new ItemStack(profile.held()));
            equipment.set(EquipmentSlot.OFF_HAND, new ItemStack(profile.offHand()));
            if (!npc.isSpawned() && !npc.spawn(at)) {
                plugin.getLogger().warning("Citizens could not spawn mode NPC " + profile.id());
                continue;
            }
            if (podium) {
                support.setType(Material.POLISHED_BLACKSTONE, false);
                npc.teleport(at, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
                buildBloodPodium(plugin, at);
                NPC host = npc;
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (host.isSpawned() && host.getEntity().getLocation().distanceSquared(at) < .01) {
                        plugin.getLogger().info("Blood Moon podium ready at " + at.getBlockX() + ", "
                            + at.getBlockY() + ", " + at.getBlockZ());
                    }
                }, 12);
            }
            world.spawn(at.clone().add(0, 2.45, 0), TextDisplay.class, label -> {
                label.setPersistent(true);
                label.setBillboard(Display.Billboard.CENTER);
                label.setShadowed(true);
                label.text(Component.text(profile.title(), profile.label(), TextDecoration.BOLD)
                    .append(Component.newline()).append(Component.text(profile.subtitle(), NamedTextColor.WHITE)));
                label.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, profile.id());
            });
            plugin.getLogger().info("Citizens player NPC ready: " + profile.id() + ", head tracking ON, holding " + profile.held());
        }
        registry.saveToStore();
    }

    private static void buildBloodPodium(NexaWinterLobby plugin, Location feet) {
        plugin.trackFixture(WinterDecor.display(feet.clone().add(-1.12, -1, -1.12),
            Material.POLISHED_BLACKSTONE_BRICKS, 2.24f, .23f, 2.24f));
        plugin.trackFixture(WinterDecor.display(feet.clone().add(-.89, -.77, -.89),
            Material.RED_NETHER_BRICKS, 1.78f, .57f, 1.78f));
        plugin.trackFixture(WinterDecor.display(feet.clone().add(-1.02, -.20, -1.02),
            Material.POLISHED_BLACKSTONE, 2.04f, .2f, 2.04f));
        for (int side : new int[]{-1, 1}) {
            var inset = WinterDecor.display(feet.clone().add(side * .55 - .14, -.63, -.93),
                Material.REDSTONE_BLOCK, .28f, .24f, .06f);
            inset.setBrightness(new Display.Brightness(15, 15));
            plugin.trackFixture(inset);
        }
    }

    private static ItemStack dyed(Material material, Color color) {
        var item = new ItemStack(material);
        item.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(color));
        return item;
    }
}
