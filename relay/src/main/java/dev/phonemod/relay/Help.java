package dev.phonemod.relay;

import java.util.*;
import java.util.function.Consumer;

/** /phonerelay help [topic or command]: every command, grouped, with an example for each. */
public final class Help {
    record Cmd(String name, String usage, String what, String example) {}
    record Group(String title, String key, List<Cmd> cmds) {}

    static final List<Group> GROUPS = List.of(
        new Group("Players", "players", List.of(
            new Cmd("total", "total", "how many players have the phone mod: ever, online now, lately, new this week", "total"),
            new Cmd("online", "online", "who's connected right now, and their status", "online"),
            new Cmd("users", "users [page]", "everyone who's ever used the phone, online first", "users 2"),
            new Cmd("search", "search <part of a name>", "find players by part of their name", "search steve"),
            new Cmd("whois", "whois <player>", "one player: last seen, contacts, posts, followers, roles, activity", "whois Steve"))),
        new Group("Activity", "activity", List.of(
            new Cmd("activity", "activity [hours]", "who was on lately (default 24h), and the busiest hours", "activity 48"),
            new Cmd("sessions", "sessions <player> [count]", "when a player was on, and for how long", "sessions Steve 20"),
            new Cmd("top", "top [count]", "who spends the most time on the phone", "top 10"),
            new Cmd("new", "new [days]", "players who joined for the first time (default 7 days)", "new 30"),
            new Cmd("timezone", "timezone <zone>", "the time zone times are shown in", "timezone America/New_York"))),
        new Group("Roles", "roles", List.of(
            new Cmd("role", "role add <player> <role> [#hex]", "give a tag shown next to their name on every phone (up to 4)", "role add Steve Content Creator"),
            new Cmd("role", "role remove <player> <role>", "take a role away", "role remove Steve Content Creator"),
            new Cmd("role", "role clear <player>", "take all of a player's roles away", "role clear Steve"),
            new Cmd("roles", "roles", "list everyone's roles", "roles"))),
        new Group("Discord app", "discord", List.of(
            new Cmd("discord", "discord <invite link>", "the server the Discord app opens ('off' to remove)", "discord https://discord.gg/yourcode"),
            new Cmd("discord", "discord", "show the current link", "discord"))),
        new Group("Instacraft moderation", "instacraft", List.of(
            new Cmd("deletepost", "deletepost <post id>", "remove one post", "deletepost 1a2b3c"),
            new Cmd("clearposts", "clearposts <player>", "remove all of a player's posts", "clearposts Steve"),
            new Cmd("gramban", "gramban <player>", "stop a player posting and commenting (run again to allow)", "gramban Steve"))),
        new Group("Relay", "relay", List.of(
            new Cmd("moveto", "moveto <host:port>", "send every phone to a new relay, e.g. after moving to Oracle ('off' to undo)", "moveto 123.45.67.89:25590"),
            new Cmd("help", "help [topic or command]", "this list, or the details of one part", "help roles")))
    );

    private Help() {}

    static void run(String[] a, boolean console, Consumer<String> out) {
        String p = console ? "phonerelay " : "/phonerelay ";
        if (a.length >= 2) {
            String q = a[1].toLowerCase(Locale.ROOT);
            for (Group g : GROUPS) if (g.key().equals(q) || g.title().toLowerCase(Locale.ROOT).startsWith(q)) { group(g, p, out); return; }
            List<Cmd> hits = new ArrayList<>();
            for (Group g : GROUPS) for (Cmd c : g.cmds()) if (c.name().equals(q)) hits.add(c);
            if (!hits.isEmpty()) {
                for (Cmd c : hits) {
                    out.accept(p + c.usage());
                    out.accept("   " + c.what());
                    out.accept("   e.g. " + p + c.example());
                }
                return;
            }
            out.accept("No help for '" + a[1] + "'. Topics: players, activity, roles, discord, instacraft, relay");
            return;
        }
        out.accept("=== NoxPhone relay commands ===  (details: " + p + "help <topic or command>)");
        for (Group g : GROUPS) {
            out.accept("-- " + g.title() + " (" + p + "help " + g.key() + ")");
            Set<String> seen = new LinkedHashSet<>();
            for (Cmd c : g.cmds()) if (seen.add(c.usage())) out.accept("  " + p + c.usage() + "  - " + c.what());
        }
    }

    private static void group(Group g, String p, Consumer<String> out) {
        out.accept("=== " + g.title() + " ===");
        for (Cmd c : g.cmds()) {
            out.accept(p + c.usage());
            out.accept("   " + c.what() + "   e.g. " + p + c.example());
        }
    }

    /** for tab completion: the command words */
    public static List<String> names() {
        Set<String> s = new TreeSet<>();
        for (Group g : GROUPS) for (Cmd c : g.cmds()) s.add(c.name());
        return new ArrayList<>(s);
    }
}
