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
        if (args.length >= 1 && args[0].equalsIgnoreCase("online")) { online(relay, out); return; }
        if (args.length >= 1 && Activity.handles(args[0])) { Activity.run(relay, args, out); return; }
        if (args.length >= 1 && (args[0].equalsIgnoreCase("users") || args[0].equalsIgnoreCase("search"))) {
            boolean pageOnly = args.length == 2 && args[1].matches("\\d+");
            users(relay, args.length > 1 && !pageOnly ? args[1] : "", pageOnly ? parseInt(args[1]) : args.length > 2 ? parseInt(args[2]) : 1, out);
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("whois")) {
            if (args.length < 2) { out.accept("/phonerelay whois <player>"); return; }
            whois(relay, args[1], out);
            return;
        }
        run2(relay, args, out);
    }

    private static int parseInt(String s) { try { return Math.max(1, Integer.parseInt(s)); } catch (Exception e) { return 1; } }

    /** everyone connected right now, and which server they're on (when they share it) */
    private static void online(RelayServer relay, Consumer<String> out) {
        java.util.List<Conn> list = new java.util.ArrayList<>(relay.online.values());
        list.removeIf(c -> c.name == null);
        list.sort(java.util.Comparator.comparing(c -> c.name.toLowerCase()));
        out.accept(list.size() + " phone" + (list.size() == 1 ? "" : "s") + " online:");
        for (Conn c : list) {
            String where = c.srv != null ? "  on " + c.srv : "";
            String st = c.status != null ? "  (" + c.status + ")" : "";
            out.accept(" - " + c.name + where + st + (c.udpAddr != null ? "  [udp]" : ""));
        }
    }

    /** everyone who has ever used the relay (or whose name contains the search), newest first, 20 a page */
    private static void users(RelayServer relay, String search, int page, Consumer<String> out) {
        String q = search.toLowerCase();
        java.util.List<java.util.Map.Entry<String, String>> list = new java.util.ArrayList<>();
        for (var e : relay.store.allNames().entrySet()) if (q.isEmpty() || e.getValue().toLowerCase().contains(q)) list.add(e);
        list.sort((a, b) -> {
            boolean ao = relay.online.containsKey(a.getKey()), bo = relay.online.containsKey(b.getKey());
            if (ao != bo) return ao ? -1 : 1;
            return Long.compare(relay.store.lastSeenAt(b.getKey()), relay.store.lastSeenAt(a.getKey()));
        });
        int pages = Math.max(1, (list.size() + 19) / 20);
        page = Math.min(page, pages);
        out.accept(list.size() + (q.isEmpty() ? " people have used the relay" : " match \"" + search + "\"") + (pages > 1 ? "  (page " + page + "/" + pages + ")" : "") + ":");
        for (int i = (page - 1) * 20; i < Math.min(list.size(), page * 20); i++) {
            var e = list.get(i);
            out.accept(" - " + e.getValue() + "  " + seen(relay, e.getKey()));
        }
        if (page < pages) out.accept("Next page: /phonerelay users " + (q.isEmpty() ? "" : search + " ") + (page + 1));
    }

    private static String seen(RelayServer relay, String uuid) {
        if (relay.online.containsKey(uuid)) return "online now";
        long t = relay.store.lastSeenAt(uuid);
        if (t == 0) return "last seen: a while ago";
        long m = (System.currentTimeMillis() - t) / 60000;
        if (m < 1) return "last seen just now";
        if (m < 60) return "last seen " + m + "m ago";
        if (m < 60 * 48) return "last seen " + (m / 60) + "h ago";
        return "last seen " + (m / 1440) + "d ago";
    }

    private static void whois(RelayServer relay, String name, Consumer<String> out) {
        String uuid = relay.store.uuidByName(name);
        if (uuid == null) {
            out.accept("Nobody called " + name + " has used the relay. Try /phonerelay search " + name);
            return;
        }
        Conn c = relay.online.get(uuid);
        out.accept(relay.store.name(uuid) + "  (" + uuid + ")");
        out.accept("  " + seen(relay, uuid) + (c != null && c.srv != null ? ", on " + c.srv : "") + (c != null && c.status != null ? ", status: " + c.status : ""));
        out.accept("  contacts: " + relay.store.contacts(uuid).size());
        if (relay.gram != null) { int[] g = relay.gram.stats(uuid); out.accept("  Instacraft: " + g[0] + " posts, " + g[1] + " followers, " + g[2] + " following"); }
        java.util.List<String> roles = relay.roles == null ? java.util.List.of() : relay.roles.list().getOrDefault(uuid, java.util.List.of());
        if (!roles.isEmpty()) out.accept("  roles: " + String.join(", ", roles));
        Activity.summary(relay, uuid, out);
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
            out.accept("/phonerelay total  - how many players have the phone mod (ever, now, lately)");
            out.accept("/phonerelay online  - who's connected right now");
            out.accept("/phonerelay users [search] [page]  - everyone who's used the relay");
            out.accept("/phonerelay whois <player>  - one person: last seen, contacts, posts, roles, activity");
            out.accept("/phonerelay sessions <player> [count]  - when they were on, and for how long");
            out.accept("/phonerelay activity [hours]  - everyone who was on lately, and the busiest times");
            out.accept("/phonerelay top [count]  - who's on the most");
            out.accept("/phonerelay new [days]  - players who joined for the first time");
            out.accept("/phonerelay timezone <zone>  - e.g. America/New_York, for the times shown");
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
