package com.roados.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Apple CarPlay Dark Mode live GPS vector-tile minimap widget.
 * Uses Android's built-in GPS hardware + dark CartoDB street tiles cached locally,
 * renders a pulsing blue navigation puck rotated to GPS bearing, and resolves street/area names.
 */
public class LiveMapTileView extends View implements LocationListener {

    public interface LocationCallback {
        void onPlaceUpdated(String placeLabel);
    }

    private static final int TILE_PX = 256;
    private static final int[] ZOOM_LEVELS = {14, 15, 16, 17};

    private final LruCache<String, Bitmap> tileMem = new LruCache<>(64);
    private final Set<String> inflight = new HashSet<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Paint tilePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint puckRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint puckCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();

    private LocationManager locMgr;
    private LocationCallback placeCallback;
    private double lat = 23.3441;
    private double lon = 85.3096;
    private float bearing = 0f;
    private float accuracyM = 0f;
    private boolean hasGpsFix = false;
    private int zoomIdx = 2; // z=16 crisp street view
    private long lastGeocodeMs = 0L;
    private float pulsePhase = 0f;

    private final Runnable pulseTick = new Runnable() {
        @Override
        public void run() {
            pulsePhase = (pulsePhase + 0.045f) % 1.0f;
            invalidate();
            postDelayed(this, 45);
        }
    };

    public LiveMapTileView(Context context) {
        this(context, null);
    }

    public LiveMapTileView(Context context, AttributeSet attrs) {
        super(context, attrs);
        // Apple Maps Night Navy invert/tint filter applied to standard OpenStreetMap tiles
        ColorMatrix night = new ColorMatrix(new float[]{
                -0.80f, 0f, 0f, 0f, 224f,
                0f, -0.78f, 0f, 0f, 228f,
                0f, 0f, -0.62f, 0f, 240f,
                0f, 0f, 0f, 1f, 0f
        });
        tilePaint.setColorFilter(new ColorMatrixColorFilter(night));

        gridPaint.setColor(0x16FFFFFF);
        gridPaint.setStrokeWidth(1.5f);
        haloPaint.setColor(Color.argb(46, 10, 132, 255));
        pulsePaint.setStyle(Paint.Style.STROKE);
        pulsePaint.setStrokeWidth(2.4f);
        puckRingPaint.setColor(Color.WHITE);
        puckCorePaint.setColor(Color.parseColor("#0A84FF"));
        arrowPaint.setColor(Color.WHITE);
    }

    public void setLocationCallback(LocationCallback cb) {
        this.placeCallback = cb;
    }

