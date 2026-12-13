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
        if (relay == null || relay.gram == null || relay.roles == null) { sender.sendMessage("The phone relay isn't running."); return true; }
        if (args.length >= 1 && args[0].equalsIgnoreCase("discord")) {
            if (args.length < 2) {
                String d = relay.roles.discord();
                sender.sendMessage(d.isEmpty() ? "No Discord link set. /phonerelay discord <invite link>  (or 'off')" : "Discord link: " + d);
            } else if (args[1].equalsIgnoreCase("off") || args[1].equalsIgnoreCase("clear")) {
                relay.roles.setDiscord("");
                sender.sendMessage("Discord link removed.");
            } else {
                relay.roles.setDiscord(args[1]);
                sender.sendMessage("Discord app now opens " + args[1]);
            }
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("roles")) {
            var all = relay.roles.list();
            if (all.isEmpty()) sender.sendMessage("Nobody has a role yet. /phonerelay role add <player> <role>");
            all.forEach((u, l) -> sender.sendMessage(relay.store.name(u) + ": " + String.join(", ", l)));
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("role")) {
            if (args.length < 3) {
                sender.sendMessage("/phonerelay role add <player> <role...> [#RRGGBB]  - e.g. role add Steve Content Creator");
                sender.sendMessage("/phonerelay role remove <player> <role...>");
                sender.sendMessage("/phonerelay role clear <player>");
                sender.sendMessage("/phonerelay roles  - list everyone's roles");
                return true;
            }
            String uuid = relay.store.uuidByName(args[2]);
            if (uuid == null) { sender.sendMessage("No phone user called " + args[2] + " (they need to have used the phone once)."); return true; }
            String who = relay.store.name(uuid);
            String text = args.length > 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)).trim() : "";
            Integer color = null;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s*#([0-9a-fA-F]{6})$").matcher(text);
            if (m.find()) { color = 0xFF000000 | Integer.parseInt(m.group(1), 16); text = text.substring(0, m.start()).trim(); }
            switch (args[1].toLowerCase()) {
                case "add" -> {
                    if (text.isEmpty() || text.length() > 24) { sender.sendMessage("Give a role of 1-24 characters."); return true; }
                    sender.sendMessage(relay.roles.add(uuid, text, color) ? who + " now has the role " + text + "." : who + " already has that role, or has 4 roles.");
                }
                case "remove" -> sender.sendMessage(relay.roles.remove(uuid, text) ? "Removed " + text + " from " + who + "." : who + " doesn't have that role.");
                case "clear" -> sender.sendMessage(relay.roles.remove(uuid, null) ? "Cleared " + who + "'s roles." : who + " has no roles.");
                default -> sender.sendMessage("Use add, remove or clear.");
            }
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage("/phonerelay role add <player> <role>  - a tag next to their name on every phone");
            sender.sendMessage("/phonerelay discord <invite link>  - what the Discord app opens");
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
