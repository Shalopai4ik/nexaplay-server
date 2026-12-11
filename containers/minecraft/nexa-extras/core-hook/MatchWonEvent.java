package ru.yourserver.events;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Collection;
import java.util.List;

public final class MatchWonEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String mode;
    private final List<Player> winners;

    private MatchWonEvent(String mode, Collection<Player> winners) {
        this.mode = mode;
        this.winners = List.copyOf(winners);
    }

    public String mode() { return mode; }
    public List<Player> winners() { return winners; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }

    public static void publish(String mode, Collection<Player> winners) {
        Bukkit.getPluginManager().callEvent(new MatchWonEvent(mode, winners));
    }
}
