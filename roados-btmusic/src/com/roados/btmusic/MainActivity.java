package com.roados.btmusic;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Apple Music / CarPlay Ultra Bluetooth Audio player.
 * Fits cleanly above the 170px bottom dock (1280x502), animates artwork & ambient colors
 * smoothly using cubic ease-out curves, and binds directly to com.bt.bc03.BTService.
 */
public class MainActivity extends Activity implements BtA2dpBridge.Listener {

    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private View ambientGlow;
    private FrameLayout artCardContainer;
    private ImageView ivAlbumArt;
    private TextView tvCodecPill;
    private View dotBtState;
    private TextView tvDeviceName;
    private TextView btnUnmute;
    private TextView btnFixAudio;
    private TextView tvTrackTitle;
    private TextView tvTrackArtist;
    private TextView tvTrackAlbum;
    private WaveSpectrumView waveSpectrum;
    private SegmentedTrackBarView trackProgressBar;
    private TextView tvElapsed;
    private TextView tvDuration;
    private FrameLayout btnPlayPause;
    private ImageView ivPlayPause;
    private SegmentedTrackBarView volumeBar;
    private TextView tvVolumeVal;

    private BtA2dpBridge bridge;
    private ArtworkFetcher artworkFetcher;
    private final List<BtA2dpBridge.DeviceInfo> pairedCache = new ArrayList<>();

