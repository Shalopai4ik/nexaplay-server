import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataType;

final class NexaCases implements Listener {
    private static final int[] SLOTS = {10, 12, 14, 16};

    private enum Case {
        TRAVELER("Путник", 0, Material.CHEST, Particle.WAX_ON, null, "Золотые искры"),
        OASIS("Оазис", 79, Material.PRISMARINE_CRYSTALS, Particle.SPORE_BLOSSOM_AIR, Particle.HEART, "След оазиса и сердца при входе"),
        MIRAGE("Мираж", 149, Material.AMETHYST_SHARD, Particle.END_ROD, Particle.REVERSE_PORTAL, "Звёздный след и вихрь при входе"),
        NIGHT_DUNE("Ночная дюна", 249, Material.NETHER_STAR, Particle.SOUL_FIRE_FLAME, Particle.FIREWORK, "Призрачный след и салют при входе");

        final String title;
        final int price;
        final Material icon;
        final Particle trail;
        final Particle arrival;
        final String contents;

        Case(String title, int price, Material icon, Particle trail, Particle arrival, String contents) {
            this.title = title;
            this.price = price;
            this.icon = icon;
            this.trail = trail;
            this.arrival = arrival;
            this.contents = contents;
        }

        String id() { return name().toLowerCase(Locale.ROOT); }
        boolean available(Player player) { return price == 0 || player.hasPermission("nexaplay.case." + id()); }
    }

    private static final class Menu implements InventoryHolder {
        private final Inventory inventory = Bukkit.createInventory(this, 27, Component.text("Кейсы NexaPlay", NamedTextColor.GOLD));
        public Inventory getInventory() { return inventory; }
    }

    private final NexaExtras plugin;
    private final NamespacedKey selected;
    private final NamespacedKey opened;

    NexaCases(NexaExtras plugin) {
        this.plugin = plugin;
        selected = new NamespacedKey(plugin, "equipped_case");
        opened = new NamespacedKey(plugin, "opened_cases");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.getCommand("cases").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player && plugin.authenticated(player)) {
                if (plugin.inLobby(player)) open(player);
                else player.sendMessage(Component.text("Кейсы доступны в лобби.", NamedTextColor.GRAY));
            }
            return true;
        });
    }

    private void open(Player player) {
        Menu menu = new Menu();
        Case active = active(player);
        Case[] cases = Case.values();
        for (int i = 0; i < cases.length; i++) {
            Case item = cases[i];
            var lore = new ArrayList<>(List.of(Component.text(item.price == 0 ? "Бесплатно · один раз на аккаунт"
                    : item.price + " ₽ · постоянный доступ", NamedTextColor.GOLD),
                Component.text(item.contents, NamedTextColor.WHITE),
                Component.text("ПКМ · примерить только для себя", NamedTextColor.GRAY)));
            lore.add(Component.text(!item.available(player) ? "ЛКМ · условия получения"
                : !opened(player, item) ? "ЛКМ · открыть и надеть"
                : item == active ? "Эффект надет · ЛКМ выключить" : "ЛКМ · надеть эффект", NamedTextColor.AQUA));
            menu.inventory.setItem(SLOTS[i], plugin.item(item.icon, item.title, NamedTextColor.GOLD, lore.toArray(Component[]::new)));
        }
        menu.inventory.setItem(18, plugin.item(Material.ARROW, "Назад к режимам", NamedTextColor.GRAY));
        menu.inventory.setItem(22, plugin.item(Material.BOOK, "Как работают кейсы", NamedTextColor.AQUA,
            Component.text("У каждого кейса заранее известный состав.", NamedTextColor.GRAY),
            Component.text("Эффекты действуют в лобби.", NamedTextColor.GRAY)));
        menu.inventory.setItem(26, plugin.item(Material.BARRIER, "Закрыть", NamedTextColor.RED));
        player.openInventory(menu.inventory);
    }

    private boolean opened(Player player, Case item) {
        int mask = player.getPersistentDataContainer().getOrDefault(opened, PersistentDataType.INTEGER, 0);
        return (mask & 1 << item.ordinal()) != 0;
    }

    private Case active(Player player) {
        String id = player.getPersistentDataContainer().get(selected, PersistentDataType.STRING);
        for (Case item : Case.values()) if (item.id().equals(id) && item.available(player) && opened(player, item)) return item;
        return null;
    }

    private void select(Player player, Case item) {
        if (!item.available(player)) {
            String url = plugin.storeLink();
            if (url.isEmpty()) player.sendMessage(Component.text("Оплата ещё не подключена. Цена кейса · " + item.price + " ₽.", NamedTextColor.GOLD));
            else player.sendMessage(Component.text("Открыть магазин · " + item.title + " за " + item.price + " ₽", NamedTextColor.GOLD)
                .clickEvent(ClickEvent.openUrl(url)));
            return;
        }
        var data = player.getPersistentDataContainer();
        Case before = active(player);
        if (!opened(player, item)) {
            int mask = data.getOrDefault(opened, PersistentDataType.INTEGER, 0);
            data.set(opened, PersistentDataType.INTEGER, mask | 1 << item.ordinal());
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, .7f, 1.3f);
            player.sendMessage(Component.text("Кейс открыт · " + item.title + " · " + item.contents, NamedTextColor.GOLD));
        }
        if (before == item) data.remove(selected);
        else data.set(selected, PersistentDataType.STRING, item.id());
        player.saveData();
        open(player);
    }

    boolean showTrail(Player player) {
        Case item = active(player);
        if (item == null) return false;
        Location at = player.getLocation().add(0, .25, 0);
        at.getWorld().spawnParticle(item.trail, at, 4, .38, .12, .38, .01);
        return true;
    }

    void arrival(Player player) {
        Case item = active(player);
        if (item == null || item.arrival == null) return;
        Location at = player.getLocation().add(0, 1, 0);
        at.getWorld().spawnParticle(item.arrival, at, 25, .6, .65, .6, .04);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !plugin.inLobby(player)
            || !event.isLeftClick() && !event.isRightClick()) return;
        int slot = event.getRawSlot();
        boolean preview = event.isRightClick();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !plugin.inLobby(player) || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            if (!preview && slot == 18) player.performCommand("event");
            if (!preview && slot == 26) player.closeInventory();
            for (int i = 0; i < SLOTS.length; i++) if (SLOTS[i] == slot) {
                Case item = Case.values()[i];
                if (preview) {
                    player.closeInventory();
                    player.spawnParticle(item.trail, player.getLocation().add(0, 1.1, 0), 25, .55, .45, .55, .02);
                    if (item.arrival != null)
                        player.spawnParticle(item.arrival, player.getLocation().add(0, 1.2, 0), 20, .65, .4, .65, .03);
                } else select(player, item);
                break;
            }
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }
}
