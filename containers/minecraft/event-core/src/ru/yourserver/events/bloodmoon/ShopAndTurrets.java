package ru.yourserver.events.bloodmoon;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.Util;
import ru.yourserver.events.donations.DonateManager;

import java.util.List;

/** Coin shop: gear, potions, barricades and turret tokens. */
public final class ShopAndTurrets implements Listener {
    private static final NamespacedKey TURRET = new NamespacedKey("event-server-core", "turret_token");

    private final EventServerCore plugin;
    private final BloodMoonGame game;
    private final TurretManager turrets;
    public static final class Menu implements InventoryHolder {
        private final Inventory inventory = Bukkit.createInventory(this, 27, Util.text("<dark_red>Магазин аванпоста</dark_red>"));
        @Override public Inventory getInventory() { return inventory; }
    }

    public ShopAndTurrets(EventServerCore plugin, BloodMoonGame game, TurretManager turrets) {
        this.plugin = plugin;
        this.game = game;
        this.turrets = turrets;
    }

    public void open(Player player) {
        Inventory inventory = new Menu().getInventory();
        inventory.setItem(10, offer(player, Material.IRON_SWORD, "sword",
                "Железный меч", "<gray>Оружие для ближнего боя.</gray>"));
        inventory.setItem(11, offer(player, Material.IRON_CHESTPLATE, "armor",
                "Железная кираса", "<gray>Защита от волн.</gray>"));
        inventory.setItem(12, offer(player, Material.SPLASH_POTION, "potion",
                "Зелье лечения", "<gray>Брось, чтобы восстановить HP.</gray>"));
        inventory.setItem(13, offer(player, Material.COBBLESTONE_WALL, "barricade",
                "Баррикада x16", "<gray>Перекрой путь мобам.</gray>"));
        inventory.setItem(14, offer(player, Material.BLAZE_ROD, "turret",
                "Турель", "<gray>ПКМ — поставить автоматическую турель.</gray>"));
        inventory.setItem(26, info(player));
        player.openInventory(inventory);
    }

    private ItemStack offer(Player player, Material material, String key, String title, String desc) {
        int price = Math.max(0, plugin.getConfig().getInt("blood-moon.prices." + key, 20));
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Util.text("<yellow><bold>" + title + "</bold></yellow>"));
            meta.lore(List.of(
                    Util.text(desc),
                    Util.text("<aqua>Цена: " + price + " монет</aqua>"),
                    Util.text("<gray>Монет: " + DonateManager.coins(player) + "</gray>")));
            if (key.equals("turret")) {
                meta.getPersistentDataContainer().set(TURRET, PersistentDataType.BYTE, (byte) 1);
            }
        });
        return item;
    }

    private ItemStack info(Player player) {
        ItemStack item = new ItemStack(Material.GOLD_INGOT);
        item.editMeta(meta -> {
            meta.displayName(Util.text("<gold>Твой баланс: " + DonateManager.coins(player) + "</gold>"));
            meta.lore(List.of(Util.text("<gray>Монеты выдаются за убийства и волны.</gray>")));
        });
        return item;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClick() != ClickType.LEFT
            || event.getClickedInventory() != menu.inventory || !game.players().contains(player)) return;
        int slot = event.getRawSlot();
        String key = switch (slot) {
            case 10 -> "sword";
            case 11 -> "armor";
            case 12 -> "potion";
            case 13 -> "barricade";
            case 14 -> "turret";
            default -> null;
        };
        if (key == null) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !game.players().contains(player)
                || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            int price = Math.max(0, plugin.getConfig().getInt("blood-moon.prices." + key, 20));
            if (!DonateManager.spendCoins(player, price)) {
                Util.tell(player, "<red>Не хватает монет. Нужно: " + price + ".</red>");
                return;
            }
            grant(player, key);
            open(player);
        });
    }

    private void grant(Player player, String key) {
        ItemStack item = switch (key) {
            case "sword" -> new ItemStack(Material.IRON_SWORD);
            case "armor" -> new ItemStack(Material.IRON_CHESTPLATE);
            case "potion" -> {
                ItemStack potion = new ItemStack(Material.SPLASH_POTION);
                potion.editMeta(PotionMeta.class, meta -> meta.setBasePotionType(PotionType.HEALING));
                yield potion;
            }
            case "barricade" -> new ItemStack(Material.COBBLESTONE_WALL, 16);
            case "turret" -> {
                ItemStack rod = new ItemStack(Material.BLAZE_ROD);
                rod.editMeta(meta -> meta.getPersistentDataContainer()
                        .set(TURRET, PersistentDataType.BYTE, (byte) 1));
                yield rod;
            }
            default -> new ItemStack(Material.PAPER);
        };
        ItemStack[] rewards = key.equals("potion") ? new ItemStack[]{item, item.clone()} : new ItemStack[]{item};
        player.getInventory().addItem(rewards).values().forEach(drop ->
                player.getWorld().dropItemNaturally(player.getLocation(), drop));
        Util.tell(player, "<green>Покупка: " + key + ".</green>");
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !event.getAction().isRightClick() || event.getItem() == null) {
            return;
        }
        if (!event.getItem().hasItemMeta() || !event.getItem().getItemMeta().getPersistentDataContainer()
                .has(TURRET, PersistentDataType.BYTE)) {
            return;
        }
        if (!game.players().contains(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        if (turrets.place(event.getPlayer(), event.getPlayer().getLocation())) {
            ItemStack item = event.getItem();
            if (item.getAmount() > 1) {
                item.setAmount(item.getAmount() - 1);
            } else {
                event.getPlayer().getInventory().setItem(event.getPlayer().getInventory().getHeldItemSlot(), null);
            }
        } else {
            Util.tell(event.getPlayer(), "<red>Слишком много турелей рядом.</red>");
        }
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }
}
