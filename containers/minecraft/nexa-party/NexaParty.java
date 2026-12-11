import fr.xephi.authme.api.v3.AuthMeApi;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import ru.yourserver.events.EventServerCore;
import ru.yourserver.events.desertbr.EventParties;

public final class NexaParty extends JavaPlugin implements Listener, EventParties {
    private static final int LIMIT = 4;
    private static final long INVITE_TTL = TimeUnit.SECONDS.toNanos(60);
    private final Map<UUID, Party> memberships = new HashMap<>();
    private final Map<UUID, Map<UUID, Long>> invitations = new HashMap<>();
    private final Map<UUID, Long> lastChat = new HashMap<>();

    private static final class Party {
        UUID leader;
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();

        Party(UUID player) {
            leader = player;
            members.add(player);
        }
    }

    private static final class Menu implements InventoryHolder {
        private final Inventory inventory = Bukkit.createInventory(this, 27, Component.text("NexaPlay · Пати", NamedTextColor.AQUA));
        public Inventory getInventory() { return inventory; }
    }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServicesManager().register(EventParties.class, this, this, ServicePriority.Normal);
        getCommand("party").setExecutor(this);
        getCommand("party").setTabCompleter(this);
        Bukkit.getScheduler().runTaskTimer(this, this::prune, 100, 100);
    }

    @Override public void onDisable() {
        List.copyOf(memberships.keySet()).stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
            .forEach(player -> EventServerCore.get().games().desert().leaveQueue(player));
        memberships.clear();
        invitations.clear();
        lastChat.clear();
    }

    private boolean authenticated(Player player) {
        return player != null && player.isOnline() && AuthMeApi.getInstance().isAuthenticated(player);
    }

    private boolean inLobby(Player player) {
        return authenticated(player) && EventServerCore.get().lobby().isInLobby(player);
    }

    @Override public List<Player> entrants(Player requester) {
        if (!inLobby(requester)) return List.of();
        Party party = memberships.get(requester.getUniqueId());
        if (party == null) return List.of(requester);
        if (!party.leader.equals(requester.getUniqueId())) {
            tell(requester, "Вход в режим запускает лидер пати.");
            return List.of();
        }
        List<Player> group = party.members.stream().map(Bukkit::getPlayer).toList();
        if (group.stream().anyMatch(member -> !inLobby(member))) {
            tell(requester, "Для общего старта все участники должны быть в лобби.");
            return List.of();
        }
        return group;
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || !authenticated(player)) return true;
        String verb = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        String target = args.length > 1 ? args[1] : "";
        switch (verb) {
            case "", "list" -> open(player);
            case "invite" -> invite(player, target);
            case "accept", "deny" -> answer(player, target, verb.equals("accept"));
            case "leave" -> leave(player, false);
            case "disband" -> disband(player);
            case "kick", "promote" -> manage(player, target, verb.equals("promote"));
            case "chat" -> partyChat(player, args);
            default -> tell(player, "/party invite <ник> · accept · deny · leave · kick · promote · disband · chat");
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player) || !authenticated(player)) return List.of();
        if (args.length == 1) return List.of("invite", "accept", "deny", "leave", "kick", "promote", "disband", "chat")
            .stream().filter(verb -> verb.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length != 2) return List.of();
        String verb = args[0].toLowerCase(Locale.ROOT);
        var candidates = switch (verb) {
            case "invite" -> Bukkit.getOnlinePlayers().stream().filter(candidate -> !memberships.containsKey(candidate.getUniqueId()));
            case "accept", "deny" -> invitations.getOrDefault(player.getUniqueId(), Map.of()).keySet().stream().map(Bukkit::getPlayer);
            case "kick", "promote" -> {
                Party party = memberships.get(player.getUniqueId());
                yield party == null ? java.util.stream.Stream.<Player>empty() : party.members.stream().map(Bukkit::getPlayer);
            }
            default -> java.util.stream.Stream.<Player>empty();
        };
        return candidates.filter(this::authenticated).filter(candidate -> candidate != player).map(Player::getName)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).sorted().toList();
    }

    private void invite(Player player, String name) {
        if (!inLobby(player)) { tell(player, "Приглашения отправляются из лобби."); return; }
        Player target = Bukkit.getPlayerExact(name);
        if (!inLobby(target) || target == player) { tell(player, "Выбери другого игрока в лобби."); return; }
        UUID id = player.getUniqueId();
        if (memberships.containsKey(target.getUniqueId())) { tell(player, "Этот игрок уже в пати."); return; }
        Party party = memberships.get(id);
        if (party != null && !party.leader.equals(id)) { tell(player, "Приглашает лидер пати."); return; }
        if (party != null && party.members.size() >= LIMIT) { tell(player, "В пати уже четыре игрока."); return; }
        long now = System.nanoTime();
        Map<UUID, Long> incoming = invitations.computeIfAbsent(target.getUniqueId(), key -> new HashMap<>());
        if (incoming.containsKey(id) && incoming.get(id) - now > 0) { tell(player, "Приглашение уже отправлено."); return; }
        incoming.put(id, now + INVITE_TTL);
        tell(player, "Приглашение отправлено игроку " + target.getName() + ".");
        target.sendMessage(Component.text("Пати · " + player.getName() + " приглашает тебя. ", NamedTextColor.AQUA)
            .append(Component.text("[Принять] ", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/party accept " + player.getName())))
            .append(Component.text("[Отклонить]", NamedTextColor.GRAY).clickEvent(ClickEvent.runCommand("/party deny " + player.getName()))));
    }

    private void answer(Player player, String name, boolean accepted) {
        UUID id = player.getUniqueId();
        Map<UUID, Long> incoming = invitations.get(id);
        if (incoming == null) { tell(player, "У тебя нет приглашений."); return; }
        Player host = name.isEmpty() && incoming.size() == 1 ? Bukkit.getPlayer(incoming.keySet().iterator().next()) : Bukkit.getPlayerExact(name);
        if (host == null) { tell(player, "Укажи ник пригласившего игрока."); return; }
        UUID leader = host.getUniqueId();
        Long expires = incoming.remove(leader);
        if (expires == null || expires - System.nanoTime() <= 0) { tell(player, "Приглашение истекло."); return; }
        if (!accepted) { tell(player, "Приглашение отклонено."); return; }
        if (!inLobby(player) || !inLobby(host) || memberships.containsKey(id)) {
            tell(player, "Чтобы принять приглашение, нужно быть свободным игроком в лобби.");
            return;
        }
        Party party = memberships.get(leader);
        if (party != null && (!party.leader.equals(leader) || party.members.size() >= LIMIT)) {
            tell(player, "Это пати уже недоступно.");
            return;
        }
        if (party == null) {
            party = new Party(leader);
            memberships.put(leader, party);
        }
        EventServerCore.get().games().desert().leaveQueue(host);
        EventServerCore.get().games().desert().leaveQueue(player);
        party.members.add(id);
        memberships.put(id, party);
        invitations.remove(id);
        broadcast(party, player.getName() + " в пати.");
    }

    private void manage(Player player, String name, boolean promote) {
        Party party = leaderParty(player);
        if (party == null) return;
        Player target = Bukkit.getPlayerExact(name);
        if (target == null || target == player || !party.members.contains(target.getUniqueId())) {
            tell(player, "Укажи другого участника своей пати.");
            return;
        }
        if (promote) {
            withdrawInvites(player.getUniqueId());
            party.leader = target.getUniqueId();
            broadcast(party, "Новый лидер · " + target.getName());
        } else {
            leave(target, false);
            tell(player, target.getName() + " исключён из пати.");
        }
    }

    private Party leaderParty(Player player) {
        Party party = memberships.get(player.getUniqueId());
        if (party != null && party.leader.equals(player.getUniqueId())) return party;
        tell(player, "Это действие доступно лидеру пати.");
        return null;
    }

    private void disband(Player player) {
        Party party = leaderParty(player);
        if (party == null) return;
        EventServerCore.get().games().desert().leaveQueue(player);
        broadcast(party, "Пати распущена.");
        party.members.forEach(memberships::remove);
        withdrawInvites(player.getUniqueId());
    }

    private void leave(Player player, boolean disconnected) {
        UUID id = player.getUniqueId();
        Party party = memberships.remove(id);
        if (party == null) {
            if (!disconnected) tell(player, "Ты пока без пати.");
            return;
        }
        EventServerCore.get().games().desert().leaveQueue(player);
        party.members.remove(id);
        if (party.leader.equals(id) && !party.members.isEmpty()) party.leader = party.members.iterator().next();
        if (party.members.size() <= 1) {
            broadcast(party, "Пати распущена. Остался один участник.");
            party.members.forEach(memberships::remove);
            withdrawInvites(party.leader);
        } else {
            broadcast(party, player.getName() + " вышел. Лидер · " + Bukkit.getOfflinePlayer(party.leader).getName());
        }
        withdrawInvites(id);
        if (!disconnected) tell(player, "Ты вышел из пати.");
    }

    private void partyChat(Player player, String[] args) {
        Party party = memberships.get(player.getUniqueId());
        if (party == null || args.length < 2) { tell(player, "Используй /party chat <текст> внутри своей группы."); return; }
        UUID id = player.getUniqueId();
        long now = System.nanoTime();
        long previous = lastChat.getOrDefault(id, now - TimeUnit.SECONDS.toNanos(1));
        if (now - previous < TimeUnit.MILLISECONDS.toNanos(750)) return;
        lastChat.put(id, now);
        broadcast(party, player.getName() + " » " + String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        leave(player, true);
        invitations.remove(player.getUniqueId());
        lastChat.remove(player.getUniqueId());
        withdrawInvites(player.getUniqueId());
    }

    private void withdrawInvites(UUID sender) {
        invitations.values().forEach(incoming -> incoming.remove(sender));
    }

    private void prune() {
        long now = System.nanoTime();
        invitations.values().removeIf(incoming -> {
            incoming.values().removeIf(expires -> expires - now <= 0);
            return incoming.isEmpty();
        });
    }

    private void open(Player player) {
        if (!authenticated(player)) return;
        Menu menu = new Menu();
        Party party = memberships.get(player.getUniqueId());
        int slot = 9;
        if (party != null) for (UUID id : party.members) {
            Player member = Bukkit.getPlayer(id);
            if (member == null) continue;
            ItemStack head = icon(Material.PLAYER_HEAD, member.getName(), party.leader.equals(id) ? "Лидер" : "Участник");
            head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(member));
            menu.inventory.setItem(slot++, head);
        }
        menu.inventory.setItem(4, icon(Material.NAME_TAG, "Пригласить игрока", "/party invite <ник> · до 4 игроков"));
        if (party != null) {
            menu.inventory.setItem(13, icon(Material.PAPER, "Чат пати", "/party chat <текст>"));
            menu.inventory.setItem(15, icon(Material.GOLDEN_SWORD, "В пустыню", "Открыть меню очереди"));
            menu.inventory.setItem(16, icon(Material.REDSTONE_LAMP, "Кровавая луна", "Начать матч группой"));
            menu.inventory.setItem(22, icon(Material.RED_DYE, "Покинуть пати", "Лидер передаёт управление следующему участнику"));
        }
        menu.inventory.setItem(26, icon(Material.BARRIER, "Закрыть", ""));
        player.openInventory(menu.inventory);
    }

    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !event.isLeftClick()) return;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= menu.inventory.getSize() || menu.inventory.getItem(slot) == null) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!authenticated(player) || player.getOpenInventory().getTopInventory() != menu.inventory) return;
            switch (slot) {
                case 4 -> {
                    player.closeInventory();
                    player.sendMessage(Component.text("Пригласить игрока", NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.suggestCommand("/party invite ")));
                }
                case 13 -> {
                    player.closeInventory();
                    player.sendMessage(Component.text("Открыть чат пати", NamedTextColor.AQUA)
                        .clickEvent(ClickEvent.suggestCommand("/party chat ")));
                }
                case 15 -> { if (inLobby(player)) EventServerCore.get().games().desert().openMenu(player, false); }
                case 16 -> EventParties.enterBlood(player);
                case 22 -> { leave(player, false); open(player); }
                case 26 -> player.closeInventory();
                default -> { }
            }
        });
    }

    @EventHandler public void drag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }

    private ItemStack icon(Material material, String title, String help) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Component.text(title, NamedTextColor.AQUA));
            if (!help.isEmpty()) meta.lore(List.of(Component.text(help, NamedTextColor.GRAY)));
        });
        return item;
    }

    private void broadcast(Party party, String message) {
        for (UUID id : party.members) {
            Player player = Bukkit.getPlayer(id);
            if (authenticated(player)) tell(player, message);
        }
    }

    private void tell(Player player, String text) {
        player.sendMessage(Component.text("Пати · ", NamedTextColor.AQUA).append(Component.text(text, NamedTextColor.WHITE)));
    }
}
