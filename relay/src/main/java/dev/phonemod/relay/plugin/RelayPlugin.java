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

    /** /phonerelay ... (see Admin) */
    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command command, String label, String[] args) {
        dev.phonemod.relay.Admin.run(relay, args, sender::sendMessage);
        return true;
    }

    @Override
    public void onDisable() {
        if (relay != null) relay.stop();
    }
}
