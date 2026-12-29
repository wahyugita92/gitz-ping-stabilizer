package com.gitz.pingstabilizer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.SharedPreferences;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class PingMonitorService extends Service {
    private static final String CHANNEL_ID = "gitz_ping_monitor";
    private static final int NOTIFICATION_ID = 4101;
    private static final String[] HOSTS = {"1.1.1.1", "8.8.8.8", "9.9.9.9"};
    private static final int PORT = 443;
    private static final String ACTION_STOP = "com.gitz.pingstabilizer.STOP";
    private static final String LOG_FILE = "ping-history.csv";
    private static final long MAX_LOG_BYTES = 1024 * 1024;

    private ScheduledExecutorService scheduler;
    private ExecutorService probePool;
    private PowerManager.WakeLock wakeLock;
    private final Map<String, ProbeStats> statsByHost = new HashMap<>();

    private static class ProbeStats {
        final Deque<Integer> recentSamples = new ArrayDeque<>();
        Integer previousSuccess = null;
        long jitterTotal = 0;
        int jitterPairs = 0;

        void add(int latency) {
            recentSamples.addLast(latency);
            while (recentSamples.size() > 20) recentSamples.removeFirst();
            if (latency >= 0) {
                if (previousSuccess != null) {
                    jitterTotal += Math.abs(latency - previousSuccess);
                    jitterPairs++;
                }
                previousSuccess = latency;
            }
        }

        double lossPercent() {
            int failures = 0;
            for (Integer sample : recentSamples) if (sample < 0) failures++;
            return recentSamples.isEmpty() ? 0 : failures * 100.0 / recentSamples.size();
        }

        double jitterMs() {
            return jitterPairs == 0 ? 0 : jitterTotal / (double) jitterPairs;
        }

        String shortName(String host) {
            if ("1.1.1.1".equals(host)) return "CF";
            if ("8.8.8.8".equals(host)) return "Google";
            return "Quad9";
        }

        String summary(String host) {
            int latest = recentSamples.isEmpty() ? -1 : recentSamples.peekLast();
            String name = shortName(host);
            if (latest < 0) return name + " gagal";
            return name + " " + latest + "ms (J " + String.format(Locale.US, "%.0f", jitterMs())
                    + " / L " + String.format(Locale.US, "%.0f", lossPercent()) + "%)";
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GitzPingStabilizer:Monitor");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopMonitoring();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, buildNotification("Menghubungkan…"));
        try { enableDnd(); } catch (SecurityException ignored) { }
        if (scheduler == null || scheduler.isShutdown()) {
            appendLog("# SESI DIMULAI," + timestamp());
            appendLog("waktu,host,latency_ms");
            probePool = Executors.newFixedThreadPool(HOSTS.length);
            scheduler = Executors.newSingleThreadScheduledExecutor();
            scheduler.scheduleWithFixedDelay(this::measureAllHosts, 0, 3, TimeUnit.SECONDS);
        }
        return START_STICKY;
    }

    private int measureHost(String host) {
        long start = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, PORT), 1500);
            return (int) ((System.nanoTime() - start) / 1_000_000L);
        } catch (Exception ignored) {
            return -1;
        }
    }

    private void measureAllHosts() {
        Map<String, Future<Integer>> pending = new HashMap<>();
        for (String host : HOSTS) pending.put(host, probePool.submit(() -> measureHost(host)));

        StringBuilder notification = new StringBuilder();
        for (String host : HOSTS) {
            int latency = -1;
            try {
                latency = pending.get(host).get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) { }

            appendLog(timestamp() + "," + host + ":" + PORT + "," + latency);
            ProbeStats stats = statsByHost.get(host);
            if (stats == null) {
                stats = new ProbeStats();
                statsByHost.put(host, stats);
            }
            stats.add(latency);
            if (notification.length() > 0) notification.append(" | ");
            notification.append(stats.summary(host));
        }
        updateNotification(notification.toString());
    }

    private synchronized void appendLog(String line) {
        try {
            File file = new File(getFilesDir(), LOG_FILE);
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                File backup = new File(getFilesDir(), "ping-history-previous.csv");
                if (backup.exists()) backup.delete();
                file.renameTo(backup);
            }
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                output.write((line + "\n").getBytes("UTF-8"));
                output.flush();
            }
        } catch (Exception ignored) { }
    }

    private String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    private Notification buildNotification(String content) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, PingMonitorService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return builder.setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Gitz Ping Stabilizer • Aktif")
                .setContentText(content)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_media_pause, "Hentikan", stopPending)
                .build();
    }

    private void updateNotification(String content) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.notify(NOTIFICATION_ID, buildNotification(content));
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Pemantauan Ping", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Status pemantauan koneksi Gitz Ping Stabilizer");
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private void enableDnd() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (!manager.isNotificationPolicyAccessGranted()) return;

        SharedPreferences prefs = getSharedPreferences("gitz_dnd_state", MODE_PRIVATE);
        if (!prefs.getBoolean("dnd_active", false)) {
            prefs.edit()
                    .putInt("previous_filter", manager.getCurrentInterruptionFilter())
                    .putBoolean("dnd_active", true)
                    .apply();
        }
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE);
    }

    private void restoreDnd() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        SharedPreferences prefs = getSharedPreferences("gitz_dnd_state", MODE_PRIVATE);
        if (!prefs.getBoolean("dnd_active", false)) return;

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (!manager.isNotificationPolicyAccessGranted()) return;
        int previousFilter = prefs.getInt("previous_filter", NotificationManager.INTERRUPTION_FILTER_ALL);
        manager.setInterruptionFilter(previousFilter);
        prefs.edit().clear().apply();
    }

    private void stopMonitoring() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (probePool != null) {
            probePool.shutdownNow();
            probePool = null;
        }
        appendLog("# SESI DIHENTIKAN," + timestamp());
        try { restoreDnd(); } catch (SecurityException ignored) { }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (probePool != null) {
            probePool.shutdownNow();
            probePool = null;
        }
        try { restoreDnd(); } catch (SecurityException ignored) { }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}