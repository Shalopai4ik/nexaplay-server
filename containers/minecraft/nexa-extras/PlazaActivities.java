import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.nexaplay.chimes.ChimesPlugin;
import ru.yourserver.events.EventServerCore;

final class PlazaActivities implements Listener {
    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static final TextColor ICE = TextColor.color(0x8CF5DD);
    private static final TextColor MUTED = TextColor.color(0xA9D7EA);
    private static final TextColor GOLD = TextColor.color(0xFFE0A1);
    private static final TextColor RED = TextColor.color(0xFF9BAF);
    private static final String MIDNIGHT = "nexaplay-midnight";
    private static final java.util.regex.Pattern DESERT_START = java.util.regex.Pattern.compile("^Старт через (\\d+) с");
    private static final int[][] GIFT_SITES = {
        {-17,0}, {-10,-7}, {4,-4}, {16,-4}, {28,4},
        {20,10}, {26,20}, {23,35}, {12,34}, {2,35},
        {-8,33}, {-20,32}, {-28,24}, {-22,14}, {-26,5}
    };
    private static final Material[] WRAPPING = {Material.RED_CONCRETE, Material.CYAN_CONCRETE,
        Material.GREEN_CONCRETE, Material.PURPLE_CONCRETE};
    private static final int CHECKPOINT_INTERVAL = 5;
    private static final String PARKOUR_RECORD = "parkour-switchbacks-ms";
    private static final int[][] OLD_COURSE = {{-24,0,34},{-22,0,34},{-20,1,34},{-18,1,34},{-16,2,34},
        {-14,2,34},{-12,2,33},{-10,3,32},{-8,3,32},{-6,4,32},{-4,4,32},{-2,4,32}};
    private static final int[][] PARKOUR_COURSE = {{-24,0,34},{-21,0,34},{-19,1,33},{-16,1,33},{-14,2,32},
        {-13,2,29},{-11,3,28},{-8,3,28},{-6,2,26},{-4,2,28},{-2,3,29},{1,3,29},{3,4,30},{5,4,32},
        {5,5,34},{2,5,34},{0,6,35},{-3,6,35},{-5,5,37},{-8,5,37},{-10,6,36},{-13,6,36}};
    private final NexaExtras plugin;
    private final List<Entity> displays = new ArrayList<>();
    private final Map<UUID, java.util.function.Consumer<Player>> actions = new HashMap<>();
    private final List<TextDisplay> queues = new ArrayList<>();
    private TextDisplay nextStart;
    private final List<TextDisplay> records = new ArrayList<>();
    private final Set<Location> reserved = new HashSet<>();
    private final List<Location> course = new ArrayList<>();
    private final Map<UUID, Run> runners = new HashMap<>();
    private World world;
    private double baseY;
    private boolean imported;
    private long showUntil;
    private int showFrame;

    private record Run(int reached, long started) {}
    private record Score(String name, int value) {}

    enum GiftTrail {
        FLURRY("Снежная россыпь", Particle.SNOWFLAKE), HALO("Ледяные светлячки", Particle.END_ROD),
        STARDUST("Звёздная пыль", Particle.FIREWORK), MINT("Мятный вихрь", Particle.GLOW),
        HEARTS("Тёплые огни", Particle.HEART);

        final String title;
        final Particle particle;
        GiftTrail(String title, Particle particle) {
            this.title = title;
            this.particle = particle;
        }
    }

    PlazaActivities(NexaExtras plugin) { this.plugin = plugin; }

    void install() {
        world = Bukkit.getWorld("world_lobby");
        if (world == null) return;
        baseY = EventServerCore.get().lobby().spawn().getBlockY();
        imported = new java.io.File("plugins/NexaWinterLobby/external-map").isFile();
        if (imported) baseY = 99;
        List<Location> giftSpots = new ArrayList<>();
        for (int[] target : GIFT_SITES) {
            giftSpots.add(requireSite(target[0], target[1], 5, 2));
        }
        for (int i = 0; i < giftSpots.size(); i++) gift(giftSpots.get(i), i);
        installQueues();
        installRecords();
        installPhotoZones();
        installParkour();
        Location spawn = EventServerCore.get().lobby().spawn();
        text(spawn.clone().add(0,2.8,-3), panel("ПОДАРКИ ПЛОЩАДИ", GOLD,
            "15 коробок · ПКМ собрать · /gifts"));
        refreshBoards();
        Bukkit.getScheduler().runTaskTimer(plugin, this::refreshQueues, 20, 20);
        Bukkit.getScheduler().runTaskTimer(plugin, this::refreshRecords, 200, 200);
        Bukkit.getScheduler().runTaskTimer(plugin, () -> midnight(), 1, 10);
        plugin.getLogger().info("Plaza activities ready: 15 gifts, 3 photo zones, " + course.size() + " parkour stations");
    }

