package dev.phonemod.relay;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

/**
 * Who's on and when: sessions (connect to disconnect), first join, total time, busiest hours.
 * Only connection times are kept, never what anyone says or sends.
 */
final class Activity {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE MMM d, h:mm a", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

    private Activity() {}

    static boolean handles(String cmd) {
        return switch (cmd.toLowerCase(Locale.ROOT)) { case "sessions", "activity", "top", "new", "timezone", "total", "count", "players" -> true; default -> false; };
    }

    static void run(RelayServer relay, String[] a, Consumer<String> out) {
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "sessions" -> {
                if (a.length < 2) { out.accept("/phonerelay sessions <player> [count]"); return; }
                String uuid = relay.store.uuidByName(a[1]);
                if (uuid == null) { out.accept("Nobody called " + a[1] + " has used the relay. Try /phonerelay search " + a[1]); return; }
                sessions(relay, uuid, a.length > 2 ? num(a[2], 10) : 10, out);
            }
            case "activity" -> activity(relay, a.length > 1 ? num(a[1], 24) : 24, out);
            case "top" -> top(relay, a.length > 1 ? num(a[1], 10) : 10, out);
            case "total", "count", "players" -> total(relay, out);
            case "new" -> newcomers(relay, a.length > 1 ? num(a[1], 7) : 7, out);
            case "timezone" -> {
                if (a.length < 2) { out.accept("Times are shown in " + relay.zone() + ". Change: /phonerelay timezone America/New_York"); return; }
                try {
                    ZoneId z = ZoneId.of(a[1]);
                    relay.setZone(z.getId());
                    out.accept("Times are now shown in " + z.getId() + " (it's " + TIME.format(ZonedDateTime.now(z)) + " there).");
                } catch (Exception e) {
                    out.accept("Unknown time zone. Examples: America/New_York, America/Chicago, America/Los_Angeles, Europe/London");
                }
            }
            default -> {}
        }
    }

    private static int num(String s, int def) { try { return Math.max(1, Math.min(1000, Integer.parseInt(s))); } catch (Exception e) { return def; } }

    static String when(RelayServer r, long ms) { return WHEN.format(Instant.ofEpochMilli(ms).atZone(r.zone())); }

    static String dur(long ms) {
        long m = Math.max(0, ms) / 60_000;
        if (m < 1) return "under a minute";
        if (m < 60) return m + "m";
        long h = m / 60;
        if (h < 48) return h + "h " + (m % 60) + "m";
        return (h / 24) + "d " + (h % 24) + "h";
    }

    private static String name(RelayServer r, String uuid) { return r.store.name(uuid); }

    /** the extra lines /phonerelay whois shows */
    static void summary(RelayServer r, String uuid, Consumer<String> out) {
        long first = r.store.firstSeenAt(uuid);
        if (first == 0) { out.accept("  activity: nothing recorded yet (it's recorded from PhoneRelay 1.23 on)"); return; }
        int joins = r.store.joinCount(uuid);
        long total = r.store.totalTime(uuid);
        out.accept("  first joined: " + DAY.format(Instant.ofEpochMilli(first).atZone(r.zone())) + "  (" + ago(first) + ")");
        out.accept("  joined " + joins + " time" + (joins == 1 ? "" : "s") + ", " + dur(total) + " in all"
            + (joins > 0 ? ", about " + dur(total / joins) + " each time" : ""));
        List<long[]> s = r.store.sessionsOf(uuid);
        String usual = usualHours(r, s);
        if (usual != null) out.accept("  usually on: " + usual);
        if (!s.isEmpty()) {
            out.accept("  recent:");
            for (int i = s.size() - 1, n = 0; i >= 0 && n < 3; i--, n++) out.accept("    " + line(r, s.get(i)));
            if (s.size() > 3) out.accept("  more: /phonerelay sessions " + name(r, uuid));
        }
    }

    private static String line(RelayServer r, long[] s) {
        if (s[1] == 0) return when(r, s[0]) + "  -> on now (" + dur(System.currentTimeMillis() - s[0]) + ")";
        ZonedDateTime a = Instant.ofEpochMilli(s[0]).atZone(r.zone()), b = Instant.ofEpochMilli(s[1]).atZone(r.zone());
        String end = a.toLocalDate().equals(b.toLocalDate()) ? TIME.format(b) : WHEN.format(b);
        return WHEN.format(a) + " - " + end + "  (" + dur(s[1] - s[0]) + ")";
    }

    private static String ago(long ms) {
        long d = (System.currentTimeMillis() - ms) / 86_400_000L;
        return d == 0 ? "today" : d == 1 ? "yesterday" : d + " days ago";
    }

    private static void sessions(RelayServer r, String uuid, int n, Consumer<String> out) {
        List<long[]> s = r.store.sessionsOf(uuid);
        if (s.isEmpty()) { out.accept(name(r, uuid) + " has no recorded sessions yet."); return; }
        out.accept(name(r, uuid) + "'s last " + Math.min(n, s.size()) + " session" + (s.size() == 1 ? "" : "s") + " (" + r.zone() + "):");
        for (int i = s.size() - 1, k = 0; i >= 0 && k < n; i--, k++) out.accept("  " + line(r, s.get(i)));
    }

    /** the hours someone is most often on, e.g. "evenings, mostly 7 PM - 10 PM" */
    private static String usualHours(RelayServer r, List<long[]> sessions) {
        long[] perHour = new long[24];
        long cutoff = System.currentTimeMillis() - 30L * 86_400_000L;
        for (long[] s : sessions) addHours(r, s, perHour, cutoff);
        long sum = 0;
        for (long v : perHour) sum += v;
        if (sum < 10 * 60_000L) return null;
        // the busiest 3-hour window
        int best = 0;
        long bestV = -1;
        for (int h = 0; h < 24; h++) {
            long v = perHour[h] + perHour[(h + 1) % 24] + perHour[(h + 2) % 24];
            if (v > bestV) { bestV = v; best = h; }
        }
        return hour(best) + " - " + hour((best + 3) % 24) + " (" + Math.round(bestV * 100.0 / sum) + "% of their time, last 30 days)";
    }

    private static void addHours(RelayServer r, long[] s, long[] perHour, long cutoff) {
        long start = Math.max(s[0], cutoff), end = s[1] == 0 ? System.currentTimeMillis() : s[1];
        if (end <= start) return;
        // walk through the session an hour at a time
        long t = start;
        while (t < end) {
            ZonedDateTime z = Instant.ofEpochMilli(t).atZone(r.zone());
            long nextHour = z.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli();
            long upto = Math.min(end, nextHour);
            perHour[z.getHour()] += upto - t;
            t = upto;
        }
    }

    private static String hour(int h) { return (h % 12 == 0 ? 12 : h % 12) + (h < 12 ? " AM" : " PM"); }

    private static void activity(RelayServer r, int hours, Consumer<String> out) {
        long since = System.currentTimeMillis() - hours * 3_600_000L;
        record Row(String uuid, long[] s) {}
        List<Row> rows = new ArrayList<>();
        Set<String> people = new HashSet<>();
        long[] perHour = new long[24];
        for (var e : r.store.allSessions().entrySet()) for (long[] s : e.getValue()) {
            if (s[1] != 0 && s[1] < since) continue;
            rows.add(new Row(e.getKey(), s));
            people.add(e.getKey());
        }
        for (var e : r.store.allSessions().entrySet()) for (long[] s : e.getValue()) addHours(r, s, perHour, System.currentTimeMillis() - 7L * 86_400_000L);
        rows.sort(Comparator.comparingLong(x -> x.s()[0]));
        out.accept(people.size() + " player" + (people.size() == 1 ? "" : "s") + " on in the last " + hours + "h (" + r.zone() + "):");
        int shown = 0;
        for (Row x : rows) {
            if (shown++ >= 40) { out.accept("  ... and " + (rows.size() - 40) + " more"); break; }
            out.accept("  " + name(r, x.uuid()) + ": " + line(r, x.s()));
        }
        // busiest hours this week, as a little bar chart
        long max = 0;
        for (long v : perHour) max = Math.max(max, v);
        if (max > 0) {
            out.accept("Busiest hours (last 7 days, total phone time):");
            for (int h = 0; h < 24; h++) {
                if (perHour[h] == 0) continue;
                int bars = (int) Math.round(perHour[h] * 20.0 / max);
                out.accept(String.format("  %5s %s %s", hour(h), "#".repeat(Math.max(1, bars)), dur(perHour[h])));
            }
        }
    }

    private static void top(RelayServer r, int n, Consumer<String> out) {
        List<String> all = new ArrayList<>(r.store.allNames().keySet());
        all.removeIf(u -> r.store.totalTime(u) <= 0);
        all.sort((a, b) -> Long.compare(r.store.totalTime(b), r.store.totalTime(a)));
        if (all.isEmpty()) { out.accept("No activity recorded yet."); return; }
        out.accept("Most time on the phone:");
        for (int i = 0; i < Math.min(n, all.size()); i++) {
            String u = all.get(i);
            out.accept(String.format("  %d. %s  %s  (%d join%s)%s", i + 1, name(r, u), dur(r.store.totalTime(u)), r.store.joinCount(u), r.store.joinCount(u) == 1 ? "" : "s",
                r.online.containsKey(u) ? "  [on now]" : ""));
        }
    }

    private static void newcomers(RelayServer r, int days, Consumer<String> out) {
        long since = System.currentTimeMillis() - days * 86_400_000L;
        List<String> list = new ArrayList<>();
        for (String u : r.store.allNames().keySet()) if (r.store.firstSeenAt(u) >= since) list.add(u);
        list.sort(Comparator.comparingLong(u -> -r.store.firstSeenAt(u)));
        out.accept(list.size() + " new player" + (list.size() == 1 ? "" : "s") + " in the last " + days + " day" + (days == 1 ? "" : "s") + ":");
        for (String u : list) out.accept("  " + name(r, u) + "  first joined " + when(r, r.store.firstSeenAt(u)));
    }

    /** how many people have the phone: ever, right now, and lately */
    private static void total(RelayServer r, Consumer<String> out) {
        long now = System.currentTimeMillis();
        Set<String> all = r.store.allNames().keySet();
        int day = 0, week = 0, month = 0, newWeek = 0;
        for (String u : all) {
            long last = r.online.containsKey(u) ? now : r.store.lastSeenAt(u);
            if (last >= now - 86_400_000L) day++;
            if (last >= now - 7 * 86_400_000L) week++;
            if (last >= now - 30 * 86_400_000L) month++;
            if (r.store.firstSeenAt(u) >= now - 7 * 86_400_000L) newWeek++;
        }
        long online = r.online.values().stream().filter(c -> c.uuid != null).count();
        out.accept("Players with the phone mod: " + all.size());
        out.accept("  online now: " + online);
        out.accept("  on in the last 24 hours: " + day);
        out.accept("  on in the last 7 days: " + week);
        out.accept("  on in the last 30 days: " + month);
        out.accept("  new this week: " + newWeek);
        out.accept("(\"lately\" counts are only complete from PhoneRelay 1.22 on, when last-seen times started being kept)");
    }
}
