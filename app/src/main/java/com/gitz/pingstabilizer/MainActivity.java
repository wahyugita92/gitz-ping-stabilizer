package com.gitz.pingstabilizer;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TEST_HOST = "1.1.1.1";
    private static final int TEST_PORT = 443;
    private static final int TOTAL_SAMPLES = 30;
    private static final int CONNECT_TIMEOUT_MS = 1500;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Long> successfulLatencies = new ArrayList<>();

    private TextView statusText;
    private TextView progressText;
    private TextView latencyText;
    private TextView jitterText;
    private TextView lossText;
    private TextView rangeText;
    private Button testButton;
    private volatile boolean testing = false;
    private int attempts = 0;
    private int failures = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildScreen();
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(22));
        root.setBackgroundColor(0xFF101522);

        TextView title = text("Gitz Ping Stabilizer", 25, 0xFFFFFFFF, true);
        root.addView(title);

        TextView subtitle = text("Pemeriksa kestabilan koneksi", 14, 0xFFB8C2D8, false);
        LinearLayout.LayoutParams subParams = params();
        subParams.topMargin = dp(6);
        root.addView(subtitle, subParams);

        statusText = text("Siap menguji koneksi", 17, 0xFF8EE6A5, true);
        LinearLayout.LayoutParams statusParams = params();
        statusParams.topMargin = dp(30);
        root.addView(statusText, statusParams);

        progressText = text("Belum ada pengujian", 14, 0xFFB8C2D8, false);
        LinearLayout.LayoutParams progressParams = params();
        progressParams.topMargin = dp(8);
        root.addView(progressText, progressParams);

        latencyText = metric(root, "LATENSI", "-- ms");
        jitterText = metric(root, "JITTER", "-- ms");
        lossText = metric(root, "PACKET LOSS", "-- %");
        rangeText = metric(root, "MIN / RATA-RATA / MAKS", "-- / -- / -- ms");

        testButton = new Button(this);
        testButton.setText("Mulai tes 30 sampel");
        LinearLayout.LayoutParams buttonParams = params();
        buttonParams.topMargin = dp(24);
        root.addView(testButton, buttonParams);
        testButton.setOnClickListener(v -> {
            if (testing) {
                testing = false;
                statusText.setText("Pengujian dihentikan");
                testButton.setText("Mulai tes 30 sampel");
            } else {
                startTest();
            }
        });

        TextView note = text(
                "Tes memakai koneksi TCP ke 1.1.1.1:443. Ini bukan ping langsung ke server Mobile Legends.",
                12, 0xFF9AA7BD, false);
        LinearLayout.LayoutParams noteParams = params();
        noteParams.topMargin = dp(18);
        root.addView(note, noteParams);

        TextView limitation = text(
                "Hasil membantu memeriksa jaringan umum. Aplikasi tidak dapat menjamin ping game selalu hijau.",
                12, 0xFF9AA7BD, false);
        LinearLayout.LayoutParams limitationParams = params();
        limitationParams.topMargin = dp(8);
        root.addView(limitation, limitationParams);

        setContentView(root);
    }

    private TextView metric(LinearLayout root, String label, String value) {
        TextView heading = text(label, 11, 0xFF8D9BB5, true);
        LinearLayout.LayoutParams headingParams = params();
        headingParams.topMargin = dp(20);
        root.addView(heading, headingParams);

        TextView result = text(value, 21, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams resultParams = params();
        resultParams.topMargin = dp(3);
        root.addView(result, resultParams);
        return result;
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
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void startTest() {
        testing = true;
        attempts = 0;
        failures = 0;
        successfulLatencies.clear();

        statusText.setText("Sedang menguji...");
        progressText.setText("0 dari " + TOTAL_SAMPLES + " sampel");
        latencyText.setText("-- ms");
        jitterText.setText("-- ms");
        lossText.setText("-- %");
        rangeText.setText("-- / -- / -- ms");
        testButton.setText("Hentikan");

        executor.execute(() -> runSamples());
    }

    private void runSamples() {
        for (int i = 0; i < TOTAL_SAMPLES && testing; i++) {
            long start = System.nanoTime();
            boolean success = false;
            long latency = -1;

            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(TEST_HOST, TEST_PORT), CONNECT_TIMEOUT_MS);
                latency = (System.nanoTime() - start) / 1_000_000L;
                success = true;
            } catch (Exception ignored) {
                // A failed connection is counted as a failed sample.
            }

            attempts++;
            if (success) {
                successfulLatencies.add(latency);
            } else {
                failures++;
            }

            final int completed = attempts;
            final long lastLatency = latency;
            final boolean connected = success;
            mainHandler.post(() -> updateProgress(completed, lastLatency, connected));

            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        final boolean wasStopped = !testing;
        testing = false;
        mainHandler.post(() -> finishTest(wasStopped));
    }

    private void updateProgress(int completed, long latency, boolean success) {
        progressText.setText(completed + " dari " + TOTAL_SAMPLES + " sampel"
                + (success ? " • terakhir " + latency + " ms" : " • koneksi gagal"));
        if (success) latencyText.setText(latency + " ms");
        lossText.setText(String.format(Locale.US, "%.1f %%", failures * 100.0 / attempts));
        jitterText.setText(formatJitter());
        rangeText.setText(formatRange());
    }

    private String formatJitter() {
        if (successfulLatencies.size() < 2) return "-- ms";
        long totalDifference = 0;
        for (int i = 1; i < successfulLatencies.size(); i++) {
            totalDifference += Math.abs(successfulLatencies.get(i) - successfulLatencies.get(i - 1));
        }
        double average = totalDifference / (double) (successfulLatencies.size() - 1);
        return String.format(Locale.US, "%.1f ms", average);
    }

    private String formatRange() {
        if (successfulLatencies.isEmpty()) return "-- / -- / -- ms";
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        long total = 0;
        for (long value : successfulLatencies) {
            min = Math.min(min, value);
            max = Math.max(max, value);
            total += value;
        }
        long average = total / successfulLatencies.size();
        return min + " / " + average + " / " + max + " ms";
    }

    private void finishTest(boolean wasStopped) {
        testButton.setText("Mulai tes 30 sampel");
        if (successfulLatencies.isEmpty()) {
            statusText.setText("Koneksi ke server tes gagal");
        } else if (wasStopped) {
            statusText.setText("Pengujian dihentikan");
        } else {
            statusText.setText("Pengujian selesai");
        }
        progressText.setText(attempts + " sampel • " + (attempts - failures) + " berhasil • " + failures + " gagal");
    }

    @Override
    protected void onDestroy() {
        testing = false;
        executor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
