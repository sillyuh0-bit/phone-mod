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

    /** tab completion: commands, then player names / sub-commands */
    @Override
    public java.util.List<String> onTabComplete(org.bukkit.command.CommandSender sender, org.bukkit.command.Command command, String alias, String[] args) {
        java.util.List<String> opts = new java.util.ArrayList<>();
        if (args.length == 1) opts.addAll(dev.phonemod.relay.Help.names());
        else if (args.length == 2 && args[0].equalsIgnoreCase("role")) opts.addAll(java.util.List.of("add", "remove", "clear"));
        else if (args.length == 2 && args[0].equalsIgnoreCase("help")) opts.addAll(java.util.List.of("players", "activity", "roles", "discord", "instacraft", "relay"));
        else if (relay != null && ((args.length == 2 && java.util.List.of("whois", "sessions", "clearposts", "gramban", "search").contains(args[0].toLowerCase()))
            || (args.length == 3 && args[0].equalsIgnoreCase("role")))) opts.addAll(relay.store.allNames().values());
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        opts.removeIf(o -> !o.toLowerCase().startsWith(last));
        java.util.Collections.sort(opts);
        return opts.size() > 50 ? opts.subList(0, 50) : opts;
    }

    @Override
    public void onDisable() {
        if (relay != null) relay.stop();
    }
}
