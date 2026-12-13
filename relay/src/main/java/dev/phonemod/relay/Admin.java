package dev.phonemod.relay;

import java.util.function.Consumer;

/**
 * The relay's admin commands, the same in the plugin (/phonerelay ...) and on a standalone relay's console
 * (phonerelay ...): roles, the Discord link, Gram moderation, moving to another host.
 */
public final class Admin {
    private Admin() {}

    public static void run(RelayServer relay, String[] args, Consumer<String> out) {
        if (relay == null) { out.accept("The phone relay isn't running."); return; }
        if (args.length >= 1 && args[0].equalsIgnoreCase("moveto")) {
            if (args.length < 2) {
                String r = relay.redirect();
                out.accept(r.isEmpty() ? "Not moved. /phonerelay moveto <host:port>  sends every phone to a new relay ('off' to stop)" : "Phones are being sent to " + r);
            } else if (args[1].equalsIgnoreCase("off")) {
                relay.setRedirect("");
                out.accept("Stopped sending phones elsewhere; this relay works normally again.");
            } else {
                relay.setRedirect(args[1]);
                out.accept("Every phone that connects here now switches to " + args[1] + " (and remembers it). Phones online now are moved too.");
            }
            return;
        }
        run2(relay, args, out);
    }

    private static void run2(RelayServer relay, String[] args, Consumer<String> out) {
        if (relay.gram == null || relay.roles == null) { out.accept("The phone relay isn't running."); return; }
        if (args.length >= 1 && args[0].equalsIgnoreCase("discord")) {
            if (args.length < 2) {
                String d = relay.roles.discord();
                out.accept(d.isEmpty() ? "No Discord link set. /phonerelay discord <invite link>  (or 'off')" : "Discord link: " + d);
            } else if (args[1].equalsIgnoreCase("off") || args[1].equalsIgnoreCase("clear")) {
                relay.roles.setDiscord("");
                out.accept("Discord link removed.");
            } else {
                relay.roles.setDiscord(args[1]);
                out.accept("Discord app now opens " + args[1]);
            }
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("roles")) {
            var all = relay.roles.list();
            if (all.isEmpty()) out.accept("Nobody has a role yet. /phonerelay role add <player> <role>");
            all.forEach((u, l) -> out.accept(relay.store.name(u) + ": " + String.join(", ", l)));
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("role")) {
            if (args.length < 3) {
                out.accept("/phonerelay role add <player> <role...> [#RRGGBB]  - e.g. role add Steve Content Creator");
                out.accept("/phonerelay role remove <player> <role...>");
                out.accept("/phonerelay role clear <player>");
                out.accept("/phonerelay roles  - list everyone's roles");
                return;
            }
            String uuid = relay.store.uuidByName(args[2]);
            if (uuid == null) { out.accept("No phone user called " + args[2] + " (they need to have used the phone once)."); return; }
            String who = relay.store.name(uuid);
            String text = args.length > 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)).trim() : "";
            Integer color = null;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s*#([0-9a-fA-F]{6})$").matcher(text);
            if (m.find()) { color = 0xFF000000 | Integer.parseInt(m.group(1), 16); text = text.substring(0, m.start()).trim(); }
            switch (args[1].toLowerCase()) {
                case "add" -> {
                    if (text.isEmpty() || text.length() > 24) { out.accept("Give a role of 1-24 characters."); return; }
                    out.accept(relay.roles.add(uuid, text, color) ? who + " now has the role " + text + "." : who + " already has that role, or has 4 roles.");
                }
                case "remove" -> out.accept(relay.roles.remove(uuid, text) ? "Removed " + text + " from " + who + "." : who + " doesn't have that role.");
                case "clear" -> out.accept(relay.roles.remove(uuid, null) ? "Cleared " + who + "'s roles." : who + " has no roles.");
                default -> out.accept("Use add, remove or clear.");
            }
            return;
        }
        if (args.length < 2) {
            out.accept("/phonerelay role add <player> <role>  - a tag next to their name on every phone");
            out.accept("/phonerelay discord <invite link>  - what the Discord app opens");
            out.accept("/phonerelay roles  - everyone's roles");
            out.accept("/phonerelay moveto <host:port>  - send every phone to a new relay (moving hosts)");
            out.accept("/phonerelay deletepost <post id>  - remove one Gram post");
            out.accept("/phonerelay clearposts <player>  - remove all of a player's Gram posts");
            out.accept("/phonerelay gramban <player>  - stop / allow a player posting on Gram");
            return;
        }
        switch (args[0].toLowerCase()) {
            case "deletepost" -> out.accept(relay.gram.deletePost(args[1]) ? "Post deleted." : "No post with that id.");
            case "clearposts", "gramban" -> {
                String uuid = relay.store.uuidByName(args[1]);
                if (uuid == null) { out.accept("No phone user called " + args[1] + "."); return; }
                if (args[0].equalsIgnoreCase("clearposts")) out.accept("Removed " + relay.gram.clear(uuid) + " posts by " + args[1] + ".");
                else out.accept(args[1] + (relay.gram.toggleBan(uuid) ? " can no longer post on Gram." : " can post on Gram again."));
            }
            default -> out.accept("Unknown: " + args[0]);
        }
        return;
        }
}
