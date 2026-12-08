package com.roados.obd;

import android.os.Bundle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Snapshot of live WagonR K10B OBD-II telemetry, freeze-frame data,
 * fuel tank balance, service reminders, auto-trip stats, and 24x7 mechanic health.
 * Shared between RoadObdService, MainActivity, and RoadOS Launcher via Bundle/Provider.
 */
public class ObdSnapshot {
    public boolean btConnected;
    public boolean ecuOnline;
    public String statusText = "Disconnected";
    public String protocolText = "--";
    public String adapterMac = "0123456789BA";
    public String adapterVersion = "--";
    public String calId = "--";
    public String obdStandard = "--";
    public String o2SensorsPresent = "--";

    // Core fast-loop metrics
    public int rpm;
    public int speedKmh;
    public String gear = "N";
    public float throttlePct;
    public float relThrottlePct;
    public float engineLoadPct;
    public float absLoadPct;
    public int mapKpa;

    // Thermal & electrical
    public int coolantTempC = -999;
    public int intakeAirTempC = -999;
    public int baroKpa;
    public float voltageV;
    public float timingAdvanceDeg;
    public float stftPct;
    public float ltftPct;
    public float o2Bank1S1V;
    public float o2Bank1S2V;
    public float evapPurgePct;
    public String fuelSystemStatus = "--";

    // Speed-density fuel, tank quantity & auto-trip computer
    public float fuelFlowLph;
    public float instantKmPerL;
    public float instantLPer100Km;
    public boolean fuelCutOff;
    public float tripDistanceKm;
    public float tripFuelUsedL;
    public float tripAvgKmPerL;
    public long tripDriveSec;
    public long tripIdleSec;
    public int maxSpeedKmh;
    public int maxRpm;
    public int tripMaxCoolantC = -999;
    public float tripMinVolt = 99f;
    public int engineRunTimeSec;
    public boolean autoTripActive;
    public int tripCount;

    // Persistent 35L WagonR fuel quantity & service odometer
    public boolean fuelCalibrated = false;
    public float tankCapacityL = 35.0f;
    public float fuelRemainingL = 0f;
    public float fuelTankPct = 0f;
    public int estimatedRangeKm = 0;
    public float odometerKm = 0f;
    public float oilDueInKm = 10000f;
    public float airFilterDueInKm = 20000f;
    public float majorServiceDueInKm = 40000f;
    public String serviceAlertText = "All Services OK";

    // Performance timer
    public String perfState = "READY";
    public float zeroTo60Sec;
    public float zeroTo100Sec;

    // Full ECU Diagnostics, Freeze Frame & 24x7 Mechanic
    public boolean milOn;
    public int dtcCount;
    public int distWithMilKm;
    public int warmupsSinceClear;
    public int distSinceClearKm;
    public int readyMonitorsCount;
    public int totalMonitorsCount;
    public String readinessSummary = "--";
    public boolean hasFreezeFrame;
    public String ffDtc = "None";
    public String ffSummary = "No freeze frame stored";
    public String mode06Summary = "--";
    public String suzukiRawSummary = "--";
    public int mechanicScore = 100;
    public String mechanicReport = "Waiting for ECU...";
    public List<String> storedDtcs = Collections.emptyList();
    public List<String> pendingDtcs = Collections.emptyList();
    public List<String> alerts = Collections.emptyList();

    // Bridge status
    public int tcpClients;
    public long pollHzX10;
    public long timestampMs;

