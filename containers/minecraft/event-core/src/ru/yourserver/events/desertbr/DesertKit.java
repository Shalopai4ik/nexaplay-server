package ru.yourserver.events.desertbr;

import java.util.Arrays;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import static org.bukkit.Material.*;

enum DesertKit {
    SCOUT("Песчаный разведчик", 150, LEATHER_HELMET, gear(LEATHER_HELMET, LEATHER_BOOTS, WOODEN_SWORD),
        stack(BREAD, 6), drink("Скорость", PotionEffectType.SPEED, 45)),
    CARAVAN("Караванщик", 200, CARROT, gear(LEATHER_CHESTPLATE, LEATHER_LEGGINGS, LEATHER_BOOTS, STONE_AXE),
        stack(APPLE, 8), stack(CARROT, 1)),
    DUNE("Сын дюн", 250, BAKED_POTATO, gear(LEATHER_LEGGINGS, LEATHER_BOOTS, WOODEN_SWORD),
        stack(BAKED_POTATO, 4), drinks("Прыгучесть", PotionEffectType.JUMP_BOOST, 30)),
    OASIS("Хранитель оазиса", 300, POTION, gear(LEATHER_CHESTPLATE, WOODEN_SWORD),
        drink("Регенерация", PotionEffectType.REGENERATION, 8), stack(MILK_BUCKET, 2)),
    HUNTER("Охотник на караваны", 350, BOW, gear(BOW, LEATHER_BOOTS, STONE_SWORD),
        stack(ARROW, 16), stack(BREAD, 5)),
    RUNNER("Бегун по каньону", 400, COOKED_MUTTON, gear(LEATHER_HELMET, LEATHER_LEGGINGS, WOODEN_SWORD),
        drinks("Скорость", PotionEffectType.SPEED, 30), stack(COOKED_MUTTON, 6)),
    HERALD("Вестник бури", 450, LEATHER_CHESTPLATE, gear(LEATHER_HELMET, LEATHER_CHESTPLATE, LEATHER_LEGGINGS, LEATHER_BOOTS),
        drink("Скорость", PotionEffectType.SPEED, 60),
        drink("Огнестойкость", PotionEffectType.FIRE_RESISTANCE, 45), stack(BREAD, 6)),
    DUELIST("Дуэлянт каньона", 500, STONE_SWORD, gear(STONE_SWORD, LEATHER_CHESTPLATE, LEATHER_BOOTS),
        stack(SNOWBALL, 4), stack(COOKED_BEEF, 6)),
    TRACKER("Следопыт укрытий", 600, STONE_AXE, gear(LEATHER_LEGGINGS, LEATHER_BOOTS, STONE_AXE),
        drink("Скорость", PotionEffectType.SPEED, 30),
        drink("Ночное зрение", PotionEffectType.NIGHT_VISION, 35), stack(BREAD, 6)),
    VETERAN("Ветеран пустыни", 750, LEATHER_LEGGINGS,
        gear(LEATHER_HELMET, LEATHER_CHESTPLATE, LEATHER_LEGGINGS, LEATHER_BOOTS, STONE_SWORD),
        drink("Прыгучесть", PotionEffectType.JUMP_BOOST, 20),
        drink("Скорость", PotionEffectType.SPEED, 20), stack(COOKED_BEEF, 8)),

    MIRAGE("Повелитель миражей", DesertRank.SHARD, SANDSTONE),
    PHARAOH("Золотой фараон", DesertRank.SPARK, GOLD_INGOT),
    SOLAR("Странник солнечного диска", DesertRank.GLOW, SUNFLOWER),
    STORM("Буревестник", DesertRank.PULSE, BLAZE_POWDER),
    BARON("Караванный барон", DesertRank.SURGE, CAMEL_SPAWN_EGG),
    GHOST("Песчаный призрак", DesertRank.VORTEX, PHANTOM_MEMBRANE),
    SCROLL("Хранитель древних свитков", DesertRank.PRISM, PAPER),
    SCORPION("Огненный скорпион", DesertRank.ECLIPSE, MAGMA_CREAM),
    WINDS("Владыка пустынных ветров", DesertRank.AETHER, CHAINMAIL_CHESTPLATE),
    EMPEROR("Император дюн", DesertRank.NEXUS, NETHER_STAR);

    private static final NamespacedKey OWNED = new NamespacedKey("event-server-core", "desert_kits");
    private static final NamespacedKey SELECTED = new NamespacedKey("event-server-core", "desert_kit");
    private static final NamespacedKey COSMETIC = new NamespacedKey("event-server-core", "desert_cosmetic");
    private static final NamespacedKey MATCH_POINTS = new NamespacedKey("event-server-core", "desert_match_points");
    final String title;
    final int price;
    final DesertRank rank;
    final Material icon;
    final Material[] gear;
    final Object[] supplies;

    DesertKit(String title, int price, Material icon, Material[] gear, Object... supplies) {
        this(title, price, DesertRank.PLAYER, icon, gear, supplies);
    }

