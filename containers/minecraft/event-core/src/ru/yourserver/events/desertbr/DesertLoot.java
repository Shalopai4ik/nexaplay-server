package ru.yourserver.events.desertbr;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

final class DesertLoot {
    enum Tier {
        OUTSKIRTS("Припасы с окраины"),
        CARAVAN("Тайник каравана"),
        PYRAMID("Сокровища пирамиды");

        final String title;
        Tier(String title) { this.title = title; }

        static Tier at(double distance, org.bukkit.configuration.ConfigurationSection config) {
            double pyramid = config.getDouble("desert-br.loot.pyramid-radius", 35);
            double caravan = config.getDouble("desert-br.loot.caravan-radius", 105);
            return distance <= pyramid ? PYRAMID : distance <= caravan ? CARAVAN : OUTSKIRTS;
        }
    }

    private DesertLoot() {}

    static List<ItemStack> roll(Tier tier, RandomGenerator random, org.bukkit.configuration.ConfigurationSection config) {
        List<ItemStack> items = new ArrayList<>();
        switch (tier) {
            case OUTSKIRTS -> {
                items.add(new ItemStack(weightedWeapon(random, false)));
                items.add(new ItemStack(choose(random, Material.LEATHER_BOOTS, Material.LEATHER_HELMET,
                    Material.LEATHER_LEGGINGS, Material.LEATHER_CHESTPLATE)));
                items.add(new ItemStack(choose(random, Material.BREAD, Material.BAKED_POTATO, Material.APPLE), random.nextInt(4, 8)));
                if (random.nextInt(100) < 65) items.add(new ItemStack(Material.GOLD_INGOT, 2));
                if (random.nextBoolean()) items.add(drink(PotionType.WATER, null, 0));
                if (random.nextInt(100) < 38) items.add(trap(random));
            }
            case CARAVAN -> {
                items.add(new ItemStack(weightedWeapon(random, true)));
                items.add(new ItemStack(choose(random, Material.CHAINMAIL_BOOTS, Material.CHAINMAIL_HELMET,
                    Material.CHAINMAIL_LEGGINGS, Material.CHAINMAIL_CHESTPLATE)));
                items.add(new ItemStack(choose(random, Material.COOKED_MUTTON, Material.BREAD, Material.COOKED_CHICKEN), random.nextInt(5, 9)));
                if (random.nextInt(100) < 35) {
                    items.add(new ItemStack(Material.BOW));
                    items.add(new ItemStack(Material.ARROW, random.nextInt(6, 11)));
                } else {
                    items.add(drink(PotionType.WATER, PotionEffectType.SPEED, 15));
                }
                items.add(switch (random.nextInt(10)) {
                    case 0, 1 -> DesertItems.Artifact.CAMEL.item();
                    case 2, 3 -> DesertItems.Artifact.DASH.item();
                    case 4, 5 -> DesertItems.Artifact.FILTER.item();
                    default -> trap(random);
                });
                if (random.nextInt(100) < 28) items.add(drink(PotionType.WATER, null, 0));
            }
            case PYRAMID -> {
                items.add(new ItemStack(choose(random, Material.IRON_SWORD, Material.IRON_AXE)));
                items.add(new ItemStack(choose(random, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS,
                    Material.IRON_HELMET, Material.SHIELD)));
                items.add(new ItemStack(Material.COOKED_BEEF, random.nextInt(6, 10)));
                items.add(artifact(random, config));
                if (random.nextBoolean()) {
                    items.add(new ItemStack(choose(random, Material.CROSSBOW, Material.BOW)));
                    items.add(new ItemStack(Material.ARROW, random.nextInt(8, 15)));
                } else {
                    items.add(random.nextBoolean() ? new ItemStack(Material.GOLDEN_APPLE)
                        : drink(PotionType.WATER, PotionEffectType.REGENERATION, 7));
                }
            }
        }
        return items;
    }

    private static Material choose(RandomGenerator random, Material... materials) {
        return materials[random.nextInt(materials.length)];
    }

    private static Material weightedWeapon(RandomGenerator random, boolean caravan) {
        int roll = random.nextInt(100);
        if (caravan) return roll < 65 ? Material.STONE_SWORD : roll < 90 ? Material.STONE_AXE : Material.IRON_SWORD;
        return roll < 60 ? Material.WOODEN_SWORD : roll < 90 ? Material.STONE_SWORD : Material.STONE_AXE;
    }

    private static ItemStack artifact(RandomGenerator random, org.bukkit.configuration.ConfigurationSection config) {
        var section = config.getConfigurationSection("desert-br.loot.artifact-weights");
        if (section == null) return DesertItems.Artifact.BEACON.item();
        int total = 0;
        for (DesertItems.Artifact artifact : DesertItems.Artifact.values())
            total += Math.max(0, section.getInt(artifact.name().toLowerCase(java.util.Locale.ROOT), 0));
        if (total <= 0) return DesertItems.Artifact.BEACON.item();
        int pick = random.nextInt(total);
        for (DesertItems.Artifact artifact : DesertItems.Artifact.values()) {
            pick -= Math.max(0, section.getInt(artifact.name().toLowerCase(java.util.Locale.ROOT), 0));
            if (pick < 0) return artifact.item();
        }
        return DesertItems.Artifact.BEACON.item();
    }

    private static ItemStack trap(RandomGenerator random) {
        return (random.nextBoolean() ? DesertFeatures.TrapType.WIRE : DesertFeatures.TrapType.POT).item();
    }

    private static ItemStack drink(PotionType base, PotionEffectType effect, int seconds) {
        ItemStack water = new ItemStack(Material.POTION);
        water.editMeta(PotionMeta.class, meta -> {
            meta.setBasePotionType(base);
            if (effect != null) {
                meta.addCustomEffect(new PotionEffect(effect, seconds * 20, 0), true);
                meta.setColor(effect.getColor());
                meta.displayName(DesertMenu.text(effect == PotionEffectType.SPEED ? "Глоток ветра · 15 с"
                    : "Эликсир восстановления · 7 с", DesertMenu.GOLD));
            }
        });
        return water;
    }
}
