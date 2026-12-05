package com.kochetov228.sleepnoise;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Real-time noise synthesizer. No audio files: every preset is generated
 * sample by sample and streamed into an AudioTrack.
 */
public final class NoiseEngine {
    public static final int SAMPLE_RATE = 44100;

    private static final int BLOCK = 2048;
    private static final long FADE_MS = 25_000L;
    private static final Preset[] ALL = Preset.values();

    public interface Listener {
        void onNoiseStateChanged();
    }

    private static NoiseEngine instance;

    public static synchronized NoiseEngine get(Context context) {
        if (instance == null) {
            instance = new NoiseEngine(context.getApplicationContext());
        }
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();

    private volatile boolean running;
    private volatile boolean stopping;
    private volatile Preset preset = Preset.PINK;
    private volatile int timerMinutes = 0;
    private volatile long timerEndAt = 0L;
    private volatile float volume = 0.62f;

    private AudioTrack track;
    private Thread worker;

    private NoiseEngine(Context context) {
        // Application context is intentionally not stored: only AudioTrack is used.
    }

    public boolean isPlaying() {
        return running;
    }

    public Preset getPreset() {
        return preset;
    }

    public void setPreset(Preset next) {
        if (next == null) return;
        preset = next;
        notifyListeners();
    }

    public float getVolume() {
        return volume;
    }

    public void setVolume(float value) {
        if (value < 0f) value = 0f;
        if (value > 1f) value = 1f;
        volume = value;
    }

    public int getTimerMinutes() {
        return timerMinutes;
    }

    /** Arms the sleep timer. Takes effect immediately when playing. */
    public void setTimerMinutes(int minutes) {
        if (minutes < 0) minutes = 0;
        timerMinutes = minutes;
        if (running) {
            timerEndAt = minutes > 0
                    ? SystemClock.elapsedRealtime() + minutes * 60_000L
                    : 0L;
        }
        notifyListeners();
    }

    /** Seconds left on the active timer, or -1 when no timer is running. */
    public int getTimerSecondsLeft() {
        long end = timerEndAt;
        if (!running || end <= 0L) return -1;
        long left = end - SystemClock.elapsedRealtime();
        return (int) Math.max(0L, (left + 999L) / 1000L);
    }

    public synchronized void play() {
        if (running) return;
        running = true;
        stopping = false;
        timerEndAt = timerMinutes > 0
                ? SystemClock.elapsedRealtime() + timerMinutes * 60_000L
                : 0L;
        worker = new Thread(this::runAudio, "sleep-noise-audio");
        worker.start();
        notifyListeners();
    }

    public synchronized void pause() {
        if (!running) {
            timerEndAt = 0L;
            return;
        }
        stopping = true;
        Thread w = worker;
        if (w != null && w != Thread.currentThread()) {
            try {
                w.join(500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        running = false;
        stopping = false;
        timerEndAt = 0L;
        AudioTrack t;
        synchronized (this) {
            t = track;
            track = null;
            worker = null;
        }
        releaseTrack(t);
        notifyListeners();
    }

    public void addListener(Listener listener) {
        if (listener == null) return;
        synchronized (listeners) {
            if (!listeners.contains(listener)) listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        synchronized (listeners) {
            listeners.remove(listener);
        }
    }

    private void notifyListeners() {
        List<Listener> copy;
        synchronized (listeners) {
            copy = new ArrayList<>(listeners);
        }
        if (copy.isEmpty()) return;
        main.post(() -> {
            for (Listener l : copy) {
                l.onNoiseStateChanged();
            }
        });
    }

    private void runAudio() {
        int minBuffer = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(minBuffer * 2, BLOCK * 4 * 4);

        AudioTrack t = null;
        boolean timeUp = false;
        try {
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();

            synchronized (this) {
                if (!running) return;
                track = t;
            }
            t.play();

            Synth synth = new Synth();
            short[] out = new short[BLOCK * 2];
            float gain = 0f;
            final float smoothing = 0.0018f;

            while (running) {
                long now = SystemClock.elapsedRealtime();
                long end = timerEndAt;
                float target = stopping ? 0f : volume;

                if (end > 0L) {
                    long left = end - now;
                    if (left <= 0L) {
                        target = 0f;
                        timeUp = true;
                    } else if (left < FADE_MS) {
                        target = volume * (left / (float) FADE_MS);
                    }
                }

                int desired = preset.ordinal();
                for (int i = 0; i < BLOCK; i++) {
                    gain += (target - gain) * smoothing;
                    float sample = synth.next(desired);
                    int value = Math.round(sample * gain * 32000f);
                    if (value > 32767) value = 32767;
                    if (value < -32768) value = -32768;
                    out[i * 2] = (short) value;
                    out[i * 2 + 1] = (short) value;
                }

                int written = t.write(out, 0, out.length);
                if (written <= 0) break;
                if ((stopping || timeUp) && gain < 0.0025f) break;
            }
        } catch (Throwable ignored) {
            // Audio device unavailable: stop quietly, UI will show paused state.
        } finally {
            synchronized (this) {
                if (track == t) track = null;
                running = false;
                stopping = false;
            }
            releaseTrack(t);
            timerEndAt = 0L;
            notifyListeners();
        }
    }

    private static void releaseTrack(AudioTrack t) {
        if (t == null) return;
        try {
            t.pause();
        } catch (Throwable ignored) {
        }
        try {
            t.flush();
        } catch (Throwable ignored) {
        }
        try {
            t.release();
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- synth

    private static final class Synth {
        private final Random random = new Random();
        private final Gen[] gens = new Gen[ALL.length];
        private int current;
        private int target;
        private float blend = 1f;

        Synth() {
            for (int i = 0; i < gens.length; i++) gens[i] = new Gen();
            current = 0;
            target = 0;
        }

        float next(int desired) {
            if (desired != target) {
                target = desired;
                blend = 0f;
            }
            if (blend < 1f) {
                blend += 1f / (SAMPLE_RATE * 0.35f);
                if (blend >= 1f) {
                    blend = 1f;
                    current = target;
                }
            }
            if (current == target) {
                return gens[current].sample(ALL[current], random);
            }
            float a = gens[current].sample(ALL[current], random);
            float b = gens[target].sample(ALL[target], random);
            return a + (b - a) * blend;
        }
    }

    private static final class Gen {
        private float pink0, pink1, pink2;
        private float brown;

        private float rainHp, rainPrev, rainLow;
        private final float[] dropPhase = new float[4];
        private final float[] dropEnv = new float[4];
        private final float[] dropFreq = new float[4];

        private float fanLow, fanHiss, fanPhase, fanLfo;
        private float oceanLow, oceanRumble, oceanPhase;

        float sample(Preset p, Random r) {
            float w = r.nextFloat() * 2f - 1f;

            switch (p) {
                case WHITE:
                    return w * 0.32f;

                case PINK:
                    pink0 = 0.99765f * pink0 + w * 0.0990460f;
                    pink1 = 0.96300f * pink1 + w * 0.2965164f;
                    pink2 = 0.57000f * pink2 + w * 1.0526913f;
                    return (pink0 + pink1 + pink2 + w * 0.1848f) * 0.115f;

                case BROWN:
                    brown = (brown + 0.02f * w) / 1.02f;
                    return brown * 3.6f;

                case RAIN: {
                    rainHp = 0.985f * (rainHp + w - rainPrev);
                    rainPrev = w;
                    rainLow = 0.995f * rainLow + 0.005f * w;
                    float out = rainHp * 0.16f + rainLow * 5.5f + w * 0.03f;
                    if (r.nextFloat() < 0.00006f) {
                        int slot = 0;
                        for (int i = 1; i < dropEnv.length; i++) {
                            if (dropEnv[i] < dropEnv[slot]) slot = i;
                        }
                        dropEnv[slot] = 0.25f + r.nextFloat() * 0.45f;
                        dropFreq[slot] = 700f + r.nextFloat() * 2300f;
                        dropPhase[slot] = 0f;
                    }
                    for (int i = 0; i < dropEnv.length; i++) {
                        if (dropEnv[i] > 0.0001f) {
                            dropPhase[i] += 6.2831853f * dropFreq[i] / SAMPLE_RATE;
                            out += (float) Math.sin(dropPhase[i]) * dropEnv[i] * 0.10f;
                            dropEnv[i] *= 0.99982f;
                        }
                    }
                    return out;
                }

                case FAN: {
                    fanLow = 0.988f * fanLow + 0.012f * w;
                    fanHiss = 0.94f * fanHiss + 0.06f * w;
                    fanPhase += 6.2831853f * 92f / SAMPLE_RATE;
                    if (fanPhase > 6.2831853f) fanPhase -= 6.2831853f;
                    fanLfo += 6.2831853f * 0.11f / SAMPLE_RATE;
                    if (fanLfo > 6.2831853f) fanLfo -= 6.2831853f;
                    float am = 0.82f + 0.18f * (float) Math.sin(fanLfo);
                    float hum = (float) (Math.sin(fanPhase) + 0.35 * Math.sin(2 * fanPhase));
                    return fanLow * 4.6f * am
                            + (w - fanLow) * 0.035f * am
                            + hum * 0.035f;
                }

                case OCEAN: {
                    oceanLow = 0.992f * oceanLow + 0.008f * w;
                    oceanRumble = 0.9992f * oceanRumble + 0.0008f * w;
                    oceanPhase += 6.2831853f * 0.075f / SAMPLE_RATE;
                    if (oceanPhase > 6.2831853f) oceanPhase -= 6.2831853f;
                    float wave = 0.5f + 0.5f * (float) Math.sin(oceanPhase);
                    wave = wave * wave;
                    return oceanLow * 5.2f * (0.18f + 0.82f * wave)
                            + oceanRumble * 3.0f
                            + w * 0.015f * (0.2f + 0.8f * wave);
                }

                default:
                    return 0f;
            }
        }
    }
}
