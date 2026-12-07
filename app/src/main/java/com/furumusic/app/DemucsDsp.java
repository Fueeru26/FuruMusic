package com.furumusic.app;

import java.util.Arrays;

/**
 * Pra/pasca-proses HTDemucs di luar jaringan saraf (ONNX hanya berisi inti jaringan).
 *
 * Meniru Demucs: _spec (reflect-pad 1536, STFT n_fft 4096 hop 1024 Hann periodik,
 * normalized=True, buang bin terakhir, ambil frame 2..2+T) + _magnitude (cac), serta
 * _ispec (tambah 1 bin nol, 2 frame nol di tiap sisi, ISTFT normalized=True).
 *
 * Layout spektrogram: index = (c * NB + k) * NF + f, c = 0..3 -> [re L, im L, re R, im R].
 */
public final class DemucsDsp {

    public static final int SEG = 343980;                  // 7,8 detik @ 44,1 kHz
    public static final int NFFT = 4096;
    public static final int HOP = 1024;
    public static final int NB = NFFT / 2;                 // 2048 bin dipakai model
    public static final int NF = (SEG + HOP - 1) / HOP;    // 336 frame
    public static final int PAD = HOP / 2 * 3;             // 1536
    public static final int MAG_SIZE = 4 * NB * NF;

    private static final int TOTAL_FRAMES = NF + 4;
    private static final int TOT = NFFT + HOP * (TOTAL_FRAMES - 1);
    private static final int U0 = NFFT / 2 + PAD;          // 3584
    private static final float SCALE = (float) Math.sqrt(NFFT);   // 64

    private static final float[] WIN = new float[NFFT];
    private static final float[] ENV = new float[SEG];

    static {
        for (int i = 0; i < NFFT; i++) {
            WIN[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / NFFT)));
        }
        double[] env = new double[SEG];
        for (int f = 0; f < TOTAL_FRAMES; f++) {
            for (int n = 0; n < NFFT; n++) {
                int j = f * HOP + n - U0;
                if (j >= 0 && j < SEG) env[j] += (double) WIN[n] * WIN[n];
            }
        }
        for (int i = 0; i < SEG; i++) ENV[i] = (float) env[i];
    }

    private final float[] br = new float[NFFT];
    private final float[] bi = new float[NFFT];
    private final float[] yL = new float[TOT];
    private final float[] yR = new float[TOT];

    private static int reflect(int j) {
        if (j < 0) j = -j;
        if (j >= SEG) j = 2 * (SEG - 1) - j;
        return j;
    }

    /**
     * mix: [L(SEG), R(SEG)] -> mag (MAG_SIZE). Kedua kanal dihitung dengan satu FFT
     * (L di bagian real, R di bagian imajiner).
     */
    public void spec(float[] mix, float[] mag) {
        final float inv = 1f / SCALE;
        for (int f = 0; f < NF; f++) {
            int base = f * HOP - PAD;
            for (int n = 0; n < NFFT; n++) {
                int j = reflect(base + n);
                br[n] = mix[j] * WIN[n];
                bi[n] = mix[SEG + j] * WIN[n];
            }
            Fft.transform(br, bi, false);
            for (int k = 0; k < NB; k++) {
                int nk = (NFFT - k) & (NFFT - 1);
                float zr = br[k], zi = bi[k];
                float wr = br[nk], wi = bi[nk];
                mag[(0 * NB + k) * NF + f] = 0.5f * (zr + wr) * inv;
                mag[(1 * NB + k) * NF + f] = 0.5f * (zi - wi) * inv;
                mag[(2 * NB + k) * NF + f] = 0.5f * (zi + wi) * inv;
                mag[(3 * NB + k) * NF + f] = 0.5f * (wr - zr) * inv;
            }
        }
    }

    /** zf: keluaran cabang frekuensi untuk satu sumber (mulai dari offset off) -> outL/outR (SEG). */
    public void ispec(float[] zf, int off, float[] outL, float[] outR) {
        Arrays.fill(yL, 0f);
        Arrays.fill(yR, 0f);
        for (int f = 0; f < NF; f++) {
            Arrays.fill(br, 0f);
            Arrays.fill(bi, 0f);
            for (int k = 0; k < NB; k++) {
                float lr = zf[off + (0 * NB + k) * NF + f];
                float li = zf[off + (1 * NB + k) * NF + f];
                float rr = zf[off + (2 * NB + k) * NF + f];
                float ri = zf[off + (3 * NB + k) * NF + f];
                if (k == 0) { li = 0f; ri = 0f; }   // irfft mengabaikan imajiner DC
                // Z = XL + i*XR
                br[k] = lr - ri;
                bi[k] = li + rr;
                if (k > 0) {
                    int kk = NFFT - k;
                    br[kk] = lr + ri;
                    bi[kk] = -li + rr;
                }
            }
            Fft.transform(br, bi, true);
            int base = (f + 2) * HOP;
            for (int n = 0; n < NFFT; n++) {
                yL[base + n] += br[n] * WIN[n] * SCALE;
                yR[base + n] += bi[n] * WIN[n] * SCALE;
            }
        }
        for (int i = 0; i < SEG; i++) {
            float e = ENV[i];
            if (e > 1e-8f) {
                outL[i] = yL[i + U0] / e;
                outR[i] = yR[i + U0] / e;
            } else {
                outL[i] = 0f;
                outR[i] = 0f;
            }
        }
    }
}
