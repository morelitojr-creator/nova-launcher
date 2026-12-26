package com.novaos.launcher;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the pairing code and port straight off the Settings "Pair device with pairing code"
 * dialog, so nothing has to be typed. Only runs while NOVA has armed it.
 */
public final class AdbCodeService extends AccessibilityService {
    private static final Pattern ADDR = Pattern.compile("(\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d{4,5})");
    private static final Pattern CODE = Pattern.compile("^\\d{6}$");
    private String lastTried = "";

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!NovaAdb.armed()) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        String[] found = new String[2];
        scan(root, found);
        root.recycle();
        if (found[0] == null || found[1] == null) return;
        String key = found[0] + ":" + found[1];
        if (key.equals(lastTried)) return;
        lastTried = key;
        final int port = Integer.parseInt(found[1]);
        NovaAdb.pair(this, port, found[0], (ok, msg) -> {
            if (ok) {
                NovaAdb.disarm();
                NovaAdb.connect(this, 0, null);
                // Bring NOVA back so the screen isn't left on Settings.
                android.content.Intent back = new android.content.Intent(this, AdbPairActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(back); } catch (RuntimeException ignored) { }
            } else {
                lastTried = "";
            }
        });
    }

    private void scan(AccessibilityNodeInfo n, String[] out) {
        if (n == null) return;
        CharSequence t = n.getText();
        if (t != null) {
            String s = t.toString().trim();
            if (CODE.matcher(s).matches()) out[0] = s;
            Matcher m = ADDR.matcher(s);
            if (m.find()) out[1] = m.group(2);
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) { scan(c, out); c.recycle(); }
        }
    }

    @Override public void onInterrupt() { }
}
