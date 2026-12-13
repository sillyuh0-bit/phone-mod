package dev.phonemod.relay.plugin;

import dev.phonemod.relay.RelayServer;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Runs the phone relay inside a Paper server, for hosts where you can't start a separate program.
 * Give it its own port: plugins/PhoneRelay/relay.properties.
 */
public final class RelayPlugin extends JavaPlugin {
    private RelayServer relay;

    @Override
    public void onEnable() {
        try {
            relay = new RelayServer(getDataFolder().toPath(), 25036);
        } catch (Exception e) {
            getLogger().severe("Could not start the phone relay: " + e);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                relay.run();
            } catch (Exception e) {
                getLogger().severe("Phone relay stopped: " + e + "  (Is port " + relay.port()
                    + " allocated to this server? Set it in plugins/PhoneRelay/relay.properties)");
            }
        }, "phone-relay");
        t.setDaemon(true);
        t.start();
        getLogger().info("Phone relay starting on port " + relay.port()
            + ". Phones connect to <this server's address>:" + relay.port());
    }

    /** /phonerelay deletepost <id> | clearposts <player> | gramban <player> */
    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command command, String label, String[] args) {
        if (relay == null || relay.gram == null) { sender.sendMessage("The phone relay isn't running."); return true; }
        if (args.length < 2) {
            sender.sendMessage("/phonerelay deletepost <post id>  - remove one Gram post");
            sender.sendMessage("/phonerelay clearposts <player>  - remove all of a player's Gram posts");
            sender.sendMessage("/phonerelay gramban <player>  - stop / allow a player posting on Gram");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "deletepost" -> sender.sendMessage(relay.gram.deletePost(args[1]) ? "Post deleted." : "No post with that id.");
            case "clearposts", "gramban" -> {
                String uuid = relay.store.uuidByName(args[1]);
                if (uuid == null) { sender.sendMessage("No phone user called " + args[1] + "."); return true; }
                if (args[0].equalsIgnoreCase("clearposts")) sender.sendMessage("Removed " + relay.gram.clear(uuid) + " posts by " + args[1] + ".");
                else sender.sendMessage(args[1] + (relay.gram.toggleBan(uuid) ? " can no longer post on Gram." : " can post on Gram again."));
            }
            default -> sender.sendMessage("Unknown: " + args[0]);
        }
        return true;
    }

    @Override
    public void onDisable() {
        if (relay != null) relay.stop();
    }
}
