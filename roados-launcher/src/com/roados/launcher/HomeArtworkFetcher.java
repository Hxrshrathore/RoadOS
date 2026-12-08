package com.roados.launcher;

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
 * Fetches & caches square album art covers + extracts dominant ambient color
 * directly for the RoadOS Home Media & CarPlay Hub card.
 */
public class HomeArtworkFetcher {

    public static class ArtResult {
        public final String key;
        public final Bitmap bitmap;
        public final int accentColor;
        public final String album;

        public ArtResult(String key, Bitmap bitmap, int accentColor, String album) {
            this.key = key;
            this.bitmap = bitmap;
            this.accentColor = accentColor;
            this.album = album;
        }
    }

    public interface Callback {
        void onArtReady(ArtResult res);
    }

    private final Context ctx;
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, ArtResult> mem = new LruCache<>(16);

    public HomeArtworkFetcher(Context context) {
        this.ctx = context.getApplicationContext();
    }

    public void fetch(final String title, final String artist, final Callback cb) {
        final String cleanTitle = title == null ? "" : title.trim();
        final String cleanArtist = artist == null ? "" : artist.trim();
        final String key = (cleanArtist + " - " + cleanTitle).trim();
        if (cleanTitle.isEmpty()) return;

        ArtResult cached = mem.get(key);
        if (cached != null) {
            main.post(() -> cb.onArtReady(cached));
            return;
        }

        pool.execute(() -> {
            String hash = md5(key);
            File cacheFile = new File(ctx.getCacheDir(), "home_art_" + hash + ".png");
            File metaFile = new File(ctx.getCacheDir(), "home_art_" + hash + ".txt");

            if (cacheFile.exists() && cacheFile.length() > 512) {
                Bitmap bmp = BitmapFactory.decodeFile(cacheFile.getAbsolutePath());
                if (bmp != null) {
                    String alb = "";
                    try {
                        byte[] b = new byte[(int) metaFile.length()];
                        try (java.io.FileInputStream fis = new java.io.FileInputStream(metaFile)) {
                            alb = new String(b, 0, Math.max(0, fis.read(b)), "UTF-8");
                        }
                    } catch (Exception ignored) {}
                    ArtResult r = new ArtResult(key, bmp, extractAccent(bmp), alb);
                    mem.put(key, r);
                    main.post(() -> cb.onArtReady(r));
                    return;
                }
            }

            try {
                String q = cleanArtist.isEmpty() ? cleanTitle : (cleanTitle + " " + cleanArtist);
                ArtResult online = queryItunes(q, key, cacheFile, metaFile);
                if (online == null && !cleanArtist.isEmpty()) {
                    online = queryItunes(cleanTitle, key, cacheFile, metaFile);
                }
                if (online != null) {
                    mem.put(key, online);
                    ArtResult finalOnline = online;
                    main.post(() -> cb.onArtReady(finalOnline));
                    return;
                }
            } catch (Exception ignored) {}

            ArtResult fb = createFallback(key);
            main.post(() -> cb.onArtReady(fb));
        });
    }

    private ArtResult queryItunes(String q, String key, File cacheFile, File metaFile) throws Exception {
        String api = "https://itunes.apple.com/search?term="
                + URLEncoder.encode(q, "UTF-8") + "&media=music&entity=song&limit=1";
        HttpURLConnection conn = (HttpURLConnection) new URL(api).openConnection();
        conn.setConnectTimeout(4500);
        conn.setReadTimeout(4500);
        if (conn.getResponseCode() != 200) return null;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
            String l;
            while ((l = br.readLine()) != null) sb.append(l);
        }
        conn.disconnect();

        JSONArray res = new JSONObject(sb.toString()).optJSONArray("results");
        if (res == null || res.length() == 0) return null;
        JSONObject item = res.getJSONObject(0);
        String artUrl = item.optString("artworkUrl100", "");
        if (artUrl.isEmpty()) return null;
        artUrl = artUrl.replace("100x100bb", "400x400bb");
        String album = item.optString("collectionName", "");

        HttpURLConnection ic = (HttpURLConnection) new URL(artUrl).openConnection();
        ic.setConnectTimeout(5000);
        ic.setReadTimeout(5000);
        if (ic.getResponseCode() != 200) return null;
        Bitmap bmp;
        try (InputStream is = ic.getInputStream()) {
            bmp = BitmapFactory.decodeStream(is);
        }
        ic.disconnect();
        if (bmp == null) return null;

        try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 88, fos);
        } catch (Exception ignored) {}
        try (FileOutputStream fos = new FileOutputStream(metaFile)) {
            fos.write(album.getBytes("UTF-8"));
        } catch (Exception ignored) {}

        return new ArtResult(key, bmp, extractAccent(bmp), album);
    }

    public static ArtResult createFallback(String key) {
        int seed = Math.abs((key != null ? key : "").hashCode());
        int[][] pals = {
                {0xFFFA2D55, 0xFF7B2CBF},
                {0xFF0A84FF, 0xFF2AC9C9},
                {0xFFFF6B2B, 0xFFB5179E},
                {0xFF30D158, 0xFF0077B6}
        };
        int[] pal = pals[seed % pals.length];
        int s = 256;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, s, s, pal[0], pal[1], Shader.TileMode.CLAMP));
        c.drawRect(0, 0, s, s, p);
        Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
        orb.setShader(new RadialGradient(s * 0.3f, s * 0.25f, s * 0.65f, 0x48FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, s, s, orb);
        Paint n = new Paint(Paint.ANTI_ALIAS_FLAG);
        n.setColor(0xEEFFFFFF);
        c.drawOval(new RectF(82, 152, 114, 179), n);
        c.drawOval(new RectF(136, 142, 168, 169), n);
        c.drawRect(102, 86, 114, 165, n);
        c.drawRect(156, 76, 168, 155, n);
        android.graphics.Path beam = new android.graphics.Path();
        beam.moveTo(102, 86);
        beam.lineTo(168, 74);
        beam.lineTo(168, 92);
        beam.lineTo(102, 104);
        beam.close();
        c.drawPath(beam, n);
        return new ArtResult(key, bmp, pal[0], "Bluetooth Audio");
    }

    public static int extractAccent(Bitmap bmp) {
        if (bmp == null) return 0xFFFA2D55;
        Bitmap small = Bitmap.createScaledBitmap(bmp, 12, 12, true);
        float bestScore = -1f;
        int best = 0xFFFA2D55;
        float[] hsv = new float[3];
        for (int y = 0; y < 12; y++) {
            for (int x = 0; x < 12; x++) {
                int px = small.getPixel(x, y);
                Color.colorToHSV(px, hsv);
                if (hsv[2] < 0.22f) continue;
                float sc = hsv[1] * 2f + (1f - Math.abs(hsv[2] - 0.7f));
                if (sc > bestScore) {
                    bestScore = sc;
                    best = px;
                }
            }
        }
        Color.colorToHSV(best, hsv);
        hsv[1] = Math.max(0.50f, Math.min(0.92f, hsv[1]));
        hsv[2] = Math.max(0.75f, Math.min(0.95f, hsv[2]));
        return Color.HSVToColor(0xFF, hsv);
    }

    private static String md5(String input) {
        try {
            byte[] b = MessageDigest.getInstance("MD5").digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte v : b) sb.append(String.format("%02x", v & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(Math.abs(input.hashCode()));
        }
    }
}
