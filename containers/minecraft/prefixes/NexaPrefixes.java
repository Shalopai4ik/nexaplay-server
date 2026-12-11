package ru.nexaplay.prefixes;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import me.neznamy.tab.api.TabAPI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class NexaPrefixes extends JavaPlugin implements Listener, PrefixProvider {
    private static final int PAGE_SIZE = 45;
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern RESERVED = Pattern.compile(
        "админ|модератор|владелец|разработчик|admin|staff|moderator|owner|developer|(^| )vip( |$)|(^| )mvp( |$)|(^| )legend( |$)");
    private static final Map<String, String> ICONS = Map.of(
        ":star:", "★", ":snow:", "❄", ":heart:", "♥", ":moon:", "☾", ":sun:", "☀", ":bolt:", "⚡");
    private final Map<String, Style> templates = new LinkedHashMap<>();
    private final Map<UUID, Style> active = new ConcurrentHashMap<>();
    private YamlConfiguration choices;
    private File file;

    private record Style(String text, int from, int to, Material icon, String template) {
        private int[] glyphs() { return ("[" + text + "]").codePoints().toArray(); }

        private int color(int index, int count) {
            double ratio = index / (double) (count - 1);
            int rgb = 0;
            for (int shift = 0; shift <= 16; shift += 8) {
                int start = (from >> shift) & 255;
                int end = (to >> shift) & 255;
                rgb |= ((int) Math.round(start + (end - start) * ratio)) << shift;
            }
            return rgb;
        }

        Component component() {
            int[] chars = glyphs();
            var line = Component.text();
            for (int i = 0; i < chars.length; i++) {
                line.append(Component.text(Character.toString(chars[i]), TextColor.color(color(i, chars.length))));
            }
            return line.build();
        }

        String tab() {
            int[] chars = glyphs();
            var line = new StringBuilder();
            for (int i = 0; i < chars.length; i++) {
                line.append(String.format(Locale.ROOT, "&#%06X", color(i, chars.length))).appendCodePoint(chars[i]);
            }
            return line.append("&r ").toString();
        }
    }

    @Override public void onEnable() {
        saveResourceIfMissing("catalog.yml");
        var catalog = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "catalog.yml"));
        for (String category : catalog.getKeys(false)) {
            List<String> style = catalog.getStringList(category + ".style");
            if (style.size() != 4) throw new IllegalArgumentException("Invalid prefix style " + category);
            int from = parseHex(style.get(1));
            int to = parseHex(style.get(2));
            Material icon = Material.valueOf(style.get(3));
            int index = 0;
            for (String name : catalog.getStringList(category + ".names")) {
                String id = category + "-" + String.format(Locale.ROOT, "%02d", ++index);
                templates.put(id, new Style(style.getFirst() + " " + name, from, to, icon, id));
            }
        }
        if (templates.isEmpty()) throw new IllegalStateException("Prefix catalog is empty");
        file = new File(getDataFolder(), "players.yml");
        choices = YamlConfiguration.loadConfiguration(file);
        for (String id : choices.getKeys(false)) {
            try {
                String template = choices.getString(id + ".template");
                Style style = template == null ? custom(choices.getString(id + ".text", ""),
                    choices.getString(id + ".from", ""), choices.getString(id + ".to", "")) : templates.get(template);
                if (style != null) active.put(UUID.fromString(id), style);
            } catch (IllegalArgumentException error) {
                getLogger().warning("Invalid saved prefix for " + id);
            }
        }
        getCommand("prefix").setExecutor((sender, command, label, args) -> command(sender, args));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(PrefixProvider.class, this, this, ServicePriority.Normal);
        TabAPI.getInstance().getPlaceholderManager().registerPlayerPlaceholder("%nexaprefix%", 500, player -> {
            Style style = active.get(player.getUniqueId());
            return style == null ? "" : style.tab();
        });
        getLogger().info("Prefix catalog ready: " + templates.size() + " templates; TAB and nametags connected");
    }

    @Override public Component prefix(UUID player) {
        Style style = active.get(player);
        return style == null ? Component.empty() : style.component().append(Component.space());
    }

    private void saveResourceIfMissing(String name) {
        if (!new File(getDataFolder(), name).exists()) saveResource(name, false);
    }

    private boolean command(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || !player.hasPermission("nexaprefixes.use")) return true;
        if (args.length == 0 || args[0].equalsIgnoreCase("list")) {
            menu(player, 0);
        } else if (args[0].equalsIgnoreCase("reset")) {
            select(player, null);
        } else if (args[0].equalsIgnoreCase("set") && args.length == 2) {
            Style style = templates.get(args[1].toLowerCase(Locale.ROOT));
            if (style == null) player.sendMessage(Component.text("Такого шаблона нет. Открой /prefix.", NamedTextColor.RED));
            else select(player, style);
        } else if (args[0].equalsIgnoreCase("custom") && args.length >= 4 && player.hasPermission("nexaprefixes.custom")) {
            try {
                select(player, custom(String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)), args[1], args[2]));
            } catch (IllegalArgumentException error) {
                player.sendMessage(Component.text(error.getMessage(), NamedTextColor.RED));
            }
        } else {
            player.sendMessage(Component.text("/prefix · /prefix reset · /prefix custom #62DFFF #FF8AD7 :star: Мой стиль"));
        }
        return true;
    }

    private static int parseHex(String color) {
        if (!HEX.matcher(color).matches()) throw new IllegalArgumentException("Цвет нужен в формате #RRGGBB.");
        return Integer.parseInt(color.substring(1), 16);
    }

    private static Style custom(String input, String from, String to) {
        String text = input.strip().replaceAll(" +", " ");
        for (var icon : ICONS.entrySet()) text = text.replace(icon.getKey(), icon.getValue());
        if (text.isEmpty() || text.codePointCount(0, text.length()) > 20 || !text.codePoints().allMatch(cp ->
                Character.isAlphabetic(cp) || Character.isDigit(cp) || Character.getType(cp) == Character.OTHER_SYMBOL
                    || cp == ' ' || cp == '-' || cp == '_' || cp == '·')
                || RESERVED.matcher(text.toLowerCase(Locale.ROOT)).find()) {
            throw new IllegalArgumentException("До 20 символов: буквы, цифры, пробелы и эмодзи. Названия служебных рангов зарезервированы.");
        }
        return new Style(text, parseHex(from), parseHex(to), Material.NAME_TAG, null);
    }

    private void select(Player player, Style style) {
        UUID id = player.getUniqueId();
        String key = id.toString();
        Object previous = choices.get(key);
        var backup = previous instanceof org.bukkit.configuration.ConfigurationSection section ? section.getValues(false) : null;
        choices.set(key, null);
        if (style != null) {
            if (style.template() != null) choices.set(key + ".template", style.template());
            else {
                choices.set(key + ".text", style.text());
                choices.set(key + ".from", String.format(Locale.ROOT, "#%06X", style.from()));
                choices.set(key + ".to", String.format(Locale.ROOT, "#%06X", style.to()));
            }
        }
        try {
            File pending = new File(getDataFolder(), "players.yml.pending");
            choices.save(pending);
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            choices.set(key, null);
            if (backup != null) choices.createSection(key, backup);
            getLogger().warning("Could not save prefix for " + id + ": " + error.getMessage());
            player.sendMessage(Component.text("Не удалось сохранить префикс.", NamedTextColor.RED));
            return;
        }
        if (style == null) active.remove(id);
        else active.put(id, style);
        player.sendMessage(style == null ? Component.text("Префикс снят.", NamedTextColor.YELLOW)
            : Component.text("Префикс выбран: ").append(style.component()));
    }

    private void menu(Player player, int page) {
        List<Style> catalog = new ArrayList<>(templates.values());
        int pages = (catalog.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        var view = new Page(page, pages, catalog.subList(page * PAGE_SIZE, Math.min(catalog.size(), (page + 1) * PAGE_SIZE)));
        view.inventory = Bukkit.createInventory(view, 54, Component.text("Префиксы " + (page + 1) + "/" + pages));
        for (int i = 0; i < view.styles.size(); i++) {
            Style style = view.styles.get(i);
            view.inventory.setItem(i, button(style.icon(), style.component(), "Нажми, чтобы выбрать · " + style.template()));
        }
        if (page > 0) view.inventory.setItem(45, button(Material.ARROW, Component.text("Назад"), ""));
        Style selected = active.get(player.getUniqueId());
        view.inventory.setItem(48, button(Material.BARRIER, Component.text("Снять префикс"), ""));
        view.inventory.setItem(49, button(Material.NAME_TAG, selected == null ? Component.text("Свой префикс") : selected.component(),
            "/prefix custom #62DFFF #FF8AD7 :star: Мой стиль"));
        if (page + 1 < pages) view.inventory.setItem(53, button(Material.ARROW, Component.text("Далее"), ""));
        player.openInventory(view.inventory);
    }

    private static ItemStack button(Material material, Component name, String hint) {
        var item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(name);
            if (!hint.isEmpty()) meta.lore(List.of(Component.text(hint, NamedTextColor.GRAY)));
        });
        return item;
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Page view)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !player.hasPermission("nexaprefixes.use")) return;
        int slot = event.getRawSlot();
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.getOpenInventory().getTopInventory() != view.inventory) return;
            if (slot >= 0 && slot < view.styles.size()) {
                select(player, view.styles.get(slot));
                menu(player, view.page);
            } else if (slot == 45 && view.page > 0) menu(player, view.page - 1);
            else if (slot == 53 && view.page + 1 < view.pages) menu(player, view.page + 1);
            else if (slot == 48) { select(player, null); menu(player, view.page); }
            else if (slot == 49) {
                player.closeInventory();
                player.sendMessage(Component.text("/prefix custom #62DFFF #FF8AD7 :star: Мой стиль")
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/prefix custom #62DFFF #FF8AD7 :star: ")));
            }
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Page) event.setCancelled(true);
    }

    private static final class Page implements InventoryHolder {
        final int page, pages;
        final List<Style> styles;
        Inventory inventory;

        Page(int page, int pages, List<Style> styles) {
            this.page = page;
            this.pages = pages;
            this.styles = styles;
        }

        @Override public Inventory getInventory() { return inventory; }
    }
}