    DesertKit(String title, DesertRank rank, Material icon) {
        this(title, rank.price, rank, icon, gear(), new Object[0]);
    }

    DesertKit(String title, int price, DesertRank rank, Material icon, Material[] gear, Object[] supplies) {
        this.title = title;
        this.price = price;
        this.rank = rank;
        this.icon = icon;
        this.gear = gear;
        this.supplies = supplies;
    }

    boolean available(Player player) {
        return rank == DesertRank.PLAYER
            ? player.getPersistentDataContainer().getOrDefault(OWNED, PersistentDataType.STRING, "").contains("|" + name() + "|")
            : DesertRank.of(player).includes(rank);
    }

    boolean buy(Player player) {
        if (available(player)) return true;
        if (rank != DesertRank.PLAYER || matchPoints(player) < price) return false;
        var data = player.getPersistentDataContainer();
        data.set(OWNED, PersistentDataType.STRING, data.getOrDefault(OWNED, PersistentDataType.STRING, "") + "|" + name() + "|");
        addMatchPoints(player, -price);
        return true;
    }

    static int matchPoints(Player player) {
        return player.getPersistentDataContainer().getOrDefault(MATCH_POINTS, PersistentDataType.INTEGER, 0);
    }

    static void addMatchPoints(Player player, int points) {
        player.getPersistentDataContainer().set(MATCH_POINTS, PersistentDataType.INTEGER, matchPoints(player) + points);
    }

    static DesertKit selected(Player player) {
        DesertKit kit = readSelection(player, SELECTED);
        return kit != null && kit.rank == DesertRank.PLAYER ? kit : null;
    }

    static DesertKit cosmetic(Player player) {
        var data = player.getPersistentDataContainer();
        DesertKit kit = data.has(COSMETIC, PersistentDataType.STRING) ? readSelection(player, COSMETIC)
            : readSelection(player, SELECTED);
        return kit != null && kit.rank != DesertRank.PLAYER ? kit : null;
    }

    private static DesertKit readSelection(Player player, NamespacedKey key) {
        String value = player.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return Arrays.stream(values()).filter(kit -> kit.name().equals(value) && kit.available(player)).findFirst().orElse(null);
    }

    static void select(Player player, DesertKit kit, boolean cosmetic) {
        var data = player.getPersistentDataContainer();
        if (!cosmetic && !data.has(COSMETIC, PersistentDataType.STRING)) {
            DesertKit oldCosmetic = cosmetic(player);
            if (oldCosmetic != null) data.set(COSMETIC, PersistentDataType.STRING, oldCosmetic.name());
        }
        if (cosmetic) data.set(COSMETIC, PersistentDataType.STRING, kit == null ? "" : kit.name());
        else if (kit == null) data.remove(SELECTED);
        else data.set(SELECTED, PersistentDataType.STRING, kit.name());
        player.saveData();
    }

    void equip(Player player) {
        var inventory = player.getInventory();
        for (Material type : gear) {
            var item = new ItemStack(type);
            if (type.name().endsWith("_HELMET")) inventory.setHelmet(item);
            else if (type.name().endsWith("_CHESTPLATE")) inventory.setChestplate(item);
            else if (type.name().endsWith("_LEGGINGS")) inventory.setLeggings(item);
            else if (type.name().endsWith("_BOOTS")) inventory.setBoots(item);
            else inventory.addItem(item);
        }
        inventory.addItem(supplyItems().toArray(ItemStack[]::new));
    }

    List<ItemStack> contents() {
        var items = new java.util.ArrayList<ItemStack>();
        for (Material type : gear) items.add(new ItemStack(type));
        items.addAll(supplyItems());
        return items;
    }

    private List<ItemStack> supplyItems() {
        var items = new java.util.ArrayList<ItemStack>();
        for (Object supply : supplies) {
            if (supply instanceof ItemStack item) {
                for (int i = 0; i < item.getAmount(); i += item.getMaxStackSize()) {
                    var stack = item.clone();
                    stack.setAmount(Math.min(item.getMaxStackSize(), item.getAmount() - i));
                    items.add(stack);
                }
            } else if (supply instanceof Drink drink) for (int i = 0; i < drink.count; i++) items.add(drink.item());
        }
        return items;
    }

    private static Material[] gear(Material... materials) { return materials; }
    private static ItemStack stack(Material type, int amount) { return new ItemStack(type, amount); }
    private static Drink drink(String name, PotionEffectType effect, int seconds) {
        return new Drink(name, effect, seconds, 1);
    }
    private static Drink drinks(String name, PotionEffectType effect, int seconds) {
        return new Drink(name, effect, seconds, 2);
    }

    private record Drink(String name, PotionEffectType effect, int seconds, int count) {
        ItemStack item() {
            ItemStack item = new ItemStack(POTION);
            item.editMeta(PotionMeta.class, meta -> {
                meta.addCustomEffect(new PotionEffect(effect, seconds * 20, 0), true);
                meta.setColor(effect.getColor());
                meta.displayName(DesertMenu.text(name + " I · " + seconds + " с", DesertMenu.GOLD));
            });
            return item;
        }
    }
}
