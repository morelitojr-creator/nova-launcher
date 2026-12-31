package com.novaos.launcher;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Blocked-domain set for the ad blocker. Loaded from the cached hosts file
 * when present, otherwise from the bundled fallback list. A refresh pulls
 * the StevenBlack hosts list (ad/malware domains, public domain) in the
 * background and swaps the set atomically. Matching is by domain suffix:
 * blocking "example.com" also blocks "ads.example.com".
 */
final class AdBlockFilter {
    private static final String HOSTS_URL =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";
    private static final String CACHE_NAME = "adblock_hosts.txt";

    private static volatile Set<String> blocked = new HashSet<>();
    private static volatile boolean loaded;
    private static volatile boolean refreshing;

    private AdBlockFilter() { }

    static void ensureLoaded(Context context) {
        if (loaded) return;
        synchronized (AdBlockFilter.class) {
            if (loaded) return;
            Set<String> set = null;
            File cache = new File(context.getFilesDir(), CACHE_NAME);
            if (cache.exists() && cache.length() > 0) {
                try (InputStream in = new FileInputStream(cache)) {
                    set = parseHosts(in);
                } catch (IOException ignored) { }
            }
            if (set == null || set.isEmpty()) {
                try (InputStream in = context.getAssets().open("adblock.txt")) {
                    set = parseHosts(in);
                } catch (IOException ignored) {
                    set = new HashSet<>();
                }
            }
            blocked = set;
            loaded = true;
        }
    }

    /** Downloads a fresh hosts list in the background; no-op while one runs. */
    static void refreshAsync(final Context context) {
        if (refreshing) return;
        refreshing = true;
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(HOSTS_URL).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return;
                File cache = new File(context.getFilesDir(), CACHE_NAME);
                File tmp = new File(context.getFilesDir(), CACHE_NAME + ".tmp");
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (!tmp.renameTo(cache)) tmp.delete();
                try (InputStream in = new FileInputStream(cache)) {
                    Set<String> set = parseHosts(in);
                    if (!set.isEmpty()) {
                        blocked = set;
                        loaded = true;
                    }
                } catch (IOException ignored) { }
            } catch (Exception ignored) {
                // Offline or blocked upstream: the bundled/cached list still serves.
            } finally {
                refreshing = false;
                if (conn != null) conn.disconnect();
            }
        }, "adblock-refresh").start();
    }

    /** Parses hosts-format lines ("0.0.0.0 domain") and bare domain lists. */
    static Set<String> parseHosts(InputStream in) throws IOException {
        Set<String> out = new HashSet<>();
        BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int cut = line.indexOf('#');
            if (cut >= 0) line = line.substring(0, cut).trim();
            String[] parts = line.split("\\s+");
            String domain = parts.length >= 2 ? parts[1] : parts[0];
            domain = domain.trim().toLowerCase(Locale.ROOT);
            while (domain.endsWith(".")) domain = domain.substring(0, domain.length() - 1);
            if (domain.startsWith("www.")) domain = domain.substring(4);
            if (!isDomain(domain)) continue;
            if (domain.equals("localhost") || domain.equals("broadcasthost")) continue;
            out.add(domain);
        }
        return out;
    }

    private static boolean isDomain(String d) {
        if (d.length() < 4 || d.length() > 253 || !d.contains(".")) return false;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (!(c == '.' || c == '-' || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return !d.startsWith(".") && !d.contains("..");
    }

    static boolean isBlocked(String domain) {
        if (domain == null || domain.isEmpty() || blocked.isEmpty()) return false;
        String d = domain.toLowerCase(Locale.ROOT);
        while (d.endsWith(".")) d = d.substring(0, d.length() - 1);
        while (true) {
            if (blocked.contains(d)) return true;
            int dot = d.indexOf('.');
            if (dot < 0) return false;
            d = d.substring(dot + 1);
            if (d.indexOf('.') < 0) return false;
        }
    }

    static int size() {
        return blocked.size();
    }
}
