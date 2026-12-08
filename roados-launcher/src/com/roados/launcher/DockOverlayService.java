package com.roados.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Redesigned Apple Glass Bottom Dock overlay occupying the 1280x170 bottom strip (y=550..720).
 * Automatically attaches when com.nwd.statusbarbottom is disabled or forced active.
 */
public class DockOverlayService extends Service {
    private static final String CHANNEL_ID = "roados_dock_channel";
    private static final String NWD_BOTTOM_BAR_PKG = "com.nwd.statusbarbottom";
    private static final String ACTION_OBD_TELEMETRY = "com.roados.obd.ACTION_TELEMETRY";
    private static final PathInterpolator APPLE_EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private WindowManager windowManager;
    private View dockView;
    private AudioManager audioManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvDockVol, tvDockClock, tvDockEcu;
    private ProgressBar pbDockVol;
    private ImageButton dockPlay;
    private boolean muted = false;

    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            updateClockAndVolume();
            handler.postDelayed(this, 1000L);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (ACTION_OBD_TELEMETRY.equals(act)) {
                boolean ecuOnline = intent.getBooleanExtra("ecu_online", false);
                int rpm = intent.getIntExtra("rpm", 0);
                int spd = intent.getIntExtra("speed_kmh", 0);
                int clt = intent.getIntExtra("coolant_c", -999);
                float v = intent.getFloatExtra("voltage_v", 0f);
                int health = intent.getIntExtra("mechanic_score", 100);
                if (tvDockEcu != null) {
                    if (ecuOnline) {
                        tvDockEcu.setText(String.format(Locale.US, "%dkm/h • %d°C • %.1fV",
                                spd, clt > -100 ? clt : 0, v));
                        tvDockEcu.setTextColor(Color.parseColor(health >= 85 ? "#30D158" : "#FF9F0A"));
                    } else {
                        tvDockEcu.setText("OBD Standby");
                        tvDockEcu.setTextColor(Color.parseColor("#8E8E93"));
                    }
                }
            } else if ("com.nwd.android.ACTION_OS_VOLUME_STATE_CHANGE".equals(act)) {
                updateClockAndVolume();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotif();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_OBD_TELEMETRY);
        f.addAction("com.nwd.android.ACTION_OS_VOLUME_STATE_CHANGE");
        registerReceiver(receiver, f);

