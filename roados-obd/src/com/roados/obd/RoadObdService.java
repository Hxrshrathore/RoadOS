package com.roados.obd;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.IBinder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 24x7 Foreground OBD-II telemetry, automatic trip recorder, 35L fuel tracker,
 * service reminder, freeze-frame scanner, and launcher bridge for WagonR K10B.
 */
public class RoadObdService extends Service {
    public static final String ACTION_TELEMETRY = "com.roados.obd.ACTION_TELEMETRY";
    public static final int TCP_PORT = 35000;
    private static final String CHANNEL_ID = "roados_obd_channel";
    private static final String PREFS = "roados_obd_prefs";

    private static final String[] SLOW_PIDS = {
            "0105", "0142", "010F", "0106", "0107", "010E", "0101",
            "0103", "0114", "0115", "0133", "011F", "0143", "0145",
            "012E", "0121", "0130", "0131", "ATRV"
    };

    private static final String[] FREEZE_FRAME_PIDS = {
            "020200", "020400", "020500", "020600", "020700",
            "020B00", "020C00", "020D00", "020E00", "020F00", "021100"
    };

    public interface Observer {
        void onSnapshot(ObdSnapshot snapshot);
        void onTerminalLine(String line);
    }

    public class LocalBinder extends Binder {
        public RoadObdService getService() {
            return RoadObdService.this;
        }
    }

    private final IBinder localBinder = new LocalBinder();
    private final GocSppTransport transport = new GocSppTransport();
    private final WagonRK10bEngine engine = new WagonRK10bEngine();
    private final ObdSnapshot live = new ObdSnapshot();
    private final List<Socket> tcpClients = new CopyOnWriteArrayList<>();
    private final StringBuilder terminalLog = new StringBuilder();
    private final ExecutorService cmdPool = Executors.newSingleThreadExecutor();
    private final ExecutorService tcpPool = Executors.newCachedThreadPool();

    private TripStorage tripStorage;
    private volatile Observer observer;
    private volatile boolean serviceRunning = true;
    private volatile long lastTcpCommandMs = 0L;
    private volatile boolean connectEnabled = true;
    private volatile boolean tcpBridgeEnabled = true;
    private volatile ServerSocket tcpServer;
    private Thread workerThread;