    private int currentAccent = 0xFFFA2D55;
    private String lastTrackKey = "";
    private String lastArtPath = "";
    private byte[] lastThumbBytes = null;
    private long trackStartedMs = 0L;
    private long trackDurationMs = 0L;
    private boolean currentlyPlaying = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (currentlyPlaying) {
                long elapsed = Math.max(0L, System.currentTimeMillis() - trackStartedMs);
                if (trackDurationMs > 0L) {
                    if (elapsed > trackDurationMs) elapsed = trackDurationMs;
                    trackProgressBar.setProgress((float) elapsed / trackDurationMs);
                    tvElapsed.setText(formatMs(elapsed));
                    tvDuration.setText(formatMs(trackDurationMs));
                } else {
                    float pulse = ((elapsed % 180000L) / 180000f);
                    trackProgressBar.setProgress(pulse);
                    tvElapsed.setText(formatMs(elapsed));
                    tvDuration.setText("BT AUDIO");
                }
            }
            uiHandler.postDelayed(this, 500);
        }
    };

    private final Runnable statePollTick = new Runnable() {
        @Override
        public void run() {
            if (bridge != null) bridge.refreshState();
            uiHandler.postDelayed(this, 2500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_bt_music);

        bindViews();
        setupArtworkClipping();
        setupClicks();

        artworkFetcher = new ArtworkFetcher(this);
        bridge = new BtA2dpBridge(this, this);

        // Initial idle art & ambient glow
        applyAmbientColor(currentAccent, false);
        ArtworkFetcher.Result initArt = artworkFetcher.createFallbackResult("init", "Bluetooth Audio", "RoadOS");
        ivAlbumArt.setImageBitmap(initArt.bitmap);

        bridge.start();
    }

    private void bindViews() {
        ambientGlow = findViewById(R.id.ambientGlow);
        artCardContainer = findViewById(R.id.artCardContainer);
        ivAlbumArt = findViewById(R.id.ivAlbumArt);
        tvCodecPill = findViewById(R.id.tvCodecPill);
        dotBtState = findViewById(R.id.dotBtState);
        tvDeviceName = findViewById(R.id.tvDeviceName);
        btnUnmute = findViewById(R.id.btnUnmute);
        btnFixAudio = findViewById(R.id.btnFixAudio);
        tvTrackTitle = findViewById(R.id.tvTrackTitle);
        tvTrackArtist = findViewById(R.id.tvTrackArtist);
        tvTrackAlbum = findViewById(R.id.tvTrackAlbum);
        waveSpectrum = findViewById(R.id.waveSpectrum);
        trackProgressBar = findViewById(R.id.trackProgressBar);
        tvElapsed = findViewById(R.id.tvElapsed);
        tvDuration = findViewById(R.id.tvDuration);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        ivPlayPause = findViewById(R.id.ivPlayPause);
        volumeBar = findViewById(R.id.volumeBar);
        tvVolumeVal = findViewById(R.id.tvVolumeVal);

        tvTrackTitle.setSelected(true);
        volumeBar.setAccentColor(0xFF30D158);
    }

    private void setupArtworkClipping() {
        final float cornerPx = getResources().getDisplayMetrics().density * 22f;
        ivAlbumArt.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerPx);
            }
        });
        ivAlbumArt.setClipToOutline(true);
    }

    private void setupClicks() {
        findViewById(R.id.btnPrev).setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.prevTrack();
        });

        btnPlayPause.setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.togglePlayPause();
        });

        findViewById(R.id.btnNext).setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.nextTrack();
        });

        findViewById(R.id.btnVolDown).setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.adjustVolume(-1);
        });

        findViewById(R.id.btnVolUp).setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.adjustVolume(1);
        });

        volumeBar.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN || action == android.view.MotionEvent.ACTION_MOVE) {
                float w = v.getWidth();
                if (w > 0f) {
                    float frac = Math.max(0f, Math.min(1f, ev.getX() / w));
                    int target = Math.round(frac * bridge.maxSpeakerVol);
                    bridge.setVolume(target);
                }
                return true;
            }
            return false;
        });

        btnUnmute.setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.ensureAudioRoute();
            Toast.makeText(this, "BT A2DP Audio Unmuted & Focused", Toast.LENGTH_SHORT).show();
        });

        btnFixAudio.setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.fixBtAudioDaemon();
        });

        findViewById(R.id.btnDevice).setOnClickListener(v -> {
            animateSpringTap(v);
            bridge.requestPairedList();
            showDeviceDialog();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bridge != null) {
            bridge.ensureAudioRoute();
            bridge.queryId3();
            bridge.refreshState();
        }
        uiHandler.removeCallbacks(progressTick);
        uiHandler.post(progressTick);
        uiHandler.removeCallbacks(statePollTick);
        uiHandler.postDelayed(statePollTick, 1000);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(progressTick);
        uiHandler.removeCallbacks(statePollTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (bridge != null) bridge.stop();
        super.onDestroy();
    }

    @Override
    public void onTrackChanged(String title, String artist, String artUri) {
        String key = title + "|" + artist;
        if (key.equals(lastTrackKey)) return;
        lastTrackKey = key;

        trackStartedMs = System.currentTimeMillis();
        trackDurationMs = 0L;
        tvTrackTitle.setText(title);
        tvTrackArtist.setText((artist == null || artist.isEmpty()) ? "Bluetooth Artist" : artist);
        tvTrackAlbum.setText("FETCHING METADATA...");

        // Ease-out entrance bump on track text
        tvTrackTitle.setAlpha(0.3f);
        tvTrackTitle.setTranslationX(16f);
        tvTrackTitle.animate().alpha(1f).translationX(0f).setDuration(360).setInterpolator(EASE_OUT).start();

        artworkFetcher.fetch(title, artist, artUri, result -> {
            if (!title.equals(bridge.currentTitle)) return;
            lastArtPath = result.filePath != null ? result.filePath : "";
            lastThumbBytes = makeThumbBytes(result.bitmap);
            trackDurationMs = result.durationMs;
            if (result.albumName != null && !result.albumName.isEmpty()) {
                tvTrackAlbum.setText(result.albumName.toUpperCase(Locale.US));
            } else {
                tvTrackAlbum.setText("BLUETOOTH A2DP STREAM");
            }

            // Smooth scale + crossfade on artwork
            ivAlbumArt.animate().alpha(0.15f).scaleX(0.93f).scaleY(0.93f).setDuration(150).withEndAction(() -> {
                ivAlbumArt.setImageBitmap(result.bitmap);
                ivAlbumArt.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(420).setInterpolator(EASE_OUT).start();
            }).start();

            applyAmbientColor(result.accentColor, true);
            bridge.broadcastNowPlaying(lastArtPath, lastThumbBytes, result.accentColor);
        });
    }

    @Override
    public void onStateChanged(boolean playing, boolean a2dpConnected, boolean avrcpConnected,
                               boolean muted, String deviceName, String deviceAddr, int vol, int maxVol) {
        currentlyPlaying = playing;
        waveSpectrum.setPlaying(playing);
        ivPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);

        // Subtle scale lift on album art when actively playing
        float targetArtScale = playing ? 1.0f : 0.94f;
        artCardContainer.animate().scaleX(targetArtScale).scaleY(targetArtScale)
                .setDuration(420).setInterpolator(EASE_OUT).start();

        if (a2dpConnected) {
            tvDeviceName.setText(deviceName != null && !deviceName.isEmpty() ? deviceName : "Bluetooth Connected");
            dotBtState.setBackgroundColor(0xFF30D158);
            tvCodecPill.setText(avrcpConnected ? "A2DP + AVRCP  •  44.1 kHz" : "A2DP STEREO  •  44.1 kHz");
        } else {
            tvDeviceName.setText("No BT Audio Device");
            dotBtState.setBackgroundColor(0xFFFF453A);
            tvCodecPill.setText("BLUETOOTH DISCONNECTED");
        }

        if (muted) {
            btnUnmute.setText("MUTED (TAP)");
            btnUnmute.setTextColor(0xFFFF453A);
        } else {
            btnUnmute.setText("AUDIO ON");
            btnUnmute.setTextColor(0xFF30D158);
        }

        tvVolumeVal.setText(vol + " / " + maxVol);
        volumeBar.setProgress(maxVol > 0 ? (float) vol / maxVol : 0f);
        bridge.broadcastNowPlaying(lastArtPath, lastThumbBytes, currentAccent);
    }

    private static byte[] makeThumbBytes(android.graphics.Bitmap bmp) {
        if (bmp == null) return null;
        try {
            android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 96, 96, true);
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, baos);
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public void onPairedDevicesUpdated(List<BtA2dpBridge.DeviceInfo> devices) {
        pairedCache.clear();
        pairedCache.addAll(devices);
    }

    @Override
    public void onStatusMessage(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void showDeviceDialog() {
        List<String> labels = new ArrayList<>();
        List<String> addrs = new ArrayList<>();
        if (bridge.deviceAddr != null && !bridge.deviceAddr.isEmpty()) {
            labels.add("Connected: " + bridge.deviceName + " (" + bridge.deviceAddr + ") — Reconnect A2DP");
            addrs.add(bridge.deviceAddr);
        }
        for (BtA2dpBridge.DeviceInfo d : pairedCache) {
            if (!d.address.equalsIgnoreCase(bridge.deviceAddr)) {
                labels.add(d.name + "  [" + d.address + "]");
                addrs.add(d.address);
            }
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, "No paired devices reported yet. Pair phone in Car Settings.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Bluetooth Audio Devices")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    bridge.connectA2dp(addrs.get(which));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyAmbientColor(int targetColor, boolean animate) {
        if (!animate) {
            currentAccent = targetColor;
            updateBackdropColor(targetColor);
            waveSpectrum.setAccentColor(targetColor);
            trackProgressBar.setAccentColor(targetColor);
            return;
        }
        int start = currentAccent;
        currentAccent = targetColor;
        ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), start, targetColor);
        anim.setDuration(480);
        anim.setInterpolator(EASE_OUT);
        anim.addUpdateListener(a -> {
            int col = (Integer) a.getAnimatedValue();
            updateBackdropColor(col);
            waveSpectrum.setAccentColor(col);
            trackProgressBar.setAccentColor(col);
        });
        anim.start();
    }

    private void updateBackdropColor(int col) {
        int r = Color.red(col);
        int g = Color.green(col);
        int b = Color.blue(col);
        int topTint = Color.argb(110, r, g, b);
        int midTint = Color.argb(38, r, g, b);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{topTint, midTint, 0xFF000000});
        ambientGlow.setBackground(gd);
    }

    private static void animateSpringTap(View v) {
        v.animate().cancel();
        v.setScaleX(0.92f);
        v.setScaleY(0.92f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(EASE_OUT).start();
    }

    private static String formatMs(long ms) {
        long totalSec = ms / 1000L;
        long m = totalSec / 60L;
        long s = totalSec % 60L;
        return String.format(Locale.US, "%d:%02d", m, s);
    }
}
