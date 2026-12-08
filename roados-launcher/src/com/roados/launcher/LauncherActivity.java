package com.roados.launcher;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.PathInterpolator;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Apple-inspired RoadOS Default Car Launcher:
 * - Bento Grid: Apple CarPlay (ZLink), Media Control + Equalizer, Live WagonR K10B ECU, Live Weather
 * - Cubic ease-out transitions, staggered card animations, animated App Drawer, and Apple Dock integration.
 */
public class LauncherActivity extends Activity {
    private static final PathInterpolator APPLE_EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final String ACTION_OBD_TELEMETRY = "com.roados.obd.ACTION_TELEMETRY";
    private static final Uri OBD_PROVIDER_URI = Uri.parse("content://com.roados.obd.telemetry");
    private static final String PREFS = "roados_launcher_prefs";

    private TextView tvHomeClock, tvHomeDate, tvObdTop;
    private View dotObdTop, cardCarPlay, cardWeather, cardMusic, cardEcu;
    private Button btnDockSetup;

    private TextView tvWeatherTemp, tvWeatherCity, tvWeatherDesc, tvWeatherExtra;
    private TextView tvMusicTitle, tvMusicSub;
    private EqualizerBarsView eqBars;
    private ImageButton btnMediaPlay;

    private TextView tvEcuHealth, tvHomeSpeedGear, tvHomeGearTag, tvHomeRpm, tvHomeCoolant, tvHomeVolt, tvHomeFuel, tvHomeRange;
    private ProgressBar pbHomeRpm;

    private View drawerBackdrop, drawerPanel;
    private GridView gridApps;

    private AudioManager audioManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService netPool = Executors.newSingleThreadExecutor();
    private long lastWeatherFetchMs = 0L;