    public ObdSnapshot copy() {
        ObdSnapshot s = new ObdSnapshot();
        s.btConnected = btConnected;
        s.ecuOnline = ecuOnline;
        s.statusText = statusText;
        s.protocolText = protocolText;
        s.adapterMac = adapterMac;
        s.adapterVersion = adapterVersion;
        s.calId = calId;
        s.obdStandard = obdStandard;
        s.o2SensorsPresent = o2SensorsPresent;
        s.rpm = rpm;
        s.speedKmh = speedKmh;
        s.gear = gear;
        s.throttlePct = throttlePct;
        s.relThrottlePct = relThrottlePct;
        s.engineLoadPct = engineLoadPct;
        s.absLoadPct = absLoadPct;
        s.mapKpa = mapKpa;
        s.coolantTempC = coolantTempC;
        s.intakeAirTempC = intakeAirTempC;
        s.baroKpa = baroKpa;
        s.voltageV = voltageV;
        s.timingAdvanceDeg = timingAdvanceDeg;
        s.stftPct = stftPct;
        s.ltftPct = ltftPct;
        s.o2Bank1S1V = o2Bank1S1V;
        s.o2Bank1S2V = o2Bank1S2V;
        s.evapPurgePct = evapPurgePct;
        s.fuelSystemStatus = fuelSystemStatus;
        s.fuelFlowLph = fuelFlowLph;
        s.instantKmPerL = instantKmPerL;
        s.instantLPer100Km = instantLPer100Km;
        s.fuelCutOff = fuelCutOff;
        s.tripDistanceKm = tripDistanceKm;
        s.tripFuelUsedL = tripFuelUsedL;
        s.tripAvgKmPerL = tripAvgKmPerL;
        s.tripDriveSec = tripDriveSec;
        s.tripIdleSec = tripIdleSec;
        s.maxSpeedKmh = maxSpeedKmh;
        s.maxRpm = maxRpm;
        s.tripMaxCoolantC = tripMaxCoolantC;
        s.tripMinVolt = tripMinVolt;
        s.engineRunTimeSec = engineRunTimeSec;
        s.autoTripActive = autoTripActive;
        s.tripCount = tripCount;
        s.fuelCalibrated = fuelCalibrated;
        s.tankCapacityL = tankCapacityL;
        s.fuelRemainingL = fuelRemainingL;
        s.fuelTankPct = fuelTankPct;
        s.estimatedRangeKm = estimatedRangeKm;
        s.odometerKm = odometerKm;
        s.oilDueInKm = oilDueInKm;
        s.airFilterDueInKm = airFilterDueInKm;
        s.majorServiceDueInKm = majorServiceDueInKm;
        s.serviceAlertText = serviceAlertText;
        s.perfState = perfState;
        s.zeroTo60Sec = zeroTo60Sec;
        s.zeroTo100Sec = zeroTo100Sec;
        s.milOn = milOn;
        s.dtcCount = dtcCount;
        s.distWithMilKm = distWithMilKm;
        s.warmupsSinceClear = warmupsSinceClear;
        s.distSinceClearKm = distSinceClearKm;
        s.readyMonitorsCount = readyMonitorsCount;
        s.totalMonitorsCount = totalMonitorsCount;
        s.readinessSummary = readinessSummary;
        s.hasFreezeFrame = hasFreezeFrame;
        s.ffDtc = ffDtc;
        s.ffSummary = ffSummary;
        s.mode06Summary = mode06Summary;
        s.suzukiRawSummary = suzukiRawSummary;
        s.mechanicScore = mechanicScore;
        s.mechanicReport = mechanicReport;
        s.storedDtcs = new ArrayList<>(storedDtcs);
        s.pendingDtcs = new ArrayList<>(pendingDtcs);
        s.alerts = new ArrayList<>(alerts);
        s.tcpClients = tcpClients;
        s.pollHzX10 = pollHzX10;
        s.timestampMs = timestampMs;
        return s;
    }

