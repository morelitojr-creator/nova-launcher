package com.novaos.launcher;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Runs inside Shizuku's shell user service. It is not an Android Service; Shizuku creates this
 * class in its privileged process and exposes the AIDL binder. All commands are explicit and
 * originate from a user tap in NOVA.
 */
public final class NovaShellService extends INovaShell.Stub {
    private static final int MAX_OUTPUT = 64 * 1024;

    public NovaShellService() { }

    @SuppressWarnings("unused")
    public NovaShellService(Context context) { }

    @Override
    public String exec(String command) {
        if (command == null || command.trim().isEmpty()) return "error: empty command";
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", command);
            builder.redirectErrorStream(true);
            process = builder.start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (output.length() < MAX_OUTPUT) output.append(line).append('\n');
                }
            }
            int code = process.waitFor();
            return output.toString().trim() + "\nexit=" + code;
        } catch (Exception ex) {
            return "error: " + ex.getClass().getSimpleName() + " " + ex.getMessage();
        } finally {
            if (process != null) process.destroy();
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
