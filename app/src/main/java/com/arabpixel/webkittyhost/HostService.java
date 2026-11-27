package com.arabpixel.webkittyhost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.io.File;
import java.io.IOException;

/** Keeps the web server alive while the phone screen is off or another app is in front. */
public class HostService extends Service {

    public static final String ACTION_STOP = "com.arabpixel.webkittyhost.STOP";
    private static final String CHANNEL_ID = "webkitty_host";
    private static final int NOTIFICATION_ID = 42;

    /**
     * Port 80 first so the address has no port at the end. Only a rooted device can bind it;
     * everywhere else the bind fails harmlessly and we fall through to a high port.
     */
    private static final int[] PORTS = {80, 8080, 8081, 8082, 8085};

    private static volatile WebKittyServer server;
    private static volatile int port = 8080;

    public static boolean isRunning() {
        WebKittyServer current = server;
        return current != null && current.isRunning();
    }

    public static int port() {
        return port;
    }

    /** "192.168.1.15" or "192.168.1.15:8080" — what to type on the PS4. */
    public static String shortAddress() {
        String host = WebKittyServer.lanIp();
        return port == 80 ? host : host + ":" + port;
    }

    public static String baseUrl() {
        return "http://" + shortAddress() + "/";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopServer();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!isRunning()) {
            startServer();
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        return START_STICKY;
    }

    private void startServer() {
        File root = Updater.webRoot(this);
        if (!new File(root, "index.html").isFile()) {
            Logs.add("No source downloaded yet, not starting the server");
            return;
        }
        IOException last = null;
        for (int candidate : PORTS) {
            try {
                WebKittyServer started = new WebKittyServer(root, candidate);
                started.start();
                server = started;
                port = candidate;
                if (candidate == 80) {
                    Logs.add("Port 80 is free, so the address has no port number");
                }
                return;
            } catch (IOException e) {
                last = e;
                // Port 80 always needs root; that is expected, not an error worth reporting.
                if (candidate != 80) {
                    Logs.add("Port " + candidate + " unavailable (" + e.getMessage() + ")");
                }
            }
        }
        Logs.add("Could not start the web server: " + (last == null ? "unknown error" : last.getMessage()));
    }

    private void stopServer() {
        WebKittyServer current = server;
        if (current != null) {
            current.stop();
            server = null;
            Logs.add("Web server stopped");
        }
    }

    @Override
    public void onDestroy() {
        stopServer();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openIntent = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, HostService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "WebKitty hosting", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shown while WebKitty is being served to your PS4");
            manager.createNotificationChannel(channel);
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setContentTitle("WebKitty is hosting")
                .setContentText(shortAddress())
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .setContentIntent(openIntent)
                .addAction(0, "Stop", stopIntent)
                .build();
    }
}
