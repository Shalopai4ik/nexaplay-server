package ru.nexaplay.chimes;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class ChimeScheduler {
    private final Plugin plugin;

    ChimeScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    void global(Runnable work) {
        plugin.getServer().getGlobalRegionScheduler().execute(plugin, work);
    }

    ScheduledTask clock(Runnable work) {
        return plugin.getServer().getGlobalRegionScheduler().runAtFixedRate(plugin, task -> work.run(), 1, 1);
    }

    boolean player(Player player, Runnable work, Runnable retired) {
        return player.getScheduler().execute(plugin, work, retired, 1);
    }

    void region(Location location, Runnable work) {
        plugin.getServer().getRegionScheduler().execute(plugin, location, work);
    }

    void load(World world, int x, int z, Runnable work, Runnable failed) {
        world.getChunkAtAsync(x, z, true).whenComplete((chunk, error) -> {
            if (error != null || chunk == null || !plugin.isEnabled()) {
                failed.run();
                return;
            }
            region(new Location(world, x * 16, 0, z * 16), work);
        });
    }
}
