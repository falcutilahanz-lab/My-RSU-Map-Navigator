package com.campus.navigator;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.WebViewAssetLoader;

import com.google.android.gms.common.api.ResolvableApiException;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.LocationSettingsRequest;
import com.google.android.gms.location.Priority;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/**
 * GABAY RSU MainActivity:
 * - Loads live GitHub Pages URL when online (auto-updates map & UI), falls back to bundled assets offline.
 * - Registers AndroidGps + AndroidTts (Voice Guide) bridges.
 */
public class MainActivity extends Activity implements SensorEventListener {
    private static final String LIVE_URL = "https://falcutilahanz-lab.github.io/My-RSU-Map-Navigator/navigator.html?map=campus-layout.json";
    private static final String OFFLINE_URL = "https://appassets.androidplatform.net/assets/navigator.html?map=campus-layout.json";

    private static final String MAP_URL = "https://falcutilahanz-lab.github.io/My-RSU-Map-Navigator/campus-layout.json";

    private WebView wv;
    private TtsBridge tts;
    private FusedLocationProviderClient fused;
    private LocationCallback cb;
    private SensorManager sm;
    private Sensor rot;
    private float declination = 0f;
    private long lastHeadingMs = 0;
    private float lastSentHeading = -999f;
    private boolean gpsRunning = false;
    private boolean fellBackOffline = false;
    private boolean askedAccuracy = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        wv = new WebView(this);
        setContentView(wv);
        wv.setBackgroundColor(0x00000000); // splash stays visible until the page is drawn
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        wv.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u != null && "appassets.androidplatform.net".equals(u.getHost())) {
                    // offline copy: prefer the map saved from the last time there was internet
                    File saved = new File(getFilesDir(), "campus-layout.json");
                    if ("/assets/campus-layout.json".equals(u.getPath()) && saved.exists()) {
                        try {
                            return new WebResourceResponse("application/json", "utf-8", new FileInputStream(saved));
                        } catch (IOException ignored) { }
                    }
                    return loader.shouldInterceptRequest(u);
                }
                return super.shouldInterceptRequest(v, r);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u != null && ("github.com".equals(u.getHost()) || "objects.githubusercontent.com".equals(u.getHost()))) {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                    return true;
                }
                return false;
            }

            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError err) {
                if (r != null && r.isForMainFrame() && !fellBackOffline) {
                    fellBackOffline = true;
                    v.loadUrl(OFFLINE_URL + linkQuery(getIntent()));
                }
            }
        });

        // Tells the page that Android supplies GPS & native TextToSpeech.
        wv.addJavascriptInterface(new Object() { @JavascriptInterface public boolean on() { return true; } }, "AndroidGps");
        // Exposes the installed APK versionName (from build.gradle) so navigator.html knows if an update is needed.
        wv.addJavascriptInterface(new Object() {
            @JavascriptInterface public String version() {
                try {
                    return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                } catch (Exception e) {
                    return "2.0";
                }
            }
        }, "AndroidApp");
        tts = new TtsBridge(this);
        wv.addJavascriptInterface(tts, "AndroidTts");
        // Lets the page open the phone's share menu (Messenger, SMS, ...).
        wv.addJavascriptInterface(new Object() {
            @JavascriptInterface public void share(final String text) {
                runOnUiThread(() -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "Share with"));
                });
            }
        }, "AndroidShare");

        wv.loadUrl(LIVE_URL + linkQuery(getIntent())); // sw.js serves the saved copy offline
        if (isOnline()) saveLatestMap();

        fused = LocationServices.getFusedLocationProviderClient(this);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (!granted()) ActivityCompat.requestPermissions(this, new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
    }

    /** gabayrsu://open?meet=CODE or ?pin=LAT,LNG -> "&meet=CODE" / "&pin=LAT,LNG" */
    private String linkQuery(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u == null || !"gabayrsu".equals(u.getScheme())) return "";
        String q = u.getEncodedQuery();
        return q != null && q.matches("(meet=[A-Za-z0-9_-]+|pin=[0-9.,%A-Fa-f-]+)") ? "&" + q : "";
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String q = linkQuery(i);
        if (q.isEmpty()) return;
        setIntent(i);
        fellBackOffline = false;
        wv.loadUrl(LIVE_URL + q);
    }

    /** Downloads the newest map in the background so offline mode is not stuck on the APK's copy. */
    private void saveLatestMap() {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(MAP_URL).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setUseCaches(false);
                try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    if (c.getResponseCode() != 200) return;
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                    JSONObject map = new JSONObject(out.toString("UTF-8"));
                    if (!map.has("B") || !map.has("R")) return; // not a campus map
                    File tmp = new File(getFilesDir(), "campus-layout.tmp");
                    try (FileOutputStream f = new FileOutputStream(tmp)) { out.writeTo(f); }
                    tmp.renameTo(new File(getFilesDir(), "campus-layout.json"));
                } finally {
                    c.disconnect();
                }
            } catch (Exception ignored) { } // keep the previous copy
        }).start();
    }

    private boolean isOnline() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    private boolean granted() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        super.onRequestPermissionsResult(c, p, r);
        if (granted()) startGps();
        else Toast.makeText(this, "Location permission denied. Use the pin button to set a test location.", Toast.LENGTH_LONG).show();
    }

    @SuppressLint("MissingPermission")
    private void startGps() {
        if (gpsRunning || !granted()) return;
        askLocationAccuracy();
        LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
                .setMinUpdateIntervalMillis(500).build();
        cb = new LocationCallback() {
            @Override public void onLocationResult(LocationResult res) {
                Location l = res.getLastLocation();
                if (l == null) return;
                declination = new GeomagneticField((float) l.getLatitude(), (float) l.getLongitude(),
                        (float) l.getAltitude(), System.currentTimeMillis()).getDeclination();
                float hd = l.hasBearing() ? l.getBearing() : -1f;
                final String js = "window.onNativeLocation&&window.onNativeLocation(" + l.getLatitude() + "," + l.getLongitude()
                        + "," + l.getAccuracy() + "," + hd + ")";
                wv.post(() -> wv.evaluateJavascript(js, null));
            }
        };
        fused.requestLocationUpdates(req, cb, Looper.getMainLooper());
        gpsRunning = true;
    }

    /** Shows the system "Turn on Location Accuracy" popup, once per app launch and only if needed. */
    private void askLocationAccuracy() {
        if (askedAccuracy) return; // the popup pauses/resumes the activity, so do not ask again
        askedAccuracy = true;
        LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).build();
        LocationServices.getSettingsClient(this)
                .checkLocationSettings(new LocationSettingsRequest.Builder().addLocationRequest(req).build())
                .addOnFailureListener(e -> {
                    if (e instanceof ResolvableApiException) {
                        try {
                            ((ResolvableApiException) e).startResolutionForResult(this, 1001);
                        } catch (IntentSender.SendIntentException ignored) { }
                    }
                });
    }

    private void stopGps() {
        if (gpsRunning && cb != null) fused.removeLocationUpdates(cb);
        gpsRunning = false;
    }

    @Override protected void onResume() {
        super.onResume();
        wv.onResume();
        startGps();
        if (rot != null) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override protected void onPause() {
        super.onPause();
        wv.onPause();
        stopGps();
        sm.unregisterListener(this);
    }

    /** Compass heading (degrees clockwise from TRUE north), works flat or held upright while walking. */
    @Override public void onSensorChanged(SensorEvent e) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastHeadingMs < 100) return;
        lastHeadingMs = now;
        float[] R = new float[9], R2 = new float[9], o = new float[3];
        SensorManager.getRotationMatrixFromVector(R, e.values);
        float[] use = R;
        if (Math.abs(R[8]) < 0.7f) { // phone upright: use the direction the back camera faces
            SensorManager.remapCoordinateSystem(R, SensorManager.AXIS_X, SensorManager.AXIS_Z, R2);
            use = R2;
        }
        SensorManager.getOrientation(use, o);
        float az = ((float) Math.toDegrees(o[0]) + declination + 360f) % 360f;
        float dd = Math.abs(((az - lastSentHeading + 540f) % 360f) - 180f);
        if (dd < 2.5f) return;          // ignore tiny wobble
        lastSentHeading = az;
        final String js = "window.onNativeHeading&&window.onNativeHeading(" + az + ")";
        wv.post(() -> wv.evaluateJavascript(js, null));
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override protected void onDestroy() {
        if (tts != null) tts.shutdown();
        wv.destroy();
        super.onDestroy();
    }
}