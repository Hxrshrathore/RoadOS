package com.roados.btmusic;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.database.ContentObserver;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;

import com.bt.BTDevice;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean AIDL + broadcast bridge to com.bt.bc03/.BTService ("com.bt.BTFeature").
 * Keeps A2DP PCM audio cleanly flowing through the single existing PlayerService AudioTrack
 * without opening competing goc_data sockets, and provides 1-tap recovery if bc03 wedges.
 */
public class BtA2dpBridge {

    public static final String ACTION_NOW_PLAYING = "com.roados.btmusic.ACTION_NOW_PLAYING";

    // Verified against com.bt.BTConstant$MusicCommand in btmusic.apk
    public static final int CMD_PLAY = 0;
    public static final int CMD_PAUSE = 1;
    public static final int CMD_NEXT = 2;
    public static final int CMD_PREVIOUS = 3;
    public static final int CMD_FORCE_PLAY = 4;

    // Verified against com.bt.BTFeature$Stub in BC03BTService.apk
    private static final String DESCRIPTOR = "com.bt.BTFeature";
    private static final int TX_CONNECT_DEVICE = 4;
    private static final int TX_DISCONNECT_DEVICE = 5;
    private static final int TX_PLAY_CONTROL = 23;
    private static final int TX_IS_BT_MUSIC_PLAYING = 24;
    private static final int TX_GET_PAIR_RECORD = 31;
    private static final int TX_IS_CONNECT_A2DP = 36;
    private static final int TX_IS_CONNECT_AVRCP = 37;
    private static final int TX_GET_CONNECT_DEVICE = 38;
    private static final int TX_SET_BT_MUSIC_MUTE = 39;
    private static final int TX_CONNECT_A2DP = 53;
    private static final int TX_DISCONNECT_A2DP = 54;
    private static final int TX_SET_SPEAKER_VOLUME = 55;
    private static final int TX_GET_MAX_SPEAKER_VOLUME = 56;
    private static final int TX_GET_SPEAKER_VOLUME = 57;
    private static final int TX_IS_BT_MUSIC_MUTE = 59;
    private static final int TX_QUERY_A2DP_ID3_INFO = 60;

    // Verified against com.nwd.setting.service.SettingFeature$Stub
    private static final String SETTING_DESCRIPTOR = "com.nwd.setting.service.SettingFeature";
    private static final int TX_SETTING_SET_AUDIO_PARAM = 6;
    private static final int TX_SETTING_GET_AUDIO_PARAM = 7;
    private static final int AUDIO_PARA_SYSTEM_VOLUME = 14;

    public static class DeviceInfo {
        public String address = "";
        public String name = "";
        public int deviceClass;
        public int service;
        public boolean isPair;
        public int pairRecordIndex;
        public String obdPassword = "";
        public boolean isSinkDevice;
    }

    public interface Listener {
        void onTrackChanged(String title, String artist, String artUri);
        void onStateChanged(boolean playing, boolean a2dpConnected, boolean avrcpConnected,
                            boolean muted, String deviceName, String deviceAddr, int vol, int maxVol);
        void onPairedDevicesUpdated(List<DeviceInfo> devices);
        void onStatusMessage(String msg);
    }

    private final Context ctx;
    private final Listener listener;
    private final AudioManager audioManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<DeviceInfo> pairedDevices = new ArrayList<>();

    private IBinder btBinder;
    private IBinder settingBinder;
    private boolean bound = false;
    private boolean settingBound = false;
    private boolean receiverRegistered = false;
    private ContentObserver mcuVolObserver;

