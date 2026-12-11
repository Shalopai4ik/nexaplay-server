package ru.yourserver.events.desertbr;

import java.util.Arrays;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import ru.yourserver.events.EventServerCore;

final class DesertMenu implements Listener {
    static final TextColor GOLD = TextColor.color(0xF4C276);
    static final TextColor LIGHT = TextColor.color(0xD8C6AB);
    static final TextColor RED = TextColor.color(0xF58B78);
    private static final TextColor GREEN = TextColor.color(0xA9DB95);
    private static final int[] KIT_SLOTS = {10, 11, 12, 13, 14, 15, 16, 20, 22, 24};

    enum Page {
        HOME("Королевская битва"), KITS("Наборы за очки"), RANKS("Наборы привилегий"),
        PREVIEW("Состав набора"), ARTIFACTS("Артефакты пустыни");
        final String title;
        Page(String title) { this.title = title; }
    }

    private static final class Menu implements InventoryHolder {
        final Page page;
        final DesertKit kit;
        final Inventory inventory;

        Menu(Page page, DesertKit kit) {
            this.page = page;
            this.kit = kit;
            inventory = Bukkit.createInventory(this, 45, text("Пустыня · " + page.title, GOLD));
        }

        public Inventory getInventory() { return inventory; }
    }

    private final EventServerCore plugin;
    private final DesertBrGame game;