    private long activeTripStartMs = 0L;
    private long lastEngineRunningMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        tripStorage = new TripStorage(this);
        startForegroundNotification();
        loadSettings();
        startWorker();
        startTcpServer();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return localBinder;
    }

    @Override
    public void onDestroy() {
        archiveTripIfReady(true);
        saveTrip();
        serviceRunning = false;
        if (workerThread != null) workerThread.interrupt();
        transport.close();
        try {
            if (tcpServer != null) tcpServer.close();
        } catch (Exception ignored) {}
        for (Socket s : tcpClients) {
            try { s.close(); } catch (Exception ignored) {}
        }
        cmdPool.shutdownNow();
        tcpPool.shutdownNow();
        super.onDestroy();
    }

    public void setObserver(Observer obs) {
        this.observer = obs;
        if (obs != null) {
            obs.onSnapshot(live.copy());
            synchronized (terminalLog) {
                if (terminalLog.length() > 0) {
                    obs.onTerminalLine(terminalLog.toString());
                }
            }
        }
    }

    public SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    public void updateSettings(String mac, float vePct, int shiftRpm, int coolantWarnC,
                               boolean tcpEnabled, boolean autoConnect) {
        String cleanMac = mac.replace(":", "").trim().toUpperCase(Locale.US);
        getPrefs().edit()
                .putString("mac", cleanMac)
                .putFloat("ve_pct", vePct)
                .putInt("shift_rpm", shiftRpm)
                .putInt("coolant_warn_c", coolantWarnC)
                .putBoolean("tcp_bridge", tcpEnabled)
                .putBoolean("auto_connect", autoConnect)
                .apply();

        live.adapterMac = cleanMac;
        engine.setVeScalePct(vePct);
        engine.setShiftRpmThreshold(shiftRpm);
        engine.setCoolantWarnC(coolantWarnC);
        tcpBridgeEnabled = tcpEnabled;
        connectEnabled = autoConnect;
        publishSnapshot();
    }

    public void reconnectNow() {
        connectEnabled = true;
        cmdPool.execute(() -> {
            transport.close();
            live.btConnected = false;
            live.ecuOnline = false;
            live.statusText = "Reconnecting...";
            publishSnapshot();
        });
    }

    public void disconnectNow() {
        connectEnabled = false;
        cmdPool.execute(() -> {
            archiveTripIfReady(true);
            transport.close();
            live.btConnected = false;
            live.ecuOnline = false;
            live.statusText = "Disconnected";
            publishSnapshot();
        });
    }

    public void resetTrip() {
        synchronized (live) {
            engine.resetTrip(live);
            activeTripStartMs = 0L;
            live.autoTripActive = false;
        }
        saveTrip();
        publishSnapshot();
    }

    public void saveCurrentTripNow() {
        synchronized (live) {
            archiveTripIfReady(true);
        }
        saveTrip();
        publishSnapshot();
    }

    public void setFuelLevelLiters(float liters) {
        synchronized (live) {
            tripStorage.setFuelLevelLiters(live, liters);
        }
        publishSnapshot();
    }

    public void refillFullTank() {
        synchronized (live) {
            tripStorage.refillFullTank(live);
        }
        publishSnapshot();
    }

    public void addFuelLiters(float liters) {
        synchronized (live) {
            tripStorage.addFuelLiters(live, liters);
        }
        publishSnapshot();
    }

    public void setOdometerKm(float odoKm) {
        synchronized (live) {
            tripStorage.setOdometerKm(live, odoKm, false);
        }
        publishSnapshot();
    }

    public void markServiced(String type) {
        synchronized (live) {
            tripStorage.markServiced(live, type);
        }
        publishSnapshot();
    }

    public String getTripHistoryText() {
        return tripStorage.formatTripHistoryText();
    }

    public void armPerfTimer() {
        synchronized (live) {
            engine.armPerformanceTimer(live);
        }
        publishSnapshot();
    }

    public void runFullEcuAndFrameScan() {
        cmdPool.execute(() -> {
            if (!transport.isConnected()) {
                logTerm("Full ECU scan skipped: OBD not connected");
                return;
            }
            try {
                logTerm("--- Starting Full WagonR ECU + Freeze Frame Scan ---");
                pollSingle("0904", 2000);
                pollSingle("0101", 1500);
                pollSingle("0113", 1200);
                pollSingle("011C", 1200);
                pollSingle("0601", 2500);

                String r03 = transport.transact("03", 2500);
                String r07 = transport.transact("07", 2500);
                synchronized (live) {
                    engine.applyResponse(live, "03", r03);
                    engine.applyResponse(live, "07", r07);
                }

                // Mode 02 Freeze Frame query
                StringBuilder ffSb = new StringBuilder();
                String ffDtc = engine.parseFreezeFrameField("020200", transport.transact("020200", 1500));
                if (ffDtc == null || "NONE".equals(ffDtc)) {
                    synchronized (live) {
                        live.hasFreezeFrame = false;
                        live.ffDtc = "None";
                        live.ffSummary = "No freeze frame captured (0 faults stored)";
                    }
                } else {
                    for (int i = 1; i < FREEZE_FRAME_PIDS.length; i++) {
                        String cmd = FREEZE_FRAME_PIDS[i];
                        String field = engine.parseFreezeFrameField(cmd, transport.transact(cmd, 1500));
                        if (field != null) {
                            if (ffSb.length() > 0) ffSb.append(" | ");
                            ffSb.append(field);
                        }
                    }
                    synchronized (live) {
                        live.hasFreezeFrame = true;
                        live.ffDtc = ffDtc;
                        live.ffSummary = ffSb.length() > 0 ? ffSb.toString() : ("DTC " + ffDtc + " frame empty");
                    }
                }

                // Suzuki K10B Mode 21 block snapshot (7E0 -> restore 7DF)
                transport.transact("ATSH 7E0", 1000);
                String m2125 = sanitize(transport.transact("2125", 1800));
                String m2130 = sanitize(transport.transact("2130", 1800));
                String m21B0 = sanitize(transport.transact("21B0", 1800));
                transport.transact("ATSH 7DF", 1000);

                synchronized (live) {
                    live.suzukiRawSummary = "2125[" + shortHex(m2125) + "] 2130[" + shortHex(m2130) + "] 21B0[" + shortHex(m21B0) + "]";
                    engine.updateDerived(live, System.currentTimeMillis());
                }
                logTerm("Scan Done: Cal=" + live.calId + " | FF=" + live.ffDtc + " | Health=" + live.mechanicScore + "%");
                publishSnapshot();
            } catch (Exception e) {
                try { transport.transact("ATSH 7DF", 800); } catch (Exception ignored) {}
                logTerm("Full scan error: " + e.getMessage());
            }
        });
    }

    public void readDtcs() {
        runFullEcuAndFrameScan();
    }

    public void clearDtcs() {
        cmdPool.execute(() -> {
            if (!transport.isConnected()) {
                logTerm("Clear DTC skipped: OBD not connected");
                return;
            }
            try {
                String r04 = transport.transact("04", 3000);
                logTerm("TX 04 (CLEAR DTC + FREEZE FRAME) -> " + sanitize(r04));
                synchronized (live) {
                    live.storedDtcs = new ArrayList<>();
                    live.pendingDtcs = new ArrayList<>();
                    live.dtcCount = 0;
                    live.milOn = false;
                    live.hasFreezeFrame = false;
                    live.ffDtc = "None";
                    live.ffSummary = "Cleared";
                }
                runFullEcuAndFrameScan();
            } catch (Exception e) {
                logTerm("Clear DTC error: " + e.getMessage());
            }
        });
    }

    public void sendRawCommand(final String rawCmd) {
        cmdPool.execute(() -> {
            if (!transport.isConnected()) {
                logTerm("Not connected. Connect to OBDII first.");
                return;
            }
            try {
                String resp = transport.transact(rawCmd.trim(), 3000);
                logTerm("> " + rawCmd.trim() + "\n" + sanitize(resp));
            } catch (Exception e) {
                logTerm("> " + rawCmd.trim() + "\nERROR: " + e.getMessage());
            }
        });
    }

    private void loadSettings() {
        SharedPreferences p = getPrefs();
        String mac = p.getString("mac", GocSppTransport.detectObdMac());
        float ve = p.getFloat("ve_pct", 84.0f);
        int shiftRpm = p.getInt("shift_rpm", 5800);
        int warnC = p.getInt("coolant_warn_c", 102);
        tcpBridgeEnabled = p.getBoolean("tcp_bridge", true);
        connectEnabled = p.getBoolean("auto_connect", true);

        live.adapterMac = mac;
        live.tripDistanceKm = p.getFloat("trip_km", 0f);
        live.tripFuelUsedL = p.getFloat("trip_fuel_l", 0f);
        live.tripDriveSec = p.getLong("trip_sec", 0L);
        live.tripIdleSec = p.getLong("trip_idle_sec", 0L);
        live.maxSpeedKmh = p.getInt("max_speed", 0);
        live.maxRpm = p.getInt("max_rpm", 0);
        if (live.tripFuelUsedL > 0.005f && live.tripDistanceKm > 0.02f) {
            live.tripAvgKmPerL = Math.min(99.9f, live.tripDistanceKm / live.tripFuelUsedL);
        }
        tripStorage.loadVehicleState(live);

        engine.setVeScalePct(ve);
        engine.setShiftRpmThreshold(shiftRpm);
        engine.setCoolantWarnC(warnC);
    }

    private void saveTrip() {
        getPrefs().edit()
                .putFloat("trip_km", live.tripDistanceKm)
                .putFloat("trip_fuel_l", live.tripFuelUsedL)
                .putLong("trip_sec", live.tripDriveSec)
                .putLong("trip_idle_sec", live.tripIdleSec)
                .putInt("max_speed", live.maxSpeedKmh)
                .putInt("max_rpm", live.maxRpm)
                .apply();
        tripStorage.saveVehicleState(live);
    }

    private void updateAutoTripLifecycle(long now) {
        if (live.ecuOnline && (live.rpm >= 350 || live.speedKmh >= 2)) {
            if (activeTripStartMs == 0L) {
                activeTripStartMs = now;
            }
            lastEngineRunningMs = now;
            live.autoTripActive = true;
        } else if (live.autoTripActive && lastEngineRunningMs > 0L && (now - lastEngineRunningMs) >= 30000L) {
            archiveTripIfReady(false);
        }
    }

    private void archiveTripIfReady(boolean force) {
        if (!live.autoTripActive && !force) return;
        if (live.tripDistanceKm >= 0.02f || live.tripDriveSec >= 15L || live.tripIdleSec >= 30L) {
            TripStorage.TripRecord rec = new TripStorage.TripRecord();
            rec.startMs = activeTripStartMs > 0 ? activeTripStartMs : (System.currentTimeMillis() - (live.tripDriveSec * 1000L));
            rec.endMs = System.currentTimeMillis();
            rec.distanceKm = live.tripDistanceKm;
            rec.fuelUsedL = live.tripFuelUsedL;
            rec.avgKml = live.tripAvgKmPerL;
            rec.driveSec = live.tripDriveSec;
            rec.idleSec = live.tripIdleSec;
            rec.maxSpeed = live.maxSpeedKmh;
            rec.maxRpm = live.maxRpm;
            rec.maxCoolantC = live.tripMaxCoolantC;
            rec.minVolt = live.tripMinVolt < 50f ? live.tripMinVolt : live.voltageV;
            tripStorage.appendTrip(rec);
            live.tripCount = tripStorage.loadTrips().size();
            logTerm(String.format(Locale.US, "Auto-saved trip: %.2f km, %.1f km/L, %.2f L",
                    rec.distanceKm, rec.avgKml, rec.fuelUsedL));
        }
        engine.resetTrip(live);
        activeTripStartMs = 0L;
        lastEngineRunningMs = 0L;
        live.autoTripActive = false;
    }

    private void startWorker() {
        workerThread = new Thread(() -> {
            int slowIdx = 0;
            int backoffMs = 1500;
            long lastTripSaveMs = 0L;
            int loopCount = 0;
            long hzWindowStart = System.currentTimeMillis();

            while (serviceRunning) {
                if (!connectEnabled) {
                    sleepQuiet(400);
                    continue;
                }

                if (!transport.isConnected()) {
                    try {
                        live.statusText = "Connecting to " + live.adapterMac + "...";
                        publishSnapshot();
                        transport.connect(live.adapterMac);
                        live.btConnected = true;
                        live.statusText = "Initializing ELM327...";
                        publishSnapshot();
                        logTerm("Connected to goc_spp (" + live.adapterMac + ")");
                        initElm327();
                        backoffMs = 1500;
                    } catch (Exception e) {
                        transport.close();
                        live.btConnected = false;
                        live.ecuOnline = false;
                        live.statusText = "Waiting for OBDII (" + e.getMessage() + ")";
                        updateAutoTripLifecycle(System.currentTimeMillis());
                        publishSnapshot();
                        logTerm("Connect retry in " + backoffMs + "ms: " + e.getMessage());
                        sleepQuiet(backoffMs);
                        backoffMs = Math.min(10000, backoffMs + 1500);
                        continue;
                    }
                }

                if (System.currentTimeMillis() - lastTcpCommandMs < 3500L) {
                    sleepQuiet(200);
                    continue;
                }

                try {
                    boolean gotAny = false;
                    gotAny |= pollSingle("010C", 700); // RPM
                    gotAny |= pollSingle("010D", 700); // Speed
                    gotAny |= pollSingle("0111", 700); // Throttle
                    gotAny |= pollSingle("0104", 700); // Engine load
                    gotAny |= pollSingle("010B", 700); // MAP

                    String slowPid = SLOW_PIDS[slowIdx % SLOW_PIDS.length];
                    slowIdx++;
                    gotAny |= pollSingle(slowPid, 900);

                    long now = System.currentTimeMillis();
                    synchronized (live) {
                        live.ecuOnline = gotAny;
                        live.statusText = gotAny ? "ECU Online" : "Adapter OK (Ignition Off?)";
                        engine.updateDerived(live, now);
                        if (engine.lastDeltaKm > 0f || engine.lastDeltaFuelL > 0f) {
                            live.odometerKm += engine.lastDeltaKm;
                            if (live.fuelCalibrated) {
                                live.fuelRemainingL = Math.max(0f, live.fuelRemainingL - engine.lastDeltaFuelL);
                            }
                            tripStorage.recomputeServiceAndTank(live);
                        }
                        updateAutoTripLifecycle(now);
                    }

                    loopCount++;
                    if (now - hzWindowStart >= 1000) {
                        live.pollHzX10 = Math.round((loopCount * 10000.0) / (now - hzWindowStart));
                        loopCount = 0;
                        hzWindowStart = now;
                    }

                    if (now - lastTripSaveMs > 10000) {
                        saveTrip();
                        lastTripSaveMs = now;
                    }

                    publishSnapshot();
                    sleepQuiet(25);
                } catch (IOException io) {
                    logTerm("SPP link lost: " + io.getMessage());
                    transport.close();
                    live.btConnected = false;
                    live.ecuOnline = false;
                    live.statusText = "Link lost, reconnecting...";
                    synchronized (live) {
                        updateAutoTripLifecycle(System.currentTimeMillis());
                    }
                    publishSnapshot();
                    sleepQuiet(1000);
                }
            }
        }, "RoadObdWorker");
        workerThread.start();
    }

    private void initElm327() throws IOException {
        String[] cmds = {"ATD", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1"};
        for (String c : cmds) {
            transport.transact(c, 1500);
        }
        String ati = transport.transact("ATI", 1500).replace(">", "").trim();
        live.adapterVersion = ati.isEmpty() ? "ELM327" : ati.replace("\r", " ").replace("\n", " ").trim();
        transport.transact("ATSP6", 1500);
        String probe = transport.transact("0100", 2500);
        if (probe.contains("NO DATA") || probe.contains("ERROR") || probe.contains("UNABLE")) {
            transport.transact("ATSP0", 1500);
            probe = transport.transact("0100", 3500);
        }
        String dp = transport.transact("ATDP", 1500).replace(">", "").trim();
        live.protocolText = dp.isEmpty() ? "CAN 11/500" : dp;
        live.ecuOnline = probe.contains("4100");
        logTerm("ELM Init: " + live.adapterVersion + " | " + live.protocolText + " | ECU=" + live.ecuOnline);

        if (live.ecuOnline) {
            pollSingle("0904", 2000);
            pollSingle("0113", 1200);
            pollSingle("011C", 1200);
            pollSingle("0105", 1200);
            pollSingle("010F", 1200);
            pollSingle("0133", 1200);
            pollSingle("010B", 1200);
            pollSingle("0142", 1200);
            pollSingle("0101", 1200);
            pollSingle("0601", 2000);
            pollSingle("03", 2000);
            pollSingle("07", 2000);
            String ffDtc = engine.parseFreezeFrameField("020200", transport.transact("020200", 1500));
            if (ffDtc != null && !"NONE".equals(ffDtc)) {
                live.hasFreezeFrame = true;
                live.ffDtc = ffDtc;
            }
        }
    }

    private boolean pollSingle(String cmd, int timeoutMs) throws IOException {
        String reply = transport.transact(cmd, timeoutMs);
        synchronized (live) {
            return engine.applyResponse(live, cmd, reply);
        }
    }

    private void publishSnapshot() {
        ObdSnapshot snap = live.copy();
        TelemetryProvider.publish(snap);
        Observer obs = observer;
        if (obs != null) {
            obs.onSnapshot(snap);
        }
        Intent bcast = new Intent(ACTION_TELEMETRY);
        bcast.putExtras(snap.toBundle());
        sendBroadcast(bcast);
    }

    private void startTcpServer() {
        tcpPool.execute(() -> {
            try {
                tcpServer = new ServerSocket(TCP_PORT, 4, InetAddress.getByName("127.0.0.1"));
                logTerm("TCP ELM327 bridge listening on 127.0.0.1:" + TCP_PORT);
                while (serviceRunning) {
                    Socket client = tcpServer.accept();
                    if (!tcpBridgeEnabled) {
                        client.close();
                        continue;
                    }
                    tcpClients.add(client);
                    live.tcpClients = tcpClients.size();
                    logTerm("TCP client attached (active=" + live.tcpClients + ")");
                    handleTcpClient(client);
                }
            } catch (IOException e) {
                if (serviceRunning) {
                    logTerm("TCP bridge stopped: " + e.getMessage());
                }
            }
        });
    }

    private void handleTcpClient(Socket client) {
        tcpPool.execute(() -> {
            byte[] buf = new byte[512];
            StringBuilder lineBuf = new StringBuilder();
            try (InputStream is = client.getInputStream();
                 OutputStream os = client.getOutputStream()) {
                int n;
                while (serviceRunning && (n = is.read(buf)) != -1) {
                    String chunk = new String(buf, 0, n, StandardCharsets.US_ASCII);
                    lineBuf.append(chunk);
                    int crIdx;
                    while ((crIdx = indexOfCmdEnd(lineBuf)) >= 0) {
                        String cmd = lineBuf.substring(0, crIdx).trim();
                        lineBuf.delete(0, crIdx + 1);
                        if (cmd.isEmpty()) continue;
                        lastTcpCommandMs = System.currentTimeMillis();
                        if (transport.isConnected()) {
                            String resp = transport.transact(cmd, 2500);
                            os.write(resp.getBytes(StandardCharsets.US_ASCII));
                            os.flush();
                        } else {
                            os.write("NO DATA\r\n>".getBytes(StandardCharsets.US_ASCII));
                            os.flush();
                        }
                    }
                }
            } catch (IOException ignored) {
            } finally {
                tcpClients.remove(client);
                try { client.close(); } catch (Exception ignored) {}
                live.tcpClients = tcpClients.size();
                logTerm("TCP client detached; active=" + live.tcpClients);
            }
        });
    }

    private static int indexOfCmdEnd(StringBuilder sb) {
        for (int i = 0; i < sb.length(); i++) {
            char c = sb.charAt(i);
            if (c == '\r' || c == '\n') return i;
        }
        return -1;
    }

    private void logTerm(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = "[" + ts + "] " + msg + "\n";
        android.util.Log.d("RoadOS_WagonR", msg);
        synchronized (terminalLog) {
            if (terminalLog.length() > 20000) terminalLog.delete(0, 8000);
            terminalLog.append(line);
        }
        Observer obs = observer;
        if (obs != null) {
            obs.onTerminalLine(line);
        }
    }

    private static String shortHex(String s) {
        if (s == null) return "";
        return s.length() > 26 ? s.substring(0, 26) + "..." : s;
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        return s.replace("\r", " ").replace("\n", " ").trim();
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private void startForegroundNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "RoadOS WagonR OBD", NotificationManager.IMPORTANCE_LOW);
        if (nm != null) nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("RoadOS OBD — 24x7 Mechanic")
                .setContentText("OBDII live telemetry, trip log & launcher bridge active")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .build();
        startForeground(201, n);
    }
}
