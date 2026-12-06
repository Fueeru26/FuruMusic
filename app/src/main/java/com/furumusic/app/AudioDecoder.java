package com.furumusic.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Mendekode MP3/FLAC/AAC/dll dengan MediaCodec menjadi PCM 16-bit stereo 44.1 kHz
 * (interleaved, little endian) di file sementara. Sample rate lain diubah dengan interpolasi linear.
 */
public final class AudioDecoder {

    public interface Cb {
        void onProgress(float fraction);
    }

    private static final int ENCODING_PCM_FLOAT = 4; // AudioFormat.ENCODING_PCM_FLOAT

    private AudioDecoder() { }

    private static final class Sink {
        final OutputStream os;
        double ratio;
        double nextT = 0;
        long g = 0;
        float pl, pr;
        long outFrames = 0;
        final byte[] buf = new byte[1 << 16];
        int pos = 0;

        Sink(OutputStream os, double srcRate) {
            this.os = os;
            this.ratio = srcRate / 44100.0;
        }

        void push(float l, float r) throws IOException {
            if (g == 0) { pl = l; pr = r; }
            while (nextT <= g) {
                float frac = (float) (nextT - (g - 1));
                emit(pl + (l - pl) * frac, pr + (r - pr) * frac);
                nextT += ratio;
            }
            pl = l;
            pr = r;
            g++;
        }

        private void emit(float l, float r) throws IOException {
            if (pos + 4 > buf.length) flush();
            short sl = clip(l), sr = clip(r);
            buf[pos++] = (byte) (sl & 0xff);
            buf[pos++] = (byte) ((sl >> 8) & 0xff);
            buf[pos++] = (byte) (sr & 0xff);
            buf[pos++] = (byte) ((sr >> 8) & 0xff);
            outFrames++;
        }

        void flush() throws IOException {
            os.write(buf, 0, pos);
            pos = 0;
        }

        private static short clip(float v) {
            int s = Math.round(v * 32767f);
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            return (short) s;
        }
    }

    /** @return jumlah frame stereo 44.1 kHz yang ditulis ke file `out`. */
    public static long decodeToRaw(Context ctx, Uri uri, File out, Cb cb) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
            ex.setDataSource(ctx, uri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) throw new Exception("File tidak berisi audio");
            ex.selectTrack(track);

            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int ch = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
            boolean isFloat = false;

            try {
                codec = MediaCodec.createDecoderByType(mime);
            } catch (Exception e) {
                throw new Exception("Format audio tidak didukung perangkat: " + mime);
            }
            codec.configure(fmt, null, null, 0);
            codec.start();

            Sink sink = new Sink(os, rate);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            long lastCb = 0;

            while (!outDone) {
                if (!inDone) {
                    int ii = codec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(ii);
                        int n = ex.readSampleData(ib, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = codec.dequeueOutputBuffer(info, 10000);
                if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        int bps = isFloat ? 4 : 2;
                        int frames = info.size / (bps * Math.max(ch, 1));
                        for (int i = 0; i < frames; i++) {
                            float l = 0, r = 0;
                            for (int c = 0; c < ch; c++) {
                                float v = isFloat ? ob.getFloat() : ob.getShort() / 32768f;
                                if (c == 0) l = v;
                                if (c == 1) r = v;
                            }
                            if (ch == 1) r = l;
                            sink.push(l, r);
                        }
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                    if (cb != null && durUs > 0 && info.presentationTimeUs - lastCb > 2_000_000) {
                        lastCb = info.presentationTimeUs;
                        cb.onProgress(Math.min(1f, info.presentationTimeUs / (float) durUs));
                    }
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sink.ratio = of.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 44100.0;
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        isFloat = of.getInteger(MediaFormat.KEY_PCM_ENCODING) == ENCODING_PCM_FLOAT;
                    }
                }
            }
            sink.flush();
            if (sink.outFrames == 0) throw new Exception("Gagal mendekode audio");
            return sink.outFrames;
        } finally {
            try {
                if (codec != null) {
                    codec.stop();
                    codec.release();
                }
            } catch (Exception ignored) { }
            ex.release();
        }
    }
}
