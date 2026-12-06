package com.furumusic.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * Pipeline pemisahan per segmen (tanpa dependensi Android/ONNX supaya bisa diuji).
 *
 * Audio mentah (PCM 16-bit stereo 44.1 kHz interleaved) dibaca per segmen N sampel dengan
 * overlap OV di kedua sisi. Tiap segmen: STFT -> model per target -> soft mask -> ISTFT,
 * lalu hanya bagian tengah (STEP sampel) yang ditulis. Memori tetap kecil walau lagunya panjang.
 */
public final class StemPipeline {

    public interface Runner {
        /** mag: (1,2,F,T) magnitudo campuran; est: keluaran estimasi magnitudo target (ukuran sama). */
        void run(int target, float[] mag, float[] est) throws Exception;
    }

    public interface Out {
        void write(int target, float[] l, float[] r, int off, int n) throws Exception;
    }

    public interface Progress {
        void on(int segment, int totalSegments);
    }

    private StemPipeline() { }

    public static void run(File raw, long total, int nTargets, Runner runner, Out out, Progress prog)
            throws Exception {
        final int N = Dsp.N, F = Dsp.F, T = Dsp.T, OV = Dsp.OV, STEP = Dsp.STEP;
        final int SZ = 2 * F * T;

        float[] segL = new float[N], segR = new float[N];
        float[] outL = new float[N], outR = new float[N];
        float[] mag = new float[SZ], mixRe = new float[SZ], mixIm = new float[SZ];
        float[] mre = new float[SZ], mim = new float[SZ];
        float[] sum = new float[SZ];
        float[][] est = new float[nTargets][SZ];
        byte[] tmp = new byte[N * 4];

        int nSeg = (int) ((total + STEP - 1) / STEP);
        try (RandomAccessFile raf = new RandomAccessFile(raw, "r")) {
            for (int k = 0; k < nSeg; k++) {
                long start = (long) k * STEP - OV;
                readSegment(raf, start, total, segL, segR, tmp);
                Dsp.stft(segL, segR, mag, mixRe, mixIm);

                Arrays.fill(sum, 0f);
                for (int t = 0; t < nTargets; t++) {
                    runner.run(t, mag, est[t]);
                    float[] e = est[t];
                    for (int i = 0; i < SZ; i++) sum[i] += e[i] * e[i];
                }

                int keep = (int) Math.min(STEP, total - (long) k * STEP);
                for (int t = 0; t < nTargets; t++) {
                    float[] e = est[t];
                    for (int i = 0; i < SZ; i++) {
                        float m = e[i] * e[i] / (sum[i] + 1e-10f);
                        mre[i] = mixRe[i] * m;
                        mim[i] = mixIm[i] * m;
                    }
                    Dsp.istft(mre, mim, outL, outR);
                    out.write(t, outL, outR, OV, keep);
                }
                if (prog != null) prog.on(k + 1, nSeg);
            }
        }
    }

    private static void readSegment(RandomAccessFile raf, long start, long total,
                                    float[] l, float[] r, byte[] tmp) throws Exception {
        Arrays.fill(l, 0f);
        Arrays.fill(r, 0f);
        long a = Math.max(start, 0);
        long b = Math.min(start + Dsp.N, total);
        if (b <= a) return;
        int n = (int) (b - a);
        raf.seek(a * 4);
        raf.readFully(tmp, 0, n * 4);
        ShortBuffer sb = ByteBuffer.wrap(tmp, 0, n * 4).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int off = (int) (a - start);
        for (int i = 0; i < n; i++) {
            l[off + i] = sb.get() / 32768f;
            r[off + i] = sb.get() / 32768f;
        }
    }
}
