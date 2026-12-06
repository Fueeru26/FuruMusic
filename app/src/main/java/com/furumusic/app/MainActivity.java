package com.furumusic.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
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
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {

    private static final int REQ_STEMS = 1;
    private static final int REQ_SONG = 2;
    private static final int REQ_MODELS = 3;
    private static final int REQ_LOCAL = 4;
    private static final int ACCENT = 0xFFE5105F;

    private StemEngine engine;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout stemList;
    private TextView status, timeText;
    private SeekBar progress;
    private Button playBtn, speedBtn;
    private EditText serverEdit;
    private CheckBox sixBox;
    private boolean userSeeking = false;
    private boolean busy = false;
    private TextView modelStatus;
    private final float[] speeds = {0.5f, 0.75f, 1f, 1.25f, 1.5f};
    private int speedIdx = 2;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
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

        // Tombol buka stem / pisahkan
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

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button modelBtn = new Button(this);
        modelBtn.setText("Impor Model UMX");
        modelBtn.setOnClickListener(v -> pickAudioAny(REQ_MODELS));
        Button localBtn = new Button(this);
        localBtn.setText("Pisahkan (di HP)");
        localBtn.setOnClickListener(v -> {
            if (!UmxSeparator.modelsReady(modelDir())) {
                toast("Impor 4 model dulu (vocals, drums, bass, other .onnx)");
                return;
            }
            pickAudio(REQ_LOCAL, false);
        });
        row2.addView(modelBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(localBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(row2);

        modelStatus = label("", 12, 0xFFBBBBBB);
        root.addView(modelStatus);
        refreshModelStatus();

        SharedPreferences prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        serverEdit = new EditText(this);
        serverEdit.setHint("URL server, mis. http://192.168.1.5:5000");
        serverEdit.setHintTextColor(0xFF888888);
        serverEdit.setTextColor(Color.WHITE);
        serverEdit.setSingleLine(true);
        serverEdit.setText(prefs.getString("server", "http://192.168.1.5:5000"));
        root.addView(serverEdit);

        sixBox = new CheckBox(this);
        sixBox.setText("6 stem (tambah piano & gitar)");
        sixBox.setTextColor(Color.WHITE);
        root.addView(sixBox);

        status = label("Buka stem yang sudah ada, pisahkan lagu di HP (model UMX), atau lewat server.", 13, 0xFFBBBBBB);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);

        stemList = new LinearLayout(this);
        stemList.setOrientation(LinearLayout.VERTICAL);
        root.addView(stemList);

        // Progress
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
            separateLocally(data.getData());
        } else if (req == REQ_MODELS) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            importModels(uris);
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

    private void loadStems(final List<Uri> uris, final List<String> names) {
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

    // ------------------------------------------------- Pemisahan via server

    private void separateViaServer(final Uri song) {
        final String base = serverEdit.getText().toString().trim().replaceAll("/+$", "");
        final boolean six = sixBox.isChecked();
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("server", base).apply();

        setStatus("Mengunggah & memisahkan di server (bisa beberapa menit)...");
        new Thread(() -> {
            try {
                URL url = new URL(base + "/separate?model=" + (six ? "htdemucs_6s" : "htdemucs"));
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

                File dir = new File(getCacheDir(), "stems");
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


    // ------------------------------------------------ UMX di HP (ONNX)

    private File modelDir() {
        File d = new File(getFilesDir(), "umx");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private void pickAudioAny(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, req);
    }

    private void refreshModelStatus() {
        StringBuilder sb = new StringBuilder("Model UMX: ");
        for (String t : UmxSeparator.TARGETS) {
            boolean ok = new File(modelDir(), t + ".onnx").exists();
            sb.append(t).append(ok ? " ✓  " : " ✗  ");
        }
        modelStatus.setText(sb.toString());
    }

    private void importModels(final List<Uri> uris) {
        setStatus("Mengimpor model...");
        new Thread(() -> {
            int ok = 0;
            for (Uri u : uris) {
                String name = displayName(u).toLowerCase(Locale.US);
                String target = null;
                for (String t : UmxSeparator.TARGETS) {
                    if (name.contains(t)) target = t;
                }
                if (target == null || !name.endsWith(".onnx")) continue;
                try (InputStream in = getContentResolver().openInputStream(u);
                     FileOutputStream out = new FileOutputStream(new File(modelDir(), target + ".onnx"))) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    ok++;
                } catch (Exception e) {
                    // lanjut ke file berikutnya
                }
            }
            final int count = ok;
            runOnUiThread(() -> {
                refreshModelStatus();
                setStatus(count + " model diimpor. Nama file harus memuat vocals/drums/bass/other dan berakhiran .onnx.");
            });
        }).start();
    }

    private void separateLocally(final Uri song) {
        if (busy) {
            toast("Sedang memproses");
            return;
        }
        busy = true;
        if (engine.isPlaying()) {
            engine.pause();
            playBtn.setText("▶");
        }
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setStatus("Memulai... biarkan aplikasi terbuka sampai selesai.");

        new Thread(() -> {
            try {
                File outDir = new File(getCacheDir(), "stems");
                if (!outDir.exists()) outDir.mkdirs();
                File[] old = outDir.listFiles();
                if (old != null) for (File f : old) f.delete();

                List<File> files = UmxSeparator.separate(this, song, modelDir(), outDir,
                        (msg, frac) -> runOnUiThread(() ->
                                setStatus(msg + " (" + Math.round(frac * 100) + "%)")));

                List<Uri> uris = new ArrayList<>();
                List<String> names = new ArrayList<>();
                for (File f : files) {
                    uris.add(Uri.fromFile(f));
                    names.add(shortName(f.getName()));
                }
                runOnUiThread(() -> {
                    busy = false;
                    getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    loadStems(uris, names);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    busy = false;
                    getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    setStatus("Gagal: " + e.getMessage());
                });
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
