import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import ru.nexaplay.prefixes.PrefixProvider;
import ru.yourserver.events.desertbr.DesertRank;
import ru.yourserver.events.EventServerCore;

public final class EventChat extends JavaPlugin implements Listener {
    private enum Channel {
        LOBBY("Лобби", 0x71DED7),
        DESERT("Королевская битва", 0xFFC46B),
        VIEWING("Наблюдатели", 0xB9A6DF),
        BLOOD("Кровавая луна", 0xF17A8F),
        CHIMES("Бой курантов", 0x8DEBFF),
        OTHER("Миры", 0xAAB4C8),
        GLOBAL("Общий", 0xB6A5FF);

        final String label;
        final TextColor color;
        Channel(String label, int rgb) {
            this.label=label;
            this.color=TextColor.color(rgb);
        }

        Component badge() {
            return Component.text("[" + label + "]", color).decorate(TextDecoration.BOLD);
        }
    }

    private final Map<UUID, Channel> channels=new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMessage = new ConcurrentHashMap<>();

    @Override public void onEnable() {
        getServer().getOnlinePlayers().forEach(this::syncChannel);
        getServer().getPluginManager().registerEvents(this,this);
        getLogger().info("Lobby, Desert, Blood Moon, Chimes and global chat routing enabled");
    }

    private void syncChannel(Player p) {
        Channel channel=switch(p.getWorld().getName()) {
            case "world_lobby" -> Channel.LOBBY;
            case "world_desert" -> Channel.DESERT;
            case "world_blood" -> Channel.BLOOD;
            case "world_chimes" -> Channel.CHIMES;
            default -> Channel.OTHER;
        };
        channels.put(p.getUniqueId(),channel);
    }

    @EventHandler public void join(PlayerJoinEvent e) { syncChannel(e.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        channels.remove(id);
        lastMessage.remove(id);
    }
    @EventHandler public void move(PlayerChangedWorldEvent e) {
        Player p=e.getPlayer();
        Channel before=channels.get(p.getUniqueId());
        syncChannel(p);
        Channel after=channels.get(p.getUniqueId());
        if (before != after) {
            Component hint = Component.text("Локальный чат", NamedTextColor.GRAY);
            if (p.hasPermission("eventchat.global")) {
                hint = hint.append(Component.text(" · ", NamedTextColor.DARK_GRAY))
                    .append(Component.text("!сообщение", after.color).clickEvent(ClickEvent.suggestCommand("!")))
                    .append(Component.text(" — общий чат", NamedTextColor.GRAY));
            }
            p.sendMessage(Component.text().append(after.badge()).append(Component.space()).append(hint).build());
        }
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void chat(AsyncChatEvent e) {
        Player sender=e.getPlayer();
        String plain=PlainTextComponentSerializer.plainText().serialize(e.message());
        Channel senderChannel = channel(sender);
        boolean global=senderChannel != Channel.VIEWING && plain.startsWith("!") && sender.hasPermission("eventchat.global");
        if (global && plain.substring(1).isBlank()) {
            e.setCancelled(true);
            sender.sendMessage(chatNotice(senderChannel, "Напиши сообщение после !"));
            return;
        }
        DesertRank rank = DesertRank.of(sender);
        long now = System.nanoTime();
        long interval = (rank.includes(DesertRank.SPARK) ? 450 : 1000) * 1_000_000L;
        Long time = lastMessage.compute(sender.getUniqueId(), (id, previous) ->
            previous == null || now - previous >= interval ? now : previous);
        if (time != now) {
            e.setCancelled(true);
            sender.sendMessage(chatNotice(senderChannel, "Подожди перед следующим сообщением."));
            return;
        }
        Channel channel=global ? Channel.GLOBAL : senderChannel;
        if (global) e.message(Component.text(plain.substring(1).stripLeading()));
        else e.viewers().removeIf(a -> a instanceof Player p && !p.getUniqueId().equals(sender.getUniqueId())
            && channel(p)!=channel);

        Component role=role(sender);
        Component cosmetic = cosmeticPrefix(sender.getUniqueId());
        Component name = rank == DesertRank.PLAYER ? Component.text(sender.getName(), NamedTextColor.WHITE)
            : Component.text("[" + rank.name() + "] ", rank.color).append(rank.nickname(sender.getName()));
        Component prefix=channel.badge()
            .hoverEvent(HoverEvent.showText(Component.text(global ? "Видно всем игрокам" :
                channel == Channel.VIEWING ? "Видно другим наблюдателям"
                    : "Чат текущего режима. Нажми, чтобы написать в общий.")));
        Component label = channel == Channel.VIEWING ? prefix : prefix.clickEvent(ClickEvent.suggestCommand("!"));
        e.renderer((source,display,message,destination) -> Component.text().append(label).append(Component.space()).append(role)
            .append(cosmetic).append(name)
            .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
            .append(message.colorIfAbsent(NamedTextColor.WHITE)).build());
    }

    private Component cosmeticPrefix(UUID player) {
        if (!getServer().getPluginManager().isPluginEnabled("NexaPrefixes")) return Component.empty();
        PrefixProvider provider = getServer().getServicesManager().load(PrefixProvider.class);
        return provider == null ? Component.empty() : provider.prefix(player);
    }

    private static Component chatNotice(Channel channel, String message) {
        return Component.text().append(channel.badge()).append(Component.space())
            .append(Component.text(message, NamedTextColor.GRAY)).build();
    }

    private Channel channel(Player player) {
        return EventServerCore.get().games().desert().isWatching(player) ? Channel.VIEWING
            : channels.getOrDefault(player.getUniqueId(), Channel.OTHER);
    }

    private Component role(Player p) {
        if (p.hasPermission("eventchat.role.admin") || p.isOp())
            return Component.text("[Админ] ",NamedTextColor.RED);
        if (p.hasPermission("eventchat.role.moderator"))
            return Component.text("[Модератор] ",NamedTextColor.AQUA);
        if (p.hasPermission("events.donate.legend"))
            return Component.text("[LEGEND] ",NamedTextColor.GOLD);
        if (p.hasPermission("events.donate.mvp"))
            return Component.text("[MVP] ",NamedTextColor.AQUA);
        if (p.hasPermission("events.donate.vip"))
            return Component.text("[VIP] ",NamedTextColor.GREEN);
        return Component.empty();
    }
}
