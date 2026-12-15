package ru.czalarm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import java.time.LocalDate;

import static ru.czalarm.Ui.*;

public final class RingActivity extends Activity {
    private String session;
    private TextView label;
    private TextView interval;
    private TextView snoozeButton;
    private TextView dismissButton;
    private LinearLayout choices;
    private AlertDialog confirmation;

    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refresh();
        }
    };

    @Override
    public void onCreate(Bundle saved) {
        Ui.applyTheme(this);
        super.onCreate(saved);
        session = getIntent().getStringExtra("session");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT < 27) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }

        FrameLayout screen = new FrameLayout(this);
        android.graphics.Bitmap background = Backgrounds.RING.read(this);
        if (background != null) {
            android.widget.ImageView image = new android.widget.ImageView(this);
            image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(background);
            image.setAlpha(0.32f);
            screen.addView(image, -1, -1);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screen.addView(scroll, centered(this, -1, Gravity.CENTER));
        LinearLayout body = column(this);
        body.setGravity(Gravity.CENTER);
        padding(body, 22, 20, 22, 20);
        scroll.addView(body, -1, -2);

        Icon sun = new Icon(this, false, PINE, 31);
        surface(sun, SAGE, 28, 0, false);
        body.addView(sun, dp(this, 54), dp(this, 54));
        space(body, 19);
        label = text(this, "", 20, INK, "sans-serif-medium");
        label.setGravity(Gravity.CENTER);
        body.addView(label, -1, -2);
        space(body, 3);

        TextClock clock = new TextClock(this);
        clock.setFormat12Hour("HH:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(tone(this, PINE));
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setLetterSpacing(-0.055f);
        clock.setIncludeFontPadding(false);
        clock.setGravity(Gravity.CENTER);
        clock.setMaxLines(1);
        clock.setHorizontallyScrolling(false);
        clock.setAutoSizeTextTypeUniformWithConfiguration(38, 88, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        body.addView(clock, -1, dp(this, 108));
        TextView day = text(this, date(LocalDate.now()), 15, MUTED, "sans-serif");
        day.setGravity(Gravity.CENTER);
        body.addView(day, -1, -2);
        space(body, 40);

        snoozeButton = button(this, "Отложить", PINE, WHITE, 19);
        snoozeButton.setTextSize(23);
        snoozeButton.setMinHeight(dp(this, 70));
        snoozeButton.setOnClickListener(view -> snooze());
        body.addView(snoozeButton, -1, -2);
        space(body, 6);
        interval = text(this, "", 14, MUTED, "sans-serif");
        interval.setGravity(Gravity.CENTER);
        body.addView(interval, -1, -2);
        space(body, 12);
        choices = new LinearLayout(this);
        for (int minutes : new int[]{5, 10, 15, 30}) {
            TextView choice = button(this, minutes + " мин", SAGE, PINE, 13);
            choice.setContentDescription("Отложить на " + minutes + " минут");
            padding(choice, 2, 8, 2, 8);
            choice.setOnClickListener(v -> {
                RingService.snooze(session, minutes);
                close();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginStart(dp(this, 3));
            params.setMarginEnd(dp(this, 3));
            choices.addView(choice, params);
        }
        body.addView(choices, -1, -2);
        space(body, 12);
        dismissButton = button(this, "Выключить", Color.TRANSPARENT, MUTED, 13);
        dismissButton.setTextSize(15);
        dismissButton.setOnClickListener(view -> confirmDismiss());
        body.addView(dismissButton, -2, -2);
        attach(this, screen);
    }

    @Override
    protected void onStart() {
        super.onStart();
        watch(this, changes, RingService.RING_CHANGED);
        refresh();
    }

    @Override
    protected void onStop() {
        unregisterReceiver(changes);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        session = intent.getStringExtra("session");
        refresh();
    }

    private void refresh() {
        Alarm alarm = RingService.current();
        if (alarm == null || session == null || !session.equals(RingService.session())) {
            close();
            return;
        }
        boolean test = RingService.TEST_ID.equals(alarm.id);
        int visibility = test ? android.view.View.GONE : android.view.View.VISIBLE;
        snoozeButton.setVisibility(visibility);
        choices.setVisibility(visibility);
        interval.setVisibility(visibility);
        dismissButton.setText(test ? "Завершить проверку" : "Выключить");
        boolean multiple = RingService.hasMultiple();
        label.setText(multiple ? "Будильники звонят" : alarm.label);
        interval.setText(multiple ? "Каждый повторится через свой интервал" : "Через " + alarm.interval + " мин");
    }

    private void confirmDismiss() {
        Alarm alarm = RingService.current();
        if (alarm != null && RingService.TEST_ID.equals(alarm.id)) {
            RingService.dismiss(session);
            close();
            return;
        }
        confirmation = new AlertDialog.Builder(this)
                .setTitle("Выключить сигнал?")
                .setMessage(RingService.hasMultiple() ? "Повторы текущих сигналов прекратятся."
                        : "Повторы текущего сигнала прекратятся.")
                .setOnKeyListener((dialog, key, event) -> handleVolume(event))
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Выключить", (dialog, choice) -> {
                    RingService.dismiss(session);
                    close();
                }).show();
    }

    private void snooze() {
        RingService.snooze(session);
        close();
    }

    private void close() {
        if (confirmation != null) confirmation.dismiss();
        finishAndRemoveTask();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return handleVolume(event) || super.dispatchKeyEvent(event);
    }

    private boolean handleVolume(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) snooze();
            return true;
        }
        return false;
    }
}
