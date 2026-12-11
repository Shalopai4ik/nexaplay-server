package ru.yourserver.events.desertbr;

import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import ru.yourserver.events.EventServerCore;

public interface EventParties {
    List<Player> entrants(Player requester);

    static List<Player> forEntry(Player requester) {
        EventParties parties = Bukkit.getServicesManager().load(EventParties.class);
        return parties == null ? List.of(requester) : parties.entrants(requester);
    }

    static void enterBlood(Player requester) {
        var games = EventServerCore.get().games();
        List<Player> group = forEntry(requester);
        var blood = games.bloodMoon();
        boolean alreadyRunning = blood.running();
        var entered = new java.util.ArrayList<Player>();
        for (Player member : group) {
            member.closeInventory();
            if (blood.running()) blood.join(member);
            else blood.start(member);
            if (blood.players().contains(member)) entered.add(member);
            if (!blood.players().contains(member) || member.getWorld() != blood.world()) {
                entered.forEach(blood::leave);
                if (!alreadyRunning && blood.players().isEmpty()) blood.stop();
                requester.sendMessage(net.kyori.adventure.text.Component.text("Не удалось собрать всю пати в Кровавой луне."));
                return;
            }
        }
    }
}
