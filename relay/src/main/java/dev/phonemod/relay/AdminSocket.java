package dev.phonemod.relay;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Properties;

/**
 * Lets "phonerelay role add ..." typed on the server reach a standalone relay running in the background.
 * Only listens on 127.0.0.1, and needs the secret in .admin-token (readable only on that machine).
 */
final class AdminSocket {
    private AdminSocket() {}

    static int port(Path base) {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(base.resolve("relay.properties"))) { p.load(in); } catch (IOException ignored) {}
        int main = Integer.parseInt(p.getProperty("port", "25590").trim());
        return Integer.parseInt(p.getProperty("admin-port", String.valueOf(main + 1)).trim());
    }

    static void start(RelayServer relay, Path base) {
        try {
            Path tf = base.resolve(".admin-token");
            String token;
            if (Files.exists(tf)) token = Files.readString(tf).trim();
            else {
                byte[] b = new byte[24];
                new SecureRandom().nextBytes(b);
                token = HexFormat.of().formatHex(b);
                Files.writeString(tf, token);
                try { Files.setPosixFilePermissions(tf, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")); } catch (Exception ignored) {}
            }
            ServerSocket ss = new ServerSocket(port(base), 8, InetAddress.getLoopbackAddress());
            final String tok = token;
            Thread t = new Thread(() -> {
                while (true) {
                    try (Socket s = ss.accept()) {
                        s.setSoTimeout(5000);
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
                        if (!tok.equals(in.readLine())) { out.println("Wrong admin token."); continue; }
                        String line = in.readLine();
                        if (line == null || line.isBlank()) continue;
                        Admin.run(relay, line.trim().split("\\s+"), out::println);
                    } catch (Exception e) {
                        if (ss.isClosed()) return;
                    }
                }
            }, "relay-admin");
            t.setDaemon(true);
            t.start();
        } catch (Exception e) {
            System.err.println("[relay] admin commands unavailable: " + e);
        }
    }

    /** sends one command to the running relay and prints what it says */
    static int client(Path base, String[] args) {
        if (args.length == 0) args = new String[]{"help"};
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port(base))) {
            String token = Files.readString(base.resolve(".admin-token")).trim();
            PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
            out.println(token);
            out.println(String.join(" ", args));
            s.shutdownOutput();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String l;
            while ((l = in.readLine()) != null) System.out.println(l);
            return 0;
        } catch (Exception e) {
            System.out.println("Couldn't reach the relay (is it running? run this from its folder): " + e.getMessage());
            return 1;
        }
    }
}
