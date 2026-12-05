package com.kochetov228.sleepnoise;

import android.content.Context;
import android.content.SharedPreferences;

/** Small persistent settings store. */
public final class AppPrefs {
    private static final String FILE = "sleepnoise";
    private final SharedPreferences sp;

    public AppPrefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public Preset getPreset() {
        return Preset.fromName(sp.getString("preset", Preset.PINK.name()));
    }

    public void setPreset(Preset preset) {
        sp.edit().putString("preset", preset.name()).apply();
    }

    public int getVolume() {
        return sp.getInt("volume", 62);
    }

    public void setVolume(int volume) {
        sp.edit().putInt("volume", Math.max(0, Math.min(100, volume))).apply();
    }

    public int getTimerMinutes() {
        return sp.getInt("timer", 30);
    }

    public void setTimerMinutes(int minutes) {
        sp.edit().putInt("timer", Math.max(0, minutes)).apply();
    }
}
