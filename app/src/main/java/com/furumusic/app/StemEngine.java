package com.furumusic.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/** Memutar beberapa stem sekaligus dengan volume/mute/solo/seek/kecepatan per mixer. */
public class StemEngine {

    public static class Stem {
        public String name;
        public Uri uri;
        public MediaPlayer mp;
        public float volume = 1f;
        public boolean mute = false;
        public boolean solo = false;
    }

    private final Context ctx;
    public final List<Stem> stems = new ArrayList<>();
    private boolean playing = false;
    private float speed = 1f;

    public StemEngine(Context ctx) {
        this.ctx = ctx;
    }

    /** Panggil dari background thread (prepare() sinkron). */
    public synchronized void load(List<Uri> uris, List<String> names) throws Exception {
        release();
        for (int i = 0; i < uris.size(); i++) {
            Stem s = new Stem();
            s.name = names.get(i);
            s.uri = uris.get(i);
            s.mp = new MediaPlayer();
            s.mp.setDataSource(ctx, s.uri);
            s.mp.prepare();
            stems.add(s);
        }
        applyVolumes();
    }

    public synchronized boolean isLoaded() {
        return !stems.isEmpty();
    }

    public boolean isPlaying() {
        return playing;
    }

    public synchronized void play() {
        if (stems.isEmpty()) return;
        int pos = getPosition();
        for (Stem s : stems) {
            try {
                s.mp.seekTo(Math.min(pos, s.mp.getDuration()));
                s.mp.start();
            } catch (Exception ignored) { }
        }
        playing = true;
        applySpeed();
    }

    public synchronized void pause() {
        for (Stem s : stems) {
            try {
                if (s.mp.isPlaying()) s.mp.pause();
            } catch (Exception ignored) { }
        }
        playing = false;
    }

    public synchronized void seekTo(int ms) {
        for (Stem s : stems) {
            try {
                s.mp.seekTo(Math.max(0, Math.min(ms, s.mp.getDuration())));
            } catch (Exception ignored) { }
        }
    }

    public synchronized int getPosition() {
        if (stems.isEmpty()) return 0;
        try {
            return stems.get(0).mp.getCurrentPosition();
        } catch (Exception e) {
            return 0;
        }
    }

    public synchronized int getDuration() {
        int max = 0;
        for (Stem s : stems) {
            try {
                max = Math.max(max, s.mp.getDuration());
            } catch (Exception ignored) { }
        }
        return max;
    }

    public synchronized void setSpeed(float sp) {
        speed = sp;
        if (playing) applySpeed();
    }

    private void applySpeed() {
        for (Stem s : stems) {
            try {
                s.mp.setPlaybackParams(s.mp.getPlaybackParams().setSpeed(speed).setPitch(1f));
            } catch (Exception ignored) { }
        }
    }

    public synchronized void applyVolumes() {
        boolean anySolo = false;
        for (Stem s : stems) if (s.solo) anySolo = true;
        for (Stem s : stems) {
            float v = s.volume;
            if (s.mute) v = 0f;
            if (anySolo && !s.solo) v = 0f;
            try {
                s.mp.setVolume(v, v);
            } catch (Exception ignored) { }
        }
    }

    /** Koreksi drift antar stem; panggil berkala saat playing. */
    public synchronized void syncDrift() {
        if (!playing || stems.size() < 2) return;
        int master = getPosition();
        for (int i = 1; i < stems.size(); i++) {
            Stem s = stems.get(i);
            try {
                int p = s.mp.getCurrentPosition();
                if (master < s.mp.getDuration() - 300 && Math.abs(p - master) > 80) {
                    s.mp.seekTo(master);
                }
            } catch (Exception ignored) { }
        }
    }

    public synchronized void release() {
        for (Stem s : stems) {
            try {
                s.mp.release();
            } catch (Exception ignored) { }
        }
        stems.clear();
        playing = false;
    }
}
