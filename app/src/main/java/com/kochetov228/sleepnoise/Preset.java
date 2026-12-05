package com.kochetov228.sleepnoise;

/** Built-in sleep sounds. All of them are synthesized in real time. */
public enum Preset {
    WHITE("Белый шум", "◌", "Ровный широкий шум"),
    PINK("Розовый шум", "◍", "Мягкий, приятный слуху"),
    BROWN("Коричневый шум", "●", "Глубокий низкий гул"),
    RAIN("Дождь", "☂", "Капли за окном"),
    FAN("Вентилятор", "✳", "Ровный шум лопастей"),
    OCEAN("Океан", "≈", "Волны на берегу");

    public final String title;
    public final String glyph;
    public final String description;

    Preset(String title, String glyph, String description) {
        this.title = title;
        this.glyph = glyph;
        this.description = description;
    }

    public static Preset fromName(String name) {
        if (name != null) {
            try {
                return valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // fall through to default
            }
        }
        return PINK;
    }
}
