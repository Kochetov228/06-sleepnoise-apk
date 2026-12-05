package com.kochetov228.sleepnoise;

import android.Manifest;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final int[] TIMER_OPTIONS = {0, 15, 30, 60, 90};

    private NoiseEngine engine;
    private AppPrefs prefs;

    private MaterialCardView playCard;
    private ImageView playIcon;
    private TextView playLabel;
    private TextView currentPreset;
    private TextView timerStatus;
    private TextView volumeValue;
    private Slider volumeSlider;
    private GridLayout presetGrid;
    private LinearLayout timerRow;

    private final List<PresetCard> presetCards = new ArrayList<>();
    private final List<MaterialButton> timerButtons = new ArrayList<>();

    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            updateTimerText();
            if (engine.isPlaying()) {
                ticker.postDelayed(this, 1000L);
            }
        }
    };

    private final NoiseEngine.Listener engineListener = this::refresh;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        engine = NoiseEngine.get(this);
        prefs = new AppPrefs(this);

        setContentView(R.layout.activity_main);

        playCard = findViewById(R.id.playCard);
        playIcon = findViewById(R.id.playIcon);
        playLabel = findViewById(R.id.playLabel);
        currentPreset = findViewById(R.id.currentPreset);
        timerStatus = findViewById(R.id.timerStatus);
        volumeValue = findViewById(R.id.volumeValue);
        volumeSlider = findViewById(R.id.volumeSlider);
        presetGrid = findViewById(R.id.presetGrid);
        timerRow = findViewById(R.id.timerRow);

        buildPresetCards();
        buildTimerButtons();

        engine.setPreset(prefs.getPreset());
        engine.setVolume(prefs.getVolume() / 100f);
        engine.setTimerMinutes(prefs.getTimerMinutes());

        volumeSlider.setValue(prefs.getVolume());
        volumeValue.setText(String.format(Locale.US, "%d%%", prefs.getVolume()));
        volumeSlider.addOnChangeListener((slider, value, fromUser) -> {
            int percent = Math.round(value);
            engine.setVolume(percent / 100f);
            prefs.setVolume(percent);
            volumeValue.setText(String.format(Locale.US, "%d%%", percent));
        });

        playCard.setOnClickListener(v -> togglePlayback());

        requestNotificationPermission();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        engine.addListener(engineListener);
        refresh();
        startTicker();
    }

    @Override
    protected void onPause() {
        engine.removeListener(engineListener);
        ticker.removeCallbacks(tickRunnable);
        super.onPause();
    }

    private void togglePlayback() {
        if (engine.isPlaying()) {
            engine.pause();
            NoiseService.stop(this);
        } else {
            engine.play();
            NoiseService.start(this);
        }
        startTicker();
        refresh();
    }

    private void selectPreset(Preset preset) {
        engine.setPreset(preset);
        prefs.setPreset(preset);
        if (!engine.isPlaying()) {
            engine.play();
            NoiseService.start(this);
        }
        startTicker();
        refresh();
    }

    private void selectTimer(int minutes) {
        engine.setTimerMinutes(minutes);
        prefs.setTimerMinutes(minutes);
        if (engine.isPlaying()) {
            NoiseService.update(this);
        }
        refresh();
    }

    private void startTicker() {
        ticker.removeCallbacks(tickRunnable);
        if (engine.isPlaying()) {
            ticker.post(tickRunnable);
        }
    }

    private void refresh() {
        if (engine == null) return;
        boolean playing = engine.isPlaying();

        playIcon.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        playLabel.setText(playing ? "Пауза" : "Включить");
        currentPreset.setText(engine.getPreset().title);

        for (PresetCard item : presetCards) {
            boolean selected = item.preset == engine.getPreset();
            item.card.setStrokeWidth(dp(selected ? 2 : 1));
            item.card.setStrokeColor(color(selected ? R.color.accent : R.color.stroke));
            item.card.setCardBackgroundColor(color(selected ? R.color.surface_high : R.color.surface));

            GradientDrawable badge = new GradientDrawable();
            badge.setShape(GradientDrawable.OVAL);
            badge.setColor(color(selected ? R.color.accent : R.color.surface_badge));
            item.badge.setBackground(badge);
            item.badge.setTextColor(color(selected ? R.color.bg : R.color.accent));
            item.name.setTextColor(color(selected ? R.color.accent : R.color.text));
        }

        for (int i = 0; i < timerButtons.size(); i++) {
            MaterialButton button = timerButtons.get(i);
            boolean selected = TIMER_OPTIONS[i] == engine.getTimerMinutes();
            if (selected) {
                button.setBackgroundTintList(ColorStateList.valueOf(color(R.color.accent)));
                button.setTextColor(color(R.color.bg));
                button.setStrokeWidth(0);
            } else {
                button.setBackgroundTintList(ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
                button.setTextColor(color(R.color.text));
                button.setStrokeColor(ColorStateList.valueOf(color(R.color.stroke)));
                button.setStrokeWidth(dp(1));
            }
        }

        updateTimerText();
    }

    private void updateTimerText() {
        int left = engine.getTimerSecondsLeft();
        int minutes = engine.getTimerMinutes();

        if (engine.isPlaying() && left >= 0) {
            if (left <= 25) {
                timerStatus.setText("Плавное затухание · " + format(left));
            } else {
                timerStatus.setText("Осталось " + format(left) + " · плавное затухание");
            }
        } else if (minutes > 0) {
            timerStatus.setText("Таймер сна: " + minutes + " мин");
        } else {
            timerStatus.setText("Таймер выключен");
        }
    }

    private static String format(int seconds) {
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void buildPresetCards() {
        presetGrid.removeAllViews();
        presetCards.clear();

        Preset[] all = Preset.values();
        for (int i = 0; i < all.length; i++) {
            Preset preset = all[i];

            MaterialCardView card = new MaterialCardView(this);
            card.setRadius(dp(18));
            card.setCardElevation(0f);
            card.setClickable(true);
            card.setFocusable(true);

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(14), dp(14), dp(14), dp(14));

            TextView badge = new TextView(this);
            badge.setText(preset.glyph);
            badge.setTextSize(20f);
            badge.setGravity(Gravity.CENTER);
            badge.setTypeface(Typeface.DEFAULT);
            box.addView(badge, new LinearLayout.LayoutParams(dp(38), dp(38)));

            TextView name = new TextView(this);
            name.setText(preset.title);
            name.setTextSize(14f);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nameParams.topMargin = dp(10);
            box.addView(name, nameParams);

            TextView description = new TextView(this);
            description.setText(preset.description);
            description.setTextSize(11f);
            description.setTextColor(color(R.color.muted));
            LinearLayout.LayoutParams descriptionParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            descriptionParams.topMargin = dp(2);
            box.addView(description, descriptionParams);

            card.addView(box, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = 0;
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            params.columnSpec = GridLayout.spec(i % 2, 1f);
            params.rowSpec = GridLayout.spec(i / 2);
            params.setMargins(dp(5), dp(5), dp(5), dp(5));
            presetGrid.addView(card, params);

            card.setOnClickListener(v -> selectPreset(preset));
            presetCards.add(new PresetCard(preset, card, badge, name));
        }
    }

    private void buildTimerButtons() {
        timerRow.removeAllViews();
        timerButtons.clear();

        for (int minutes : TIMER_OPTIONS) {
            MaterialButton button = new MaterialButton(
                    this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
            button.setText(minutes == 0 ? "Выкл" : String.valueOf(minutes));
            button.setTextSize(13f);
            button.setAllCaps(false);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            button.setInsetTop(0);
            button.setInsetBottom(0);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setPadding(0, 0, 0, 0);
            button.setCornerRadius(dp(22));
            button.setElevation(0f);
            button.setRippleColor(ColorStateList.valueOf(0x33A9B8FF));

            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(0, dp(44), 1f);
            params.setMargins(dp(4), 0, dp(4), 0);
            timerRow.addView(button, params);

            button.setOnClickListener(v -> selectTimer(minutes));
            timerButtons.add(button);
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int color(int resId) {
        return ContextCompat.getColor(this, resId);
    }

    private static final class PresetCard {
        final Preset preset;
        final MaterialCardView card;
        final TextView badge;
        final TextView name;

        PresetCard(Preset preset, MaterialCardView card, TextView badge, TextView name) {
            this.preset = preset;
            this.card = card;
            this.badge = badge;
            this.name = name;
        }
    }
}
