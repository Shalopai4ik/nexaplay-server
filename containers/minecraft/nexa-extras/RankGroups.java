import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.PermissionNode;
import net.luckperms.api.node.types.PrefixNode;
import net.luckperms.api.node.types.WeightNode;
import org.bukkit.Bukkit;
import ru.yourserver.events.desertbr.DesertRank;

final class RankGroups {
    private RankGroups() {}

    static void setup(NexaExtras plugin) {
        LuckPerms api = Bukkit.getServicesManager().load(LuckPerms.class);
        if (api == null) return;
        var groups = api.getGroupManager();
        CompletableFuture<Void> awaiting = CompletableFuture.completedFuture(null);
        String previousSupport = null;
        int supportWeight = 20;
        for (String level : java.util.List.of("vip", "mvp", "legend")) {
            String groupName = "support-" + level;
            awaiting = install(awaiting, groups, groupName, supportWeight++, previousSupport, "nexaplay.perks." + level, null);
            previousSupport = groupName;
        }
        String previousRank = null;
        for (DesertRank rank : DesertRank.values()) {
            if (rank == DesertRank.PLAYER) continue;
            String groupName = rank.name().toLowerCase(Locale.ROOT) + "-nexa";
            awaiting = install(awaiting, groups, groupName, 30 + rank.ordinal(), previousRank, rank.permission(),
                "&#" + Integer.toHexString(rank.color.value()) + "[" + rank.name() + "] ");
            previousRank = groupName;
        }
        awaiting = install(awaiting, groups, "moderator", 80, null, null, null);
        awaiting = install(awaiting, groups, "admin", 100, previousRank, "*", null);
        awaiting = install(awaiting, groups, "op", 110, "admin", "*", null);
        awaiting.whenComplete((ignored, error) -> {
            if (error == null) plugin.getLogger().info("NexaPlay privilege hierarchy ready");
            else plugin.getLogger().log(Level.SEVERE, "Could not initialize NexaPlay privilege hierarchy", error);
        });
    }

    private static CompletableFuture<Void> install(CompletableFuture<Void> awaiting,
            net.luckperms.api.model.group.GroupManager groups, String name, int weight, String parent,
            String permission, String prefix) {
        return awaiting.thenCompose(ignored -> groups.createAndLoadGroup(name)).thenCompose(group -> {
            boolean changed = false;
            if (group.getWeight().orElse(-1) != weight) {
                group.data().clear(NodeType.WEIGHT::matches);
                group.data().add(WeightNode.builder(weight).build());
                changed = true;
            }
            if (parent != null) changed |= group.data().add(InheritanceNode.builder(parent).build()).wasSuccessful();
            if (permission != null) changed |= group.data().add(PermissionNode.builder(permission).build()).wasSuccessful();
            if (prefix != null && group.getNodes(NodeType.PREFIX).isEmpty()) {
                group.data().add(PrefixNode.builder(prefix, weight).build());
                changed = true;
            }
            return changed ? groups.saveGroup(group) : CompletableFuture.completedFuture(null);
        });
    }
}