    private final BroadcastReceiver telemetryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (ACTION_OBD_TELEMETRY.equals(act) && intent.getExtras() != null) {
                applyObdBundle(intent.getExtras());
            } else if ("com.roados.btmusic.ACTION_NOW_PLAYING".equals(act)) {
                String title = intent.getStringExtra("title");
                String artist = intent.getStringExtra("artist");
                byte[] thumb = intent.getByteArrayExtra("artwork_bytes");
                String artPath = intent.getStringExtra("artwork_path");
                boolean playing = intent.getBooleanExtra("playing", false);
                if (title != null && !title.trim().isEmpty()) {
                    tvMusicTitle.setText(title.trim());
                    tvMusicSub.setText(artist != null && !artist.trim().isEmpty() ? artist.trim() : "Bluetooth Audio");
                }
                int tintCol = intent.getIntExtra("accent_color", 0);
                if (thumb != null && thumb.length > 0) {
                    Bitmap bmp = BitmapFactory.decodeByteArray(thumb, 0, thumb.length);
                    if (bmp != null) {
                        applyHomeAlbumArt(bmp, tintCol != 0 ? tintCol : HomeArtworkFetcher.extractAccent(bmp));
                    }
                } else if (title != null && !title.trim().isEmpty()) {
                    fetchHomeArtIfNeeded(title.trim(), artist);
                }
                if (eqBars != null) eqBars.setPlaying(playing);
            } else if (act != null && act.contains("AVRCP")) {
                String title = intent.getStringExtra("extra_avrcp_id3_title");
                if (title == null) title = intent.getStringExtra("EXTRA_AVRCP_ID3_TITLE");
                String artist = intent.getStringExtra("extra_avrcp_id3_artist");
                if (artist == null) artist = intent.getStringExtra("EXTRA_AVRCP_ID3_ARTIST");
                if (title != null && !title.trim().isEmpty()) {
                    tvMusicTitle.setText(title.trim());
                    tvMusicSub.setText(artist != null && !artist.trim().isEmpty() ? artist.trim() : "Bluetooth Audio");
                    if (eqBars != null) eqBars.setPlaying(true);
                    fetchHomeArtIfNeeded(title.trim(), artist);
                }
            } else if ("com.bt.ACTION_BT_MUSIC_PLAY".equals(act)) {
                if (eqBars != null) eqBars.setPlaying(true);
            } else if ("com.bt.ACTION_BT_MUSIC_PAUSE".equals(act)) {
                if (eqBars != null) eqBars.setPlaying(false);
            }
        }
    };

    private HomeArtworkFetcher artFetcher;
    private View ambientMediaTint;
    private ImageView ivMusicArt;
    private LiveMapTileView ivMapBackdrop;
    private TextView tvCarPlaySub;
    private String lastArtTrackKey = "";
    private int currentMediaTint = 0xFFFA2D55;
    private IBinder btFeatureBinder;
    private boolean btBound = false;

    private final ServiceConnection btConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            btFeatureBinder = service;
            queryBtId3();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            btFeatureBinder = null;
        }
    };

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            updateClockAndAudio();
            pollObdProviderOnce();
            handler.postDelayed(this, 1200L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_launcher);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        artFetcher = new HomeArtworkFetcher(this);

        bindViews();
        setupRoundedClipViews();
        setupActions();
        playEntranceAnimations();
        loadCachedWeather();
        fetchWeatherAsync(false);
        loadAppsGrid();
        bindBtFeatureService();

        if (Settings.canDrawOverlays(this)) {
            startForegroundService(new Intent(this, DockOverlayService.class));
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_OBD_TELEMETRY);
        filter.addAction("com.roados.btmusic.ACTION_NOW_PLAYING");
        filter.addAction("com.bt.ACTION_AVRCP_MUSIC_ID3");
        filter.addAction("com.bt.ACTION_BT_MUSIC_PLAY");
        filter.addAction("com.bt.ACTION_BT_MUSIC_PAUSE");
        filter.addAction("com.bt.ACTION_AVRCP_ID3_INFO");
        registerReceiver(telemetryReceiver, filter);

        if (getIntent() != null && getIntent().getBooleanExtra("open_drawer", false)) {
            openDrawer();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra("open_drawer", false)) {
            openDrawer();
        } else {
            closeDrawer();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateClockAndAudio();
        updateDockStatusLabel();
        pollObdProviderOnce();
        if (ivMapBackdrop != null) ivMapBackdrop.startTracking();
        handler.post(uiTicker);
        if (System.currentTimeMillis() - lastWeatherFetchMs > 15 * 60 * 1000L) {
            fetchWeatherAsync(false);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(uiTicker);
        if (ivMapBackdrop != null) ivMapBackdrop.stopTracking();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(telemetryReceiver); } catch (Exception ignored) {}
        if (btBound) {
            try { unbindService(btConn); } catch (Exception ignored) {}
            btBound = false;
        }
        netPool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (drawerBackdrop.getVisibility() == View.VISIBLE) {
            closeDrawer();
        }
    }

    private void bindViews() {
        tvHomeClock = findViewById(R.id.tvHomeClock);
        tvHomeDate = findViewById(R.id.tvHomeDate);
        tvObdTop = findViewById(R.id.tvObdTop);
        dotObdTop = findViewById(R.id.dotObdTop);
        btnDockSetup = findViewById(R.id.btnDockSetup);

        cardCarPlay = findViewById(R.id.cardCarPlay);
        cardWeather = findViewById(R.id.cardWeather);
        cardMusic = findViewById(R.id.cardMusic);
        cardEcu = findViewById(R.id.cardEcu);
        ivMapBackdrop = findViewById(R.id.ivMapBackdrop);
        tvCarPlaySub = findViewById(R.id.tvCarPlaySub);
        ivMusicArt = findViewById(R.id.ivMusicArt);
        ambientMediaTint = findViewById(R.id.ambientMediaTint);

        if (ivMapBackdrop != null) {
            ivMapBackdrop.setLocationCallback(place -> {
                if (tvCarPlaySub != null && place != null && !place.isEmpty()) {
                    tvCarPlaySub.setText(place);
                }
            });
            ivMapBackdrop.startTracking();
        }

        tvWeatherTemp = findViewById(R.id.tvWeatherTemp);
        tvWeatherCity = findViewById(R.id.tvWeatherCity);
        tvWeatherDesc = findViewById(R.id.tvWeatherDesc);
        tvWeatherExtra = findViewById(R.id.tvWeatherExtra);

        tvMusicTitle = findViewById(R.id.tvMusicTitle);
        tvMusicSub = findViewById(R.id.tvMusicSub);
        tvMusicTitle.setSelected(true);
        eqBars = findViewById(R.id.eqBars);
        btnMediaPlay = findViewById(R.id.btnMediaPlay);

        tvEcuHealth = findViewById(R.id.tvEcuHealth);
        tvHomeSpeedGear = findViewById(R.id.tvHomeSpeedGear);
        tvHomeGearTag = findViewById(R.id.tvHomeGearTag);
        tvHomeRpm = findViewById(R.id.tvHomeRpm);
        tvHomeCoolant = findViewById(R.id.tvHomeCoolant);
        tvHomeVolt = findViewById(R.id.tvHomeVolt);
        tvHomeFuel = findViewById(R.id.tvHomeFuel);
        tvHomeRange = findViewById(R.id.tvHomeRange);
        pbHomeRpm = findViewById(R.id.pbHomeRpm);

        drawerBackdrop = findViewById(R.id.drawerBackdrop);
        drawerPanel = findViewById(R.id.drawerPanel);
        gridApps = findViewById(R.id.gridApps);
    }

    private void playEntranceAnimations() {
        View[] cards = {cardCarPlay, cardMusic, cardWeather, cardEcu};
        for (int i = 0; i < cards.length; i++) {
            View c = cards[i];
            c.setAlpha(0f);
            c.setTranslationY(30f);
            c.setScaleX(0.96f);
            c.setScaleY(0.96f);
            c.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(i * 60L)
                    .setDuration(460L)
                    .setInterpolator(APPLE_EASE_OUT)
                    .start();
        }
    }

    private void setupRoundedClipViews() {
        final float cardRad = getResources().getDisplayMetrics().density * 22f;
        final float artRad = getResources().getDisplayMetrics().density * 16f;
        if (ivMapBackdrop != null) {
            ivMapBackdrop.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRad);
                }
            });
            ivMapBackdrop.setClipToOutline(true);
        }
        if (ambientMediaTint != null) {
            ambientMediaTint.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRad);
                }
            });
            ambientMediaTint.setClipToOutline(true);
        }
        if (ivMusicArt != null) {
            ivMusicArt.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), artRad);
                }
            });
            ivMusicArt.setClipToOutline(true);
            HomeArtworkFetcher.ArtResult initArt = HomeArtworkFetcher.createFallback("RoadOS");
            applyHomeAlbumArt(initArt.bitmap, initArt.accentColor);
        }
    }

    private void fetchHomeArtIfNeeded(String title, String artist) {
        if (artFetcher == null) return;
        String key = title + "|" + (artist != null ? artist : "");
        if (key.equals(lastArtTrackKey)) return;
        lastArtTrackKey = key;
        artFetcher.fetch(title, artist, res -> {
            if (res != null && res.bitmap != null) {
                applyHomeAlbumArt(res.bitmap, res.accentColor);
            }
        });
    }

    private void applyHomeAlbumArt(Bitmap bmp, int targetAccent) {
        if (ivMusicArt != null && bmp != null) {
            ivMusicArt.animate().alpha(0.35f).scaleX(0.92f).scaleY(0.92f).setDuration(140).withEndAction(() -> {
                ivMusicArt.setImageBitmap(bmp);
                ivMusicArt.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(360).setInterpolator(APPLE_EASE_OUT).start();
            }).start();
        }
        if (ambientMediaTint != null) {
            int start = currentMediaTint;
            currentMediaTint = targetAccent;
            ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), start, targetAccent);
            anim.setDuration(420);
            anim.setInterpolator(APPLE_EASE_OUT);
            anim.addUpdateListener(a -> {
                int c = (Integer) a.getAnimatedValue();
                GradientDrawable gd = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{Color.argb(82, Color.red(c), Color.green(c), Color.blue(c)), 0x10000000});
                ambientMediaTint.setBackground(gd);
            });
            anim.start();
        }
    }

    private void bindBtFeatureService() {
        Intent svc = new Intent("com.bt.ACTION_START_SERVICE");
        svc.setComponent(new ComponentName("com.bt.bc03", "com.bt.bc03.BTService"));
        try {
            btBound = bindService(svc, btConn, Context.BIND_AUTO_CREATE);
        } catch (Exception ignored) {}
    }

    private void queryBtId3() {
        if (btFeatureBinder == null) return;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken("com.bt.BTFeature");
            btFeatureBinder.transact(60, d, r, 0);
            r.readException();
        } catch (Exception ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private boolean sendBtPlayControl(int cmd) {
        if (btFeatureBinder == null) return false;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken("com.bt.BTFeature");
            d.writeInt(cmd);
            btFeatureBinder.transact(23, d, r, 0);
            r.readException();
            return r.readInt() != 0;
        } catch (Exception e) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private boolean isBtMusicPlayingBinder() {
        if (btFeatureBinder == null) return false;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken("com.bt.BTFeature");
            btFeatureBinder.transact(24, d, r, 0);
            r.readException();
            return r.readInt() != 0;
        } catch (Exception e) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private void setupActions() {
        findViewById(R.id.btnOpenMaps).setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.google.android.apps.maps");
        });
        findViewById(R.id.btnMapZoomIn).setOnClickListener(v -> {
            animateTap(v);
            if (ivMapBackdrop != null) ivMapBackdrop.zoomIn();
        });
        findViewById(R.id.btnMapZoomOut).setOnClickListener(v -> {
            animateTap(v);
            if (ivMapBackdrop != null) ivMapBackdrop.zoomOut();
        });
        cardCarPlay.setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.google.android.apps.maps");
        });
        findViewById(R.id.btnMapsSearch).setOnClickListener(v -> {
            animateTap(v);
            launchMapsQuery("");
        });
        findViewById(R.id.btnMapsFuel).setOnClickListener(v -> {
            animateTap(v);
            String q = ivMapBackdrop != null
                    ? String.format(Locale.US, "geo:%.5f,%.5f?q=Petrol+Pump", ivMapBackdrop.getLat(), ivMapBackdrop.getLon())
                    : "";
            if (!q.isEmpty()) {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(q));
                    i.setPackage("com.google.android.apps.maps");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return;
                } catch (Exception ignored) {}
            }
            launchMapsQuery("Petrol Pump near me");
        });

        findViewById(R.id.btnLaunchCarPlay).setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.zjinnova.zlink");
        });

        cardWeather.setOnClickListener(v -> {
            animateTap(v);
            showWeatherDialog();
        });

        findViewById(R.id.btnMediaPrev).setOnClickListener(v -> {
            animateTap(v);
            if (!sendBtPlayControl(3)) sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        });
        btnMediaPlay.setOnClickListener(v -> {
            animateTap(v);
            boolean playingNow = isBtMusicPlayingBinder();
            if (!sendBtPlayControl(playingNow ? 1 : 0)) {
                sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            }
            handler.postDelayed(this::updateClockAndAudio, 200L);
        });
        findViewById(R.id.btnMediaNext).setOnClickListener(v -> {
            animateTap(v);
            if (!sendBtPlayControl(2)) sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        });
        findViewById(R.id.btnOpenDsp).setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.nwd.audioset");
        });
        cardMusic.setOnClickListener(v -> {
            animateTap(v);
            launchFirstAvailable("com.roados.btmusic", "com.nwd.bt.music");
        });

        cardEcu.setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.roados.obd");
        });
        findViewById(R.id.pillObdTop).setOnClickListener(v -> {
            animateTap(v);
            launchPackage("com.roados.obd");
        });

        findViewById(R.id.btnAllApps).setOnClickListener(v -> {
            animateTap(v);
            openDrawer();
        });
        findViewById(R.id.btnCloseDrawer).setOnClickListener(v -> {
            animateTap(v);
            closeDrawer();
        });
        drawerBackdrop.setOnClickListener(v -> closeDrawer());

        btnDockSetup.setOnClickListener(v -> {
            animateTap(v);
            handleDockSetupClick();
        });
    }

    private void handleDockSetupClick() {
        if (!Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            Toast.makeText(this, "Grant 'Display over other apps' for RoadOS Apple Dock", Toast.LENGTH_LONG).show();
            return;
        }
        boolean stockDisabled = isStockBottomBarDisabled();
        new AlertDialog.Builder(this)
                .setTitle("RoadOS Apple Bottom Dock")
                .setMessage(stockDisabled
                        ? "Stock bottom bar is disabled and RoadOS Apple Dock is active."
                        : "Grant overlay permission complete! To replace the stock bottom bar with RoadOS Apple Dock across all apps, disable com.nwd.statusbarbottom (auto-attempted via root or via ADB).")
                .setPositiveButton(stockDisabled ? "Restart Dock" : "Enable Apple Dock", (d, w) -> {
                    if (!stockDisabled) {
                        runRootCmd("pm disable-user --user 0 com.nwd.statusbarbottom");
                    }
                    Intent svc = new Intent(this, DockOverlayService.class);
                    svc.putExtra("force_show", true);
                    startForegroundService(svc);
                    updateDockStatusLabel();
                })
                .setNegativeButton("Restore Stock Bar", (d, w) -> {
                    stopService(new Intent(this, DockOverlayService.class));
                    runRootCmd("pm enable com.nwd.statusbarbottom");
                    updateDockStatusLabel();
                })
                .setNeutralButton("Close", null)
                .show();
    }

    private void runRootCmd(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            p.waitFor();
        } catch (Exception ignored) {}
    }

    private boolean isStockBottomBarDisabled() {
        try {
            int st = getPackageManager().getApplicationEnabledSetting("com.nwd.statusbarbottom");
            return st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        } catch (Exception e) {
            return false;
        }
    }

    private void updateDockStatusLabel() {
        if (!Settings.canDrawOverlays(this)) {
            btnDockSetup.setText("Dock Perm");
            btnDockSetup.setTextColor(Color.parseColor("#FF9F0A"));
        } else if (isStockBottomBarDisabled()) {
            btnDockSetup.setText("Apple Dock");
            btnDockSetup.setTextColor(Color.parseColor("#30D158"));
        } else {
            btnDockSetup.setText("Dock");
            btnDockSetup.setTextColor(Color.parseColor("#0A84FF"));
        }
    }

    private void openDrawer() {
        loadAppsGrid();
        drawerBackdrop.animate().cancel();
        drawerPanel.animate().cancel();
        drawerBackdrop.setAlpha(0f);
        drawerBackdrop.setVisibility(View.VISIBLE);
        drawerBackdrop.animate().alpha(1f).setDuration(220L).setInterpolator(APPLE_EASE_OUT).start();

        drawerPanel.setScaleX(0.93f);
        drawerPanel.setScaleY(0.93f);
        drawerPanel.setAlpha(0f);
        drawerPanel.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(280L)
                .setInterpolator(APPLE_EASE_OUT)
                .start();
    }

    private void closeDrawer() {
        if (drawerBackdrop.getVisibility() != View.VISIBLE) return;
        drawerBackdrop.animate()
                .alpha(0f)
                .setDuration(200L)
                .setInterpolator(APPLE_EASE_OUT)
                .withEndAction(() -> drawerBackdrop.setVisibility(View.GONE))
                .start();
    }

    private void updateClockAndAudio() {
        Date now = new Date();
        tvHomeClock.setText(new SimpleDateFormat("HH:mm", Locale.US).format(now));
        tvHomeDate.setText(new SimpleDateFormat("EEE, d MMM", Locale.US).format(now));

        boolean active = (audioManager != null && audioManager.isMusicActive()) || isBtMusicPlayingBinder();
        eqBars.setPlaying(active);
        btnMediaPlay.setImageResource(active ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private void sendMediaKey(int keyCode) {
        if (audioManager == null) return;
        long t = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
    }

    private void pollObdProviderOnce() {
        try {
            Bundle b = getContentResolver().call(OBD_PROVIDER_URI, "get_snapshot", null, null);
            if (b != null) applyObdBundle(b);
        } catch (Exception ignored) {
            tvObdTop.setText("OBD Standby");
        }
    }

    private void applyObdBundle(Bundle b) {
        boolean ecuOnline = b.getBoolean("ecu_online", false);
        int rpm = b.getInt("rpm", 0);
        int speed = b.getInt("speed_kmh", 0);
        String gear = b.getString("gear", "N");
        int clt = b.getInt("coolant_c", -999);
        float volt = b.getFloat("voltage_v", 0f);
        float kml = b.getFloat("km_per_l", 0f);
        boolean fuelCal = b.getBoolean("fuel_calibrated", false);
        float fuelL = b.getFloat("fuel_remaining_l", 0f);
        int rangeKm = b.getInt("estimated_range_km", 0);
        int health = b.getInt("mechanic_score", 100);

        if (ecuOnline) {
            tvObdTop.setText(String.format(Locale.US, "ECU %d%% • %.1fV", health, volt));
            dotObdTop.setAlpha(1f);
        } else {
            tvObdTop.setText(b.getString("status_text", "OBD Waiting"));
            dotObdTop.setAlpha(0.45f);
        }

        tvEcuHealth.setText("Health " + health + "%");
        tvEcuHealth.setTextColor(Color.parseColor(health >= 85 ? "#30D158" : "#FF9F0A"));

        tvHomeSpeedGear.setText(String.valueOf(speed));
        tvHomeGearTag.setText("km/h  •  Gear " + gear);
        tvHomeRpm.setText(String.valueOf(rpm));
        pbHomeRpm.setProgress(Math.min(6500, rpm));

        tvHomeCoolant.setText(clt > -100 ? (clt + "°C") : "--°C");
        tvHomeVolt.setText(volt > 1f ? String.format(Locale.US, "Batt %.1fV", volt) : "Batt --V");
        tvHomeFuel.setText(String.format(Locale.US, "%.1f km/L", kml));
        tvHomeRange.setText(fuelCal
                ? String.format(Locale.US, "%.1fL • ~%d km", fuelL, rangeKm)
                : "Tap to set Tank L");
    }

    private void loadCachedWeather() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        tvWeatherCity.setText(p.getString("w_city", "Bhubaneswar"));
        tvWeatherTemp.setText(p.getString("w_temp", "--°"));
        tvWeatherDesc.setText(p.getString("w_desc", "Tap to sync live weather"));
        tvWeatherExtra.setText(p.getString("w_extra", "Offline\nTap edit"));
    }

    private void showWeatherDialog() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        EditText et = new EditText(this);
        et.setHint("City name (e.g. Bhubaneswar, Delhi)");
        et.setText(p.getString("w_city_query", ""));
        et.setSingleLine(true);

        new AlertDialog.Builder(this)
                .setTitle("Live Weather Location")
                .setView(et)
                .setPositiveButton("Update City", (d, w) -> {
                    String city = et.getText().toString().trim();
                    p.edit().putString("w_city_query", city).apply();
                    fetchWeatherAsync(true);
                })
                .setNeutralButton("Auto GPS/IP", (d, w) -> {
                    p.edit().putString("w_city_query", "").apply();
                    fetchWeatherAsync(true);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void fetchWeatherAsync(boolean showToast) {
        netPool.execute(() -> {
            try {
                SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
                String manualCity = p.getString("w_city_query", "").trim();
                double lat = 20.2961;
                double lon = 85.8245;
                String cityLabel = "Bhubaneswar";

                if (!manualCity.isEmpty()) {
                    String geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name="
                            + URLEncoder.encode(manualCity, "UTF-8") + "&count=1&language=en&format=json";
                    JSONObject geo = new JSONObject(httpGet(geoUrl));
                    JSONArray res = geo.optJSONArray("results");
                    if (res != null && res.length() > 0) {
                        JSONObject top = res.getJSONObject(0);
                        lat = top.getDouble("latitude");
                        lon = top.getDouble("longitude");
                        cityLabel = top.getString("name");
                    }
                } else {
                    try {
                        JSONObject ip = new JSONObject(httpGet("https://ipwho.is/"));
                        if (ip.optBoolean("success", false)) {
                            lat = ip.getDouble("latitude");
                            lon = ip.getDouble("longitude");
                            cityLabel = ip.optString("city", cityLabel);
                        }
                    } catch (Exception ignored) {}
                }

                String fcUrl = String.format(Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m",
                        lat, lon);
                JSONObject fc = new JSONObject(httpGet(fcUrl));
                JSONObject cur = fc.getJSONObject("current");
                int temp = (int) Math.round(cur.getDouble("temperature_2m"));
                int feels = (int) Math.round(cur.getDouble("apparent_temperature"));
                int hum = cur.optInt("relative_humidity_2m", 0);
                int wind = (int) Math.round(cur.optDouble("wind_speed_10m", 0));
                String desc = weatherCodeText(cur.optInt("weather_code", 0));

                String tempStr = temp + "°";
                String descStr = desc + "  •  Feels " + feels + "°";
                String extraStr = "Wind " + wind + " km/h\nHum " + hum + "%";

                p.edit()
                        .putString("w_city", cityLabel)
                        .putString("w_temp", tempStr)
                        .putString("w_desc", descStr)
                        .putString("w_extra", extraStr)
                        .apply();
                lastWeatherFetchMs = System.currentTimeMillis();

                final String fCity = cityLabel;
                handler.post(() -> {
                    tvWeatherCity.setText(fCity);
                    tvWeatherTemp.setText(tempStr);
                    tvWeatherDesc.setText(descStr);
                    tvWeatherExtra.setText(extraStr);
                    if (showToast) Toast.makeText(this, "Weather updated: " + fCity, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                if (showToast) {
                    handler.post(() -> Toast.makeText(this, "Weather sync unavailable offline", Toast.LENGTH_SHORT).show());
                }
            }
        });
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(4500);
        conn.setReadTimeout(4500);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }

    private static String weatherCodeText(int code) {
        if (code == 0) return "Clear Sky";
        if (code <= 3) return "Partly Cloudy";
        if (code <= 48) return "Fog / Haze";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        return "Thunderstorm";
    }

    private static class AppEntry {
        String label;
        String pkg;
        String cls;
        Drawable icon;
    }

    private void loadAppsGrid() {
        PackageManager pm = getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(mainIntent, 0);

        List<AppEntry> entries = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            if (getPackageName().equals(ri.activityInfo.packageName)) continue;
            AppEntry e = new AppEntry();
            e.label = ri.loadLabel(pm).toString();
            e.pkg = ri.activityInfo.packageName;
            e.cls = ri.activityInfo.name;
            e.icon = ri.loadIcon(pm);
            entries.add(e);
        }
        Collections.sort(entries, (a, b) -> a.label.compareToIgnoreCase(b.label));

        gridApps.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int pos) { return entries.get(pos); }
            @Override public long getItemId(int pos) { return pos; }

            @Override
            public View getView(int pos, View convertView, ViewGroup parent) {
                LinearLayout cell = (LinearLayout) convertView;
                ImageView iv;
                TextView tv;
                if (cell == null) {
                    cell = new LinearLayout(LauncherActivity.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER);
                    cell.setPadding(8, 10, 8, 10);
                    cell.setBackgroundResource(R.drawable.bg_pill);

                    iv = new ImageView(LauncherActivity.this);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(54, 54));
                    tv = new TextView(LauncherActivity.this);
                    tv.setTextColor(Color.parseColor("#F5F7FA"));
                    tv.setTextSize(12f);
                    tv.setSingleLine(true);
                    tv.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tp.topMargin = 6;
                    tv.setLayoutParams(tp);

                    cell.addView(iv);
                    cell.addView(tv);
                } else {
                    iv = (ImageView) cell.getChildAt(0);
                    tv = (TextView) cell.getChildAt(1);
                }
                AppEntry item = entries.get(pos);
                iv.setImageDrawable(item.icon);
                tv.setText(item.label);
                return cell;
            }
        });

        gridApps.setOnItemClickListener((parent, view, position, id) -> {
            animateTap(view);
            AppEntry item = entries.get(position);
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setComponent(new ComponentName(item.pkg, item.cls));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            closeDrawer();
        });
    }

    private void launchFirstAvailable(String... pkgs) {
        PackageManager pm = getPackageManager();
        for (String pkg : pkgs) {
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        }
        if (pkgs.length > 0) {
            Toast.makeText(this, pkgs[0] + " not installed", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchMapsQuery(String q) {
        try {
            Uri uri = Uri.parse("geo:0,0?q=" + Uri.encode(q));
            Intent i = new Intent(Intent.ACTION_VIEW, uri);
            i.setPackage("com.google.android.apps.maps");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            launchPackage("com.google.android.apps.maps");
        }
    }

    private void launchPackage(String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } else {
                Toast.makeText(this, pkg + " not installed", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Cannot launch " + pkg, Toast.LENGTH_SHORT).show();
        }
    }

    private static void animateTap(View v) {
        v.animate().cancel();
        v.setScaleX(0.95f);
        v.setScaleY(0.95f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(APPLE_EASE_OUT).start();
    }
}
