// Put this in the same package as your MainActivity (change the package line).
package com.campus.navigator;

import android.content.Context;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import android.webkit.JavascriptInterface;

import java.util.Locale;

/**
 * Gives the WebView a voice: JS calls window.AndroidTts.speak("...") and window.AndroidTts.stop().
 * Remember to add the <queries> block for android.intent.action.TTS_SERVICE in AndroidManifest.xml
 * on Android 11+ (API 30+), and register via webView.addJavascriptInterface(ttsBridge, "AndroidTts").
 */
public class TtsBridge implements TextToSpeech.OnInitListener {
    private static final String TAG = "TtsBridge";

    private final TextToSpeech tts;
    private final Object lock = new Object();
    private volatile boolean ready = false;
    private String language = "en-US"; // set by the page's Voice Language switch
    private String pending = null;   // text asked for before the engine finished starting

    public TtsBridge(Context ctx) {
        tts = new TextToSpeech(ctx.getApplicationContext(), this);
    }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) {
            Log.e(TAG, "TextToSpeech init failed with status=" + status
                    + ". Check <queries> for TTS_SERVICE in AndroidManifest.xml on Android 11+.");
            return;
        }

        int langRes = tts.setLanguage(Locale.US);
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Locale.US unavailable (code=" + langRes + "), falling back to default locale.");
            int fallbackRes = tts.setLanguage(Locale.getDefault());
            if (fallbackRes == TextToSpeech.LANG_MISSING_DATA || fallbackRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.e(TAG, "Default locale also unavailable (code=" + fallbackRes + ").");
            }
        }

        tts.setSpeechRate(1.02f);
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());

        String toSpeak;
        synchronized (lock) {
            ready = true;
            applyLanguage();
            toSpeak = pending;
            pending = null;
        }
        Log.i(TAG, "TextToSpeech ready.");
        if (toSpeak != null) {
            speak(toSpeak);
        }
    }

    @JavascriptInterface
    public void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        synchronized (lock) {
            if (!ready) {
                pending = text;
                Log.d(TAG, "TTS not ready yet; queued pending text.");
                return;
            }
        }
        int res = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav_" + System.currentTimeMillis());
        if (res == TextToSpeech.ERROR) {
            Log.e(TAG, "tts.speak() returned ERROR for text: " + text);
        }
    }

    @JavascriptInterface
    public void setLanguage(String tag) {
        synchronized (lock) {
            if (tag == null || tag.equals(language)) return;
            language = tag;
            if (ready) applyLanguage();
        }
    }

    /** Keeps the current voice if the phone has no voice data for the chosen language. */
    private void applyLanguage() {
        Locale locale = Locale.forLanguageTag(language);
        if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
            tts.setLanguage(locale);
        } else {
            Log.w(TAG, "No voice data for " + language);
        }
    }

    @JavascriptInterface
    public void stop() {
        synchronized (lock) {
            pending = null;
            if (!ready) return;
        }
        tts.stop();
    }

    @JavascriptInterface
    public boolean isReady() {
        return ready;
    }

    /** Call from MainActivity.onDestroy(). */
    public void shutdown() {
        synchronized (lock) {
            ready = false;
            pending = null;
        }
        tts.stop();
        tts.shutdown();
    }
}