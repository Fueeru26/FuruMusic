package com.furumusic.app;

/**
 * STFT / ISTFT yang cocok dengan Open-Unmix (torch.stft: n_fft=4096, hop=1024,
 * window Hann periodik, center=True, pad reflect, tanpa normalisasi).
 *
 * Layout spektrogram: index = (ch * F + k) * T + f
 *   ch = 0..1 (L/R), k = bin frekuensi 0..F-1, f = frame 0..T-1
 * Cocok dengan tensor ONNX berbentuk (1, 2, F, T).
 */
public final class Dsp {

    public static final int NFFT = 4096;
    public static final int HOP = 1024;
    public static final int F = NFFT / 2 + 1;      // 2049
    public static final int T = 601;               // jumlah frame per segmen (tetap)
    public static final int N = (T - 1) * HOP;     // sampel per segmen = 614400
    public static final int OV = 44 * HOP;         // overlap tiap sisi = 45056
    public static final int STEP = N - 2 * OV;     // bagian tengah yang dipakai = 524288

    private static final float[] WIN = new float[NFFT];
    private static final float[] COS = new float[NFFT / 2];
    private static final float[] SIN = new float[NFFT / 2];
    private static final int[] REV = new int[NFFT];
    private static final float[] ENV = new float[N];

    static {
        for (int i = 0; i < NFFT; i++) {
            WIN[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / NFFT)));
        }
        for (int i = 0; i < NFFT / 2; i++) {
            COS[i] = (float) Math.cos(2.0 * Math.PI * i / NFFT);
            SIN[i] = (float) Math.sin(2.0 * Math.PI * i / NFFT);
        }
        int bits = Integer.numberOfTrailingZeros(NFFT);
        for (int i = 0; i < NFFT; i++) {
            REV[i] = Integer.reverse(i) >>> (32 - bits);
        }
        for (int f = 0; f < T; f++) {
            int base = f * HOP - NFFT / 2;
            for (int n = 0; n < NFFT; n++) {
                int j = base + n;
                if (j >= 0 && j < N) ENV[j] += WIN[n] * WIN[n];
            }
        }
    }

    private Dsp() { }

    /** FFT in-place radix-2. inverse=true sudah termasuk skala 1/N. */
    static void fft(float[] re, float[] im, boolean inverse) {
        final int n = NFFT;
        for (int i = 0; i < n; i++) {
            int j = REV[i];
            if (j > i) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        final float sgn = inverse ? 1f : -1f;
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1;
            int step = n / len;
            for (int i = 0; i < n; i += len) {
                for (int j = 0, k = 0; j < half; j++, k += step) {
                    float wr = COS[k];
                    float wi = sgn * SIN[k];
                    int a = i + j;
                    int b = a + half;
                    float tr = re[b] * wr - im[b] * wi;
                    float ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                }
            }
        }
        if (inverse) {
            float s = 1f / n;
            for (int i = 0; i < n; i++) { re[i] *= s; im[i] *= s; }
        }
    }

    private static int reflect(int j) {
        if (j < 0) j = -j;
        if (j >= N) j = 2 * (N - 1) - j;
        return j;
    }

    /**
     * STFT dua kanal sekaligus (L di bagian real, R di bagian imajiner).
     * l, r: panjang N. Hasil: mag (magnitudo), re, im, masing-masing 2*F*T.
     */
    public static void stft(float[] l, float[] r, float[] mag, float[] re, float[] im) {
        float[] br = new float[NFFT];
        float[] bi = new float[NFFT];
        final int chOff = F * T;
        for (int f = 0; f < T; f++) {
            int base = f * HOP - NFFT / 2;
            for (int n = 0; n < NFFT; n++) {
                int j = reflect(base + n);
                br[n] = l[j] * WIN[n];
                bi[n] = r[j] * WIN[n];
            }
            fft(br, bi, false);
            for (int k = 0; k < F; k++) {
                int nk = (NFFT - k) & (NFFT - 1);
                float zr = br[k], zi = bi[k];
                float wr = br[nk], wi = bi[nk];
                float lr = 0.5f * (zr + wr);
                float li = 0.5f * (zi - wi);
                float rr = 0.5f * (zi + wi);
                float ri = 0.5f * (wr - zr);
                int i0 = k * T + f;
                int i1 = chOff + i0;
                re[i0] = lr; im[i0] = li; mag[i0] = (float) Math.sqrt(lr * lr + li * li);
                re[i1] = rr; im[i1] = ri; mag[i1] = (float) Math.sqrt(rr * rr + ri * ri);
            }
        }
    }

    /** ISTFT dua kanal. re/im: spektrum kompleks (layout sama), outL/outR: panjang N. */
    public static void istft(float[] re, float[] im, float[] outL, float[] outR) {
        java.util.Arrays.fill(outL, 0f);
        java.util.Arrays.fill(outR, 0f);
        float[] br = new float[NFFT];
        float[] bi = new float[NFFT];
        final int chOff = F * T;
        for (int f = 0; f < T; f++) {
            for (int k = 0; k < F; k++) {
                int i0 = k * T + f;
                int i1 = chOff + i0;
                float lr = re[i0], li = im[i0], rr = re[i1], ri = im[i1];
                // Z = XL + i*XR
                br[k] = lr - ri;
                bi[k] = li + rr;
                if (k > 0 && k < NFFT / 2) {
                    int kk = NFFT - k;
                    br[kk] = lr + ri;
                    bi[kk] = -li + rr;
                }
            }
            fft(br, bi, true);
            int base = f * HOP - NFFT / 2;
            for (int n = 0; n < NFFT; n++) {
                int j = base + n;
                if (j >= 0 && j < N) {
                    outL[j] += br[n] * WIN[n];
                    outR[j] += bi[n] * WIN[n];
                }
            }
        }
        for (int j = 0; j < N; j++) {
            float e = ENV[j];
            if (e > 1e-8f) {
                outL[j] /= e;
                outR[j] /= e;
            }
        }
    }
}
