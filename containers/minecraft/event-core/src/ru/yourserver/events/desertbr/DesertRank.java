package ru.yourserver.events.desertbr;

import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import ru.yourserver.events.Util;

public enum DesertRank {
    PLAYER(0, 0xF0E4CC, Material.SAND, Particle.CLOUD, 100, 1, ""),
    SHARD(49, 0xF2DCAD, Material.AMETHYST_SHARD, Particle.WAX_ON, 100, 1,
        "Песчаный след и набор «Повелитель миражей»"),
    SPARK(99, 0xF9AE61, Material.BLAZE_POWDER, Particle.ELECTRIC_SPARK, 100, 1,
        "Приоритетный вход и мягче антиспам"),
    GLOW(149, 0xFFE674, Material.GLOWSTONE_DUST, Particle.GLOW, 100, 1,
        "Ауры и косметика режимов"),
    PULSE(249, 0xFF898F, Material.REDSTONE, Particle.SMALL_FLAME, 100, 1,
        "Полёт в лобби и цвета частиц артефактов"),
    SURGE(349, 0x56DED7, Material.PRISMARINE_CRYSTALS, Particle.WAX_OFF, 100, 1,
        "Расширенные эмоции и цвет подсказок"),
    VORTEX(499, 0xAC9CFF, Material.WIND_CHARGE, Particle.PORTAL, 100, 1,
        "Питомцы, гаджеты, эффекты боя"),
    PRISM(649, 0xFFA7DE, Material.ECHO_SHARD, Particle.END_ROD, 100, 1,
        "Градиент ника и следы снарядов"),
    ECLIPSE(799, 0xF19674, Material.OBSIDIAN, Particle.REVERSE_PORTAL, 100, 2,
        "Редкая косметика, голос ×2 и доступ к тестам"),
    ZENITH(990, 0x88D9FD, Material.HEART_OF_THE_SEA, Particle.FIREWORK, 100, 2,
        "Больше питомцев, эффекты старта"),
    AETHER(1290, 0x90EEC4, Material.END_CRYSTAL, Particle.SOUL, 100, 3,
        "Настраиваемые эффекты, профиль и голос ×3"),
    NEXUS(1690, 0xFFCE55, Material.NETHER_STAR, Particle.TOTEM_OF_UNDYING, 100, 3,
        "Все эффекты старта, эффект победы и Зал славы");

    private static final DesertRank[] LEVELS = values();
    private static final NamespacedKey ACCENT = new NamespacedKey("event-server-core", "desert_accent");
    private static final int[] ACCENTS = {0xE0A559, 0xDB7156, 0x5ACDC3, 0xBC9DF2};
    public static final List<String> ACCENT_NAMES = List.of("Песок", "Терракота", "Бирюза", "Аметист");
    public final int price;
    public final TextColor color;
    public final Material icon;
    public final Particle particle;
    public final int percent;
    public final int votes;
    public final String benefit;

    DesertRank(int price, int color, Material icon, Particle particle, int percent, int votes, String benefit) {
        this.price = price;
        this.color = TextColor.color(color);
        this.icon = icon;
        this.particle = particle;
        this.percent = percent;
        this.votes = votes;
        this.benefit = benefit;
    }

    public String permission() {
        return "nexaplay.rank." + name().toLowerCase(Locale.ROOT);
    }

    public boolean includes(DesertRank minimum) {
        return ordinal() >= minimum.ordinal();
    }

    public static DesertRank of(Player player) {
        for (int i = LEVELS.length - 1; i > 0; i--) {
            if (player.hasPermission(LEVELS[i].permission())) return LEVELS[i];
        }
        return PLAYER;
    }

    public Component nickname(String name) {
        return includes(PRISM) ? Util.text("<gradient:#ffa7de:#ffce55>" + Util.MM.escapeTags(name) + "</gradient>")
            : Component.text(name, color);
    }

    public static int accentIndex(Player player) {
        return Math.clamp(player.getPersistentDataContainer().getOrDefault(ACCENT, PersistentDataType.INTEGER, 0),
            0, ACCENTS.length - 1);
    }

    public static void accent(Player player, int accent) {
        if (of(player).includes(PULSE) && accent >= 0 && accent < ACCENTS.length)
            player.getPersistentDataContainer().set(ACCENT, PersistentDataType.INTEGER, accent);
    }

    public static TextColor accentColor(Player player) {
        return TextColor.color(of(player).includes(SURGE) ? ACCENTS[accentIndex(player)] : ACCENTS[0]);
    }

    public static Particle.DustOptions sand(Player player) {
        return new Particle.DustOptions(Color.fromRGB(of(player).includes(PULSE) ? ACCENTS[accentIndex(player)] : ACCENTS[0]), 1.5f);
    }
}