        tryAttachOverlay();
        handler.post(clockTicker);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean force = intent != null && intent.getBooleanExtra("force_show", false);
        if (force || isStockBottomBarDisabled()) {
            tryAttachOverlay();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(clockTicker);
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        if (dockView != null && windowManager != null) {
            try { windowManager.removeView(dockView); } catch (Exception ignored) {}
            dockView = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public boolean isStockBottomBarDisabled() {
        try {
            int state = getPackageManager().getApplicationEnabledSetting(NWD_BOTTOM_BAR_PKG);
            return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        } catch (Exception e) {
            return true;
        }
    }

    private void tryAttachOverlay() {
        if (dockView != null || !Settings.canDrawOverlays(this)) return;
        if (!isStockBottomBarDisabled()) return;

        dockView = LayoutInflater.from(this).inflate(R.layout.overlay_dock, null);
        tvDockVol = dockView.findViewById(R.id.tvDockVol);
        pbDockVol = dockView.findViewById(R.id.pbDockVol);
        tvDockClock = dockView.findViewById(R.id.tvDockClock);
        tvDockEcu = dockView.findViewById(R.id.tvDockEcu);
        dockPlay = dockView.findViewById(R.id.dockPlay);

        dockView.findViewById(R.id.dockVolDown).setOnClickListener(v -> {
            animateTap(v);
            adjustVolume(-1);
        });
        dockView.findViewById(R.id.dockVolUp).setOnClickListener(v -> {
            animateTap(v);
            adjustVolume(1);
        });
        dockView.findViewById(R.id.dockMute).setOnClickListener(v -> {
            animateTap(v);
            toggleMute();
        });

        dockView.findViewById(R.id.dockHome).setOnClickListener(v -> {
            animateTap(v);
            openHome(false);
        });
        dockView.findViewById(R.id.dockCarPlay).setOnClickListener(v -> {
            animateTap(v);
            launchPkg("com.zjinnova.zlink");
        });
        dockView.findViewById(R.id.dockMusic).setOnClickListener(v -> {
            animateTap(v);
            launchFirstAvailable("com.roados.btmusic", "com.nwd.bt.music", "com.nwd.android.music.ui");
        });
        dockView.findViewById(R.id.dockEcu).setOnClickListener(v -> {
            animateTap(v);
            launchPkg("com.roados.obd");
        });
        dockView.findViewById(R.id.dockRadio).setOnClickListener(v -> {
            animateTap(v);
            launchPkg("com.nwd.radio");
        });
        dockView.findViewById(R.id.dockApps).setOnClickListener(v -> {
            animateTap(v);
            openHome(true);
        });
        dockView.findViewById(R.id.dockPower).setOnClickListener(v -> {
            animateTap(v);
            sendBroadcast(new Intent("com.nwd.android.ACTION_REQUEST_SYSTEM_GOTO_SLEEP"));
        });

        dockView.findViewById(R.id.dockPrev).setOnClickListener(v -> {
            animateTap(v);
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        });
        dockPlay.setOnClickListener(v -> {
            animateTap(v);
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        });
        dockView.findViewById(R.id.dockNext).setOnClickListener(v -> {
            animateTap(v);
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1280, 170,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 550;

        windowManager.addView(dockView, lp);
        updateClockAndVolume();
    }

    private void adjustVolume(int delta) {
        if (audioManager == null) return;
        int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int next = Math.max(0, Math.min(max, cur + delta));
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0);

        Intent i = new Intent("com.nwd.action.ACTION_REQUEST_SET_SYSTEM_VOLUME");
        i.putExtra("EXTRA_VOLUME_STATE", next);
        sendBroadcast(i);
        updateClockAndVolume();
    }

    private void toggleMute() {
        if (audioManager == null) return;
        muted = !muted;
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                muted ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
        sendBroadcast(new Intent("com.nwd.action.ACTION_REQUEST_SHORT_MUTE"));
        updateClockAndVolume();
    }

    private void sendMediaKey(int keyCode) {
        if (audioManager == null) return;
        long now = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    private void updateClockAndVolume() {
        if (dockView == null) return;
        if (tvDockClock != null) {
            tvDockClock.setText(new SimpleDateFormat("HH:mm", Locale.US).format(new Date()));
        }
        if (audioManager != null && tvDockVol != null && pbDockVol != null) {
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            pbDockVol.setMax(max);
            pbDockVol.setProgress(cur);
            tvDockVol.setText(muted ? "MUTED" : ("VOL " + cur));
        }
        if (audioManager != null && dockPlay != null) {
            dockPlay.setImageResource(audioManager.isMusicActive() ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    private void openHome(boolean openDrawer) {
        Intent i = new Intent(this, LauncherActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("open_drawer", openDrawer);
        startActivity(i);
    }

    private void launchPkg(String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } catch (Exception ignored) {}
    }

    private void launchFirstAvailable(String... pkgs) {
        for (String p : pkgs) {
            Intent i = getPackageManager().getLaunchIntentForPackage(p);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        }
    }

    private static void animateTap(View v) {
        v.animate().cancel();
        v.setScaleX(0.88f);
        v.setScaleY(0.88f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(200L).setInterpolator(APPLE_EASE_OUT).start();
    }

    private void startForegroundNotif() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "RoadOS Dock", NotificationManager.IMPORTANCE_LOW);
        if (nm != null) nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("RoadOS Apple Dock Active")
                .setSmallIcon(R.drawable.ic_carplay)
                .build();
        startForeground(301, n);
    }
}
