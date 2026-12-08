package com.roados.btmusic;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fetches HD album artwork from iTunes Search API (upgraded to 600x600bb),
 * caches bitmaps to memory & disk for Home launcher sharing, and extracts a
 * vibrant ambient accent color for the CarPlay Ultra dark canvas backdrop.
 */
public class ArtworkFetcher {

    public static class Result {
        public final String key;
        public final Bitmap bitmap;
        public final String filePath;
        public final int accentColor;
        public final String albumName;
        public final long durationMs;

        public Result(String key, Bitmap bitmap, String filePath, int accentColor, String albumName, long durationMs) {
            this.key = key;
            this.bitmap = bitmap;
            this.filePath = filePath;
            this.accentColor = accentColor;
            this.albumName = albumName;
            this.durationMs = durationMs;
        }
    }

    public interface Callback {
        void onArtworkReady(Result result);
    }

    private final Context ctx;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Result> memCache = new LruCache<>(24);

    public ArtworkFetcher(Context context) {
        this.ctx = context.getApplicationContext();
    }

    public void fetch(final String title, final String artist, final String artUri, final Callback cb) {
        final String cleanTitle = sanitize(title);
        final String cleanArtist = sanitize(artist);
        final String key = (cleanArtist + " - " + cleanTitle).trim();
        if (cleanTitle.isEmpty() || "Not Playing".equalsIgnoreCase(cleanTitle) || "Bluetooth Audio".equalsIgnoreCase(cleanTitle)) {
            Result fallback = createFallbackResult("idle", cleanTitle, cleanArtist);
            mainHandler.post(() -> cb.onArtworkReady(fallback));
            return;
        }

        Result cached = memCache.get(key);
        if (cached != null) {
            mainHandler.post(() -> cb.onArtworkReady(cached));
            return;
        }

        executor.execute(() -> {
            String hash = md5(key);
            File cacheFile = new File(ctx.getCacheDir(), "art_" + hash + ".png");
            File metaFile = new File(ctx.getCacheDir(), "art_" + hash + ".txt");

            // 1. Disk cache check
            if (cacheFile.exists() && cacheFile.length() > 1024) {
                Bitmap bmp = BitmapFactory.decodeFile(cacheFile.getAbsolutePath());
                if (bmp != null) {
                    String album = "";
                    long dur = 0;
                    if (metaFile.exists()) {
                        try {
                            String[] parts = readSmallText(metaFile).split("\\|\\|", -1);
                            if (parts.length >= 1) album = parts[0];
                            if (parts.length >= 2) dur = Long.parseLong(parts[1]);
                        } catch (Exception ignored) {}
                    }
                    Result r = new Result(key, bmp, cacheFile.getAbsolutePath(), extractAccent(bmp), album, dur);
                    memCache.put(key, r);
                    mainHandler.post(() -> cb.onArtworkReady(r));
                    return;
                }
            }

            // 2. Try local AVRCP art URI if provided
            if (artUri != null && !artUri.trim().isEmpty()) {
                try (InputStream is = ctx.getContentResolver().openInputStream(Uri.parse(artUri))) {
                    if (is != null) {
                        Bitmap bmp = BitmapFactory.decodeStream(is);
                        if (bmp != null) {
                            savePng(bmp, cacheFile);
                            Result r = new Result(key, bmp, cacheFile.getAbsolutePath(), extractAccent(bmp), "", 0);
                            memCache.put(key, r);
                            mainHandler.post(() -> cb.onArtworkReady(r));
                            return;
                        }
                    }
                } catch (Exception ignored) {}
            }

            // 3. Query iTunes Search API
            try {
                String query = cleanArtist.isEmpty() ? cleanTitle : (cleanTitle + " " + cleanArtist);
                Result online = queryItunes(query, key, cacheFile, metaFile);
                if (online == null && !cleanArtist.isEmpty()) {
                    // Retry with title alone if featured artist names confused search
                    online = queryItunes(cleanTitle, key, cacheFile, metaFile);
                }
                if (online != null) {
                    memCache.put(key, online);
                    Result finalOnline = online;
                    mainHandler.post(() -> cb.onArtworkReady(finalOnline));
                    return;
                }
            } catch (Exception ignored) {}

            // 4. Deterministic Apple gradient fallback artwork
            Result fallback = createFallbackResult(key, cleanTitle, cleanArtist);
            mainHandler.post(() -> cb.onArtworkReady(fallback));
        });
    }

