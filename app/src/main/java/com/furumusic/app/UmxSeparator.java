package com.furumusic.app;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Pemisahan stem 100% di HP memakai Open-Unmix (umxhq) via ONNX Runtime. */
public final class UmxSeparator {

    public static final String[] TARGETS = {"vocals", "drums", "bass", "other"};

    public interface Progress {
        void on(String message, float fraction);
    }

    private UmxSeparator() { }

    public static boolean modelsReady(File modelDir) {
        for (String t : TARGETS) {
            if (!new File(modelDir, t + ".onnx").exists()) return false;
        }
        return true;
    }

    public static List<File> separate(Context ctx, Uri song, File modelDir, File outDir, Progress p)
            throws Exception {
        for (String t : TARGETS) {
            if (!new File(modelDir, t + ".onnx").exists()) {
                throw new Exception("Model " + t + ".onnx belum diimpor");
            }
        }
        outDir.mkdirs();
        final File raw = new File(ctx.getCacheDir(), "pcm.raw");

        final OrtEnvironment env = OrtEnvironment.getEnvironment();
        final OrtSession[] sessions = new OrtSession[TARGETS.length];
        final String[] inNames = new String[TARGETS.length];
        final WavWriter[] writers = new WavWriter[TARGETS.length];
        final List<File> outFiles = new ArrayList<>();

        try {
            p.on("Mendekode audio...", 0f);
            final long total = AudioDecoder.decodeToRaw(ctx, song, raw,
                    f -> p.on("Mendekode audio...", 0.05f * f));

            p.on("Memuat model...", 0.05f);
            int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors()));
            for (int t = 0; t < TARGETS.length; t++) {
                OrtSession.SessionOptions so = new OrtSession.SessionOptions();
                so.setIntraOpNumThreads(threads);
                sessions[t] = env.createSession(new File(modelDir, TARGETS[t] + ".onnx").getAbsolutePath(), so);
                inNames[t] = sessions[t].getInputNames().iterator().next();
            }
            for (int t = 0; t < TARGETS.length; t++) {
                File f = new File(outDir, TARGETS[t] + ".wav");
                writers[t] = new WavWriter(f);
                outFiles.add(f);
            }

            final long[] shape = {1, 2, Dsp.F, Dsp.T};
            final int expected = 2 * Dsp.F * Dsp.T;

            StemPipeline.Runner runner = (t, mag, est) -> {
                try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(mag), shape);
                     OrtSession.Result r = sessions[t].run(Collections.singletonMap(inNames[t], in))) {
                    OnnxTensor o = (OnnxTensor) r.get(0);
                    FloatBuffer fb = o.getFloatBuffer();
                    if (fb.remaining() != expected) {
                        throw new Exception("Bentuk output model tidak cocok (" + fb.remaining()
                                + " != " + expected + "). Ekspor ulang model dengan skrip yang disertakan.");
                    }
                    fb.get(est, 0, expected);
                }
            };

            StemPipeline.Out out = (t, l, r, off, n) -> writers[t].write(l, r, off, n);

            StemPipeline.Progress prog = (seg, n) ->
                    p.on("Memisahkan bagian " + seg + " dari " + n + "...", 0.05f + 0.95f * seg / n);

            StemPipeline.run(raw, total, TARGETS.length, runner, out, prog);

            for (WavWriter w : writers) w.close();
            java.util.Arrays.fill(writers, null);
            return outFiles;
        } finally {
            for (OrtSession s : sessions) {
                try { if (s != null) s.close(); } catch (Exception ignored) { }
            }
            for (WavWriter w : writers) {
                try { if (w != null) w.close(); } catch (Exception ignored) { }
            }
            raw.delete();
        }
    }
}
