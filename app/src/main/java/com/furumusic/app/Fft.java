package com.furumusic.app;

/** FFT kompleks radix-2 ukuran 4096 (in-place). inverse=true sudah termasuk skala 1/N. */
final class Fft {

    static final int N = 4096;
    private static final float[] COS = new float[N / 2];
    private static final float[] SIN = new float[N / 2];
    private static final int[] REV = new int[N];

    static {
        for (int i = 0; i < N / 2; i++) {
            COS[i] = (float) Math.cos(2.0 * Math.PI * i / N);
            SIN[i] = (float) Math.sin(2.0 * Math.PI * i / N);
        }
        int bits = Integer.numberOfTrailingZeros(N);
        for (int i = 0; i < N; i++) {
            REV[i] = Integer.reverse(i) >>> (32 - bits);
        }
    }

    private Fft() { }

    static void transform(float[] re, float[] im, boolean inverse) {
        final int n = N;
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
}
