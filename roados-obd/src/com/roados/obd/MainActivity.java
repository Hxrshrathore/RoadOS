package com.roados.obd;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.IBinder;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * 1280x502 Apple-inspired minimal animated WagonR K10B OBD Cockpit,
 * 35L Fuel Quantity & Consumption Computer, Auto Trip Recorder,
 * Service Reminder, Frame Data Dump, and 24x7 Mechanic UI.
 */
public class MainActivity extends Activity implements RoadObdService.Observer {
    private static final PathInterpolator APPLE_EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private Button tabCockpit, tabFuel, tabDiag, tabSetup;
    private View panelCockpit, panelFuel, panelDiag, panelSetup, activePanel;
    private View cardRpm, cardCenter, cardLoad, viewStatusDot;

    private TextView tvTopStatus;
    private ArcGaugeView gaugeRpm, gaugeLoad, gaugeSpeed;
    private SegmentedBarView barThrottleHash, barFuelPills, ringCoolant, ringVolt;
    private LiveTelemetryChartView chartLive;
    private int clusterPaletteIdx = 0;
    private static final int[] ULTRA_PALETTES = new int[]{
            Color.parseColor("#2D6BFF"), // CarPlay Cobalt Blue
            Color.parseColor("#FFB800"), // Apple Watch Ultra Amber
            Color.parseColor("#30D158"), // Eco Emerald
            Color.parseColor("#E53935"), // Sport Crimson
            Color.parseColor("#2AC9C9")  // Adaptive Cyan
    };
    private TextView tvRpmSub, tvLoadSub, tvAlertsBanner, tvSpeedBig, tvGearBig, tvGearHint;
    private TextView tvCockpitCoolant, tvCockpitVolt, tvCockpitKml, tvCockpitThrottle;

    private TextView tvFuelBig, tvTankSummary, tvFuelMetrics, tvTripMetrics, tvTripHistory;
    private TextView tvServiceSummary, tvPerfState, tvPerfTimes;
    private ProgressBar pbFuelTank;

    private TextView tvMechanicScore, tvMechanicReport, tvDiagSensors, tvDtcList;

    private EditText etSetupOdo, etSetupMac, etSetupVe, etSetupShift, etSetupWarnC, etRawCmd;
    private CheckBox cbAutoConnect, cbTcpBridge;
    private TextView tvTermLog;
    private ScrollView scrollTerm;

    private RoadObdService obdService;
    private boolean bound = false;

    private int displayedSpeed = 0;
    private int targetSpeed = 0;
    private ValueAnimator speedAnimator;
    private ObjectAnimator dotPulseAnimator;
    private String lastGear = "N";
    private int currentShiftRpm = 5800;
    private int lastTripCountRendered = -1;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            obdService = ((RoadObdService.LocalBinder) service).getService();
            bound = true;
            loadSetupFields();
            obdService.setObserver(MainActivity.this);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            obdService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        gaugeRpm.configure("ENGINE RPM", "rpm", 0f, 7000f, 5800f, ULTRA_PALETTES[0]);
        gaugeRpm.setDialStyle(ArcGaugeView.STYLE_TICK_RING, false);
        gaugeSpeed.configure("SPEED", "km/h", 0f, 160f, 130f, ULTRA_PALETTES[1]);
        gaugeSpeed.setDialStyle(ArcGaugeView.STYLE_SECTOR_NEEDLE, true);
        gaugeLoad.configure("ENGINE LOAD", "%", 0f, 100f, 88f, Color.parseColor("#30D158"));
        gaugeLoad.setDialStyle(ArcGaugeView.STYLE_SECTOR_NEEDLE, true);

        barThrottleHash.configure(SegmentedBarView.MODE_HASH_BARS, Color.parseColor("#FF6B2B"), Color.parseColor("#FFB800"));
        barFuelPills.configure(SegmentedBarView.MODE_PILL_SEGMENTS, Color.parseColor("#64A8D8"), Color.parseColor("#30D158"));
        ringCoolant.configure(SegmentedBarView.MODE_MICRO_RING, Color.parseColor("#E5E5EA"), Color.parseColor("#FF9F0A"));
        ringVolt.configure(SegmentedBarView.MODE_MICRO_RING, Color.parseColor("#30D158"), Color.parseColor("#64D2FF"));

        gaugeSpeed.setOnClickListener(v -> cycleUltraTheme());
        gaugeRpm.setOnClickListener(v -> cycleUltraTheme());

