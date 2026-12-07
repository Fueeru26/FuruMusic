package com.furumusic.app;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pemisahan 6 stem (HTDemucs) langsung di HP lewat ONNX Runtime. */
public final class DemucsSeparator {

    public interface Progress {
        void on(String message, float fraction);
    }

    private DemucsSeparator() { }

    public static List<File> separate(Context ctx, Uri song, File model, File outDir,
                                      Progress p, DemucsPipeline.Cancel cancel) throws Exception {
        if (!model.exists()) throw new Exception("Model Demucs belum diimpor");
        if (!outDir.exists()) outDir.mkdirs();
        File[] old = outDir.listFiles();
        if (old != null) for (File f : old) f.delete();

        final File raw = new File(ctx.getCacheDir(), "pcm.raw");
        final OrtEnvironment env = OrtEnvironment.getEnvironment();
        final OrtSession[] holder = new OrtSession[1];
        final WavWriter[] writers = new WavWriter[DemucsPipeline.SOURCES];
        final List<File> files = new ArrayList<>();

        try {
            p.on("Mendekode audio...", 0f);
            final long total = AudioDecoder.decodeToRaw(ctx, song, raw,
                    f -> p.on("Mendekode audio...", 0.03f * f));

            p.on("Memuat model...", 0.03f);
            OrtSession.SessionOptions so = new OrtSession.SessionOptions();
            so.setIntraOpNumThreads(Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors())));
            holder[0] = env.createSession(model.getAbsolutePath(), so);

            for (int s = 0; s < DemucsPipeline.SOURCES; s++) {
                File f = new File(outDir, DemucsPipeline.NAMES[s] + ".wav");
                writers[s] = new WavWriter(f);
                files.add(f);
            }

            final long[] mixShape = {1, 2, DemucsPipeline.SEG};
            final long[] magShape = {1, 4, DemucsDsp.NB, DemucsDsp.NF};

            DemucsPipeline.Runner runner = (mix, mag, xt, zf) -> {
                Map<String, OnnxTensor> in = new HashMap<>();
                try (OnnxTensor tm = OnnxTensor.createTensor(env, FloatBuffer.wrap(mix), mixShape);
                     OnnxTensor tg = OnnxTensor.createTensor(env, FloatBuffer.wrap(mag), magShape)) {
                    in.put("mix", tm);
                    in.put("mag", tg);
                    try (OrtSession.Result r = holder[0].run(in)) {
                        FloatBuffer a = ((OnnxTensor) r.get(0)).getFloatBuffer();
                        FloatBuffer b = ((OnnxTensor) r.get(1)).getFloatBuffer();
                        if (a.remaining() != xt.length || b.remaining() != zf.length) {
                            throw new Exception("Bentuk output model tidak cocok. "
                                    + "Ekspor ulang model dengan workflow yang disertakan.");
                        }
                        a.get(xt, 0, xt.length);
                        b.get(zf, 0, zf.length);
                    }
                }
            };

            DemucsPipeline.Out out = (s, l, r, n) -> writers[s].write(l, r, 0, n);

            final long t0 = System.nanoTime();
            DemucsPipeline.Progress prog = (chunk, n) -> {
                double el = (System.nanoTime() - t0) / 1e9;
                double remMin = el / chunk * (n - chunk) / 60.0;
                String eta = chunk >= 1 && chunk < n
                        ? String.format(Locale.US, " · sisa ±%d mnt", Math.round(remMin)) : "";
                p.on("Memisahkan bagian " + chunk + "/" + n + eta, 0.03f + 0.97f * chunk / n);
            };

            DemucsPipeline.run(raw, total, runner, out, prog, cancel);

            for (int s = 0; s < writers.length; s++) {
                writers[s].close();
                writers[s] = null;
            }
            return files;
        } finally {
            try {
                if (holder[0] != null) holder[0].close();
            } catch (Exception ignored) { }
            for (WavWriter w : writers) {
                try {
                    if (w != null) w.close();
                } catch (Exception ignored) { }
            }
            raw.delete();
        }
    }
}
