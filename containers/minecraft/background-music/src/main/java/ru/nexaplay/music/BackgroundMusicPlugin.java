package ru.nexaplay.music;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public final class BackgroundMusicPlugin extends JavaPlugin implements Listener {
    private static final String[] INSTRUMENTS = {"harp", "bell", "bass", "bit", "chime", "flute"};
    private record Note(int instrument, int midi, double velocity) {}
    private record Track(String id, String name, int ticks, Map<Integer, List<Note>> notes) {}
    private static final class Playback {
        int track, tick;
        ScheduledTask task;
    }

    private final Map<UUID, Playback> playback = new ConcurrentHashMap<>();
    private List<Track> tracks;
    private List<String> worlds;
    private NamespacedKey enabledKey, trackKey;
    private boolean defaultEnabled, studio;
    private float volume;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            tracks = readTracks();
        } catch (IOException | IllegalArgumentException error) {
            throw new IllegalStateException("Cannot read NexaPlay track catalog", error);
        }
        defaultEnabled = getConfig().getBoolean("enabled-by-default", true);
        studio = getConfig().getString("mode", "notes").equalsIgnoreCase("studio");
        volume = (float) Math.max(0, Math.min(1, getConfig().getDouble("volume", .42)));
        worlds = List.copyOf(getConfig().getStringList("worlds"));
        enabledKey = new NamespacedKey(this, "enabled");
        trackKey = new NamespacedKey(this, "track");
        getServer().getPluginManager().registerEvents(this, this);
        getCommand("music").setTabCompleter((sender, command, alias, args) -> {
            List<String> options = args.length == 1 ? List.of("list", "play", "next", "off", "on")
                : args.length == 2 && args[0].equalsIgnoreCase("play")
                    ? java.util.stream.IntStream.rangeClosed(1, tracks.size()).mapToObj(Integer::toString).toList() : List.of();
            return options.stream().filter(option -> option.startsWith(args[args.length - 1])).toList();
        });
    }

    @Override
    public void onDisable() {
        for (Playback state : playback.values()) state.task.cancel();
        playback.clear();
    }

    private List<Track> readTracks() throws IOException {
        List<Track> items = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                java.util.Objects.requireNonNull(getResource("tracks.tsv")), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.isBlank()) continue;
                String[] field = line.split("\\t");
                Map<Integer, List<Note>> notes = new HashMap<>();
                for (String encoded : field[3].split(";")) {
                    String[] note = encoded.split(",");
                    int tick = Integer.parseInt(note[0]);
                    notes.computeIfAbsent(tick, key -> new ArrayList<>()).add(new Note(
                        Integer.parseInt(note[1]), Integer.parseInt(note[2]), Integer.parseInt(note[3]) / 100.0));
                }
                items.add(new Track(field[0], field[1], Integer.parseInt(field[2]), notes));
            }
        }
        if (items.size() != 10) throw new IllegalArgumentException("Expected 10 tracks");
        return List.copyOf(items);
    }

    @EventHandler public void join(PlayerJoinEvent event) { startIfAllowed(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { stop(event.getPlayer()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (allowed(player)) startIfAllowed(player);
        else stop(player);
    }

    private boolean allowed(Player player) {
        return worlds.isEmpty() || worlds.contains(player.getWorld().getName());
    }

    private boolean enabled(Player player) {
        return player.getPersistentDataContainer().getOrDefault(
            enabledKey, PersistentDataType.BYTE, (byte) (defaultEnabled ? 1 : 0)) == 1;
    }

    private void startIfAllowed(Player player) {
        if (!enabled(player) || !allowed(player) || playback.containsKey(player.getUniqueId())) return;
        Playback state = new Playback();
        UUID id = player.getUniqueId();
        state.track = Math.floorMod(player.getPersistentDataContainer()
            .getOrDefault(trackKey, PersistentDataType.INTEGER, 0), tracks.size());
        state.task = player.getScheduler().runAtFixedRate(this, task -> tick(player, state),
            () -> playback.remove(id, state), 1, 1);
        if (state.task != null) playback.put(id, state);
    }

    private void tick(Player player, Playback state) {
        Track track = tracks.get(state.track);
        if (studio && state.tick == 0) {
            player.playSound(player.getLocation(), "nexaplay:music." + track.id(), SoundCategory.MUSIC, volume, 1);
        } else if (!studio) {
            List<Note> notes = track.notes().get(state.tick);
            if (notes != null) for (Note note : notes) {
                // Note-block samples have a two-octave practical pitch range.
                int pitch = note.midi();
                while (pitch < 54) pitch += 12;
                while (pitch > 78) pitch -= 12;
                float multiplier = (float) Math.pow(2, (pitch - 66) / 12.0);
                player.playSound(player.getLocation(), "minecraft:block.note_block." + INSTRUMENTS[note.instrument()],
                    SoundCategory.MUSIC, (float) (volume * note.velocity()), multiplier);
            }
        }
        if (++state.tick >= track.ticks() + 24) {
            state.tick = 0;
            state.track = (state.track + 1) % tracks.size();
        }
    }

    private void stop(Player player) {
        Playback state = playback.remove(player.getUniqueId());
        if (state == null) return;
        state.task.cancel();
        if (studio) player.stopSound("nexaplay:music." + tracks.get(state.track).id(), SoundCategory.MUSIC);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player)) return false;
        String action = args.length == 0 ? "list" : args[0].toLowerCase(java.util.Locale.ROOT);
        var data = player.getPersistentDataContainer();
        switch (action) {
            case "list" -> {
                Playback state = playback.get(player.getUniqueId());
                if (state != null) send(player, "Сейчас играет «" + tracks.get(state.track).name() + "»");
                for (int index = 0; index < tracks.size(); index++) {
                    send(player, (index + 1) + ". " + tracks.get(index).name());
                }
                send(player, "/music play <1–10> · /music next · /music off · /music on");
            }
            case "off" -> {
                data.set(enabledKey, PersistentDataType.BYTE, (byte) 0);
                stop(player);
                send(player, "Фоновая музыка выключена.");
            }
            case "on" -> {
                data.set(enabledKey, PersistentDataType.BYTE, (byte) 1);
                startIfAllowed(player);
                send(player, allowed(player) ? "Фоновая музыка включена." : "Музыка включится в разрешённом мире.");
            }
            case "next", "play" -> {
                int selected;
                if (action.equals("next")) {
                    Playback state = playback.get(player.getUniqueId());
                    int current = state == null ? data.getOrDefault(trackKey, PersistentDataType.INTEGER, 0) : state.track;
                    selected = (current + 1) % tracks.size();
                } else {
                    try {
                        selected = args.length == 2 ? Integer.parseInt(args[1]) - 1 : -1;
                    } catch (NumberFormatException error) {
                        selected = -1;
                    }
                }
                if (selected < 0 || selected >= tracks.size()) {
                    send(player, "Укажи номер от 1 до " + tracks.size() + ".");
                    return true;
                }
                stop(player);
                data.set(trackKey, PersistentDataType.INTEGER, selected);
                data.set(enabledKey, PersistentDataType.BYTE, (byte) 1);
                startIfAllowed(player);
                send(player, (allowed(player) ? "Играет «" : "Выбрано «") + tracks.get(selected).name() + "»");
            }
            default -> { return false; }
        }
        return true;
    }

    private void send(Player player, String text) { player.sendMessage(Component.text(text, NamedTextColor.AQUA)); }
}