    public String currentTitle = "Bluetooth Audio";
    public String currentArtist = "Connect phone via Bluetooth";
    public String currentArtUri = "";
    public boolean isPlaying = false;
    public boolean a2dpConnected = false;
    public boolean avrcpConnected = false;
    public boolean btMuted = false;
    public String deviceName = "No Device";
    public String deviceAddr = "";
    public int speakerVol = 19;
    public int maxSpeakerVol = 40;

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        // Keep A2DP playing cleanly unless permanent loss
        if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            setBtMusicMute(false);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            btBinder = service;
            setBtMusicMute(false);
            queryId3();
            refreshState();
            requestPairedList();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            btBinder = null;
            notifyState();
        }
    };

    private final ServiceConnection settingConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            settingBinder = service;
            refreshMcuVolume();
            notifyState();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            settingBinder = null;
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String act = intent.getAction();
            if (act == null) return;
            try {
                intent.setExtrasClassLoader(BTDevice.class.getClassLoader());
                switch (act) {
                    case "com.bt.ACTION_AVRCP_MUSIC_ID3": {
                        String t = intent.getStringExtra("extra_avrcp_id3_title");
                        String a = intent.getStringExtra("extra_avrcp_id3_artist");
                        String u = intent.getStringExtra("extra_avrcp_album_artist_uri");
                        if (t != null && !t.trim().isEmpty()) currentTitle = t.trim();
                        if (a != null && !a.trim().isEmpty()) currentArtist = a.trim();
                        currentArtUri = u != null ? u.trim() : "";
                        listener.onTrackChanged(currentTitle, currentArtist, currentArtUri);
                        break;
                    }
                    case "com.bt.ACTION_BT_MUSIC_PLAY":
                        isPlaying = true;
                        setBtMusicMute(false);
                        notifyState();
                        break;
                    case "com.bt.ACTION_BT_MUSIC_PAUSE":
                        isPlaying = false;
                        notifyState();
                        break;
                    case "com.bt.ACTION_A2DP_ESTABLISHED":
                        a2dpConnected = true;
                        setBtMusicMute(false);
                        queryId3();
                        refreshState();
                        break;
                    case "com.bt.ACTION_A2DP_RELEASE":
                        a2dpConnected = false;
                        isPlaying = false;
                        refreshState();
                        break;
                    case "com.bt.ACTION_AVRCP_ESTABLISHED":
                        avrcpConnected = true;
                        queryId3();
                        refreshState();
                        break;
                    case "com.bt.ACTION_AVRCP_RELEASE":
                        avrcpConnected = false;
                        refreshState();
                        break;
                    case "com.bt.ACTION_BT_CONNECTION_CHANGE":
                    case "com.bt.ACTION_A2DP_VOLUME_STATE_CHANGE":
                    case "com.bt.ACTION_BT_SPEAKER_VOLUME_CHANGE":
                    case "com.nwd.action.ACTION_VOLUME_STATE_CHANGE":
                    case "com.nwd.action.ACTION_MCU_STATE_CHANGE":
                        refreshMcuVolume();
                        refreshState();
                        break;
                    case "com.bt.ACTION_GET_PAIR_DEVICE_RECORD": {
                        BTDevice dev = intent.getParcelableExtra("extra_pair_device");
                        String addr = dev != null ? dev.mAddress : intent.getStringExtra("extra_bt_device_address");
                        String name = dev != null ? dev.mName : intent.getStringExtra("extra_bt_device_name");
                        if (addr == null) addr = intent.getStringExtra("extra_bt_addr");
                        if (name == null) name = intent.getStringExtra("extra_bt_name");
                        if (addr != null && !addr.isEmpty()) {
                            addOrUpdatePaired(name != null ? name : addr, addr);
                            listener.onPairedDevicesUpdated(new ArrayList<>(pairedDevices));
                        }
                        break;
                    }
                }
            } catch (Throwable ignored) {}
        }
    };

    public BtA2dpBridge(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
        this.audioManager = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
    }

    public void start() {
        registerReceivers();
        bindService();
        ensureAudioRoute();
    }

    public void stop() {
        if (receiverRegistered) {
            try { ctx.unregisterReceiver(receiver); } catch (Exception ignored) {}
            receiverRegistered = false;
        }
        if (bound) {
            try { ctx.unbindService(conn); } catch (Exception ignored) {}
            bound = false;
        }
        if (settingBound) {
            try { ctx.unbindService(settingConn); } catch (Exception ignored) {}
            settingBound = false;
        }
        if (mcuVolObserver != null) {
            try { ctx.getContentResolver().unregisterContentObserver(mcuVolObserver); } catch (Exception ignored) {}
            mcuVolObserver = null;
        }
        btBinder = null;
        settingBinder = null;
    }

    public void ensureAudioRoute() {
        if (audioManager != null) {
            if (Build.VERSION.SDK_INT >= 26) {
                audioManager.requestAudioFocus(new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener)
                        .build());
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        }
        // Broadcast unmute hint to A2DPManager and switch source to BT Music (if not currently BT)
        ctx.sendBroadcast(new Intent("com.bt.ACTION_A2DP_UNMUTE"));
        setBtMusicMute(false);
    }

    private void bindService() {
        Intent svc = new Intent("com.bt.ACTION_START_SERVICE");
        svc.setComponent(new ComponentName("com.bt.bc03", "com.bt.bc03.BTService"));
        try { ctx.startService(svc); } catch (Exception ignored) {}
        try {
            bound = ctx.bindService(svc, conn, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            listener.onStatusMessage("BTService bind error: " + e.getMessage());
        }

        Intent setSvc = new Intent("com.nwd.setting.service.ACTION_SETTING_SERVICE");
        setSvc.setComponent(new ComponentName("com.nwd.setting.service", "com.nwd.setting.service.SettingService"));
        try { ctx.startService(setSvc); } catch (Exception ignored) {}
        try {
            settingBound = ctx.bindService(setSvc, settingConn, Context.BIND_AUTO_CREATE);
        } catch (Exception ignored) {}
    }

    private void registerReceivers() {
        if (receiverRegistered) return;
        IntentFilter f = new IntentFilter();
        f.addAction("com.bt.ACTION_AVRCP_MUSIC_ID3");
        f.addAction("com.bt.ACTION_BT_MUSIC_PLAY");
        f.addAction("com.bt.ACTION_BT_MUSIC_PAUSE");
        f.addAction("com.bt.ACTION_A2DP_ESTABLISHED");
        f.addAction("com.bt.ACTION_A2DP_RELEASE");
        f.addAction("com.bt.ACTION_AVRCP_ESTABLISHED");
        f.addAction("com.bt.ACTION_AVRCP_RELEASE");
        f.addAction("com.bt.ACTION_BT_CONNECTION_CHANGE");
        f.addAction("com.bt.ACTION_A2DP_VOLUME_STATE_CHANGE");
        f.addAction("com.bt.ACTION_BT_SPEAKER_VOLUME_CHANGE");
        f.addAction("com.nwd.action.ACTION_VOLUME_STATE_CHANGE");
        f.addAction("com.nwd.action.ACTION_MCU_STATE_CHANGE");
        f.addAction("com.bt.ACTION_GET_PAIR_DEVICE_RECORD");
        ctx.registerReceiver(receiver, f);
        receiverRegistered = true;

        mcuVolObserver = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                refreshMcuVolume();
                notifyState();
            }
        };
        try {
            ctx.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("mcu_system_volume"), false, mcuVolObserver);
        } catch (Exception ignored) {}
    }

    public void refreshState() {
        refreshMcuVolume();
        if (btBinder == null || !btBinder.isBinderAlive()) {
            notifyState();
            return;
        }
        a2dpConnected = transactBool(TX_IS_CONNECT_A2DP, a2dpConnected);
        avrcpConnected = transactBool(TX_IS_CONNECT_AVRCP, avrcpConnected);
        isPlaying = transactBool(TX_IS_BT_MUSIC_PLAYING, isPlaying);
        btMuted = transactBool(TX_IS_BT_MUSIC_MUTE, btMuted);

        DeviceInfo dev = readConnectDevice();
        if (dev != null) {
            deviceName = (dev.name != null && !dev.name.isEmpty()) ? dev.name : dev.address;
            deviceAddr = dev.address != null ? dev.address : "";
            a2dpConnected = true;
        } else if (!a2dpConnected) {
            deviceName = "No Device";
            deviceAddr = "";
        }
        notifyState();
    }

    public void togglePlayPause() {
        ensureAudioRoute();
        int cmd = isPlaying ? CMD_PAUSE : CMD_PLAY;
        boolean ok = playControl(cmd);
        if (!isPlaying && !ok) {
            playControl(CMD_FORCE_PLAY);
        }
        if (btBinder == null) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        }
        isPlaying = !isPlaying;
        notifyState();
        handler.postDelayed(this::refreshState, 450);
    }

    public void nextTrack() {
        ensureAudioRoute();
        if (!playControl(CMD_NEXT) && btBinder == null) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        }
        handler.postDelayed(this::queryId3, 350);
    }

    public void prevTrack() {
        ensureAudioRoute();
        if (!playControl(CMD_PREVIOUS) && btBinder == null) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        }
        handler.postDelayed(this::queryId3, 350);
    }

    public void queryId3() {
        transactVoid(TX_QUERY_A2DP_ID3_INFO);
    }

    public void setBtMusicMute(boolean mute) {
        if (btBinder == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(mute ? 1 : 0);
            btBinder.transact(TX_SET_BT_MUSIC_MUTE, data, reply, 0);
            reply.readException();
            btMuted = mute;
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public void adjustVolume(int delta) {
        refreshMcuVolume();
        setVolume(speakerVol + delta);
    }

    public void setVolume(int targetVol) {
        int clamped = Math.max(0, Math.min(maxSpeakerVol, targetVol));
        speakerVol = clamped;
        Intent req = new Intent("com.nwd.action.ACTION_REQUEST_SET_SYSTEM_VOLUME");
        req.putExtra("extra_volume", clamped);
        req.putExtra("extra_volume_type", 1);
        ctx.sendBroadcast(req);
        // Fallback for stock ROMs where ACTION_REQUEST_SET_SYSTEM_VOLUME checks shell/root permission
        handler.postDelayed(() -> {
            try {
                int actual = Settings.System.getInt(ctx.getContentResolver(), "mcu_system_volume", clamped);
                if (actual != clamped) {
                    new Thread(() -> {
                        try {
                            Process p = Runtime.getRuntime().exec(new String[]{
                                    "su", "-c",
                                    "am broadcast -a com.nwd.action.ACTION_REQUEST_SET_SYSTEM_VOLUME --ei extra_volume " + clamped
                            });
                            p.waitFor();
                        } catch (Exception ignored) {}
                    }).start();
                }
            } catch (Exception ignored) {
                // Non-NWD generic Android fallback
                if (audioManager != null) {
                    int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int mapped = Math.max(0, Math.min(max, Math.round((clamped / (float) Math.max(1, maxSpeakerVol)) * max)));
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, mapped, 0);
                }
            }
        }, 120);
        setBtMusicMute(false);
        notifyState();
    }

    private void refreshMcuVolume() {
        try {
            int max = Settings.System.getInt(ctx.getContentResolver(), "mcu_max_volume", 40);
            if (max > 0 && max <= 100) maxSpeakerVol = max;
        } catch (Exception ignored) {}
        int cur = -1;
        if (settingBinder != null && settingBinder.isBinderAlive()) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(SETTING_DESCRIPTOR);
                data.writeInt(AUDIO_PARA_SYSTEM_VOLUME);
                settingBinder.transact(TX_SETTING_GET_AUDIO_PARAM, data, reply, 0);
                reply.readException();
                cur = reply.readInt();
            } catch (Exception ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        if (cur < 0) {
            try {
                cur = Settings.System.getInt(ctx.getContentResolver(), "mcu_system_volume", speakerVol);
            } catch (Exception ignored) {}
        }
        if (cur >= 0 && cur <= maxSpeakerVol) {
            speakerVol = cur;
        }
    }

    public void requestPairedList() {
        pairedDevices.clear();
        transactBool(TX_GET_PAIR_RECORD, false);
    }

    public void connectA2dp(String address) {
        if (btBinder == null || address == null || address.isEmpty()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(address);
            btBinder.transact(TX_CONNECT_A2DP, data, reply, 0);
            reply.readException();
            listener.onStatusMessage("Connecting A2DP to " + address + "...");
        } catch (Exception e) {
            listener.onStatusMessage("Connect failed: " + e.getMessage());
        } finally {
            data.recycle();
            reply.recycle();
        }
        handler.postDelayed(this::refreshState, 1200);
    }

    /**
     * Kills duplicate/stuck com.bt.bc03 PlayerService goc_data socket owner cleanly via root
     * and restarts BTService so A2DP PCM streaming resumes cleanly through speakers.
     */
    public void fixBtAudioDaemon() {
        listener.onStatusMessage("Resetting BT A2DP audio pipeline...");
        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{
                        "su", "-c", "pkill -9 -f com.bt.bc03; sleep 0.4; am start-service -n com.bt.bc03/.BTService"
                });
                p.waitFor();
            } catch (Exception e) {
                handler.post(() -> listener.onStatusMessage("Reset error: " + e.getMessage()));
            }
            handler.postDelayed(() -> {
                bindService();
                ensureAudioRoute();
                playControl(CMD_FORCE_PLAY);
                listener.onStatusMessage("BT Audio daemon restarted");
            }, 900);
        }).start();
    }

    public void broadcastNowPlaying(String artworkPath, byte[] thumbBytes, int accentColor) {
        Intent i = new Intent(ACTION_NOW_PLAYING);
        i.putExtra("title", currentTitle);
        i.putExtra("artist", currentArtist);
        i.putExtra("playing", isPlaying);
        i.putExtra("device", deviceName);
        i.putExtra("artwork_path", artworkPath != null ? artworkPath : "");
        if (thumbBytes != null && thumbBytes.length > 0) {
            i.putExtra("artwork_bytes", thumbBytes);
        }
        i.putExtra("accent_color", accentColor);
        ctx.sendBroadcast(i);
    }

    private boolean playControl(int cmd) {
        if (btBinder == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(cmd);
            btBinder.transact(TX_PLAY_CONTROL, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private DeviceInfo readConnectDevice() {
        if (btBinder == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            btBinder.transact(TX_GET_CONNECT_DEVICE, data, reply, 0);
            reply.readException();
            if (reply.readInt() == 0) return null;
            DeviceInfo d = new DeviceInfo();
            d.address = reply.readString();
            d.name = reply.readString();
            d.deviceClass = reply.readInt();
            d.service = reply.readInt();
            d.isPair = reply.readInt() != 0;
            d.pairRecordIndex = reply.readInt();
            d.obdPassword = reply.readString();
            d.isSinkDevice = reply.readInt() != 0;
            return d;
        } catch (Exception e) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private boolean transactBool(int code, boolean fallback) {
        if (btBinder == null) return fallback;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            btBinder.transact(code, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception e) {
            return fallback;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private int transactInt(int code, int fallback) {
        if (btBinder == null) return fallback;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            btBinder.transact(code, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Exception e) {
            return fallback;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void transactVoid(int code) {
        if (btBinder == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            btBinder.transact(code, data, reply, 0);
            reply.readException();
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void dispatchMediaKey(int keyCode) {
        if (audioManager == null) return;
        long now = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
    }

    private void addOrUpdatePaired(String name, String addr) {
        for (DeviceInfo d : pairedDevices) {
            if (addr.equalsIgnoreCase(d.address)) {
                d.name = name;
                return;
            }
        }
        DeviceInfo d = new DeviceInfo();
        d.name = name;
        d.address = addr;
        pairedDevices.add(d);
    }

    private void notifyState() {
        listener.onStateChanged(isPlaying, a2dpConnected, avrcpConnected, btMuted,
                deviceName, deviceAddr, speakerVol, maxSpeakerVol);
    }
}
