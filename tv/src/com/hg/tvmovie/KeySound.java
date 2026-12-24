package com.hg.tvmovie;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.view.KeyEvent;

/** Remote key click sound, gated by 个性设置 toggle (default on). */
public final class KeySound {
    private static ToneGenerator tone;
    private KeySound() {}

    public static void play(Context c, int code) {
        try {
            if (!new Store(c).keySound()) return;
            if (code != KeyEvent.KEYCODE_DPAD_UP
                    && code != KeyEvent.KEYCODE_DPAD_DOWN
                    && code != KeyEvent.KEYCODE_DPAD_LEFT
                    && code != KeyEvent.KEYCODE_DPAD_RIGHT
                    && code != KeyEvent.KEYCODE_DPAD_CENTER
                    && code != KeyEvent.KEYCODE_ENTER
                    && code != KeyEvent.KEYCODE_BACK) return;
            if (tone == null) tone = new ToneGenerator(
                    AudioManager.STREAM_MUSIC, 35);
            tone.startTone(code == KeyEvent.KEYCODE_BACK
                    ? ToneGenerator.TONE_PROP_NACK
                    : ToneGenerator.TONE_PROP_BEEP, 55);
        } catch (Throwable ignored) {}
    }
}