        activePanel = panelCockpit;
        setupTabs();
        setupActions();
        playEntranceAnimations();
        startStatusPulse();

        Intent svc = new Intent(this, RoadObdService.class);
        startForegroundService(svc);
        bindService(svc, conn, BIND_AUTO_CREATE);
    }

    @Override
    protected void onDestroy() {
        if (speedAnimator != null) speedAnimator.cancel();
        if (dotPulseAnimator != null) dotPulseAnimator.cancel();
        if (obdService != null) obdService.setObserver(null);
        if (bound) {
            unbindService(conn);
            bound = false;
        }
        super.onDestroy();
    }

    private void bindViews() {
        tabCockpit = findViewById(R.id.tabCockpit);
        tabFuel = findViewById(R.id.tabFuel);
        tabDiag = findViewById(R.id.tabDiag);
        tabSetup = findViewById(R.id.tabSetup);

        panelCockpit = findViewById(R.id.panelCockpit);
        panelFuel = findViewById(R.id.panelFuel);
        panelDiag = findViewById(R.id.panelDiag);
        panelSetup = findViewById(R.id.panelSetup);

        cardRpm = findViewById(R.id.cardRpm);
        cardCenter = findViewById(R.id.cardCenter);
        cardLoad = findViewById(R.id.cardLoad);
        viewStatusDot = findViewById(R.id.viewStatusDot);

        tvTopStatus = findViewById(R.id.tvTopStatus);
        gaugeRpm = findViewById(R.id.gaugeRpm);
        gaugeSpeed = findViewById(R.id.gaugeSpeed);
        gaugeLoad = findViewById(R.id.gaugeLoad);
        barThrottleHash = findViewById(R.id.barThrottleHash);
        barFuelPills = findViewById(R.id.barFuelPills);
        ringCoolant = findViewById(R.id.ringCoolant);
        ringVolt = findViewById(R.id.ringVolt);
        chartLive = findViewById(R.id.chartLive);
        tvRpmSub = findViewById(R.id.tvRpmSub);
        tvLoadSub = findViewById(R.id.tvLoadSub);
        tvAlertsBanner = findViewById(R.id.tvAlertsBanner);
        tvSpeedBig = findViewById(R.id.tvSpeedBig);
        tvGearBig = findViewById(R.id.tvGearBig);
        tvGearHint = findViewById(R.id.tvGearHint);
        tvCockpitCoolant = findViewById(R.id.tvCockpitCoolant);
        tvCockpitVolt = findViewById(R.id.tvCockpitVolt);
        tvCockpitKml = findViewById(R.id.tvCockpitKml);
        tvCockpitThrottle = findViewById(R.id.tvCockpitThrottle);

        tvFuelBig = findViewById(R.id.tvFuelBig);
        tvTankSummary = findViewById(R.id.tvTankSummary);
        pbFuelTank = findViewById(R.id.pbFuelTank);
        tvFuelMetrics = findViewById(R.id.tvFuelMetrics);
        tvTripMetrics = findViewById(R.id.tvTripMetrics);
        tvTripHistory = findViewById(R.id.tvTripHistory);
        tvServiceSummary = findViewById(R.id.tvServiceSummary);
        tvPerfState = findViewById(R.id.tvPerfState);
        tvPerfTimes = findViewById(R.id.tvPerfTimes);

        tvMechanicScore = findViewById(R.id.tvMechanicScore);
        tvMechanicReport = findViewById(R.id.tvMechanicReport);
        tvDiagSensors = findViewById(R.id.tvDiagSensors);
        tvDtcList = findViewById(R.id.tvDtcList);

        etSetupOdo = findViewById(R.id.etSetupOdo);
        etSetupMac = findViewById(R.id.etSetupMac);
        etSetupVe = findViewById(R.id.etSetupVe);
        etSetupShift = findViewById(R.id.etSetupShift);
        etSetupWarnC = findViewById(R.id.etSetupWarnC);
        etRawCmd = findViewById(R.id.etRawCmd);
        cbAutoConnect = findViewById(R.id.cbAutoConnect);
        cbTcpBridge = findViewById(R.id.cbTcpBridge);
        tvTermLog = findViewById(R.id.tvTermLog);
        scrollTerm = findViewById(R.id.scrollTerm);
    }

    private void playEntranceAnimations() {
        View[] cards = {cardRpm, cardCenter, cardLoad};
        for (int i = 0; i < cards.length; i++) {
            View c = cards[i];
            c.setAlpha(0f);
            c.setTranslationY(28f);
            c.setScaleX(0.97f);
            c.setScaleY(0.97f);
            c.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(i * 70L)
                    .setDuration(460L)
                    .setInterpolator(APPLE_EASE_OUT)
                    .start();
        }
    }

    private void startStatusPulse() {
        dotPulseAnimator = ObjectAnimator.ofFloat(viewStatusDot, View.ALPHA, 1f, 0.3f, 1f);
        dotPulseAnimator.setDuration(1400L);
        dotPulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        dotPulseAnimator.start();
    }

    private void setupTabs() {
        Button[] tabs = {tabCockpit, tabFuel, tabDiag, tabSetup};
        View[] panels = {panelCockpit, panelFuel, panelDiag, panelSetup};

        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            tabs[i].setOnClickListener(v -> {
                animateTap(v);
                switchTab(idx, tabs, panels);
            });
        }
    }

    private void switchTab(int targetIdx, Button[] tabs, View[] panels) {
        View next = panels[targetIdx];
        if (next == activePanel) return;

        int oldIdx = 0;
        for (int i = 0; i < panels.length; i++) {
            if (panels[i] == activePanel) oldIdx = i;
            styleTab(tabs[i], i == targetIdx);
        }

        final float slideFrom = (targetIdx > oldIdx) ? 32f : -32f;
        final View prev = activePanel;
        activePanel = next;

        if (prev != null) {
            prev.animate().cancel();
            prev.setVisibility(View.GONE);
        }

        next.animate().cancel();
        next.setAlpha(0f);
        next.setTranslationX(slideFrom);
        next.setVisibility(View.VISIBLE);
        next.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(280L)
                .setInterpolator(APPLE_EASE_OUT)
                .start();

        if (next == panelFuel && obdService != null) {
            tvTripHistory.setText(obdService.getTripHistoryText());
        }
    }

    private static void styleTab(Button b, boolean active) {
        b.setBackgroundResource(active ? R.drawable.bg_pill_active : R.drawable.bg_pill_idle);
        b.setTextColor(Color.parseColor(active ? "#FFFFFF" : "#8E8E93"));
    }

    private void cycleUltraTheme() {
        clusterPaletteIdx = (clusterPaletteIdx + 1) % ULTRA_PALETTES.length;
        int col = ULTRA_PALETTES[clusterPaletteIdx];
        int sec = ULTRA_PALETTES[(clusterPaletteIdx + 1) % ULTRA_PALETTES.length];
        gaugeRpm.setAccentColor(col);
        gaugeSpeed.setAccentColor(sec);
        chartLive.setPrimaryColor(col);
    }

    private static void animateTap(View v) {
        v.animate().cancel();
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(APPLE_EASE_OUT)
                .start();
    }

    private void setupActions() {
        findViewById(R.id.btnReconnectTop).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.reconnectNow();
        });
        findViewById(R.id.btnSetLowE).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.setFuelLevelLiters(3.0f);
                Toast.makeText(this, "Fuel Tank set to Low Reserve (3.0 L)", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnRefillFull).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.refillFullTank();
                Toast.makeText(this, "Fuel Tank reset to 35.0 L", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnAdd5L).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.addFuelLiters(5.0f);
        });
        findViewById(R.id.btnAdd10L).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.addFuelLiters(10.0f);
        });
        findViewById(R.id.btnSaveTrip).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.saveCurrentTripNow();
                tvTripHistory.setText(obdService.getTripHistoryText());
                Toast.makeText(this, "Trip saved to log", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnResetTrip).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.resetTrip();
        });
        findViewById(R.id.btnArmPerf).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.armPerfTimer();
        });
        findViewById(R.id.btnScanDtc).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.runFullEcuAndFrameScan();
        });
        findViewById(R.id.btnClearDtc).setOnClickListener(v -> {
            animateTap(v);
            if (obdService == null) return;
            new AlertDialog.Builder(this)
                    .setTitle("Clear Trouble Codes?")
                    .setMessage("This sends Mode 04 to clear MIL, stored DTCs & Freeze Frame on the WagonR ECU. Proceed?")
                    .setPositiveButton("Clear", (d, w) -> obdService.clearDtcs())
                    .setNegativeButton("Cancel", null)
                    .show();
        });
        findViewById(R.id.btnSetOdo).setOnClickListener(v -> {
            animateTap(v);
            if (obdService == null) return;
            try {
                float odo = Float.parseFloat(etSetupOdo.getText().toString().trim());
                obdService.setOdometerKm(odo);
                Toast.makeText(this, "Odometer & service reminders updated", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Enter odometer in km", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnDoneOil).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.markServiced("oil");
                Toast.makeText(this, "Oil service reset (+10,000 km)", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnDoneAir).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.markServiced("air");
                Toast.makeText(this, "Air & Plugs service reset (+20,000 km)", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnDoneMajor).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) {
                obdService.markServiced("major");
                Toast.makeText(this, "Major service reset (+40,000 km)", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnSaveSetup).setOnClickListener(v -> {
            animateTap(v);
            if (obdService == null) return;
            try {
                String mac = etSetupMac.getText().toString().trim();
                float ve = Float.parseFloat(etSetupVe.getText().toString().trim());
                int shift = Integer.parseInt(etSetupShift.getText().toString().trim());
                int warn = Integer.parseInt(etSetupWarnC.getText().toString().trim());
                currentShiftRpm = shift;
                gaugeRpm.configure("ENGINE RPM", "rpm", 0f, 7000f, shift, ULTRA_PALETTES[clusterPaletteIdx]);
                obdService.updateSettings(mac, ve, shift, warn, cbTcpBridge.isChecked(), cbAutoConnect.isChecked());
                Toast.makeText(this, "Saved WagonR calibration", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Invalid input: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btnDisconnectObd).setOnClickListener(v -> {
            animateTap(v);
            if (obdService != null) obdService.disconnectNow();
        });
        findViewById(R.id.btnSendRaw).setOnClickListener(v -> {
            animateTap(v);
            if (obdService == null) return;
            String cmd = etRawCmd.getText().toString().trim();
            if (!cmd.isEmpty()) {
                obdService.sendRawCommand(cmd);
            }
        });
    }

    private void loadSetupFields() {
        if (obdService == null) return;
        SharedPreferences p = obdService.getPrefs();
        currentShiftRpm = p.getInt("shift_rpm", 5800);
        gaugeRpm.configure("ENGINE RPM", "rpm", 0f, 7000f, currentShiftRpm, ULTRA_PALETTES[clusterPaletteIdx]);
        etSetupOdo.setText(String.format(Locale.US, "%.0f", p.getFloat("odo_km", 0f)));
        etSetupMac.setText(p.getString("mac", GocSppTransport.detectObdMac()));
        etSetupVe.setText(String.valueOf(p.getFloat("ve_pct", 84.0f)));
        etSetupShift.setText(String.valueOf(currentShiftRpm));
        etSetupWarnC.setText(String.valueOf(p.getInt("coolant_warn_c", 102)));
        cbAutoConnect.setChecked(p.getBoolean("auto_connect", true));
        cbTcpBridge.setChecked(p.getBoolean("tcp_bridge", true));
        tvTripHistory.setText(obdService.getTripHistoryText());
    }

    @Override
    public void onSnapshot(final ObdSnapshot s) {
        runOnUiThread(() -> renderSnapshot(s));
    }

    @Override
    public void onTerminalLine(final String line) {
        runOnUiThread(() -> {
            if (tvTermLog.getText().length() == 0 && line.contains("\n")) {
                tvTermLog.setText(line);
            } else {
                tvTermLog.append(line);
            }
            if (tvTermLog.getText().length() > 18000) {
                CharSequence cur = tvTermLog.getText();
                tvTermLog.setText(cur.subSequence(cur.length() - 9000, cur.length()));
            }
            scrollTerm.post(() -> scrollTerm.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void animateSpeedTo(int nextSpeed) {
        if (nextSpeed == targetSpeed) return;
        targetSpeed = nextSpeed;
        if (speedAnimator != null) speedAnimator.cancel();
        speedAnimator = ValueAnimator.ofInt(displayedSpeed, targetSpeed);
        speedAnimator.setDuration(260L);
        speedAnimator.setInterpolator(APPLE_EASE_OUT);
        speedAnimator.addUpdateListener(anim -> {
            displayedSpeed = (Integer) anim.getAnimatedValue();
            tvSpeedBig.setText(String.valueOf(displayedSpeed));
        });
        speedAnimator.start();
    }

    private void renderGear(ObdSnapshot s) {
        int gearColor;
        if ("N".equals(s.gear) || "-".equals(s.gear)) {
            gearColor = Color.parseColor("#8E8E93");
        } else if (s.rpm >= currentShiftRpm) {
            gearColor = Color.parseColor("#FF453A");
        } else if ("4".equals(s.gear) || "5".equals(s.gear)) {
            gearColor = Color.parseColor("#30D158");
        } else {
            gearColor = Color.parseColor("#0A84FF");
        }
        tvGearBig.setTextColor(gearColor);

        if (!s.gear.equals(lastGear)) {
            lastGear = s.gear;
            tvGearBig.setText(s.gear);
            tvGearBig.animate().cancel();
            tvGearBig.setScaleX(0.72f);
            tvGearBig.setScaleY(0.72f);
            tvGearBig.setAlpha(0.25f);
            tvGearBig.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(260L)
                    .setInterpolator(APPLE_EASE_OUT)
                    .start();
        }

        if (!s.ecuOnline || s.rpm < 300) {
            tvGearHint.setText("IDLE / OFF");
        } else if (s.speedKmh < 2) {
            tvGearHint.setText("STANDSTILL");
        } else {
            tvGearHint.setText("RPM RATIO");
        }
    }

    private void renderSnapshot(ObdSnapshot s) {
        String hz = s.pollHzX10 > 0 ? String.format(Locale.US, " • %.1f Hz", s.pollHzX10 / 10f) : "";
        tvTopStatus.setText(s.statusText + hz);
        if (s.ecuOnline) {
            viewStatusDot.setBackgroundResource(R.drawable.bg_btn_green);
            tvTopStatus.setTextColor(Color.parseColor("#F5F7FA"));
            if (dotPulseAnimator != null && dotPulseAnimator.isRunning()) {
                dotPulseAnimator.cancel();
                viewStatusDot.setAlpha(1f);
            }
        } else {
            viewStatusDot.setBackgroundResource(s.btConnected ? R.drawable.bg_btn_blue : R.drawable.bg_btn_red);
            tvTopStatus.setTextColor(Color.parseColor("#AEAEB2"));
            if (dotPulseAnimator != null && !dotPulseAnimator.isRunning()) {
                dotPulseAnimator.start();
            }
        }

        gaugeRpm.setValue(s.rpm, String.valueOf(s.rpm));
        gaugeRpm.setBottomMetric(String.format(Locale.US, "TIMING %.1f°", s.timingAdvanceDeg),
                Math.max(0f, Math.min(1f, (s.timingAdvanceDeg + 10f) / 55f)));

        gaugeSpeed.setValue(s.speedKmh, String.valueOf(s.speedKmh));
        if (s.fuelCalibrated) {
            gaugeSpeed.setBottomMetric(s.estimatedRangeKm + " km", Math.max(0f, Math.min(1f, s.fuelRemainingL / 35f)));
        } else {
            gaugeSpeed.setBottomMetric("PK " + s.maxRpm, Math.max(0f, Math.min(1f, s.maxRpm / 7000f)));
        }

        gaugeLoad.setValue(s.engineLoadPct, String.format(Locale.US, "%.0f", s.engineLoadPct));
        gaugeLoad.setBottomMetric("MAP " + s.mapKpa + " kPa", Math.max(0f, Math.min(1f, s.mapKpa / 105f)));

        barThrottleHash.setFraction(s.throttlePct / 100f);
        if (s.fuelCalibrated) {
            barFuelPills.setFraction(s.fuelRemainingL / 35f);
            tvLoadSub.setText(String.format(Locale.US, "TANK %.1fL  •  %d KM", s.fuelRemainingL, s.estimatedRangeKm));
        } else {
            barFuelPills.setFraction(Math.min(1f, Math.max(0f, s.engineLoadPct / 100f)));
            tvLoadSub.setText(String.format(Locale.US, "MAP %d kPa  •  IAT %s",
                    s.mapKpa, s.intakeAirTempC > -100 ? (s.intakeAirTempC + "°C") : "--"));
        }

        ringCoolant.setRingText(s.coolantTempC > -100 ? (s.coolantTempC + "°") : "--°", "CLT");
        ringCoolant.setFraction(s.coolantTempC > -100 ? Math.max(0f, Math.min(1f, (s.coolantTempC - 20f) / 100f)) : 0f);
        ringVolt.setRingText(s.voltageV > 1f ? String.format(Locale.US, "%.1fV", s.voltageV) : "--V", "BAT");
        ringVolt.setFraction(s.voltageV > 1f ? Math.max(0f, Math.min(1f, (s.voltageV - 10.5f) / 4.2f)) : 0f);

        chartLive.pushSample(s.rpm / 7000f, s.throttlePct / 100f);

        tvRpmSub.setText(String.format(Locale.US, "THROTTLE • PK %d", s.maxRpm));

        animateSpeedTo(s.speedKmh);
        renderGear(s);

        tvCockpitCoolant.setText(s.coolantTempC > -100 ? ("COOLANT " + s.coolantTempC + "°C") : "COOLANT");
        tvCockpitCoolant.setTextColor(Color.parseColor(s.coolantTempC >= 100 ? "#FF453A" : "#8E8E93"));
        tvCockpitVolt.setText(s.voltageV > 1f ? String.format(Locale.US, "BATT %.1fV", s.voltageV) : "BATTERY");
        tvCockpitKml.setText(s.fuelCutOff ? "DFCO" : String.format(Locale.US, "%.1f km/L", s.instantKmPerL));
        tvCockpitThrottle.setText(String.format(Locale.US, "%.0f%%", s.throttlePct));

        if (!s.alerts.isEmpty()) {
            tvAlertsBanner.setBackgroundResource(R.drawable.bg_alert_warn);
            tvAlertsBanner.setTextColor(Color.parseColor("#FF6961"));
            tvAlertsBanner.setText(TextUtils.join("  •  ", s.alerts));
        } else if (s.ecuOnline) {
            tvAlertsBanner.setBackgroundResource(R.drawable.bg_alert_ok);
            tvAlertsBanner.setTextColor(Color.parseColor("#30D158"));
            String tankTxt = s.fuelCalibrated
                    ? String.format(Locale.US, "Tank %.1fL (~%d km)", s.fuelRemainingL, s.estimatedRangeKm)
                    : "Tank: Set in Fuel";
            tvAlertsBanner.setText(String.format(Locale.US,
                    "Health %d%%  •  %s  •  %s",
                    s.mechanicScore, tankTxt, s.fuelSystemStatus));
        } else {
            tvAlertsBanner.setBackgroundResource(R.drawable.bg_tile);
            tvAlertsBanner.setTextColor(Color.parseColor("#8E8E93"));
            tvAlertsBanner.setText(s.statusText);
        }

        // Fuel & Auto Trip Tab
        tvFuelBig.setText(s.fuelCutOff ? "Coast (DFCO)" : String.format(Locale.US, "%.1f km/L", s.instantKmPerL));
        if (!s.fuelCalibrated) {
            tvTankSummary.setText("Tank Unset (WagonR ECM has no float PID) — tap Low E or Full");
            tvTankSummary.setTextColor(Color.parseColor("#FF9F0A"));
            pbFuelTank.setProgress(0);
        } else {
            tvTankSummary.setText(String.format(Locale.US,
                    "Tank: %.1f / %.0f L (%.0f%%)  •  Range ~%d km",
                    s.fuelRemainingL, s.tankCapacityL, s.fuelTankPct, s.estimatedRangeKm));
            tvTankSummary.setTextColor(Color.parseColor(s.fuelRemainingL <= 4.5f ? "#FF453A" : "#30D158"));
            pbFuelTank.setProgress(Math.round(s.fuelTankPct));
        }

        tvFuelMetrics.setText(String.format(Locale.US,
                "L/100km: %.1f  •  Fuel Flow: %.2f L/h\nDFCO Cut-off: %s  •  Loop: %s\nSTFT: %+.1f%%  •  LTFT: %+.1f%%",
                s.instantLPer100Km, s.fuelFlowLph, s.fuelCutOff ? "Active" : "No",
                s.fuelSystemStatus, s.stftPct, s.ltftPct));

        long h = s.tripDriveSec / 3600;
        long m = (s.tripDriveSec % 3600) / 60;
        long sec = s.tripDriveSec % 60;
        tvTripMetrics.setText(String.format(Locale.US,
                "%sDistance: %.2f km  •  Avg: %.1f km/L\nFuel Used: %.2f L  •  Drive: %02d:%02d:%02d  •  Idle: %ds\nPeak: %d km/h  •  %d RPM  •  Saved: %d",
                s.autoTripActive ? "[REC] " : "",
                s.tripDistanceKm, s.tripAvgKmPerL, s.tripFuelUsedL, h, m, sec, s.tripIdleSec,
                s.maxSpeedKmh, s.maxRpm, s.tripCount));
        if (s.tripCount != lastTripCountRendered && obdService != null) {
            lastTripCountRendered = s.tripCount;
            tvTripHistory.setText(obdService.getTripHistoryText());
        }

        tvServiceSummary.setText(String.format(Locale.US,
                "Odo: %.1f km\nOil & Filter: %s\nAir & Plugs: %s\nMajor Svc: %s",
                s.odometerKm,
                fmtDue(s.oilDueInKm),
                fmtDue(s.airFilterDueInKm),
                fmtDue(s.majorServiceDueInKm)));

        tvPerfState.setText(s.perfState);
        tvPerfTimes.setText(String.format(Locale.US,
                "0–60 km/h:  %s\n0–100 km/h: %s",
                s.zeroTo60Sec > 0f ? String.format(Locale.US, "%.2f s", s.zeroTo60Sec) : "-- s",
                s.zeroTo100Sec > 0f ? String.format(Locale.US, "%.2f s", s.zeroTo100Sec) : "-- s"));

        // Mechanic & Full ECU Diagnostics Tab
        tvMechanicScore.setText("HEALTH " + s.mechanicScore + "%");
        tvMechanicScore.setBackgroundResource(s.mechanicScore >= 85 ? R.drawable.bg_alert_ok : R.drawable.bg_alert_warn);
        tvMechanicScore.setTextColor(Color.parseColor(s.mechanicScore >= 85 ? "#30D158" : "#FF6961"));
        tvMechanicReport.setText(s.mechanicReport);

        tvDiagSensors.setText(String.format(Locale.US,
                "ECM CalID : %s  (%s)\n"
                        + "Adapter   : %s  |  %s\n"
                        + "O2 Setup  : %s  |  B1S1: %.2fV  B1S2: %.2fV\n"
                        + "MAP/Baro  : %d / %d kPa  |  Timing: %.1f deg\n"
                        + "Throttle  : %.1f%% (Rel %.1f%%)  |  AbsLoad: %.1f%%\n"
                        + "EVAP Purge: %.1f%%  |  RunTime: %ds\n"
                        + "Warm-ups  : %d  |  ClrDist: %d km  |  MILDist: %d km\n"
                        + "Mode 06   : %s",
                s.calId, s.obdStandard,
                s.adapterVersion, s.protocolText,
                s.o2SensorsPresent, s.o2Bank1S1V, s.o2Bank1S2V,
                s.mapKpa, s.baroKpa, s.timingAdvanceDeg,
                s.throttlePct, s.relThrottlePct, s.absLoadPct,
                s.evapPurgePct, s.engineRunTimeSec,
                s.warmupsSinceClear, s.distSinceClearKm, s.distWithMilKm,
                s.mode06Summary));

        StringBuilder dtcSb = new StringBuilder();
        dtcSb.append("READINESS (0101): ").append(s.readinessSummary).append("\n\n");
        dtcSb.append("FREEZE FRAME (Mode 02):\n");
        dtcSb.append("  DTC: ").append(s.ffDtc).append("\n");
        dtcSb.append("  Data: ").append(s.ffSummary).append("\n\n");
        dtcSb.append("STORED DTCs (Mode 03):\n");
        if (s.storedDtcs.isEmpty()) dtcSb.append("  None\n");
        else for (String d : s.storedDtcs) dtcSb.append("  • ").append(d).append("\n");
        dtcSb.append("\nPENDING DTCs (Mode 07):\n");
        if (s.pendingDtcs.isEmpty()) dtcSb.append("  None\n");
        else for (String d : s.pendingDtcs) dtcSb.append("  • ").append(d).append("\n");
        dtcSb.append("\nSUZUKI MODE 21 SNAPSHOT (7E0):\n  ").append(s.suzukiRawSummary);
        tvDtcList.setText(dtcSb.toString());
    }

    private static String fmtDue(float km) {
        if (km <= 0f) return String.format(Locale.US, "OVERDUE (%.0f km)", Math.abs(km));
        return String.format(Locale.US, "in %.0f km", km);
    }
}