    public void startTracking() {
        removeCallbacks(pulseTick);
        post(pulseTick);
        try {
            locMgr = (LocationManager) getContext().getSystemService(Context.LOCATION_SERVICE);
            if (locMgr == null) return;
            Location best = null;
            for (String prov : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                try {
                    Location l = locMgr.getLastKnownLocation(prov);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (SecurityException ignored) {}
            }
            if (best != null) {
                applyLocation(best);
            }
            for (String prov : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    if (locMgr.isProviderEnabled(prov)) {
                        locMgr.requestLocationUpdates(prov, 1500L, 2f, this, Looper.getMainLooper());
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    public void stopTracking() {
        removeCallbacks(pulseTick);
        if (locMgr != null) {
            try { locMgr.removeUpdates(this); } catch (Exception ignored) {}
        }
    }

    public void zoomIn() {
        if (zoomIdx < ZOOM_LEVELS.length - 1) {
            zoomIdx++;
            invalidate();
        }
    }

    public void zoomOut() {
        if (zoomIdx > 0) {
            zoomIdx--;
            invalidate();
        }
    }

    public void recenter() {
        startTracking();
        invalidate();
    }

    public double getLat() { return lat; }
    public double getLon() { return lon; }

    @Override
    public void onLocationChanged(Location location) {
        applyLocation(location);
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private void applyLocation(Location l) {
        if (l == null) return;
        lat = l.getLatitude();
        lon = l.getLongitude();
        if (l.hasBearing()) bearing = l.getBearing();
        accuracyM = l.hasAccuracy() ? l.getAccuracy() : 10f;
        hasGpsFix = true;
        invalidate();
        resolvePlaceAsync(lat, lon, accuracyM);
    }

    private void resolvePlaceAsync(double la, double lo, float acc) {
        long now = System.currentTimeMillis();
        if (now - lastGeocodeMs < 20000L) return;
        lastGeocodeMs = now;
        pool.execute(() -> {
            String label = String.format(Locale.US, "GPS %.4f, %.4f • ±%.0fm", la, lo, Math.max(1f, acc));
            try {
                Geocoder g = new Geocoder(getContext(), Locale.getDefault());
                List<Address> list = g.getFromLocation(la, lo, 1);
                if (list != null && !list.isEmpty()) {
                    Address a = list.get(0);
                    String road = a.getThoroughfare();
                    String area = a.getSubLocality() != null ? a.getSubLocality() : a.getLocality();
                    if (road != null && area != null) {
                        label = road + ", " + area + String.format(Locale.US, " • ±%.0fm", Math.max(1f, acc));
                    } else if (area != null) {
                        label = area + String.format(Locale.US, " • GPS ±%.0fm", Math.max(1f, acc));
                    }
                }
            } catch (Exception ignored) {}
            String finalLabel = label;
            mainHandler.post(() -> {
                if (placeCallback != null) placeCallback.onPlaceUpdated(finalLabel);
            });
        });
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        // CarPlay dark base canvas
        canvas.drawColor(0xFF0E131D);

        int z = ZOOM_LEVELS[zoomIdx];
        double n = Math.pow(2.0, z);
        double fx = ((lon + 180.0) / 360.0) * n;
        double latRad = Math.toRadians(lat);
        double fy = (1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * n;

        // Place car puck slightly right-of-center so text on left stays super clean!
        float anchorX = w * 0.64f;
        float anchorY = h * 0.44f;

        int centerTx = (int) Math.floor(fx);
        int centerTy = (int) Math.floor(fy);
        float offsetInTileX = (float) ((fx - centerTx) * TILE_PX);
        float offsetInTileY = (float) ((fy - centerTy) * TILE_PX);

        int maxTile = (1 << z);
        boolean anyTileDrawn = false;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                int tx = ((centerTx + dx) % maxTile + maxTile) % maxTile;
                int ty = centerTy + dy;
                if (ty < 0 || ty >= maxTile) continue;

                float drawX = anchorX - offsetInTileX + dx * TILE_PX;
                float drawY = anchorY - offsetInTileY + dy * TILE_PX;
                if (drawX + TILE_PX < 0 || drawX > w || drawY + TILE_PX < 0 || drawY > h) continue;

                Bitmap bmp = getOrFetchTile(z, tx, ty);
                if (bmp != null) {
                    canvas.drawBitmap(bmp, drawX, drawY, tilePaint);
                    anyTileDrawn = true;
                }
            }
        }

        if (!anyTileDrawn) {
            // Crisp dark grid fallback while first tiles download
            for (float gx = 0; gx < w; gx += 48f) canvas.drawLine(gx, 0, gx, h, gridPaint);
            for (float gy = 0; gy < h; gy += 48f) canvas.drawLine(0, gy, w, gy, gridPaint);
        }

        // Apple left-edge readability gradient scrim (keeps map vivid on right!)
        scrimPaint.setShader(new LinearGradient(0, 0, w * 0.72f, 0,
                0xDA0E121B, 0x150E121B, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, scrimPaint);
        scrimPaint.setShader(new LinearGradient(0, h * 0.55f, 0, h,
                0x000E121B, 0xCC0E121B, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, scrimPaint);
        scrimPaint.setShader(null);

        // Pulsing GPS Accuracy Halo + Blue CarPlay Navigation Puck
        canvas.drawCircle(anchorX, anchorY, 34f, haloPaint);
        float pulseR = 14f + 26f * pulsePhase;
        int pulseA = (int) (180 * (1f - pulsePhase));
        pulsePaint.setColor(Color.argb(pulseA, 48, 168, 255));
        canvas.drawCircle(anchorX, anchorY, pulseR, pulsePaint);

        canvas.drawCircle(anchorX, anchorY, 13f, puckRingPaint);
        canvas.drawCircle(anchorX, anchorY, 10f, puckCorePaint);

        canvas.save();
        canvas.rotate(bearing, anchorX, anchorY);
        arrowPath.reset();
        arrowPath.moveTo(anchorX, anchorY - 6.5f);
        arrowPath.lineTo(anchorX + 5.2f, anchorY + 4.8f);
        arrowPath.lineTo(anchorX, anchorY + 2.2f);
        arrowPath.lineTo(anchorX - 5.2f, anchorY + 4.8f);
        arrowPath.close();
        canvas.drawPath(arrowPath, arrowPaint);
        canvas.restore();
    }

    private Bitmap getOrFetchTile(int z, int x, int y) {
        final String key = z + "_" + x + "_" + y;
        Bitmap cached = tileMem.get(key);
        if (cached != null) return cached;

        final File dir = new File(getContext().getCacheDir(), "maptiles_osm");
        final File file = new File(dir, key + ".png");
        if (file.exists() && file.length() > 256) {
            Bitmap b = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (b != null) {
                tileMem.put(key, b);
                return b;
            }
        }

        synchronized (inflight) {
            if (inflight.contains(key)) return null;
            inflight.add(key);
        }

        pool.execute(() -> {
            try {
                if (!dir.exists()) dir.mkdirs();
                String urlStr = "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setRequestProperty("User-Agent", "RoadOS-CarPlay/1.0 (+https://github.com/roados)");
                if (conn.getResponseCode() == 200) {
                    Bitmap b;
                    try (InputStream is = conn.getInputStream()) {
                        b = BitmapFactory.decodeStream(is);
                    }
                    if (b != null) {
                        try (FileOutputStream fos = new FileOutputStream(file)) {
                            b.compress(Bitmap.CompressFormat.PNG, 90, fos);
                        }
                        tileMem.put(key, b);
                        mainHandler.post(this::invalidate);
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            } finally {
                synchronized (inflight) { inflight.remove(key); }
            }
        });
        return null;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTracking();
        pool.shutdownNow();
        super.onDetachedFromWindow();
    }
}
