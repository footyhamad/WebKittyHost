package com.arabpixel.webkittyhost;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;
import java.util.Locale;

/** Small in-memory activity log so the UI can show what the app is doing. */
public final class Logs {

    private static final int MAX_LINES = 250;
    private static final LinkedList<String> LINES = new LinkedList<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private Logs() {
    }

    public static void add(String line) {
        String stamped = TIME.format(new Date()) + "  " + line;
        synchronized (LINES) {
            LINES.add(stamped);
            while (LINES.size() > MAX_LINES) {
                LINES.removeFirst();
            }
        }
    }

    public static String dump() {
        StringBuilder sb = new StringBuilder();
        synchronized (LINES) {
            for (String line : LINES) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