    DesertMenu(EventServerCore plugin, DesertBrGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    static Component text(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack icon(Material material, String title, TextColor color, Component... lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(text(title, color));
            meta.lore(Arrays.stream(lore).map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        });
        return item;
    }

    void open(Player player, Page page, DesertKit kit) {
        Menu menu = new Menu(page, kit);
        Inventory inv = menu.inventory;
        ItemStack frame = icon(Material.BROWN_STAINED_GLASS_PANE, " ", LIGHT);
        for (int slot : new int[]{0, 1, 2, 3, 5, 6, 7, 8, 9, 17, 18, 26, 27, 35, 36, 44}) inv.setItem(slot, frame);
        inv.setItem(36, icon(Material.ARROW, page == Page.HOME ? "К режимам" : "Назад", LIGHT));
        inv.setItem(44, icon(Material.BARRIER, "Закрыть", RED));
        switch (page) {
            case HOME -> {
                queueButton(player, inv);
                inv.setItem(4, icon(Material.MAP, "Караванная впадина", GOLD,
                    text("Каждый сам за себя · 2–12 игроков", LIGHT),
                    text("Буря каждые " + Sandstorm.interval(plugin.getConfig()) + " с. Сужение с "
                        + Sandstorm.shrinkDelay(plugin.getConfig()) + "-й секунды.", LIGHT),
                    text("Внутри зоны от бури спасает сплошная крыша.", LIGHT)));
                inv.setItem(11, icon(Material.GOLD_INGOT, "Наборы за очки", GOLD,
                    text("Очки пустыни · " + DesertKit.matchPoints(player), LIGHT)));
                inv.setItem(15, icon(Material.AMETHYST_SHARD, "Наборы привилегий", GOLD,
                    text("Текущая привилегия · " + (DesertRank.of(player) == DesertRank.PLAYER ? "обычный игрок"
                        : DesertRank.of(player).name()), LIGHT)));
                inv.setItem(22, icon(Material.BLAZE_ROD, "Добыча, алтари и ловушки", GOLD,
                    text("В сундуках на окраине ищи золото для алтаря.", LIGHT)));
                inv.setItem(33, icon(Material.NAME_TAG, "Титулы пустыни", GOLD,
                    text("Дитя бури · " + (DesertBrGame.hasTitle(player, 1) ? "открыт" : "переживи 3 волны за матч"), LIGHT),
                    text("Знаток артефактов · " + (DesertBrGame.hasTitle(player, 2) ? "открыт" : "примени 3 разных артефакта за матч"), LIGHT)));
                DesertKit selected = DesertKit.selected(player);
                inv.setItem(31, icon(Material.LEATHER_CHESTPLATE, "Стартовый набор", GOLD,
                    text(selected == null ? "Без набора" : selected.title, LIGHT)));
            }
            case KITS, RANKS -> {
                inv.setItem(4, page == Page.RANKS
                    ? icon(Material.FIREWORK_STAR, "Эффекты старта", GOLD, text("Открываются статусом", LIGHT))
                    : icon(Material.SUNFLOWER, "Очки пустыни · " + DesertKit.matchPoints(player), GOLD,
                        text("Участие +20 · устранение +15 · победа +100", LIGHT)));
                List<DesertKit> kits = kits(page);
                DesertKit selected = page == Page.RANKS ? DesertKit.cosmetic(player) : DesertKit.selected(player);
                for (int i = 0; i < kits.size(); i++) {
                    DesertKit option = kits.get(i);
                    inv.setItem(KIT_SLOTS[i], icon(option.icon, option.title, option.available(player) ? GOLD : LIGHT,
                        text(option == selected ? "Выбран" : option.available(player) ? "Доступен" : price(option), LIGHT),
                        text("Открыть состав", GOLD)));
                }
                inv.setItem(38, icon(Material.GOLD_INGOT, "За очки", GOLD));
                inv.setItem(40, icon(Material.BARRIER, page == Page.RANKS ? "Снять эффект старта" : "Играть без набора", LIGHT));
                inv.setItem(42, icon(Material.AMETHYST_SHARD, "За привилегии", GOLD));
            }
            case PREVIEW -> {
                inv.setItem(4, icon(kit.icon, kit.title, GOLD, text(price(kit), LIGHT)));
                List<ItemStack> contents = kit.contents();
                for (int i = 0; i < contents.size(); i++) inv.setItem(10 + i + 2 * (i / 7), contents.get(i));
                if (kit.rank != DesertRank.PLAYER) inv.setItem(31, icon(Material.FIREWORK_STAR, "Косметика старта", kit.rank.color));
                boolean available = kit.available(player);
                inv.setItem(40, icon(available ? Material.LIME_DYE : kit.rank == DesertRank.PLAYER ? Material.GOLD_INGOT : Material.RED_DYE,
                    available ? "Выбрать набор" : kit.rank == DesertRank.PLAYER ? "Купить и выбрать · " + kit.price + " очков"
                        : "Требуется " + kit.rank.name(), available ? GREEN : GOLD));
            }
            case ARTIFACTS -> {
                inv.setItem(4, icon(Material.CHEST, "Лут в пустыне", GOLD,
                    text("Припасы на окраине, тайники ближе к центру, сокровища в пирамиде.", LIGHT)));
                var values = DesertItems.Artifact.values();
                for (int i = 0; i < values.length; i++) inv.setItem(10 + i, values[i].item());
                inv.setItem(19, icon(Material.GOLD_INGOT, "Алтарь рассвета", GOLD,
                    text("Зал пирамиды · 2 золотых слитка с окраины", LIGHT),
                    text("ПКМ и 2 с на месте · Скорость I на 8 с, один раз за матч", LIGHT)));
                inv.setItem(21, icon(Material.CAULDRON, "Колодец каравана", GOLD,
                    text("Западный оазис · ПКМ с бутылкой воды", LIGHT),
                    text("10 с защиты от слепоты и замедления бури", LIGHT)));
                inv.setItem(23, icon(Material.LEVER, "Песчаный затвор", GOLD,
                    text("У каждого входа · рычаг закрывает свою решётку на 3 с", LIGHT)));
                inv.setItem(29, DesertFeatures.TrapType.WIRE.item());
                inv.setItem(31, icon(Material.LEAD, "Странник-торговец", GOLD,
                    text("Появляется на дюнах с верблюдом на 45 с.", LIGHT),
                    text("Координаты в чате · оплата золотыми слитками.", LIGHT)));
                inv.setItem(33, DesertFeatures.TrapType.POT.item());
            }
        }
        player.openInventory(inv);
    }

    private String price(DesertKit kit) {
        return kit.rank == DesertRank.PLAYER ? kit.price + " очков навсегда" : kit.rank.name() + " · " + kit.price + " ₽ навсегда";
    }

    private List<DesertKit> kits(Page page) {
        return Arrays.stream(DesertKit.values()).filter(kit -> (kit.rank == DesertRank.PLAYER) == (page == Page.KITS)).toList();
    }

    private void queueButton(Player player, Inventory inv) {
        boolean queued = game.queued(player);
        inv.setItem(13, icon(game.running() ? Material.CLOCK : queued ? Material.RED_DYE : Material.GOLDEN_SWORD,
            game.running() ? "Матч уже идёт" : queued ? "Покинуть очередь" : "Встать в очередь",
            queued ? RED : GOLD, game.status()));
    }

    void refreshQueue() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Menu menu && menu.page == Page.HOME)
                queueButton(player, menu.inventory);
        }
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !event.isLeftClick()) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !game.inLobby(player) || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            if (slot == 44) {
                player.closeInventory();
            } else if (slot == 36) {
                if (menu.page == Page.HOME) player.performCommand("event");
                else open(player, menu.page == Page.PREVIEW ? menu.kit.rank == DesertRank.PLAYER ? Page.KITS : Page.RANKS
                    : Page.HOME, null);
            } else {
                activate(player, menu, slot);
            }
        });
    }

    private void activate(Player player, Menu menu, int slot) {
        switch (menu.page) {
            case HOME -> {
                if (slot == 11 || slot == 31) open(player, Page.KITS, null);
                if (slot == 15) open(player, Page.RANKS, null);
                if (slot == 22) open(player, Page.ARTIFACTS, null);
                if (slot == 13 && !game.running()) {
                    if (game.queued(player)) game.leave(player);
                    else game.enqueue(player);
                    queueButton(player, menu.inventory);
                }
            }
            case KITS, RANKS -> {
                if (slot == 38) open(player, Page.KITS, null);
                if (slot == 42) open(player, Page.RANKS, null);
                if (slot == 40) {
                    DesertKit.select(player, null, menu.page == Page.RANKS);
                    open(player, Page.HOME, null);
                }
                for (int i = 0; i < KIT_SLOTS.length; i++) if (KIT_SLOTS[i] == slot) {
                    open(player, Page.PREVIEW, kits(menu.page).get(i));
                    break;
                }
            }
            case PREVIEW -> {
                if (slot != 40) return;
                if (!menu.kit.buy(player)) {
                    player.sendMessage(text(menu.kit.rank == DesertRank.PLAYER
                        ? "Не хватает очков пустыни." : "Для набора нужен статус " + menu.kit.rank.name() + ".", RED));
                    return;
                }
                DesertKit.select(player, menu.kit, menu.kit.rank != DesertRank.PLAYER);
                open(player, Page.HOME, null);
            }
            case ARTIFACTS -> { }
        }
    }
}
