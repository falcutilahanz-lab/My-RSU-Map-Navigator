package com.campus.navigator;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.WebViewAssetLoader;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

/** Offline campus navigator: WebView + bundled map, GPS from Fused Location, heading from the rotation-vector sensor. */
public class MainActivity extends Activity implements SensorEventListener {
    private WebView wv;
    private FusedLocationProviderClient fused;
    private LocationCallback cb;
    private SensorManager sm;
    private Sensor rot;
    private float declination = 0f;
    private long lastHeadingMs = 0;
    private float lastSentHeading = -999f;
    private boolean gpsRunning = false;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        wv = new WebView(this);
        setContentView(wv);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        wv.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
        });
        // Tells the page that Android supplies the GPS (so it skips the browser GPS).
        wv.addJavascriptInterface(new Object() { @JavascriptInterface public boolean on() { return true; } }, "AndroidGps");
        wv.loadUrl("https://appassets.androidplatform.net/assets/navigator.html?map=campus-layout.json");

        fused = LocationServices.getFusedLocationProviderClient(this);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (!granted()) ActivityCompat.requestPermissions(this, new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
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
        wv.destroy();
        super.onDestroy();
    }
}
