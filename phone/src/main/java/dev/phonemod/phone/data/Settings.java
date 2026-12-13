package dev.phonemod.phone.data;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Everything the Settings app can change. Saved to .minecraft/phone/settings.json */
public final class Settings {
    private static Settings instance;

    public String relay = "";
    public boolean darkMode = false;
    /** built-in wallpaper id ("w:aurora") or a photo file name ("p:2026-12-07_17-20-11.png") */
    public String wallpaper = "w:meadow";
    public String lockWallpaper = "same";
    public int caseColor = 0xFFD8202A;
    public boolean lockScreen = true;
    public boolean use24h = false;
    public boolean rightHand = false;
    public float heldSize = 1.0f;
    public boolean notifyWhenAway = true;
    public boolean sounds = true;
    public boolean keyClicks = true;
    /** Do Not Disturb: 0 off, 1 quieter (muffled), 2 silent */
    public int dnd = 0;
    /** "default" or a music disc name, e.g. "cat" */
    public String ringtone = "default";
    /** the old "performance mode": gone (it made the phone look worse); never saved, always off */
    public transient boolean performance = false;
    /** Low Power Mode (Control Center): the pretend battery lasts longer */
    public boolean lowPower = false;
    /** camera / FaceTime picture: 0 low, 1 medium, 2 high (how often it updates and how sharp it is) */
    public int cameraQuality = 2;
    /** FaceTime video sent: 0 data saver, 1 standard, 2 HD */
    public int callVideoQuality = 2;

    /** the camera quality actually used */
    public int callQ() { return Math.max(0, Math.min(2, callVideoQuality)); }
    public int camQ() { return Math.max(0, Math.min(2, cameraQuality)); }
    /** put the phone away when you get hit */
    public boolean putAwayWhenHit = true;
    /** draw a second cursor of our own over the phone (off unless you turn it on with its key) */
    public boolean secondCursor = false;
    public float callVolume = 1.0f;
    /** the phone's own sounds (Control Center slider) */
    public float volume = 1.0f;
    /** the phone screen's brightness (Control Center slider) */
    public float brightness = 1.0f;
    public boolean shareServer = true;
    public boolean showFps = false;
    public Set<String> installed = new HashSet<>();
    /** Videos app: pages watched lately, newest first ("url\ttitle") */
    public java.util.List<String> videoRecent = new java.util.ArrayList<>();
    /** Snapcraft: the streak with each friend last time we looked (to say when one grows or ends) */
    public java.util.Map<String, Integer> snapStreaks = new java.util.HashMap<>();
    /** Maps: waypoints when Xaero's Minimap isn't installed ("server|dim\tname\tx\ty\tz\tcolour") */
    public java.util.List<String> mapWaypoints = new java.util.ArrayList<>();
    /** favourite photos (file names) */
    public Set<String> favorites = new HashSet<>();
    /** most recently used emoji, newest first */
    public java.util.List<Integer> recentEmoji = new java.util.ArrayList<>();
    /** a ringtone of their own for some contacts: uuid -> ringtone id */
    public java.util.Map<String, String> contactRingtones = new java.util.HashMap<>();
    /** pretend battery, 0..100 */
    public float battery = 100f;
    /** lock screen clock: font (index into G.CLOCK_FONTS) and colour */
    public int lockFont = 0;
    public int lockColor = 0xFFFFFFFF;
    /** lock screen widgets under the clock: up to four small ones ("battery", "weather", "alarm", "date", "music", "photos") */
    public java.util.List<String> lockWidgets = new java.util.ArrayList<>(java.util.List.of("weather", "battery"));
    /** home screen widgets, in order: "type:size" (size s = 2x2, m = 4x2), e.g. "clock:s" */
    public java.util.List<String> homeWidgets = new java.util.ArrayList<>(java.util.List.of("clock:s", "weather:s"));

    public static Settings get() {
        if (instance == null) {
            instance = Json.read(Json.dir().resolve("settings.json"), Settings.class, null);
            if (instance == null) {
                instance = new Settings();
                instance.relay = defaultRelay();
            }
            if (instance.installed == null) instance.installed = new HashSet<>();
            if (instance.favorites == null) instance.favorites = new HashSet<>();
            if (instance.videoRecent == null) instance.videoRecent = new java.util.ArrayList<>();
            if (instance.snapStreaks == null) instance.snapStreaks = new java.util.HashMap<>();
            if (instance.mapWaypoints == null) instance.mapWaypoints = new java.util.ArrayList<>();
            if (instance.recentEmoji == null) instance.recentEmoji = new java.util.ArrayList<>();
            if (instance.contactRingtones == null) instance.contactRingtones = new java.util.HashMap<>();
            if (instance.lockWidgets == null) instance.lockWidgets = new java.util.ArrayList<>();
            if (instance.homeWidgets == null) instance.homeWidgets = new java.util.ArrayList<>();
            if (instance.lockColor == 0) instance.lockColor = 0xFFFFFFFF;
            // nothing typed in yet: use the relay built into the jar
            if (instance.relay == null || instance.relay.isBlank()) instance.relay = defaultRelay();
        }
        return instance;
    }

    public void save() {
        Json.writeAsync(Json.dir().resolve("settings.json"), this);
    }

    /** a relay address baked into the jar (assets/phone/default_relay.txt), if any */
    private static String defaultRelay() {
        try (InputStream in = Settings.class.getResourceAsStream("/assets/phone/default_relay.txt")) {
            if (in == null) return "";
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }
}
