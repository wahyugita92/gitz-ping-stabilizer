package com.gitz.pingstabilizer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.ActivityManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildScreen();
        restoreStaleDndIfNeeded();
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(22));
        root.setBackgroundColor(0xFF101522);

        root.addView(text("Gitz Ping Stabilizer", 25, 0xFFFFFFFF, true));
        TextView subtitle = text("Pemantauan koneksi di latar belakang", 14, 0xFFB8C2D8, false);
        LinearLayout.LayoutParams sub = params();
        sub.topMargin = dp(8);
        root.addView(subtitle, sub);

        statusText = text("Pemantauan belum aktif", 18, 0xFF8EE6A5, true);
        LinearLayout.LayoutParams status = params();
        status.topMargin = dp(34);
        root.addView(statusText, status);

        Button start = new Button(this);
        start.setText("Aktifkan pemantauan");
        LinearLayout.LayoutParams startParams = params();
        startParams.topMargin = dp(24);
        root.addView(start, startParams);
        start.setOnClickListener(v -> startMonitoring());

        Button stop = new Button(this);
        stop.setText("Hentikan pemantauan");
        LinearLayout.LayoutParams stopParams = params();
        stopParams.topMargin = dp(8);
        root.addView(stop, stopParams);
        stop.setOnClickListener(v -> {
            stopService(new Intent(this, PingMonitorService.class));
            statusText.setText("Pemantauan dihentikan");
        });

        Button history = new Button(this);
        history.setText("Lihat riwayat pengukuran");
        LinearLayout.LayoutParams historyParams = params();
        historyParams.topMargin = dp(8);
        root.addView(history, historyParams);
        history.setOnClickListener(v -> showHistory());

        TextView note = text("Saat aktif, notifikasi permanen akan muncul dan pengukuran berjalan setiap 3 detik meski lu membuka Mobile Legends. Hasil tersimpan otomatis di HP.", 13, 0xFFB8C2D8, false);
        LinearLayout.LayoutParams noteParams = params();
        noteParams.topMargin = dp(28);
        root.addView(note, noteParams);

        TextView limitation = text("Pengukuran memakai TCP ke 1.1.1.1:443, bukan server ML. Layanan latar belakang dapat tetap dihentikan oleh sistem atau penghemat baterai Vivo.", 12, 0xFF9AA7BD, false);
        LinearLayout.LayoutParams limitParams = params();
        limitParams.topMargin = dp(14);
        root.addView(limitation, limitParams);
        setContentView(root);
    }

    private void startMonitoring() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !manager.isNotificationPolicyAccessGranted()) {
            statusText.setText("Izinkan akses Jangan Ganggu, lalu tekan Aktifkan pemantauan lagi.");
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            } catch (Exception e) {
                new AlertDialog.Builder(this)
                        .setTitle("Izin Jangan Ganggu")
                        .setMessage("Buka Pengaturan Android dan izinkan akses Jangan Ganggu untuk Gitz Ping Stabilizer.")
                        .setPositiveButton("OK", null).show();
            }
            return;
        }
        Intent intent = new Intent(this, PingMonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
        statusText.setText("Memulai pemantauan + Jangan Ganggu… cek notifikasi");
    }

    private void restoreStaleDndIfNeeded() {
        boolean serviceRunning = false;
        ActivityManager activityManager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo info : activityManager.getRunningServices(Integer.MAX_VALUE)) {
            if (PingMonitorService.class.getName().equals(info.service.getClassName())) {
                serviceRunning = true;
                break;
            }
        }
        if (serviceRunning) return;

        android.content.SharedPreferences prefs = getSharedPreferences("gitz_dnd_state", MODE_PRIVATE);
        if (!prefs.getBoolean("dnd_active", false)) return;

        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && manager.isNotificationPolicyAccessGranted()) {
            int previousFilter = prefs.getInt("previous_filter", NotificationManager.INTERRUPTION_FILTER_ALL);
            manager.setInterruptionFilter(previousFilter);
            prefs.edit().clear().apply();
            statusText.setText("Pemantauan tidak aktif — pengaturan Jangan Ganggu dipulihkan.");
        }
    }

    private void showHistory() {
        File file = new File(getFilesDir(), "ping-history.csv");
        if (!file.exists()) {
            new AlertDialog.Builder(this).setTitle("Riwayat pengukuran")
                    .setMessage("Belum ada data. Aktifkan pemantauan terlebih dahulu.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
                if (lines.size() > 40) lines.remove(0);
            }
        } catch (Exception e) {
            lines.add("Gagal membaca riwayat: " + e.getMessage());
        }
        StringBuilder report = new StringBuilder();
        for (String line : lines) report.append(line).append("\n");
        new AlertDialog.Builder(this).setTitle("Riwayat pengukuran (terbaru)")
                .setMessage(report.toString())
                .setPositiveButton("Tutup", null).show();
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout.LayoutParams params() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