    public Bundle toBundle() {
        Bundle b = new Bundle();
        b.putBoolean("bt_connected", btConnected);
        b.putBoolean("ecu_online", ecuOnline);
        b.putString("status_text", statusText);
        b.putString("protocol_text", protocolText);
        b.putString("adapter_mac", adapterMac);
        b.putString("adapter_version", adapterVersion);
        b.putString("cal_id", calId);
        b.putString("obd_standard", obdStandard);
        b.putString("o2_present", o2SensorsPresent);
        b.putInt("rpm", rpm);
        b.putInt("speed_kmh", speedKmh);
        b.putString("gear", gear);
        b.putFloat("throttle_pct", throttlePct);
        b.putFloat("rel_throttle_pct", relThrottlePct);
        b.putFloat("engine_load_pct", engineLoadPct);
        b.putFloat("abs_load_pct", absLoadPct);
        b.putInt("map_kpa", mapKpa);
        b.putInt("coolant_c", coolantTempC);
        b.putInt("iat_c", intakeAirTempC);
        b.putInt("baro_kpa", baroKpa);
        b.putFloat("voltage_v", voltageV);
        b.putFloat("timing_deg", timingAdvanceDeg);
        b.putFloat("stft_pct", stftPct);
        b.putFloat("ltft_pct", ltftPct);
        b.putFloat("o2_s1_v", o2Bank1S1V);
        b.putFloat("o2_s2_v", o2Bank1S2V);
        b.putFloat("evap_purge_pct", evapPurgePct);
        b.putString("fuel_loop", fuelSystemStatus);
        b.putFloat("fuel_flow_lph", fuelFlowLph);
        b.putFloat("km_per_l", instantKmPerL);
        b.putFloat("l_per_100km", instantLPer100Km);
        b.putBoolean("fuel_cutoff", fuelCutOff);
        b.putFloat("trip_km", tripDistanceKm);
        b.putFloat("trip_fuel_l", tripFuelUsedL);
        b.putFloat("trip_avg_kml", tripAvgKmPerL);
        b.putLong("trip_drive_sec", tripDriveSec);
        b.putLong("trip_idle_sec", tripIdleSec);
        b.putInt("max_speed_kmh", maxSpeedKmh);
        b.putInt("max_rpm", maxRpm);
        b.putInt("trip_max_coolant_c", tripMaxCoolantC);
        b.putFloat("trip_min_volt", tripMinVolt);
        b.putInt("run_time_sec", engineRunTimeSec);
        b.putBoolean("auto_trip_active", autoTripActive);
        b.putInt("trip_count", tripCount);
        b.putBoolean("fuel_calibrated", fuelCalibrated);
        b.putFloat("tank_capacity_l", tankCapacityL);
        b.putFloat("fuel_remaining_l", fuelRemainingL);
        b.putFloat("fuel_tank_pct", fuelTankPct);
        b.putInt("estimated_range_km", estimatedRangeKm);
        b.putFloat("odometer_km", odometerKm);
        b.putFloat("oil_due_km", oilDueInKm);
        b.putFloat("air_due_km", airFilterDueInKm);
        b.putFloat("major_due_km", majorServiceDueInKm);
        b.putString("service_alert", serviceAlertText);
        b.putString("perf_state", perfState);
        b.putFloat("zero_to_60_s", zeroTo60Sec);
        b.putFloat("zero_to_100_s", zeroTo100Sec);
        b.putBoolean("mil_on", milOn);
        b.putInt("dtc_count", dtcCount);
        b.putString("readiness", readinessSummary);
        b.putBoolean("has_freeze_frame", hasFreezeFrame);
        b.putString("ff_dtc", ffDtc);
        b.putString("ff_summary", ffSummary);
        b.putString("mode06_summary", mode06Summary);
        b.putInt("mechanic_score", mechanicScore);
        b.putString("mechanic_report", mechanicReport);
        b.putStringArrayList("stored_dtcs", new ArrayList<>(storedDtcs));
        b.putStringArrayList("pending_dtcs", new ArrayList<>(pendingDtcs));
        b.putStringArrayList("alerts", new ArrayList<>(alerts));
        b.putInt("tcp_clients", tcpClients);
        b.putLong("timestamp_ms", timestampMs);
        return b;
    }
}
