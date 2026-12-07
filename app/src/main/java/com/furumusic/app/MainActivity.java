package com.furumusic.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {

    private static final int REQ_STEMS = 1;
    private static final int REQ_SONG = 2;
    private static final int REQ_MODEL = 3;
    private static final int REQ_LOCAL = 4;
    private static final int REQ_NOTIF = 100;

    private StemEngine engine;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout stemList;
    private TextView status, timeText, modelStatus;
    private SeekBar progress;
    private ProgressBar sepBar;
    private Button playBtn, speedBtn, cancelBtn;
    private EditText serverEdit;
    private boolean userSeeking = false;
    private final float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f};
    private int speedIdx = 2;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // status pemisahan di HP (foreground service)
            if (SeparationService.running) {
                sepBar.setVisibility(View.VISIBLE);
                cancelBtn.setVisibility(View.VISIBLE);
                sepBar.setProgress(Math.round(SeparationService.fraction * 1000));
                setStatus(SeparationService.message + " (" + Math.round(SeparationService.fraction * 100) + "%)");
            } else {
                sepBar.setVisibility(View.GONE);
                cancelBtn.setVisibility(View.GONE);
                List<File> res = SeparationService.result;
                if (res != null) {
                    SeparationService.result = null;
                    List<Uri> uris = new ArrayList<>();
                    List<String> names = new ArrayList<>();
                    for (File f : res) {
                        uris.add(Uri.fromFile(f));
                        names.add(shortName(f.getName()));
                    }
                    loadStems(uris, names);
                }
                String err = SeparationService.error;
                if (err != null) {
                    SeparationService.error = null;
                    setStatus("Gagal: " + err);
                }
            }

            if (engine.isLoaded()) {
                int pos = engine.getPosition();
                int dur = engine.getDuration();
                if (!userSeeking) {
                    progress.setMax(Math.max(dur, 1));
                    progress.setProgress(pos);
                    timeText.setText(fmt(pos) + " / " + fmt(dur));
                }
                if (engine.isPlaying()) {
                    engine.syncDrift();
                    if (dur > 0 && pos >= dur - 150) {
                        engine.pause();
                        engine.seekTo(0);
                        playBtn.setText("▶");
                    }
                }
            }
            ui.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        engine = new StemEngine(this);
        buildUi();
        ui.post(tick);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(tick);
        engine.release();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- UI

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF12060E);
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(40), dp(16), dp(24));
        sv.addView(root);

        TextView title = label("FuruMusic", 24, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        // Baris 1: buka stem / server
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button openBtn = new Button(this);
        openBtn.setText("Buka Stem");
        openBtn.setOnClickListener(v -> pickAudio(REQ_STEMS, true));
        Button sepBtn = new Button(this);
        sepBtn.setText("Pisahkan (Server)");
        sepBtn.setOnClickListener(v -> pickAudio(REQ_SONG, false));
        row1.addView(openBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row1.addView(sepBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row1);

        // Baris 2: model + pemisahan di HP
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button modelBtn = new Button(this);
        modelBtn.setText("Impor Model Demucs");
        modelBtn.setOnClickListener(v -> pickAnyFile(REQ_MODEL));
        Button localBtn = new Button(this);
        localBtn.setText("Pisahkan (di HP)");
        localBtn.setOnClickListener(v -> onLocalClicked());
        row2.addView(modelBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(localBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row2);

        modelStatus = label("", 12, 0xFFBBBBBB);
        root.addView(modelStatus);
        refreshModelStatus();

        SharedPreferences prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        serverEdit = new EditText(this);
        serverEdit.setHint("URL server (opsional), mis. http://192.168.1.5:5000");
        serverEdit.setHintTextColor(0xFF888888);
        serverEdit.setTextColor(Color.WHITE);
        serverEdit.setSingleLine(true);
        serverEdit.setTextSize(13);
        serverEdit.setText(prefs.getString("server", ""));
        root.addView(serverEdit);

        status = label("Impor model Demucs sekali, lalu pisahkan lagu di HP (6 stem). Atau buka stem yang sudah ada.", 13, 0xFFBBBBBB);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        sepBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        sepBar.setMax(1000);
        sepBar.setVisibility(View.GONE);
        root.addView(sepBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        cancelBtn = new Button(this);
        cancelBtn.setText("Batal");
        cancelBtn.setVisibility(View.GONE);
        cancelBtn.setOnClickListener(v -> {
            SeparationService.cancel = true;
            setStatus("Membatalkan...");
        });
        root.addView(cancelBtn);

        stemList = new LinearLayout(this);
        stemList.setOrientation(LinearLayout.VERTICAL);
        root.addView(stemList);

        // Progress lagu
        progress = new SeekBar(this);
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) timeText.setText(fmt(p) + " / " + fmt(engine.getDuration()));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                engine.seekTo(s.getProgress());
                userSeeking = false;
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(16);
        root.addView(progress, plp);

        timeText = label("0:00 / 0:00", 13, 0xFFBBBBBB);
        timeText.setGravity(Gravity.CENTER);
        root.addView(timeText);

        // Kontrol
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);

        Button back = new Button(this);
        back.setText("-15s");
        back.setOnClickListener(v -> engine.seekTo(engine.getPosition() - 15000));

        playBtn = new Button(this);
        playBtn.setText("▶");
        playBtn.setTextSize(20);
        playBtn.setOnClickListener(v -> {
            if (!engine.isLoaded()) {
                toast("Belum ada stem yang dimuat");
                return;
            }
            if (engine.isPlaying()) {
                engine.pause();
                playBtn.setText("▶");
            } else {
                engine.play();
                playBtn.setText("❚❚");
            }
        });

        Button fwd = new Button(this);
        fwd.setText("+15s");
        fwd.setOnClickListener(v -> engine.seekTo(engine.getPosition() + 15000));

        speedBtn = new Button(this);
        speedBtn.setText("1.0x");
        speedBtn.setOnClickListener(v -> {
            speedIdx = (speedIdx + 1) % speeds.length;
            engine.setSpeed(speeds[speedIdx]);
            speedBtn.setText(speeds[speedIdx] + "x");
        });

        ctl.addView(back);
        ctl.addView(playBtn);
        ctl.addView(fwd);
        ctl.addView(speedBtn);
        root.addView(ctl);

        setContentView(sv);
    }

    private void rebuildStemRows() {
        stemList.removeAllViews();
        for (final StemEngine.Stem s : engine.stems) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView name = label(s.name, 14, Color.WHITE);
            row.addView(name, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));

            SeekBar vol = new SeekBar(this);
            vol.setMax(100);
            vol.setProgress(100);
            vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar b, int p, boolean fromUser) {
                    s.volume = p / 100f;
                    engine.applyVolumes();
                }

                @Override
                public void onStartTrackingTouch(SeekBar b) { }

                @Override
                public void onStopTrackingTouch(SeekBar b) { }
            });
            row.addView(vol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            final Button m = new Button(this);
            m.setText("M");
            m.setAlpha(0.4f);
            m.setMinWidth(0);
            m.setMinimumWidth(dp(44));
            final Button so = new Button(this);
            so.setText("S");
            so.setAlpha(0.4f);
            so.setMinWidth(0);
            so.setMinimumWidth(dp(44));

            m.setOnClickListener(v -> {
                s.mute = !s.mute;
                m.setAlpha(s.mute ? 1f : 0.4f);
                engine.applyVolumes();
            });
            so.setOnClickListener(v -> {
                s.solo = !s.solo;
                so.setAlpha(s.solo ? 1f : 0.4f);
                engine.applyVolumes();
            });
            row.addView(m);
            row.addView(so);
            stemList.addView(row);
        }
    }

    // ------------------------------------------------------------ Picker

    private void pickAudio(int req, boolean multiple) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        if (multiple) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, req);
    }

    private void pickAnyFile(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, req);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;

        if (req == REQ_STEMS) {
            final List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            final List<String> names = new ArrayList<>();
            for (Uri u : uris) names.add(shortName(displayName(u)));
            loadStems(uris, names);
        } else if (req == REQ_SONG && data.getData() != null) {
            separateViaServer(data.getData());
        } else if (req == REQ_LOCAL && data.getData() != null) {
            startLocalSeparation(data.getData());
        } else if (req == REQ_MODEL && data.getData() != null) {
            importModel(data.getData());
        }
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) { }
        return "stem";
    }

    private String shortName(String n) {
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        return n.length() > 14 ? n.substring(0, 14) : n;
    }

    // ----------------------------------------------------------- Loading

    /** Urutan tampil stem: vokal, drum, bass, gitar, piano, lainnya. */
    private static int stemRank(String n) {
        String s = n.toLowerCase(Locale.US);
        String[] order = {"vocal", "drum", "bass", "guitar", "gitar", "piano", "other"};
        int[] rank = {0, 1, 2, 3, 3, 4, 5};
        for (int i = 0; i < order.length; i++) {
            if (s.contains(order[i])) return rank[i];
        }
        return 6;
    }

    private void loadStems(final List<Uri> rawUris, final List<String> rawNames) {
        final List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < rawUris.size(); i++) idx.add(i);
        Collections.sort(idx, (a, b) -> Integer.compare(stemRank(rawNames.get(a)), stemRank(rawNames.get(b))));
        final List<Uri> uris = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        for (int i : idx) {
            uris.add(rawUris.get(i));
            names.add(rawNames.get(i));
        }

        if (engine.isPlaying()) {
            engine.pause();
            playBtn.setText("▶");
        }
        setStatus("Memuat " + uris.size() + " stem...");
        new Thread(() -> {
            try {
                engine.load(uris, names);
                runOnUiThread(() -> {
                    rebuildStemRows();
                    setStatus(uris.size() + " stem dimuat. Tekan ▶ untuk memutar.");
                    progress.setProgress(0);
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Gagal memuat: " + e.getMessage()));
            }
        }).start();
    }

    // ------------------------------------------------ Demucs di HP (ONNX)

    private File modelDir() {
        File d = new File(getFilesDir(), "demucs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File modelFile() {
        return new File(modelDir(), "htdemucs_6s.onnx");
    }

    private void refreshModelStatus() {
        File f = modelFile();
        if (f.exists()) {
            modelStatus.setText("Model Demucs: ✓ (" + (f.length() / (1024 * 1024)) + " MB)");
        } else {
            modelStatus.setText("Model Demucs: ✗ belum diimpor");
        }
    }

    private void importModel(final Uri u) {
        setStatus("Mengimpor model...");
        new Thread(() -> {
            try {
                File tmp = new File(modelDir(), "model.tmp");
                try (InputStream in = getContentResolver().openInputStream(u);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                File dst = modelFile();
                if (dst.exists()) dst.delete();
                if (!tmp.renameTo(dst)) throw new Exception("Gagal menyimpan model");
                runOnUiThread(() -> {
                    refreshModelStatus();
                    setStatus("Model diimpor. Sekarang tekan \"Pisahkan (di HP)\".");
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Gagal mengimpor model: " + e.getMessage()));
            }
        }).start();
    }

    private void onLocalClicked() {
        if (!modelFile().exists()) {
            toast("Impor model Demucs dulu (htdemucs_6s.onnx)");
            return;
        }
        if (SeparationService.running) {
            toast("Sedang memproses");
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        pickAudio(REQ_LOCAL, false);
    }

    private void startLocalSeparation(final Uri song) {
        if (SeparationService.running) {
            toast("Sedang memproses");
            return;
        }
        if (engine.isPlaying()) {
            engine.pause();
            playBtn.setText("▶");
        }
        setStatus("Menyalin file lagu...");
        new Thread(() -> {
            try {
                final File input = new File(getCacheDir(), "input.audio");
                try (InputStream in = getContentResolver().openInputStream(song);
                     FileOutputStream out = new FileOutputStream(input)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                runOnUiThread(() -> {
                    Intent i = new Intent(this, SeparationService.class);
                    i.putExtra(SeparationService.EXTRA_INPUT, input.getAbsolutePath());
                    if (Build.VERSION.SDK_INT >= 26) {
                        startForegroundService(i);
                    } else {
                        startService(i);
                    }
                    setStatus("Memulai pemisahan...");
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Gagal menyalin lagu: " + e.getMessage()));
            }
        }).start();
    }

    // ------------------------------------------------- Pemisahan via server

    private void separateViaServer(final Uri song) {
        final String base = serverEdit.getText().toString().trim().replaceAll("/+$", "");
        if (base.isEmpty()) {
            toast("Isi URL server dulu");
            return;
        }
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("server", base).apply();

        setStatus("Mengunggah & memisahkan di server (bisa beberapa menit)...");
        new Thread(() -> {
            try {
                URL url = new URL(base + "/separate?model=htdemucs_6s");
                HttpURLConnection c = (HttpURLConnection) url.openConnection();
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setChunkedStreamingMode(0);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30 * 60 * 1000);
                c.setRequestProperty("Content-Type", "application/octet-stream");

                try (InputStream in = getContentResolver().openInputStream(song);
                     OutputStream out = c.getOutputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }

                if (c.getResponseCode() != 200) {
                    throw new Exception("Server membalas HTTP " + c.getResponseCode());
                }

                File dir = new File(getFilesDir(), "stems");
                if (!dir.exists()) dir.mkdirs();
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) f.delete();

                List<Uri> uris = new ArrayList<>();
                List<String> names = new ArrayList<>();
                try (ZipInputStream zin = new ZipInputStream(c.getInputStream())) {
                    ZipEntry e;
                    while ((e = zin.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        String fn = new File(e.getName()).getName();
                        File out = new File(dir, fn);
                        try (FileOutputStream fo = new FileOutputStream(out)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = zin.read(buf)) > 0) fo.write(buf, 0, n);
                        }
                        uris.add(Uri.fromFile(out));
                        names.add(shortName(fn));
                    }
                }
                if (uris.isEmpty()) throw new Exception("Server tidak mengirim stem");
                runOnUiThread(() -> loadStems(uris, names));
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("Gagal: " + e.getMessage()));
            }
        }).start();
    }

    // ----------------------------------------------------------- Helpers

    private void setStatus(String s) {
        status.setText(s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private String fmt(int ms) {
        int s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }
}