    void close() {
        displays.forEach(Entity::remove);
        if (world != null) world.removeMetadata(MIDNIGHT, plugin);
    }

    private Location site(int x, int z, int search, int clearance) {
        for (int radius = 0; radius <= search; radius++) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                for (int dy : new int[]{0,1,-1,2,-2,3,-3,4,-4}) {
                    var at = new Location(world, x+dx+.5, baseY+dy, z+dz+.5);
                    Material ground = at.clone().subtract(0,1,0).getBlock().getType();
                    if (!ground.isSolid() || ground == Material.BARRIER) continue;
                    if (reserved.stream().anyMatch(prior -> prior.distanceSquared(at) < 6.25)) continue;
                    boolean clear = true;
                    for (int h = 0; h <= clearance; h++) {
                        var block = at.clone().add(0,h,0).getBlock();
                        if (!block.isEmpty() && !(h == 0 && block.getType() == Material.SNOW)) {
                            clear = false;
                            break;
                        }
                    }
                    if (clear) {
                        reserved.add(at);
                        return at;
                    }
                }
            }
        }
        return null;
    }

    private void gift(Location at, int id) {
        box(at, WRAPPING[id % WRAPPING.length], .72f);
        button(at, .95f, 1.1f, player -> claim(player, id));
    }

    private void box(Location at, Material wrapping, float size) {
        block(at.clone().add(-size/2, .04, -size/2), wrapping, size, size*.82f, size);
        block(at.clone().add(-size*.10, .04, -size*.51), Material.GOLD_BLOCK, size*.20f, size*.85f, size*1.02f);
        block(at.clone().add(-size*.51, size*.87, -size*.10), Material.GOLD_BLOCK, size*1.02f, size*.055f, size*.2f);
        block(at.clone().add(-size*.19, size*.90, -size*.11), Material.YELLOW_STAINED_GLASS, size*.38f, size*.15f, size*.22f);
    }

    private String data(Player player, String path) { return "players." + player.getUniqueId() + ".plaza." + path; }

    private void claim(Player player, int id) {
        var config = plugin.getConfig();
        List<Integer> collected = new ArrayList<>(config.getIntegerList(data(player,"gifts")));
        if (collected.contains(id)) {
            player.sendActionBar(Component.text("Этот подарок уже открыт · " + collected.size() + "/15", MUTED));
            return;
        }
        collected.add(id);
        config.set(data(player,"gifts"), collected);
        GiftTrail unlocked = null;
        if (collected.size() == GIFT_SITES.length && !config.isString(data(player,"reward"))) {
            var trails = GiftTrail.values();
            unlocked = trails[java.util.concurrent.ThreadLocalRandom.current().nextInt(trails.length)];
            config.set(data(player,"reward"), unlocked.name());
            config.set(data(player,"wearing"), true);
        }
        plugin.saveConfig();
        var at = player.getLocation();
        player.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .7f, 1.4f);
        player.spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0,1,0), 18, .45,.45,.45, 0);
        player.sendActionBar(Component.text("Подарки площади  " + collected.size() + "/15", ICE));
        if (unlocked != null) {
            player.showTitle(Title.title(Component.text(unlocked.title, GOLD),
                Component.text("Все 15 подарков собраны · след включён", ICE)));
            player.sendMessage(Component.text("/gifts off — выключить · /gifts equip — надеть снова", MUTED));
        }
    }

    boolean giftCommand(Player player, String[] args) {
        if (!plugin.inLobby(player)) return true;
        var config = plugin.getConfig();
        String reward = config.getString(data(player,"reward"), "");
        if (args.length == 1 && !reward.isEmpty() && List.of("equip","off").contains(args[0].toLowerCase(Locale.ROOT))) {
            boolean equip = args[0].equalsIgnoreCase("equip");
            config.set(data(player,"wearing"), equip);
            plugin.saveConfig();
            player.sendMessage(Component.text(equip ? "Подарочный след включён" : "Подарочный след выключен", ICE));
        } else {
            int found = config.getIntegerList(data(player,"gifts")).size();
            player.sendMessage(Component.text("Найдено подарков: " + found + "/15", ICE));
            player.sendMessage(Component.text(reward.isEmpty()
                ? "Открывай цветные коробки ПКМ. За полную коллекцию выпадет один случайный след."
                : "Твой след: " + GiftTrail.valueOf(reward).title + " · /gifts equip · /gifts off", MUTED));
        }
        return true;
    }

    boolean showGiftTrail(Player player) {
        if (world == null) return false;
        var config = plugin.getConfig();
        if (!config.getBoolean(data(player,"wearing"))) return false;
        String reward = config.getString(data(player,"reward"), "");
        for (GiftTrail trail : GiftTrail.values()) if (trail.name().equals(reward)) {
            world.spawnParticle(trail.particle, player.getLocation().add(0,.35,0), 4, .26,.21,.26,.01);
            return true;
        }
        return false;
    }

    private void installQueues() {
        double y = imported ? 103.4 : 69;
        double z = imported ? 25 : 10;
        for (double x : new double[]{-6,0,4}) queues.add(text(new Location(world,x+.5,y,z+.5), Component.empty()));
        nextStart = text(new Location(world,.5,y+1.55,z+.5), Component.empty());
    }

    private ChimesPlugin chimes() {
        return Bukkit.getPluginManager().getPlugin("NexaChimes") instanceof ChimesPlugin current
            && current.isEnabled() ? current : null;
    }

    private void refreshBoards() {
        refreshQueues();
        refreshRecords();
    }

    private void refreshQueues() {
        var games = EventServerCore.get().games();
        var desert = games.desert();
        var blood = games.bloodMoon();
        String desertStatus = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
            .plainText().serialize(desert.status());
        var countdown = DESERT_START.matcher(desertStatus);
        int desertSeconds = countdown.find() ? Integer.parseInt(countdown.group(1)) : -1;
        queues.get(0).text(panel("Королевская битва", GOLD, desert.running()
            ? "Матч идёт · " + desert.population() + " на арене"
            : desertSeconds >= 0 ? desertStatus : "В очереди: " + desert.population() + " · старт от 2"));
        queues.get(1).text(panel("Кровавая луна", RED, blood.running()
            ? "Оборона идёт · " + blood.players().size() + " в игре" : "Вход открыт · старт по ПКМ"));
        var plugin = chimes();
        var chimes = plugin == null ? null : plugin.lobbyStatus();
        queues.get(2).text(panel("Бой курантов", ICE, chimes == null ? "Арена недоступна" : switch (chimes.state()) {
            case "RUNNING" -> "Матч идёт · " + chimes.players() + " участников";
            case "STARTING" -> "Старт через " + chimes.secondsToStart() + " с · " + chimes.players() + "/" + chimes.capacity();
            case "ENDING", "RESETTING" -> "Подведение итогов";
            default -> "В очереди: " + chimes.players() + " · старт от " + chimes.minimum();
        }));
        int chimesSeconds = chimes == null ? -1 : chimes.secondsToStart();
        if (desertSeconds < 0 && chimesSeconds < 0) {
            nextStart.text(Component.empty());
        } else {
            boolean desertFirst = desertSeconds >= 0 && (chimesSeconds < 0 || desertSeconds <= chimesSeconds);
            String name = desertFirst ? "Королевская битва" : "Бой курантов";
            int seconds = desertFirst ? desertSeconds : chimesSeconds;
            nextStart.text(panel("БЛИЖАЙШИЙ СТАРТ", ICE, name + " · " + seconds + " с"));
        }
    }

    private void refreshRecords() {
        var plugin = chimes();
        records.get(0).text(scoreboard("Пустыня · победы", GOLD, ranking("wins.desert", false), ""));
        records.get(1).text(scoreboard("Кровавая луна · победы", RED, ranking("wins.blood", false), ""));
        List<Score> chimeScores = plugin == null ? List.of() : plugin.lobbyRecords().stream()
            .map(row -> new Score(row.player(), row.points())).toList();
        records.get(2).text(scoreboard("Куранты · очки", ICE, chimeScores, ""));
        records.get(3).text(scoreboard("Паркур · время", ICE, ranking("plaza." + PARKOUR_RECORD, true), " с"));
    }

    private List<Score> ranking(String key, boolean ascending) {
        var players = plugin.getConfig().getConfigurationSection("players");
        if (players == null) return List.of();
        Comparator<Score> byScore = Comparator.comparingInt(Score::value);
        if (!ascending) byScore = byScore.reversed();
        return players.getKeys(false).stream()
            .map(id -> Map.entry(id, players.getInt(id + "." + key)))
            .filter(entry -> entry.getValue() > 0)
            .sorted(ascending ? Map.Entry.comparingByValue() : Map.Entry.<String,Integer>comparingByValue().reversed())
            .limit(3)
            .map(entry -> {
                try {
                    String name = Bukkit.getOfflinePlayer(UUID.fromString(entry.getKey())).getName();
                    return new Score(name == null ? entry.getKey().substring(0,8) : name, entry.getValue());
                } catch (IllegalArgumentException error) { return new Score("Игрок", entry.getValue()); }
            }).sorted(byScore.thenComparing(Score::name)).toList();
    }

    private Component scoreboard(String title, TextColor color, List<Score> scores, String suffix) {
        Component result = Component.text(title, color).decorate(TextDecoration.BOLD);
        if (scores.isEmpty()) return result.append(Component.newline()).append(Component.text("Пока нет результатов", MUTED));
        for (int index = 0; index < scores.size(); index++) {
            Score score = scores.get(index);
            String value = suffix.isEmpty() ? Integer.toString(score.value()) : time(score.value()) + suffix;
            result = result.append(Component.newline()).append(Component.text((index+1) + "  " + score.name() + "  ·  ", MUTED))
                .append(Component.text(value, color));
        }
        return result;
    }

    private void installRecords() {
        Location spawn = EventServerCore.get().lobby().spawn();
        int left = spawn.getBlockX() - 4;
        int right = spawn.getBlockX() + 9;
        int front = spawn.getBlockZ() + 4;
        int rear = spawn.getBlockZ() - 2;
        int[][] sites = {{left,rear},{right,rear},{left,front},{right,front}};
        var anchors = new ArrayList<Location>();
        for (int i = 0; i < sites.length; i++) {
            Location at = requireSite(sites[i][0], sites[i][1], 2, 3);
            anchors.add(at);
            Material trim = i == 0 ? Material.CUT_COPPER : i == 1 ? Material.RED_NETHER_BRICKS : Material.PRISMARINE_BRICKS;
            block(at.clone().add(-.48,0,-.48), Material.POLISHED_DEEPSLATE, .96f,.22f,.96f);
            block(at.clone().add(-.38,.22,-.38), trim, .76f,.16f,.76f);
            block(at.clone().add(-.28,.38,-.28), Material.DARK_OAK_PLANKS, .56f,.76f,.56f);
            block(at.clone().add(-.26,1.14,-.26), Material.SEA_LANTERN, .52f,.19f,.52f);
            records.add(text(at.clone().add(0,1.8,0), Component.empty()));
        }
        for (int side = 0; side < 2; side++) {
            Location near = anchors.get(side);
            Location far = anchors.get(side + 2);
            Location heading = near.clone().add(far.toVector().subtract(near.toVector()).multiply(.5));
            text(heading.add(0,3.15,0), Component.text("АЛЛЕЯ СЛАВЫ", GOLD).decorate(TextDecoration.BOLD));
        }
        plugin.getLogger().info("Plaza records alley beside spawn: " + anchors.stream().map(PlazaActivities::coords).toList());
    }

    private Location requireSite(int x, int z, int radius, int clearance) {
        Location at = site(x,z,radius,clearance);
        if (at == null) throw new IllegalStateException("No clear plaza site near " + x + ", " + z);
        return at;
    }

    private void installPhotoZones() {
        Location sleigh = requireSite(15,5,5,2);
        for (int side : new int[]{-1,1}) {
            block(sleigh.clone().add(side*.75-.08,.10,-1.35), Material.GOLD_BLOCK, .16f,.15f,2.7f);
            block(sleigh.clone().add(side*.73-.08,.28,-.96), Material.RED_CONCRETE, .16f,.54f,1.85f);
        }
        block(sleigh.clone().add(-.78,.25,-1.03), Material.RED_WOOL, 1.56f,.25f,1.9f);
        block(sleigh.clone().add(-.78,.48,.68), Material.DARK_OAK_PLANKS, 1.56f,.64f,.19f);
        photo(sleigh,"Сани Деда Мороза",GOLD,Particle.SNOWFLAKE);

        Location moon = requireSite(-16,7,5,2);
        block(moon.clone().add(-.65,.05,-.48), Material.POLISHED_BLACKSTONE, 1.3f,.62f,.92f);
        for (int row = 0; row < 5; row++) {
            float offset = row == 0 || row == 4 ? .35f : 0;
            block(moon.clone().add(-.82+offset,1.2+row*.42,.48), Material.RED_STAINED_GLASS, 1.64f-2*offset,.42f,.20f);
        }
        photo(moon,"Под Кровавой луной",RED,Particle.CRIMSON_SPORE);

        Location aurora = requireSite(17,30,5,2);
        for (int step = 0; step < 7; step++) {
            double x = (step-3)*.42, height = 2.1 + Math.sin(step*.6)*.52;
            block(aurora.clone().add(x,height,.75), step % 2 == 0 ? Material.CYAN_STAINED_GLASS : Material.LIME_STAINED_GLASS,
                .43f,.83f,.14f);
        }
        box(aurora.clone().add(-1.4,0,.2),Material.LIGHT_BLUE_CONCRETE,.57f);
        photo(aurora,"Северное сияние",ICE,Particle.END_ROD);
        plugin.getLogger().info("Plaza photo zones: " + coords(sleigh) + "; " + coords(moon) + "; " + coords(aurora));
    }

    private void photo(Location at, String title, TextColor color, Particle particles) {
        text(at.clone().add(0,3.9,0),panel(title,color,"ПКМ по фонарю · кадр с эффектом"));
        Location lamp = at.clone().add(1.25,0,-.95);
        block(lamp.clone().add(-.2,0,-.2),Material.LANTERN,.4f,.67f,.4f);
        button(lamp,.72f,1.1f,player -> {
            if (player.hasCooldown(Material.LANTERN)) return;
            player.setCooldown(Material.LANTERN, 65);
            world.spawnParticle(particles, at.clone().add(0,1.5,0), 46,1.1,1,.65,.035);
            player.playSound(at,Sound.BLOCK_AMETHYST_BLOCK_CHIME,.55f,1.6f);
            player.sendActionBar(Component.text(title,color));
        });
    }

    private void installParkour() {
        Location gate = requireSite(-22, 29, 7, 2);
        int y = (int) baseY + 23;
        for (int[] spot : PARKOUR_COURSE) {
            var at = new Location(world, spot[0]+.5, y+spot[1]+1, spot[2]+.5);
            for (int dy=-1;dy<=2;dy++) {
                Material type = at.clone().add(0,dy,0).getBlock().getType();
                if (dy == -1 && type == parkourMaterial(course.size())) continue;
                if (!type.isAir()) throw new IllegalStateException("Parkour path obstructed at " + coords(at));
            }
            course.add(at);
        }
        removeOldCourse();
        for (int i=0;i<course.size();i++) {
            course.get(i).clone().subtract(0,1,0).getBlock().setType(parkourMaterial(i),false);
        }
        text(gate.clone().add(0,2.45,0),panel("Ледяной паркур",ICE,"ПКМ · начать забег на время"));
        block(gate.clone().add(-.34,0,-.34),Material.SEA_LANTERN,.68f,.625f,.68f);
        button(gate,.9f,1.35f,this::startParkour);
        text(course.getFirst().clone().add(0,1.6,0),panel("Ледяные виражи",ICE,"Прыгай по порядку · фонари сохраняют прогресс"));
        text(course.getLast().clone().add(0,1.6,0),panel("Финиш",GOLD,"Остановись на фонаре"));
        plugin.getLogger().info("Plaza parkour gate at " + coords(gate));
    }

    private Material parkourMaterial(int index) {
        if (index % CHECKPOINT_INTERVAL == 0 || index == PARKOUR_COURSE.length - 1) return Material.SEA_LANTERN;
        return index % 3 == 0 ? Material.BLUE_ICE : Material.PACKED_ICE;
    }

    private void removeOldCourse() {
        var old = new ArrayList<org.bukkit.block.Block>();
        for (int i = 0; i < OLD_COURSE.length; i++) {
            int[] spot = OLD_COURSE[i];
            var floor = world.getBlockAt(spot[0], (int) baseY + 20 + spot[1], spot[2]);
            Material expected = i % 4 == 0 || i == OLD_COURSE.length - 1 ? Material.SEA_LANTERN : Material.PACKED_ICE;
            if (floor.getType() != expected) return;
            old.add(floor);
        }
        old.forEach(floor -> floor.setType(Material.AIR, false));
    }

    private Location parkourStart(int index) {
        Location at = course.get(index).clone();
        return at.setDirection(course.get(index + 1).toVector().subtract(at.toVector()).setY(0));
    }

    boolean parkourCommand(Player player, String[] args) {
        if (!plugin.inLobby(player) || course.isEmpty()) return true;
        if (args.length == 1 && args[0].equalsIgnoreCase("leave")) {
            if (runners.remove(player.getUniqueId()) != null) player.teleport(EventServerCore.get().lobby().spawn());
        } else startParkour(player);
        return true;
    }

    private void startParkour(Player player) {
        runners.remove(player.getUniqueId());
        player.setFlying(false);
        Location start = parkourStart(0);
        if (player.teleport(start)) {
            player.setFallDistance(0);
            runners.put(player.getUniqueId(),new Run(0,System.nanoTime()));
            player.sendActionBar(Component.text("Время пошло · 0/" + (course.size()-1), ICE));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent || !event.hasChangedPosition()) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Run run = runners.get(id);
        if (run == null) return;
        if (player.isFlying() || player.isGliding() || player.isInsideVehicle()) {
            runners.remove(id);
            player.sendMessage(Component.text("Забег сброшен. /parkour — начать заново.", RED));
            return;
        }
        Location at = event.getTo();
        if (at.getY() < course.getFirst().getY() - 3) {
            int checkpoint = run.reached() / CHECKPOINT_INTERVAL * CHECKPOINT_INTERVAL;
            event.setTo(parkourStart(checkpoint));
            player.setFallDistance(0);
            runners.put(id, new Run(checkpoint, run.started()));
            return;
        }
        Location next = course.get(run.reached()+1);
        if (at.getBlockX() != next.getBlockX() || at.getBlockZ() != next.getBlockZ()
                || Math.abs(at.getY()-next.getY()) > .06) return;
        int reached = run.reached() + 1;
        if (reached < course.size()-1) {
            runners.put(id,new Run(reached,run.started()));
            player.sendActionBar(Component.text("Платформы  " + reached + "/" + (course.size()-1),ICE));
            return;
        }
        runners.remove(id);
        int elapsed = (int) Math.clamp((System.nanoTime()-run.started()) / 1_000_000L,1,Integer.MAX_VALUE);
        String key = data(player,PARKOUR_RECORD);
        int best = plugin.getConfig().getInt(key,Integer.MAX_VALUE);
        if (elapsed < best) {
            plugin.getConfig().set(key,elapsed);
            plugin.saveConfig();
        }
        player.showTitle(Title.title(Component.text(time(elapsed) + " с", GOLD),
            Component.text(elapsed < best ? "Новый личный рекорд" : "Маршрут пройден", ICE)));
        player.playSound(at,Sound.BLOCK_NOTE_BLOCK_CHIME,.8f,1.5f);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (plugin.inLobby(player)) player.teleport(EventServerCore.get().lobby().spawn());
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) { runners.remove(event.getPlayer().getUniqueId()); }

    @EventHandler
    public void quit(PlayerQuitEvent event) { runners.remove(event.getPlayer().getUniqueId()); }

    private void midnight() {
        midnight(ZonedDateTime.now(MOSCOW));
    }

    private void midnight(ZonedDateTime now) {
        ZonedDateTime start = now.toLocalDate().atStartOfDay(MOSCOW);
        long left = Duration.between(now,start.plusSeconds(90)).toMillis();
        String date = now.toLocalDate().toString();
        if (left > 0 && !date.equals(plugin.getConfig().getString("plaza.last-midnight"))) {
            plugin.getConfig().set("plaza.last-midnight",date);
            plugin.saveConfig();
            showUntil = System.currentTimeMillis() + left;
            showFrame = 0;
            world.setMetadata(MIDNIGHT,new FixedMetadataValue(plugin,true));
            for (Player player : world.getPlayers()) if (plugin.inLobby(player)) {
                player.showTitle(Title.title(Component.text("Полночь на NexaPlay",ICE),
                    Component.text("Северное сияние над ёлкой",GOLD)));
                player.playSound(player.getLocation(),Sound.BLOCK_BELL_RESONATE, .85f,.75f);
            }
        }
        if (System.currentTimeMillis() >= showUntil) {
            if (world.hasMetadata(MIDNIGHT)) world.removeMetadata(MIDNIGHT,plugin);
            return;
        }
        Location tree = imported ? new Location(world,10.5,115.5,16.5) : new Location(world,.5,78.5,12.5);
        if (world.getPlayers().isEmpty()) return;
        showFrame++;
        var turquoise = new Particle.DustOptions(org.bukkit.Color.fromRGB(0x8CF5DD),1.4f);
        var purple = new Particle.DustOptions(org.bukkit.Color.fromRGB(0xB478EE),1.15f);
        for (int i=0; i<19; i++) {
            double wave = Math.sin(i*.34 + showFrame*.22);
            Location at = tree.clone().add(i*.65-6,2+wave*1.65,wave*2);
            world.spawnParticle(Particle.DUST,at,3,.25,.3,.25,0,i%3==0 ? purple : turquoise);
        }
        if (showFrame % 12 == 0) {
            world.spawnParticle(Particle.FIREWORK,tree,46,3.4,2.0,3.4,.045);
            world.playSound(tree,Sound.BLOCK_NOTE_BLOCK_CHIME,.85f,1);
        }
    }

    @EventHandler
    public void interact(PlayerInteractEntityEvent event) {
        var action = actions.get(event.getRightClicked().getUniqueId());
        if (action == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && plugin.inLobby(event.getPlayer())) action.accept(event.getPlayer());
    }

    private void button(Location at, float width, float height, java.util.function.Consumer<Player> action) {
        var button = world.spawn(at, Interaction.class, entity -> {
            entity.setInteractionWidth(width);
            entity.setInteractionHeight(height);
            entity.setResponsive(true);
            entity.setPersistent(false);
        });
        displays.add(button);
        actions.put(button.getUniqueId(), action);
    }

    private TextDisplay text(Location at, Component content) {
        var display = world.spawn(at,TextDisplay.class, entity -> {
            entity.text(content);
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setBackgroundColor(org.bukkit.Color.fromARGB(196,13,24,42));
            entity.setLineWidth(260);
            entity.setShadowed(true);
            entity.setViewRange(.55f);
            entity.setPersistent(false);
        });
        displays.add(display);
        return display;
    }

    private void block(Location at, Material material, float width, float height, float depth) {
        displays.add(world.spawn(at,BlockDisplay.class, entity -> {
            entity.setBlock(material.createBlockData());
            entity.setTransformation(new Transformation(new Vector3f(),new Quaternionf(),
                new Vector3f(width,height,depth),new Quaternionf()));
            entity.setViewRange(.75f);
            entity.setPersistent(false);
        }));
    }

    private static Component panel(String title, TextColor color, String line) {
        return Component.text(title,color).decorate(TextDecoration.BOLD)
            .append(Component.newline()).append(Component.text(line,MUTED));
    }
    private static String coords(Location at) { return at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ(); }
    private static String time(int ms) { return String.format(Locale.ROOT,"%.2f",ms / 1000.0); }
}