    private Result queryItunes(String query, String key, File cacheFile, File metaFile) throws Exception {
        String apiUrl = "https://itunes.apple.com/search?term="
                + URLEncoder.encode(query, "UTF-8")
                + "&media=music&entity=song&limit=1";
        HttpURLConnection conn = (HttpURLConnection) new URL(apiUrl).openConnection();
        conn.setConnectTimeout(4500);
        conn.setReadTimeout(4500);
        conn.setRequestProperty("User-Agent", "RoadOS-CarPlay/1.0");
        if (conn.getResponseCode() != 200) return null;

        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        conn.disconnect();

        JSONObject root = new JSONObject(sb.toString());
        JSONArray results = root.optJSONArray("results");
        if (results == null || results.length() == 0) return null;

        JSONObject item = results.getJSONObject(0);
        String artUrl = item.optString("artworkUrl100", "");
        if (artUrl.isEmpty()) return null;
        artUrl = artUrl.replace("100x100bb", "600x600bb").replace("100x100", "600x600");

        String album = item.optString("collectionName", "");
        long dur = item.optLong("trackTimeMillis", 0L);

        HttpURLConnection imgConn = (HttpURLConnection) new URL(artUrl).openConnection();
        imgConn.setConnectTimeout(5000);
        imgConn.setReadTimeout(5000);
        if (imgConn.getResponseCode() != 200) return null;

        Bitmap bmp;
        try (InputStream is = imgConn.getInputStream()) {
            bmp = BitmapFactory.decodeStream(is);
        }
        imgConn.disconnect();
        if (bmp == null) return null;

        savePng(bmp, cacheFile);
        writeSmallText(metaFile, album + "||" + dur);
        return new Result(key, bmp, cacheFile.getAbsolutePath(), extractAccent(bmp), album, dur);
    }

    public Result createFallbackResult(String key, String title, String artist) {
        int seed = Math.abs((key + title).hashCode());
        int[][] palettes = new int[][]{
                {0xFFFA2D55, 0xFF7B2CBF},
                {0xFF2D6BFF, 0xFF00B4D8},
                {0xFFFF6B2B, 0xFFB5179E},
                {0xFF1DB954, 0xFF0077B6},
                {0xFFE63946, 0xFFFF9F1C}
        };
        int[] pal = palettes[seed % palettes.length];
        int size = 512;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, size, size, pal[0], pal[1], Shader.TileMode.CLAMP));
        c.drawRect(0, 0, size, size, p);

        // Soft ambient orb
        Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
        orb.setShader(new RadialGradient(size * 0.25f, size * 0.22f, size * 0.65f,
                0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, size, size, orb);

        // Crisp subtle vinyl groove rings in center
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0x38FFFFFF);
        ring.setStrokeWidth(3f);
        for (int r = 74; r <= 185; r += 26) {
            c.drawCircle(size / 2f, size / 2f, r, ring);
        }

        // Apple Music crisp vector note in center
        Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
        note.setColor(0xEEFFFFFF);
        c.drawOval(new RectF(165, 305, 228, 358), note);
        c.drawOval(new RectF(272, 286, 335, 339), note);
        c.drawRect(206, 178, 228, 330, note);
        c.drawRect(313, 158, 335, 312, note);
        android.graphics.Path beam = new android.graphics.Path();
        beam.moveTo(206, 178);
        beam.lineTo(335, 154);
        beam.lineTo(335, 186);
        beam.lineTo(206, 210);
        beam.close();
        c.drawPath(beam, note);

        File f = new File(ctx.getCacheDir(), "art_fallback_" + (seed % 5) + ".png");
        savePng(bmp, f);
        return new Result(key, bmp, f.getAbsolutePath(), pal[0], "Bluetooth Audio", 0L);
    }

    private int extractAccent(Bitmap bmp) {
        Bitmap small = Bitmap.createScaledBitmap(bmp, 16, 16, true);
        float bestScore = -1f;
        int bestColor = 0xFFFA2D55;
        float[] hsv = new float[3];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int px = small.getPixel(x, y);
                Color.colorToHSV(px, hsv);
                float sat = hsv[1];
                float val = hsv[2];
                // Prefer vivid mid-bright tones for Apple Music ambient glow
                if (val < 0.22f) continue;
                float score = sat * 2.0f + (1f - Math.abs(val - 0.72f));
                if (score > bestScore) {
                    bestScore = score;
                    bestColor = px;
                }
            }
        }
        Color.colorToHSV(bestColor, hsv);
        hsv[1] = Math.max(0.55f, Math.min(0.95f, hsv[1]));
        hsv[2] = Math.max(0.75f, Math.min(0.98f, hsv[2]));
        return Color.HSVToColor(0xFF, hsv);
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", " ").trim();
    }

    private static void savePng(Bitmap bmp, File file) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 90, fos);
        } catch (Exception ignored) {}
    }

    private static void writeSmallText(File file, String content) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes("UTF-8"));
        } catch (Exception ignored) {}
    }

    private static String readSmallText(File file) throws Exception {
        byte[] data = new byte[(int) file.length()];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
            int n = fis.read(data);
            return new String(data, 0, Math.max(0, n), "UTF-8");
        }
    }

    private static String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte value : b) sb.append(String.format("%02x", value & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(Math.abs(input.hashCode()));
        }
    }
}
