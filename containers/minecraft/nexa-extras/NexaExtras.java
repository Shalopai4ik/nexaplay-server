import fr.xephi.authme.api.v3.AuthMeApi;
import fr.xephi.authme.events.LoginEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.meta.SkullMeta;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.event.ClickEvent;
import net.skinsrestorer.api.SkinsRestorerProvider;
import net.skinsrestorer.api.property.SkinIdentifier;
import net.skinsrestorer.api.property.SkinType;
import net.skinsrestorer.api.property.SkinVariant;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.MatchWonEvent;
import ru.yourserver.events.bloodmoon.ShopAndTurrets;
import ru.yourserver.events.desertbr.DesertRank;
import ru.yourserver.events.desertbr.EventParties;
import ru.yourserver.events.game.Game;
import ru.yourserver.events.lobby.LobbyMenu;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public final class NexaExtras extends JavaPlugin implements Listener {
    private static final int[] RANK_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 21, 23, 25};
    private DesertLobby desertLobby;
    private NexaCases cases;
    private PlazaActivities plaza;
    private static final NamedTextColor AQUA = NamedTextColor.AQUA;
    private static final NamedTextColor GOLD = NamedTextColor.GOLD;
    private static final NamedTextColor GRAY = NamedTextColor.GRAY;
    private static final NamedTextColor RED = NamedTextColor.RED;
    private static final List<String> TEMPLATES = List.of("classic", "winter", "adventure", "desert");
    private final Set<UUID> announced = new HashSet<>();

    private final Map<UUID, Preview> previews = new HashMap<>();
    private record Preview(Gadget gadget, long until) {}
    private record HighFive(UUID requester, long expires) {}
    private final Map<UUID, HighFive> highFives = new HashMap<>();
    private final Map<UUID, Long> reactionCooldowns = new HashMap<>();

    private enum Reaction {
        WAVE(11, Material.PAPER, "Приветствие", Particle.NOTE, Perk.EVERYONE),
        CHEER(12, Material.FIREWORK_STAR, "Аплодисменты", Particle.FIREWORK, Perk.EVERYONE),
        HIGH_FIVE(13, Material.LEAD, "Дай пять", Particle.CRIT, Perk.EVERYONE),
        LOVE(14, Material.POPPY, "Благодарность", Particle.HEART, Perk.VIP),
        NOVA(15, Material.AMETHYST_SHARD, "Вспышка", Particle.END_ROD, Perk.MVP),
        CROWN(16, Material.NETHER_STAR, "Золотой салют", Particle.WAX_ON, Perk.LEGEND);
        final int slot;
        final Material icon;
        final String label;
        final Particle particle;
        final Perk perk;

        Reaction(int slot, Material icon, String label, Particle particle, Perk perk) {
            this.slot = slot;
            this.icon = icon;
            this.label = label;
            this.particle = particle;
            this.perk = perk;
        }
    }

    private enum Achievement {
        DESERT_FIRST("desert", 1, "Первый победитель пустыни", Material.SAND),
        BLOOD_FIRST("blood", 1, "Ядро пережило последнюю волну", Material.REDSTONE),
        DESERT_THREE("desert", 3, "Хозяин дюн", Material.GOLD_INGOT),
        BLOOD_THREE("blood", 3, "Страж ядра", Material.AMETHYST_SHARD);
        final String mode;
        final int target;
        final String label;
        final Material icon;
        Achievement(String mode, int target, String label, Material icon) {
            this.mode = mode;
            this.target = target;
            this.label = label;
            this.icon = icon;
        }
    }

    private org.bukkit.entity.TextDisplay supportSign;
    private org.bukkit.entity.Interaction supportButton;

    private enum Perk {
        EVERYONE("", "", AQUA), VIP("VIP", "nexaplay.perks.vip", NamedTextColor.GREEN),
        MVP("MVP", "nexaplay.perks.mvp", AQUA), LEGEND("LEGEND", "nexaplay.perks.legend", GOLD);
        int price() {
            return switch (this) { case VIP -> 149; case MVP -> 349; case LEGEND -> 599; default -> 0; };
        }
        Gadget showcase() {
            return switch (this) { case VIP -> Gadget.BELL_TRAIL; case MVP -> Gadget.AURORA; case LEGEND -> Gadget.POLAR_WREATH; default -> Gadget.SNOW; };
        }
        List<String> features() {
            return switch (this) {
                case VIP -> List.of("След «Искры курантов», медные искры и сердца", "Зелёная рамка и эмоция «Благодарность»", "4 сохранённых образа");
                case MVP -> List.of("Всё из VIP, северное сияние и портальный вихрь", "Бирюзовая рамка, эффект входа и эмоция «Вспышка»", "6 сохранённых образов");
                case LEGEND -> List.of("Всё из MVP, полярный венок, корона и салют", "Золотая рамка и эффект входа", "9 сохранённых образов");
                default -> List.of();
            };
        }
        final String label;
        final String permission;
        final NamedTextColor color;
        Perk(String label, String permission, NamedTextColor color) {
            this.label = label;
            this.permission = permission;
            this.color = color;
        }
        boolean unlocked(Player player) {
            if (permission.isEmpty() || player.hasPermission(permission)) return true;
            return DesertRank.of(player).includes(switch (this) {
                case VIP -> DesertRank.GLOW;
                case MVP -> DesertRank.SURGE;
                case LEGEND -> DesertRank.VORTEX;
                default -> DesertRank.PLAYER;
            });
        }
    }

    private enum Gadget {
        SNOW(10, Material.SNOWBALL, "Снежный след", Particle.SNOWFLAKE, Perk.EVERYONE, false),
        STARS(11, Material.AMETHYST_SHARD, "Звёздный след", Particle.END_ROD, Perk.EVERYONE, false),
        NOTES(12, Material.NOTE_BLOCK, "Музыкальный след", Particle.NOTE, Perk.EVERYONE, false),
        CONFETTI(13, Material.FIREWORK_STAR, "Конфетти", Particle.FIREWORK, Perk.EVERYONE, true),
        SPARKS(14, Material.COPPER_INGOT, "Медные искры", Particle.WAX_ON, Perk.VIP, false),
        AURORA(15, Material.PRISMARINE_CRYSTALS, "Северное сияние", Particle.GLOW, Perk.MVP, false),
        HALO(16, Material.NETHER_STAR, "Золотая корона", Particle.ELECTRIC_SPARK, Perk.LEGEND, false),
        BLOOM(20, Material.PINK_PETALS, "Лепестки", Particle.CHERRY_LEAVES, Perk.EVERYONE, true),
        PORTAL(22, Material.ENDER_EYE, "Портальный вихрь", Particle.PORTAL, Perk.MVP, true),
        HEART(24, Material.POPPY, "Сердца", Particle.HEART, Perk.VIP, true),
        SAND(19, Material.SAND, "Песчаный след", Particle.DUST, Perk.EVERYONE, false),
        RED_SPARKS(21, Material.REDSTONE, "Красные искры", Particle.DUST, Perk.EVERYONE, false),
        BELL_TRAIL(23, Material.BELL, "Искры курантов", Particle.DUST, Perk.VIP, false),
        POLAR_WREATH(25, Material.CLOCK, "Полярный венок", Particle.DUST, Perk.LEGEND, false);
        final int slot;
        final Material icon;
        final String label;
        final Particle particle;
        final Perk perk;
        final boolean burst;
        Gadget(int slot, Material icon, String label, Particle particle, Perk perk, boolean burst) {
            this.slot = slot;
            this.icon = icon;
            this.label = label;
            this.particle = particle;
            this.perk = perk;
            this.burst = burst;
        }
    }

    private enum Screen { MODES, CHIMES, GADGETS, PERKS, SUPPORT, ALBUM, PROFILE, PLAYER_CARD, WARDROBE, EMOTES, DESERT_STYLE }

    private static final class Menu implements InventoryHolder {
        final Screen screen;
        final Inventory inventory;
        final OfflinePlayer subject;
        Menu(Screen screen, String title, OfflinePlayer subject) {
            this.screen = screen;
            this.subject = subject;
            inventory = Bukkit.createInventory(this, (screen == Screen.PERKS || screen == Screen.SUPPORT) ? 45 : 36, Component.text(title, GOLD));
        }
        @Override public Inventory getInventory() { return inventory; }
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        desertLobby = new DesertLobby(this);
        cases = new NexaCases(this);
        plaza = new PlazaActivities(this);
        Bukkit.getPluginManager().registerEvents(plaza, this);
        getCommand("gifts").setExecutor((sender, command, label, args) ->
            !(sender instanceof Player player) || plaza.giftCommand(player, args));
        getCommand("parkour").setExecutor((sender, command, label, args) ->
            !(sender instanceof Player player) || plaza.parkourCommand(player, args));
        Bukkit.getScheduler().runTaskLater(this, plaza::install, 85);
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) RankGroups.setup(this);
        getCommand("dunes").setExecutor((sender, command, label, args) -> {
            if (!(sender instanceof Player player) || !authenticated(player)) return true;
            var desert = EventServerCore.get().games().desert();
            if (args.length == 1 && args[0].equalsIgnoreCase("watch")) desert.watchNext(player);
            else if (inLobby(player)) desert.openMenu(player, args.length > 0);
            return true;
        });
        getCommand("duneflight").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player) desertLobby.fly(player);
            return true;
        });
        getCommand("leaveevent").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player && authenticated(player)) {
                var games = EventServerCore.get().games();
                if (games.bloodMoon().players().contains(player)) games.bloodMoon().leave(player);
                else games.desert().leave(player);
            }
            return true;
        });
        getCommand("dunetests").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player && inLobby(player)) {
                if (DesertRank.of(player).includes(DesertRank.ECLIPSE)) {
                    String name = getConfig().getString("desert-test-world", "");
                    var world = name.isBlank() ? null : Bukkit.getWorld(name);
                    if (world == null) player.sendMessage(Component.text("Сейчас закрытых тестов нет.", GRAY));
                    else player.teleport(world.getSpawnLocation());
                } else player.sendMessage(Component.text("Ранний доступ открывается с ECLIPSE.", GOLD));
            }
            return true;
        });
        getCommand("greeting").setExecutor((sender, command, label, args) -> greeting(sender, args));
        getCommand("greeting").setTabCompleter((sender, command, label, args) ->
            args.length == 1 ? List.of("classic", "winter", "adventure", "desert", "custom", "reset").stream()
                .filter(option -> option.startsWith(args[0].toLowerCase(Locale.ROOT))).toList() : List.of());
        getCommand("gadgets").setExecutor((sender, command, label, args) -> openCommand(sender, Screen.GADGETS));
        getCommand("chimesmenu").setExecutor((sender, command, label, args) -> openCommand(sender, Screen.CHIMES));
        getCommand("perks").setExecutor((sender, command, label, args) -> openCommand(sender, Screen.PERKS));
        getCommand("achievements").setExecutor((sender, command, label, args) -> openCommand(sender, Screen.ALBUM));
        getCommand("profile").setExecutor((sender, command, label, args) -> profileCommand(sender, args));
        getCommand("wardrobe").setExecutor((sender, command, label, args) -> openCommand(sender, Screen.WARDROBE));
        getCommand("emotes").setExecutor((sender, command, label, args) -> socialCommand(sender, args));
        getCommand("news").setExecutor((sender, command, label, args) -> {
            if (sender instanceof Player player && authenticated(player)) news(player);
            return true;
        });
        Bukkit.getScheduler().runTaskLater(this, this::installSupportSign, 55);
        Bukkit.getScheduler().runTaskTimer(this, this::showEffects, 12, 12);
        Bukkit.getScheduler().runTaskTimer(this, this::refreshModeMenus, 40, 40);
    }

    @Override public void onDisable() {
        if (plaza != null) plaza.close();
        if (supportButton != null) supportButton.remove();
        if (supportSign != null) supportSign.remove();
        if (desertLobby != null) desertLobby.stop();
    }

    boolean authenticated(Player player) {
        return AuthMeApi.getInstance().isAuthenticated(player);
    }

    boolean inLobby(Player player) {
        return authenticated(player) && EventServerCore.get().lobby().isInLobby(player);
    }

    private String profile(OfflinePlayer player, String field) {
        return "players." + player.getUniqueId() + "." + field;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void join(PlayerJoinEvent event) {
        event.joinMessage(null);
    }

    @EventHandler
    public void login(LoginEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || !authenticated(player) || !announced.add(player.getUniqueId())) return;
            Component message = Component.text("✦ NexaPlay  ", AQUA).append(profileBadge(player)).append(greetingText(player));
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (authenticated(viewer)) viewer.sendMessage(message);
            }
            Perk entrance = profileStyle(player);
            if (entrance != Perk.EVERYONE && inLobby(player)) playEffect(player, entranceEffect(entrance));
            if (inLobby(player)) cases.arrival(player);
            player.showTitle(Title.title(Component.text("NexaPlay", AQUA), Component.text("Добро пожаловать, " + player.getName(), GOLD)));
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void quit(PlayerQuitEvent event) {
        previews.remove(event.getPlayer().getUniqueId());
        highFives.remove(event.getPlayer().getUniqueId());
        reactionCooldowns.remove(event.getPlayer().getUniqueId());
        if (!announced.remove(event.getPlayer().getUniqueId())) {
            event.quitMessage(null);
            return;
        }
        event.quitMessage(Component.text("✦ NexaPlay  ", AQUA)
            .append(Component.text(event.getPlayer().getName() + " вышел из игры", GRAY)));
    }

    private Component greetingText(Player player) {
        String template = getConfig().getString(profile(player, "greeting"), "classic");
        if (template.equals("custom")) {
            String custom = getConfig().getString(profile(player, "custom"), "");
            return Component.text(player.getName() + "  ", GOLD).append(Component.text(custom, NamedTextColor.WHITE));
        }
        String pattern = getConfig().getString("greetings." + template, "{player} заходит в игру");
        String[] parts = pattern.split("\\{player}", 2);
        if (parts.length == 1) return Component.text(player.getName() + "  ", GOLD).append(Component.text(pattern));
        return Component.text(parts[0]).append(Component.text(player.getName(), GOLD)).append(Component.text(parts[1]));
    }

    private boolean greeting(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || !authenticated(player)) return true;
        if (args.length == 0) {
            player.sendMessage(Component.text("Шаблоны: /greeting classic | winter | adventure | desert", AQUA));
            player.sendMessage(Component.text("Свой текст: /greeting custom <до 60 символов>. Сброс: /greeting reset", GRAY));
            return true;
        }
        String option = args[0].toLowerCase(Locale.ROOT);
        if (option.equals("custom")) {
            String body = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
            if (body.isEmpty() || body.codePointCount(0, body.length()) > 60
                || body.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) {
                player.sendMessage(Component.text("Напиши от 1 до 60 обычных символов.", RED));
                return true;
            }
            getConfig().set(profile(player, "custom"), body);
        } else if (option.equals("reset")) {
            option = "classic";
            getConfig().set(profile(player, "custom"), null);
        } else if (!TEMPLATES.contains(option) || args.length != 1) {
            player.sendMessage(Component.text("Выбери шаблон через /greeting.", RED));
            return true;
        }
        getConfig().set(profile(player, "greeting"), option);
        saveConfig();
        player.sendMessage(greetingText(player));
        return true;
    }

    private boolean openCommand(CommandSender sender, Screen screen) {
        if (sender instanceof Player player && authenticated(player)) {
            if (inLobby(player)) open(player, screen);
            else player.sendMessage(Component.text("Меню доступно в лобби.", GRAY));
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void replaceMenu(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof ShopAndTurrets.Menu) {
            Inventory inventory = event.getInventory();
            ItemStack frame = item(Material.RED_STAINED_GLASS_PANE, " ", GRAY);
            for (int slot : new int[]{0, 1, 2, 3, 5, 6, 7, 8, 9, 17, 18, 19, 20, 24, 25}) {
                if (slot < inventory.getSize() && inventory.getItem(slot) == null) inventory.setItem(slot, frame);
            }
            if (inventory.getItem(4) == null)
                inventory.setItem(4, item(Material.REDSTONE_LAMP, "Снабжение аванпоста", RED,
                    Component.text("Выбери снаряжение или турель для обороны ядра.", GRAY)));
            return;
        }
        Screen screen;
        if (holder instanceof LobbyMenu) screen = Screen.MODES;
        else if (holder != null && holder.getClass().getName().equals("NexaWinterLobby$GadgetMenu"))
            screen = Screen.GADGETS;
        else return;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline() && inLobby(player)) open(player, screen);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void lobbyCompass(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!inLobby(player) || event.getItem() == null || event.getItem().getType() != Material.COMPASS) return;
        event.setCancelled(true);
        if (!event.getAction().isRightClick() || event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND
                || !authenticated(player)) return;
        open(player, Screen.MODES);
    }

    private void open(Player player, Screen screen) {
        open(player, screen, player);
    }

    private void open(Player player, Screen screen, OfflinePlayer subject) {
        Menu menu = new Menu(screen, switch (screen) {
            case MODES -> "Караванная площадь · Режимы";
            case CHIMES -> "Бой курантов";
            case GADGETS -> "Мастерская · Гаджеты";
            case SUPPORT -> "NexaPlay ❄ Уровни поддержки";
            case PERKS -> "Караванная площадь · Статусы";
            case ALBUM -> "Летопись · Достижения";
            case PROFILE -> "Профиль · Оформление";
            case PLAYER_CARD -> "Караванная площадь · Профиль";
            case WARDROBE -> "Мастерская · Гардероб";
            case EMOTES -> "Караванная площадь · Эмоции";
            case DESERT_STYLE -> "Караванная площадь · Стиль";
        }, subject);
        Inventory inv = menu.inventory;
        decoration(inv, skin(screen));
        if (screen != Screen.PERKS && screen != Screen.SUPPORT) inv.setItem(35, item(Material.BARRIER, "Закрыть", RED));
        switch (screen) {
            case MODES -> modeItems(inv);
            case CHIMES -> chimesItems(inv);
            case GADGETS -> {
                for (Gadget gadget : Gadget.values()) {
                    boolean unlocked = canEquip(player, gadget);
                    inv.setItem(gadget.slot, item(gadget.icon, gadget.label, unlocked ? AQUA : GRAY,
                        Component.text(gadget.burst ? "Разовый эффект" : "Постоянный эффект в лобби", GRAY),
                                                Component.text(unlocked ? "ЛКМ · использовать" : requirement(gadget), unlocked ? AQUA : GOLD),
                        Component.text("ПКМ · примерить на 6 секунд", AQUA)));
                }
                inv.setItem(28, item(Material.BARRIER, "Выключить эффект", RED));
                inv.setItem(31, item(Material.COMPASS, "Выбор режима", AQUA));
                inv.setItem(33, chimesCard());
                inv.setItem(34, item(Material.NETHER_STAR, "Привилегии", GOLD));
            }
            case SUPPORT -> supportItems(inv, player);
            case PERKS -> rankItems(inv, player);
            case DESERT_STYLE -> styleItems(inv, player);
            case ALBUM -> {
                int slot = 10;
                for (Achievement achievement : Achievement.values()) {
                    int count = wins(player, achievement.mode);
                    inv.setItem(slot + 1, item(achievement.icon, achievement.label, count >= achievement.target ? GOLD : GRAY,
                        Component.text("Победы: " + count + " / " + achievement.target, AQUA),
                        Component.text(achievement.target == 1
                            ? "Награда: " + (achievement.mode.equals("desert") ? "песчаный след" : "красные искры")
                            : "Отметка в альбоме", GRAY)));
                    slot += 2;
                }
                inv.setItem(31, item(Material.COMPASS, "Выбор режима", AQUA));
            }
            case PROFILE -> {
                Perk active = profileStyle(player);
                inv.setItem(4, item(Material.PLAYER_HEAD, player.getName(), active.color, profileBadge(player)));
                inv.setItem(11, rankItem(player, Perk.VIP, Material.EMERALD, "Зелёная рамка", "Сердца при входе"));
                inv.setItem(13, rankItem(player, Perk.MVP, Material.DIAMOND, "Бирюзовая рамка", "Портальный вихрь при входе"));
                inv.setItem(15, rankItem(player, Perk.LEGEND, Material.NETHER_STAR, "Золотая рамка", "Золотая корона при входе"));
                inv.setItem(28, item(Material.BARRIER, "Обычное оформление", GRAY));
                inv.setItem(31, item(Material.NETHER_STAR, "Привилегии", GOLD));
            }
            case PLAYER_CARD -> playerCard(inv, player, subject);
            case WARDROBE -> wardrobeItems(inv, player);
            case EMOTES -> {
                if (inLobby(player)) inv.setItem(28, item(Material.COMPASS, "К режимам", AQUA));
                for (Reaction reaction : Reaction.values()) {
                    inv.setItem(reaction.slot, item(reaction.icon, reaction.label, reaction.perk.unlocked(player) ? AQUA : GRAY,
                        Component.text(!reaction.perk.unlocked(player) ? "Доступно с " + reaction.perk.label :
                            reaction == Reaction.HIGH_FIVE ? "Пригласить ближайшего игрока" : "Показать рядом с собой", GRAY)));
                }
            }
        }
        player.openInventory(inv);

    }

    private Material skin(Screen screen) {
        return switch (screen) {
            case MODES, DESERT_STYLE -> Material.BROWN_STAINED_GLASS_PANE;
            case CHIMES, GADGETS -> Material.CYAN_STAINED_GLASS_PANE;
            case PERKS, SUPPORT, PROFILE, PLAYER_CARD -> Material.PURPLE_STAINED_GLASS_PANE;
            case ALBUM -> Material.ORANGE_STAINED_GLASS_PANE;
            case WARDROBE, EMOTES -> Material.LIGHT_BLUE_STAINED_GLASS_PANE;
        };
    }

    private void decoration(Inventory inv, Material material) {
        ItemStack pane = item(material, " ", GRAY);
        for (int slot : new int[]{0,1,2,3,4,5,6,7,8,9,17,18,26,27,29,30,32,33,35})
            inv.setItem(slot, pane);
    }

    private ItemStack rankItem(Player player, Perk rank, Material icon, String lower, String feature) {
        return item(icon, rank.label, rank.color, Component.text(lower, GRAY), Component.text(feature, GRAY),
            Component.text(rank.unlocked(player) ? "Активен" : "Не активирован", rank.unlocked(player) ? AQUA : GRAY));
    }

    private void supportItems(Inventory inv, Player player) {
        inv.setItem(4, item(Material.BELL, "Поддержка NexaPlay", GOLD,
            Component.text("Разовая оплата · уровень навсегда", AQUA),
            Component.text("Косметика лобби, эмоции и профиль", GRAY)));
        for (Perk perk : List.of(Perk.VIP, Perk.MVP, Perk.LEGEND)) {
            List<Component> lore = new java.util.ArrayList<>();
            lore.add(Component.text(perk.price() + " ₽ · навсегда", GOLD));
            for (String feature : perk.features()) lore.add(Component.text(feature, GRAY));
            lore.add(Component.text(perk.unlocked(player) ? "ЛКМ · включить  •  ПКМ · примерить"
                : "Нажми, чтобы примерить эффект", AQUA));
            inv.setItem(9 + perk.ordinal() * 2, item(perk.showcase().icon, perk.label, perk.color,
                lore.toArray(Component[]::new)));
        }
        inv.setItem(31, item(Material.WRITTEN_BOOK, "Как оформить поддержку", GOLD,
            Component.text(storeLink().isEmpty() ? "Обратись к администрации NexaPlay" : "Открыть магазин NexaPlay", GRAY)));
        inv.setItem(36, item(Material.ARROW, "К режимам", GRAY));
        inv.setItem(40, item(Material.SANDSTONE, "Статусы пустыни", GOLD,
            Component.text("Открыть действующие уровни SHARD–NEXUS", GRAY)));
        inv.setItem(44, item(Material.BARRIER, "Закрыть", RED));
    }

    private void installSupportSign() {
        var world = Bukkit.getWorld("world_lobby");
        if (world == null) return;
        Location spawn = EventServerCore.get().lobby().spawn();
        Location kiosk = null;
        for (int[] offset : new int[][]{{7, 5}, {-7, 5}, {7, -5}, {-7, -5}, {5, 3}}) {
            Location candidate = spawn.clone().add(offset[0], 0, offset[1]);
            for (int dy : new int[]{0, 1, -1, 2, -2}) {
                Location at = candidate.clone().add(0, dy, 0).toCenterLocation().subtract(0, .5, 0);
                if (at.getBlock().isPassable() && at.clone().add(0, 2, 0).getBlock().isPassable()
                        && at.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) {
                    kiosk = at;
                    break;
                }
            }
            if (kiosk != null) break;
        }
        if (kiosk == null) {
            getLogger().warning("NexaPlay support hologram has no clear lobby site");
            return;
        }
        var ice = TextColor.color(0x8CF5DD);
        var muted = TextColor.color(0xA9D7EA);
        Component panel = Component.text("❄  ПРИВИЛЕГИИ NEXAPLAY  ❄", ice).decorate(TextDecoration.BOLD)
            .append(Component.newline()).append(Component.text("━━━━━━━━━━━━━━━━━━━━━━", TextColor.color(0x51869E)));
        DesertRank[] ranks = DesertRank.values();
        for (int i = 1; i < ranks.length; i += 2) {
            panel = panel.append(Component.newline()).append(rankPrice(ranks[i]));
            if (i + 1 < ranks.length) panel = panel.append(Component.text("    │    ", muted)).append(rankPrice(ranks[i+1]));
        }
        panel = panel.append(Component.newline()).append(Component.newline());
        for (Perk perk : List.of(Perk.VIP, Perk.MVP, Perk.LEGEND)) {
            if (perk != Perk.VIP) panel = panel.append(Component.text("  ·  ", muted));
            panel = panel.append(Component.text(perk.label, perk.color))
                .append(Component.text(" " + perk.price() + " ₽", NamedTextColor.WHITE));
        }
        panel = panel.append(Component.newline()).append(Component.text("ПКМ · открыть каталог  /perks", ice));
        Component text = panel;
        supportSign = world.spawn(kiosk.clone().add(0, 2.15, 0), org.bukkit.entity.TextDisplay.class, sign -> {
            sign.text(text);
            sign.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
            sign.setShadowed(true);
            sign.setBackgroundColor(org.bukkit.Color.fromARGB(204, 16, 29, 47));
            sign.setLineWidth(320);
            sign.setViewRange(.75f);
            sign.setPersistent(false);
        });
        supportButton = world.spawn(kiosk.clone().add(0, 1.25, 0), org.bukkit.entity.Interaction.class, button -> {
            button.setInteractionWidth(3.1f);
            button.setInteractionHeight(2.6f);
            button.setResponsive(true);
            button.setPersistent(false);
        });
        getLogger().info("NexaPlay support hologram ready at " + kiosk.getBlockX() + ", "
            + kiosk.getBlockY() + ", " + kiosk.getBlockZ());
    }

    private Component rankPrice(DesertRank rank) {
        return Component.text(rank.name(), rank.color).append(Component.text(" " + rank.price + " ₽", NamedTextColor.WHITE));
    }

    @EventHandler
    public void supportSignClick(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (supportButton == null || !supportButton.equals(event.getRightClicked())) return;
        event.setCancelled(true);
        if (event.getHand() == org.bukkit.inventory.EquipmentSlot.HAND && inLobby(event.getPlayer())) {
            open(event.getPlayer(), Screen.PERKS);
        }
    }

    private void rankItems(Inventory inv, Player player) {
        inv.setItem(4, item(Material.BELL, "VIP, MVP ? LEGEND", GOLD));
        DesertRank active = DesertRank.of(player);
        for (int i = 0; i < RANK_SLOTS.length; i++) {
            DesertRank rank = DesertRank.values()[i + 1];
            inv.setItem(RANK_SLOTS[i], item(rank.icon, rank.name(), rank.color,
                Component.text(rank.price + " ₽ навсегда", GOLD), Component.text(rank.benefit, GRAY),
                Component.text(active.includes(rank) ? "Доступен · ЛКМ для примерки" : "ЛКМ · примерить эффект", AQUA)));
        }
        inv.setItem(31, item(Material.WRITTEN_BOOK, "Как получить статус", GOLD,
            Component.text(storeLink().isEmpty() ? "Свяжись с администрацией NexaPlay" : "Открыть магазин NexaPlay", GRAY)));
        inv.setItem(36, item(Material.ARROW, "К уровням поддержки", GRAY));
        inv.setItem(38, item(Material.FIREWORK_STAR, "Цвета, эффекты и питомцы", GOLD));
        inv.setItem(40, item(Material.GOLDEN_SWORD, "Стартовые наборы", GOLD));
        inv.setItem(42, item(Material.PLAYER_HEAD, "Рамка профиля", GOLD));
        inv.setItem(44, item(Material.BARRIER, "Закрыть", RED));
    }

    private void styleItems(Inventory inv, Player player) {
        DesertRank rank = DesertRank.of(player);
        Material[] colors = {Material.SAND, Material.TERRACOTTA, Material.PRISMARINE, Material.AMETHYST_SHARD};
        for (int i = 0; i < colors.length; i++) {
            inv.setItem(10 + i, item(colors[i], DesertRank.ACCENT_NAMES.get(i), GOLD,
                Component.text(!rank.includes(DesertRank.PULSE) ? "Открывается с PULSE"
                    : DesertRank.accentIndex(player) == i ? "Выбранный цвет" : "Выбрать цвет частиц", GRAY)));
        }
        inv.setItem(15, item(Material.FEATHER, "Полёт в лобби", GOLD, Component.text("PULSE · /fly", GRAY)));
        inv.setItem(16, item(Material.BLAZE_POWDER, "Аура привилегии", GOLD,
            Component.text(rank.includes(DesertRank.SHARD) ? desertLobby.effectEnabled(player) ? "Включена" : "Выключена"
                : "Открывается с SHARD", GRAY)));
        inv.setItem(20, item(Material.ALLAY_SPAWN_EGG, "Тихоня", GOLD, Component.text("VORTEX · показать или убрать", GRAY)));
        inv.setItem(22, item(Material.CAT_SPAWN_EGG, "Кошка каравана", GOLD, Component.text("ZENITH · показать или убрать", GRAY)));
        inv.setItem(24, item(Material.FOX_SPAWN_EGG, "Пустынный лис", GOLD, Component.text("ZENITH · показать или убрать", GRAY)));
        inv.setItem(28, item(Material.ARROW, "К привилегиям", GRAY));
        inv.setItem(31, item(Material.NOTE_BLOCK, "Эмоции", GOLD));
        inv.setItem(34, item(Material.COMPASS, "Закрытые тесты", GOLD, Component.text("Доступ с ECLIPSE", GRAY)));
    }

    private void chooseDesertStyle(Player player, int slot) {
        if (slot >= 10 && slot <= 13 && DesertRank.of(player).includes(DesertRank.PULSE)) {
            DesertRank.accent(player, slot - 10);
            player.saveData();
            open(player, Screen.DESERT_STYLE);
        }
        if (slot == 15) desertLobby.fly(player);
        if (slot == 16) {
            desertLobby.toggleEffect(player);
            open(player, Screen.DESERT_STYLE);
        }
        var pet = switch (slot) {
            case 20 -> org.bukkit.entity.EntityType.ALLAY;
            case 22 -> org.bukkit.entity.EntityType.CAT;
            case 24 -> org.bukkit.entity.EntityType.FOX;
            default -> null;
        };
        if (pet != null) {
            if (desertLobby.pet(player, pet)) player.closeInventory();
            else player.sendMessage(Component.text("Тихоня доступен с VORTEX, кошка и лис с ZENITH.", GOLD));
        }
        if (slot == 28) open(player, Screen.PERKS);
        if (slot == 31) open(player, Screen.EMOTES);
        if (slot == 34) player.performCommand("dunetests");
    }

    private void modeItems(Inventory inv) {
        var games = EventServerCore.get().games();
        inv.setItem(10, item(Material.SANDSTONE_WALL, "Голос за пустыню", GOLD,
            Component.text("Голосов · " + desertLobby.score(true), GRAY)));
        inv.setItem(11, item(Material.GOLDEN_SWORD, "Королевская битва", GOLD,
            games.desert().status(), Component.text("Матч на выживание · 2–12 игроков", GRAY),
            Component.text("Буря, добыча и стартовые наборы", GRAY)));
        inv.setItem(15, modeItem(Material.RED_NETHER_BRICKS, "Кровавая луна", RED, games.bloodMoon(), games.bloodMoon().players().size(),
            "PvE · оборона ядра вместе с командой", "Отражайте волны и держите подходы",
            "Зарабатывайте монеты за мобов и ставьте турели", "Победа, если ядро переживёт последнюю волну"));
        inv.setItem(16, item(Material.REDSTONE_LAMP, "Голос за Кровавую луну", RED,
            Component.text("Голосов · " + desertLobby.score(false), GRAY)));
        inv.setItem(19, item(Material.GOLD_INGOT, "Наборы пустыни", GOLD));
        inv.setItem(32, item(Material.BELL, "Режим по голосам", GOLD));
        inv.setItem(13, chimesCard());
        inv.setItem(25, item(Material.CLOCK, "Онлайн NexaPlay", AQUA,
            Component.text(Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers(), GRAY)));
        inv.setItem(22, item(Material.PLAYER_HEAD, "Мой профиль", AQUA));
        inv.setItem(20, item(Material.LEATHER_CHESTPLATE, "Гардероб", AQUA));
        inv.setItem(24, item(Material.NOTE_BLOCK, "Реакции и эмоции", AQUA));
        inv.setItem(21, item(Material.LEAD, "Пати", AQUA));
        inv.setItem(23, item(Material.ENDER_CHEST, "Кейсы", GOLD));
        inv.setItem(28, item(Material.FIREWORK_STAR, "Гаджеты", AQUA));
        inv.setItem(29, item(Material.CHEST, "15 подарков площади", GOLD,
            Component.text("Проверь личный прогресс поиска", GRAY)));
        inv.setItem(30, item(Material.WRITTEN_BOOK, "Газета NexaPlay", GOLD));
        inv.setItem(31, item(Material.WRITABLE_BOOK, "Альбом достижений", GOLD));
        inv.setItem(34, item(Material.NETHER_STAR, "Привилегии", GOLD));
        inv.setItem(33, item(Material.PACKED_ICE, "Ледяной паркур", AQUA,
            Component.text("Начать забег на время", GRAY)));
    }

    private ItemStack chimesCard() {
        return item(Material.BELL, "Бой курантов", AQUA,
            Component.text("Выживание на ледяной площади · от 2 игроков", GRAY),
            Component.text("12 ударов. Каждый меняет правила боя.", GRAY),
            Component.text("ЛКМ · открыть меню режима", GOLD));
    }

    private void chimesItems(Inventory inv) {
        inv.setItem(4, item(Material.BELL, "12 ударов курантов", GOLD,
            Component.text("Последний оставшийся игрок выигрывает раунд.", GRAY),
            Component.text("Следи за предупреждениями, укрывайся от ветра", GRAY),
            Component.text("и уходи со льда, пока он не треснул.", GRAY)));
        inv.setItem(11, item(Material.LIME_DYE, "Встать в очередь", NamedTextColor.GREEN,
            Component.text("Матч запустится, когда соберутся игроки.", GRAY)));
        inv.setItem(13, item(Material.CLOCK, "Статус матча", AQUA,
            Component.text("Показывает состояние и число игроков в чате.", GRAY)));
        inv.setItem(15, item(Material.RED_DYE, "Выйти из очереди", RED));
        inv.setItem(22, item(Material.SNOWBALL, "Что происходит на арене", AQUA,
            Component.text("Замри, меняйся местами, уворачивайся от сосулек.", GRAY),
            Component.text("Снежки и хлопушки помогают сбросить соперников.", GRAY),
            Component.text("На 12-м ударе круг быстро сужается.", GRAY)));
        inv.setItem(27, item(Material.ARROW, "К выбору режима", GRAY));
    }

    private ItemStack modeItem(Material icon, String label, NamedTextColor color, Game game, int population,
                               String format, String objective, String tactic, String finish) {
        return item(icon, label, color, Component.text(format, color), Component.text(objective, GRAY),
            Component.text(tactic, GRAY), Component.text(finish, GRAY), Component.empty(),
            Component.text("Участников в режиме: " + population, AQUA),
            Component.text(game.running() ? "Матч идёт · нажми, чтобы присоединиться" : "Нажми, чтобы начать матч", GOLD));
    }

    private void refreshModeMenus() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Inventory inv = player.getOpenInventory().getTopInventory();
            if (inv.getHolder() instanceof Menu menu && menu.screen == Screen.MODES) modeItems(inv);
        }
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !mayUse(player, menu.screen) || (!event.isLeftClick() && !event.isRightClick())) return;
        int slot = event.getRawSlot();
        boolean preview = event.isRightClick();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline() || !mayUse(player, menu.screen) || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            if (preview && menu.screen != Screen.GADGETS && menu.screen != Screen.WARDROBE
                    && menu.screen != Screen.SUPPORT) return;
            if (!preview && slot == 35 && menu.screen != Screen.PERKS && menu.screen != Screen.SUPPORT) {
                player.closeInventory();
                return;
            }
            switch (menu.screen) {
                case MODES -> {
                    if (slot == 13) open(player, Screen.CHIMES);
                    if (slot == 28) open(player, Screen.GADGETS);
                    if (slot == 34) open(player, Screen.PERKS);
                    if (slot == 31) open(player, Screen.ALBUM);
                    if (slot == 22) open(player, Screen.PLAYER_CARD);
                    if (slot == 20) open(player, Screen.WARDROBE);
                    if (slot == 24) open(player, Screen.EMOTES);
                    if (slot == 21) player.performCommand("party");
                    if (slot == 23) player.performCommand("cases");
                    if (slot == 30) news(player);
                    if (slot == 29) { player.closeInventory(); plaza.giftCommand(player, new String[0]); }
                    if (slot == 33) { player.closeInventory(); plaza.parkourCommand(player, new String[0]); }
                    if (slot == 10 || slot == 16) {
                        desertLobby.vote(player, slot == 10);
                        modeItems(menu.inventory);
                    }
                    if (slot == 19) EventServerCore.get().games().desert().openMenu(player, true);
                    if (slot == 32) desertLobby.joinVotedMode(player);
                    if (slot == 11) EventServerCore.get().games().desert().openMenu(player, false);
                    if (slot == 15) EventParties.enterBlood(player);
                }
                case CHIMES -> {
                    if (slot == 27) open(player, Screen.MODES);
                    else if (slot == 11) chimesCommand(player, "join");
                    else if (slot == 13) chimesCommand(player, "status");
                    else if (slot == 15) chimesCommand(player, "leave");
                }
                case GADGETS -> chooseGadget(player, slot, preview);
                case SUPPORT -> {
                    if (!preview && slot == 31) showStore(player);
                    if (!preview && slot == 36) open(player, Screen.MODES);
                    if (!preview && slot == 40) open(player, Screen.PERKS);
                    if (!preview && slot == 44) player.closeInventory();
                    for (Perk perk : List.of(Perk.VIP, Perk.MVP, Perk.LEGEND)) {
                        if (slot != 9 + perk.ordinal() * 2) continue;
                        if (preview || !perk.unlocked(player)) preview(player, perk.showcase().slot);
                        else chooseGadget(player, perk.showcase().slot, false);
                    }
                }
                case PERKS -> {
                    if (slot == 31) showStore(player);
                    if (slot == 36) open(player, Screen.MODES);
                    if (slot == 4) open(player, Screen.SUPPORT);
                    if (slot == 38) open(player, Screen.DESERT_STYLE);
                    if (slot == 40) EventServerCore.get().games().desert().openMenu(player, true);
                    if (slot == 42) open(player, Screen.PROFILE);
                    if (slot == 44) player.closeInventory();
                    for (int i = 0; i < RANK_SLOTS.length; i++) if (slot == RANK_SLOTS[i]) {
                        DesertRank rank = DesertRank.values()[i + 1];
                        Location at = player.getLocation().add(0, 1.1, 0);
                        player.spawnParticle(rank.particle, at, 24, .45, .4, .45, .015);
                        player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .65f, 1.3f);
                        player.closeInventory();
                        break;
                    }
                }
                case DESERT_STYLE -> chooseDesertStyle(player, slot);
                case ALBUM -> { if (slot == 31) open(player, Screen.MODES); }
                case PROFILE -> chooseStyle(player, slot);
                case PLAYER_CARD -> {
                    if (slot == 28 && inLobby(player)) open(player, Screen.MODES);
                    if (slot == 34 && inLobby(player) && player.getUniqueId().equals(menu.subject.getUniqueId()))
                        open(player, Screen.PROFILE);
                    if (slot >= 20 && slot <= 23 && player.getUniqueId().equals(menu.subject.getUniqueId()))
                        toggleAchievement(player, slot - 20);
                }
                case WARDROBE -> chooseOutfit(player, slot, preview);
                case EMOTES -> {
                    if (slot == 28 && inLobby(player)) open(player, Screen.MODES);
                    for (Reaction reaction : Reaction.values()) if (reaction.slot == slot) react(player, reaction);
                }
            }
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof Menu) event.setCancelled(true);
    }

    private void chooseGadget(Player player, int slot, boolean preview) {
        if (preview) { preview(player, slot); return; }
        if (slot == 31) { open(player, Screen.MODES); return; }
        if (slot == 33) { open(player, Screen.CHIMES); return; }
        if (slot == 34) { open(player, Screen.PERKS); return; }
        if (slot == 28) {
            saveTrail(player, null);
            return;
        }
        for (Gadget gadget : Gadget.values()) {
            if (gadget.slot != slot) continue;
            if (!canEquip(player, gadget)) {
                player.sendMessage(Component.text("Эффект открывается: " + requirement(gadget), GOLD));
                return;
            }
            if (gadget.burst) {
                Location at = player.getLocation().add(0, 1.2, 0);
                player.getWorld().spawnParticle(gadget.particle, at, 20, .5, .5, .5, .06);
                player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .6f, 1.3f);
                player.closeInventory();
            } else saveTrail(player, gadget);
            return;
        }
    }

    private void chimesCommand(Player player, String action) {
        player.closeInventory();
        if (!Bukkit.getPluginManager().isPluginEnabled("NexaChimes")) {
            player.sendMessage(Component.text("Бой курантов пока недоступен.", GRAY));
            return;
        }
        player.performCommand("nexachimes:chimes " + action);
    }

    private void saveTrail(Player player, Gadget gadget) {
        getConfig().set(profile(player, "trail"), gadget == null ? null : gadget.name());
        saveConfig();
        player.closeInventory();
        player.sendMessage(Component.text(gadget == null ? "Эффект выключен" : gadget.label + " включён", AQUA));
    }

    private void showEffects() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!inLobby(player)) continue;
            Preview sample = previews.get(player.getUniqueId());
            if (sample != null && System.nanoTime() < sample.until()) {
                playEffect(player, sample.gadget());
                continue;
            }
            previews.remove(player.getUniqueId());
            if (plaza.showGiftTrail(player)) continue;
            if (cases.showTrail(player)) continue;
            String active = getConfig().getString(profile(player, "trail"));
            if (active == null) continue;
            for (Gadget gadget : Gadget.values()) {
                if (gadget.burst || !gadget.name().equals(active) || !canEquip(player, gadget)) continue;
                playEffect(player, gadget);
                break;
            }
        }
    }

    @EventHandler
    public void matchWon(MatchWonEvent event) {
        boolean changed = false;
        for (Player player : event.winners()) {
            if (!authenticated(player)) continue;
            int count = wins(player, event.mode()) + 1;
            getConfig().set(profile(player, "wins." + event.mode()), count);
            changed = true;
            for (Achievement achievement : Achievement.values()) {
                if (achievement.mode.equals(event.mode()) && achievement.target == count)
                    player.sendMessage(Component.text("Достижение открыто · " + achievement.label, GOLD));
            }
        }
        if (changed) saveConfig();
    }

    private int wins(OfflinePlayer player, String mode) {
        return getConfig().getInt(profile(player, "wins." + mode));
    }

    private boolean canEquip(Player player, Gadget gadget) {
        return switch (gadget) {
            case SAND -> wins(player, "desert") > 0;
            case RED_SPARKS -> wins(player, "blood") > 0;
            default -> gadget.perk.unlocked(player);
        };
    }

    private String requirement(Gadget gadget) {
        return switch (gadget) {
            case SAND -> "Первая победа в Королевской битве";
            case RED_SPARKS -> "Первая победа в Кровавой луне";
            default -> "Уровень " + gadget.perk.label;
        };
    }

    private void preview(Player player, int slot) {
        Preview active = previews.get(player.getUniqueId());
        if (active != null && System.nanoTime() < active.until()) return;
        for (Gadget gadget : Gadget.values()) {
            if (gadget.slot != slot) continue;
            previews.put(player.getUniqueId(), new Preview(gadget, System.nanoTime() + 6_000_000_000L));
            player.closeInventory();
            player.sendMessage(Component.text("Примерка · " + gadget.label, AQUA));
            return;
        }
    }

    private void playEffect(Player player, Gadget gadget) {
        if (gadget == Gadget.BELL_TRAIL || gadget == Gadget.POLAR_WREATH) {
            boolean wreath = gadget == Gadget.POLAR_WREATH;
            Location center = player.getLocation().add(0, wreath ? 2.08 : .32, 0);
            double rotation = (Bukkit.getCurrentTick() % 100) * Math.PI / 50;
            var ice = new Particle.DustOptions(org.bukkit.Color.fromRGB(0x7AEAFF), .85f);
            var gold = new Particle.DustOptions(org.bukkit.Color.fromRGB(0xFFCC65), .75f);
            int points = wreath ? 8 : 4;
            for (int i = 0; i < points; i++) {
                double angle = rotation + i * Math.PI * 2 / points;
                Location spark = center.clone().add(Math.cos(angle) * .48, 0, Math.sin(angle) * .48);
                player.getWorld().spawnParticle(Particle.DUST, spark, 1, 0, 0, 0, 0, i % 2 == 0 ? ice : gold);
            }
            return;
        }
        Location at = player.getLocation().add(0, gadget == Gadget.HALO ? 2.05 : gadget.burst ? 1.2 : .4, 0);
        if (gadget == Gadget.HALO) {
            var dust = new Particle.DustOptions(org.bukkit.Color.fromRGB(255, 200, 65), .8f);
            for (int point = 0; point < 8; point++) {
                double angle = point * Math.PI / 4;
                Location rim = at.clone().add(.42 * Math.cos(angle), 0, .42 * Math.sin(angle));
                player.getWorld().spawnParticle(Particle.DUST, rim, 1, 0, 0, 0, 0, dust);
            }
        } else if (gadget.particle == Particle.DUST) {
            var color = gadget == Gadget.SAND ? org.bukkit.Color.fromRGB(226, 183, 108) : org.bukkit.Color.RED;
            player.getWorld().spawnParticle(Particle.DUST, at, 5, .3, .2, .3, .01,
                new Particle.DustOptions(color, .85f));
        } else {
            player.getWorld().spawnParticle(gadget.particle, at, 4, .3, .2, .3, .01);
        }
    }

    private Gadget entranceEffect(Perk perk) {
        return switch (perk) {
            case VIP -> Gadget.HEART;
            case MVP -> Gadget.PORTAL;
            case LEGEND -> Gadget.HALO;
            default -> throw new IllegalArgumentException("No entrance effect for " + perk);
        };
    }

    private Perk profileStyle(Player player) {
        String configured = getConfig().getString(profile(player, "style"), "");
        for (Perk perk : Perk.values())
            if (perk.name().equals(configured) && perk.unlocked(player)) return perk;
        return Perk.EVERYONE;
    }

    private Component profileBadge(Player player) {
        DesertRank rank = DesertRank.of(player);
        if (rank != DesertRank.PLAYER) return Component.text("〔" + rank.name() + "〕 ", rank.color);
        Perk style = profileStyle(player);
        return style == Perk.EVERYONE ? Component.empty() : Component.text("〔" + style.label + "〕 ", style.color);
    }

    private void chooseStyle(Player player, int slot) {
        if (slot == 31) { open(player, Screen.PERKS); return; }
        Perk style = switch (slot) {
            case 11 -> Perk.VIP;
            case 13 -> Perk.MVP;
            case 15 -> Perk.LEGEND;
            case 28 -> Perk.EVERYONE;
            default -> null;
        };
        if (style == null) return;
        if (!style.unlocked(player)) {
            player.sendMessage(Component.text("Оформление открывается на уровне " + style.label, GOLD));
            return;
        }
        getConfig().set(profile(player, "style"), style.name());
        saveConfig();
        open(player, Screen.PROFILE);
    }
    private boolean mayUse(Player player, Screen screen) {
        return switch (screen) {
            case PLAYER_CARD, EMOTES -> authenticated(player);
            default -> inLobby(player);
        };
    }

    private boolean profileCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || !authenticated(player)) return true;
        if (args.length == 2 && args[0].equalsIgnoreCase("favorite")) {
            String mode = args[1].toLowerCase(Locale.ROOT);
            if (!List.of("desert", "blood", "off").contains(mode)) {
                player.sendMessage(Component.text("/profile favorite desert | blood | off", GRAY));
                return true;
            }
            getConfig().set(profile(player, "favorite"), mode.equals("off") ? null : mode);
            saveConfig();
            open(player, Screen.PLAYER_CARD);
            return true;
        }
        if (args.length > 1) return false;
        OfflinePlayer target = args.length == 0 ? player : Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null || target.getName() == null ||
            !AuthMeApi.getInstance().isRegistered(target.getName())) {
            player.sendMessage(Component.text("Игрок не найден.", RED));
        } else open(player, Screen.PLAYER_CARD, target);
        return true;
    }

    private void playerCard(Inventory inv, Player viewer, OfflinePlayer target) {
        boolean own = viewer.getUniqueId().equals(target.getUniqueId());
        Player online = target.getPlayer();
        var style = online != null && authenticated(online) ? profileStyle(online) : Perk.EVERYONE;
        DesertRank rank = online != null && authenticated(online) ? DesertRank.of(online) : DesertRank.PLAYER;
        TextColor portraitColor = rank.includes(DesertRank.AETHER) ? DesertRank.accentColor(online) : style.color;
        ItemStack portrait = item(Material.PLAYER_HEAD, target.getName(), portraitColor,
            Component.text(online != null && authenticated(online) ? "В игре" : "Не в сети", GRAY),
            Component.text("Любимый режим · " + switch (getConfig().getString(profile(target, "favorite"), "")) {
                case "desert" -> "Королевская битва";
                case "blood" -> "Кровавая луна";
                default -> "не выбран";
            }, AQUA), Component.text(own ? "/profile favorite desert | blood" : "", GRAY));
        portrait.editMeta(SkullMeta.class, skull -> {
            if (online != null && authenticated(online)) skull.setPlayerProfile(online.getPlayerProfile());
            else skull.setOwningPlayer(target);
        });
        inv.setItem(4, portrait);
        inv.setItem(11, item(Material.GOLDEN_SWORD, "Королевская битва", GOLD,
            Component.text("Победы: " + wins(target, "desert"), GRAY)));
        inv.setItem(15, item(Material.REDSTONE_LAMP, "Кровавая луна", RED,
            Component.text("Победы: " + wins(target, "blood"), GRAY)));
        List<String> pins = getConfig().getStringList(profile(target, "pins"));
        int slot = 20;
        for (Achievement achievement : Achievement.values()) {
            boolean unlocked = wins(target, achievement.mode) >= achievement.target;
            if (unlocked && (own || pins.contains(achievement.name()))) {
                inv.setItem(slot, item(achievement.icon, achievement.label, GOLD,
                    Component.text(own ? pins.contains(achievement.name()) ? "Нажми, чтобы снять с витрины"
                        : "Нажми, чтобы закрепить" : "На витрине игрока", GRAY)));
            }
            slot++;
        }
        if (inLobby(viewer)) {
            inv.setItem(28, item(Material.COMPASS, "Выбор режима", AQUA));
            if (own) inv.setItem(34, item(Material.NAME_TAG, "Выбрать рамку профиля", GOLD));
        }
    }

    private void toggleAchievement(Player player, int index) {
        Achievement achievement = Achievement.values()[index];
        if (wins(player, achievement.mode) < achievement.target) return;
        String field = profile(player, "pins");
        List<String> pins = getConfig().getStringList(field);
        if (!pins.remove(achievement.name())) {
            int limit = DesertRank.of(player).includes(DesertRank.AETHER) ? 4 : 3;
            if (pins.size() >= limit) {
                player.sendMessage(Component.text("Мест для достижений в профиле · " + limit, GRAY));
                return;
            }
            pins.add(achievement.name());
        }
        getConfig().set(field, pins);
        saveConfig();
        open(player, Screen.PLAYER_CARD);
    }

    private int outfitSlots(Player player) {
        if (Perk.LEGEND.unlocked(player)) return 9;
        if (Perk.MVP.unlocked(player)) return 6;
        if (Perk.VIP.unlocked(player)) return 4;
        return 2;
    }

    private void wardrobeItems(Inventory inv, Player player) {
        for (int i = 0; i < 9; i++) {
            String root = profile(player, "outfits." + i);
            boolean enabled = i < outfitSlots(player);
            boolean saved = getConfig().isConfigurationSection(root);
            Material icon = enabled ? (saved ? Material.LEATHER_CHESTPLATE : Material.ARMOR_STAND) : Material.GRAY_DYE;
            String detail = !enabled ? "Откроется с " + (i < 4 ? "VIP" : i < 6 ? "MVP" : "LEGEND")
                : saved ? "ЛКМ · надеть   ПКМ · заменить" : "ПКМ · сохранить текущий образ";
            inv.setItem(9 + i, item(icon, "Образ " + (i + 1), enabled ? AQUA : GRAY,
                Component.text(detail, GRAY)));
        }
        inv.setItem(22, item(Material.NAME_TAG, "Что сохраняется", GOLD,
            Component.text("Скин, рамка, эффект входа и выбранный след", GRAY)));
        inv.setItem(28, item(Material.COMPASS, "Выбор режима", AQUA));
        inv.setItem(31, item(Material.FIREWORK_STAR, "Гаджеты", AQUA));
        inv.setItem(34, item(Material.NETHER_STAR, "Привилегии", GOLD));
    }

    private void chooseOutfit(Player player, int slot, boolean save) {
        if (slot == 28 && !save) { open(player, Screen.MODES); return; }
        if (slot == 31 && !save) { open(player, Screen.GADGETS); return; }
        if (slot == 34 && !save) { open(player, Screen.PERKS); return; }
        int index = slot - 9;
        if (index < 0 || index >= outfitSlots(player)) return;
        String root = profile(player, "outfits." + index);
        var skins = SkinsRestorerProvider.get();
        var storage = skins.getPlayerStorage();
        if (save) {
            getConfig().set(root + ".style", profileStyle(player).name());
            getConfig().set(root + ".trail", getConfig().getString(profile(player, "trail"), ""));
            getConfig().set(root + ".skin", null);
            storage.getSkinIdOfPlayer(player.getUniqueId()).ifPresent(skin -> {
                getConfig().set(root + ".skin.id", skin.getIdentifier());
                getConfig().set(root + ".skin.type", skin.getSkinType().name());
                if (skin.getSkinVariant() != null)
                    getConfig().set(root + ".skin.variant", skin.getSkinVariant().name());
            });
            saveConfig();
            player.sendMessage(Component.text("Образ " + (index + 1) + " сохранён.", AQUA));
            open(player, Screen.WARDROBE);
            return;
        }
        if (!getConfig().isConfigurationSection(root)) return;
        String style = getConfig().getString(root + ".style", "EVERYONE");
        String trail = getConfig().getString(root + ".trail", "");
        if (Arrays.stream(Perk.values()).anyMatch(perk -> perk.name().equals(style) && !perk.unlocked(player))
            || Arrays.stream(Gadget.values()).anyMatch(gadget -> gadget.name().equals(trail) && !canEquip(player, gadget))) {
            player.sendMessage(Component.text("Часть образа требует ранее открытого эффекта или уровня.", RED));
            return;
        }
        String skinId = getConfig().getString(root + ".skin.id");
        if (skinId != null) {
            String variant = getConfig().getString(root + ".skin.variant");
            var identifier = SkinIdentifier.of(skinId, variant == null ? null : SkinVariant.valueOf(variant),
                SkinType.valueOf(getConfig().getString(root + ".skin.type", "")));
            storage.setSkinIdOfPlayer(player.getUniqueId(), identifier);
            skins.getSkinApplier(Player.class).applySkin(player, identifier);
        } else {
            UUID id = player.getUniqueId();
            storage.removeSkinIdOfPlayer(id);
            String name = player.getName();
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    var property = storage.getSkinForPlayer(id, name, Bukkit.getOnlineMode());
                    Bukkit.getScheduler().runTask(this, () -> {
                        if (!player.isOnline() || !inLobby(player) || storage.getSkinIdOfPlayer(id).isPresent()) return;
                        if (property.isPresent()) skins.getSkinApplier(Player.class).applySkin(player, property.get());
                        else player.sendMessage(Component.text("Обычный скин обновится при следующем входе.", GRAY));
                    });
                } catch (net.skinsrestorer.api.exception.DataRequestException e) {
                    Bukkit.getScheduler().runTask(this, () -> {
                        if (player.isOnline()) player.sendMessage(Component.text("Обычный скин не удалось обновить сразу.", GRAY));
                    });
                }
            });
        }
        getConfig().set(profile(player, "style"), style);
        getConfig().set(profile(player, "trail"), trail.isEmpty() ? null : trail);
        saveConfig();
        player.closeInventory();
        player.sendMessage(Component.text("Образ " + (index + 1) + " надет.", AQUA));
    }

    private boolean canReact(Player player) {
        if (!authenticated(player)) return false;
        var games = EventServerCore.get().games();
        return !games.desert().players().contains(player) && !games.bloodMoon().players().contains(player);
    }

    private boolean socialCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || !authenticated(player)) return true;
        if (args.length == 1 && args[0].equalsIgnoreCase("accept")) acceptHighFive(player);
        else if (args.length == 0) {
            if (canReact(player)) open(player, Screen.EMOTES);
            else player.sendMessage(Component.text("Эмоции доступны между матчами.", GRAY));
        } else return false;
        return true;
    }

    private boolean closeEnough(Player first, Player second) {
        return first.getWorld().equals(second.getWorld()) && first.getLocation().distanceSquared(second.getLocation()) <= 36
            && first.canSee(second) && second.canSee(first);
    }

    private void react(Player player, Reaction reaction) {
        if (!canReact(player)) return;
        if (!reaction.perk.unlocked(player)) {
            player.sendMessage(Component.text("Реакция открывается с уровнем " + reaction.perk.label, GOLD));
            return;
        }
        long now = System.nanoTime();
        if (reactionCooldowns.getOrDefault(player.getUniqueId(), now) > now) return;
        if (reaction == Reaction.HIGH_FIVE) {
            Player target = player.getWorld().getPlayers().stream().filter(other -> other != player
                && canReact(other) && closeEnough(player, other)).min(java.util.Comparator.comparingDouble(
                    other -> player.getLocation().distanceSquared(other.getLocation()))).orElse(null);
            if (target == null) {
                player.sendMessage(Component.text("Подойди к другому игроку, чтобы дать пять.", GRAY));
                return;
            }
            HighFive pending = highFives.get(target.getUniqueId());
            if (pending != null && pending.expires() > now) {
                player.sendMessage(Component.text("У игрока уже есть приглашение.", GRAY));
                return;
            }
            highFives.put(target.getUniqueId(), new HighFive(player.getUniqueId(), now + 15_000_000_000L));
            target.sendMessage(Component.text(player.getName() + " предлагает дать пять. Нажми, чтобы принять.", AQUA)
                .clickEvent(ClickEvent.runCommand("/emotes accept")));
            player.sendMessage(Component.text("Приглашение отправлено игроку " + target.getName(), AQUA));
        } else {
            reactionEffect(player.getLocation().add(0, 1.4, 0), reaction);
            for (Player viewer : player.getWorld().getPlayers()) {
                if (canReact(viewer) && closeEnough(player, viewer))
                    viewer.sendActionBar(Component.text(player.getName() + " · " + reaction.label, AQUA));
            }
        }
        reactionCooldowns.put(player.getUniqueId(), now + 6_000_000_000L);
        player.closeInventory();
    }

    private void acceptHighFive(Player player) {
        HighFive invite = highFives.remove(player.getUniqueId());
        if (invite == null || invite.expires() <= System.nanoTime()) {
            player.sendMessage(Component.text("Приглашение истекло или отсутствует.", GRAY));
            return;
        }
        Player first = Bukkit.getPlayer(invite.requester());
        if (first == null || !canReact(first) || !canReact(player) || !closeEnough(first, player)) {
            player.sendMessage(Component.text("Чтобы дать пять, нужно стоять рядом между матчами.", GRAY));
            return;
        }
        Location midpoint = first.getLocation().add(player.getLocation().toVector()).multiply(.5).add(0, 1.3, 0);
        reactionEffect(midpoint, Reaction.HIGH_FIVE);
        first.sendActionBar(Component.text("Дали пять с " + player.getName(), AQUA));
        player.sendActionBar(Component.text("Дали пять с " + first.getName(), AQUA));
    }

    private void reactionEffect(Location at, Reaction reaction) {
        at.getWorld().spawnParticle(reaction.particle, at, 14, .35, .3, .35, .06);
        at.getWorld().playSound(at, reaction == Reaction.HIGH_FIVE ? Sound.ENTITY_PLAYER_ATTACK_STRONG :
            Sound.BLOCK_AMETHYST_BLOCK_CHIME, .45f, 1.4f);
    }

    private void news(Player player) {
        List<Component> pages = new java.util.ArrayList<>();
        var edition = getConfig().getMapList("newspaper");
        if (edition.isEmpty() && getConfig().getDefaults() != null)
            edition = getConfig().getDefaults().getMapList("newspaper");
        for (var article : edition) {
            Object title = article.get("title"), body = article.get("body");
            if (title instanceof String headline && body instanceof String copy)
                pages.add(Component.text(headline, GOLD).decorate(TextDecoration.BOLD)
                    .append(Component.newline()).append(Component.newline()).append(Component.text(copy)));
        }
        if (pages.isEmpty()) return;
        player.closeInventory();
        player.openBook(Book.book(Component.text("Газета NexaPlay"), Component.text("NexaPlay"), pages));
    }

    String storeLink() {
        String link = getConfig().getString("store-url", "");
        try {
            var uri = java.net.URI.create(link);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? link : "";
        } catch (IllegalArgumentException exception) {
            return "";
        }
    }

    private void showStore(Player player) {
        String link = storeLink();
        if (link.isEmpty()) {
            player.sendMessage(Component.text("Как получить уровень поддержки, подскажет администрация NexaPlay.", AQUA));
        } else player.sendMessage(Component.text("Открыть магазин NexaPlay", AQUA).clickEvent(ClickEvent.openUrl(link)));
    }

    ItemStack item(Material material, String title, TextColor color, Component... lines) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Component.text(title, color).decoration(TextDecoration.ITALIC, false));
            meta.lore(Arrays.stream(lines)
                .map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        });
        return item;
    }
}
