package com.roados.obd;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Persistent storage for automatic trip recordings, WagonR 35L fuel tank balance,
 * odometer accumulation, and service reminder milestones.
 */
public class TripStorage {
    private static final String PREFS = "roados_obd_prefs";
    private static final String TRIPS_FILE = "trips.json";
    private static final int MAX_TRIPS = 80;

    public static class TripRecord {
        public long startMs;
        public long endMs;
        public float distanceKm;
        public float fuelUsedL;
        public float avgKml;
        public long driveSec;
        public long idleSec;
        public int maxSpeed;
        public int maxRpm;
        public int maxCoolantC;
        public float minVolt;

        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("start_ms", startMs);
            o.put("end_ms", endMs);
            o.put("km", distanceKm);
            o.put("fuel_l", fuelUsedL);
            o.put("avg_kml", avgKml);
            o.put("drive_s", driveSec);
            o.put("idle_s", idleSec);
            o.put("max_spd", maxSpeed);
            o.put("max_rpm", maxRpm);
            o.put("max_clt", maxCoolantC);
            o.put("min_v", minVolt);
            return o;
        }

        public static TripRecord fromJson(JSONObject o) {
            TripRecord r = new TripRecord();
            r.startMs = o.optLong("start_ms");
            r.endMs = o.optLong("end_ms");
            r.distanceKm = (float) o.optDouble("km", 0.0);
            r.fuelUsedL = (float) o.optDouble("fuel_l", 0.0);
            r.avgKml = (float) o.optDouble("avg_kml", 0.0);
            r.driveSec = o.optLong("drive_s");
            r.idleSec = o.optLong("idle_s");
            r.maxSpeed = o.optInt("max_spd");
            r.maxRpm = o.optInt("max_rpm");
            r.maxCoolantC = o.optInt("max_clt", -999);
            r.minVolt = (float) o.optDouble("min_v", 0.0);
            return r;
        }
    }

    private final Context ctx;
    private final SharedPreferences prefs;

    public TripStorage(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void loadVehicleState(ObdSnapshot s) {
        s.tankCapacityL = prefs.getFloat("tank_cap_l", 35.0f);
        s.fuelCalibrated = prefs.getBoolean("fuel_calibrated", false);
        s.fuelRemainingL = s.fuelCalibrated
                ? Math.max(0f, Math.min(s.tankCapacityL, prefs.getFloat("fuel_rem_l", 0f)))
                : 0f;
        s.odometerKm = Math.max(0f, prefs.getFloat("odo_km", 0f));

        // Service baselines (next due odometer km)
        if (!prefs.contains("due_oil_km")) {
            float odo = s.odometerKm;
            prefs.edit()
                    .putFloat("due_oil_km", odo + 10000f)
                    .putFloat("due_air_km", odo + 20000f)
                    .putFloat("due_major_km", odo + 40000f)
                    .apply();
        }
        recomputeServiceAndTank(s);
        s.tripCount = loadTrips().size();
    }

    public void saveVehicleState(ObdSnapshot s) {
        prefs.edit()
                .putBoolean("fuel_calibrated", s.fuelCalibrated)
                .putFloat("fuel_rem_l", s.fuelRemainingL)
                .putFloat("odo_km", s.odometerKm)
                .apply();
    }

    public void recomputeServiceAndTank(ObdSnapshot s) {
        if (!s.fuelCalibrated) {
            s.fuelRemainingL = 0f;
            s.fuelTankPct = 0f;
            s.estimatedRangeKm = 0;
        } else {
            s.fuelRemainingL = Math.max(0f, Math.min(s.tankCapacityL, s.fuelRemainingL));
            s.fuelTankPct = (s.tankCapacityL > 0f) ? (s.fuelRemainingL * 100f / s.tankCapacityL) : 0f;

            float rollingKml = prefs.getFloat("rolling_kml", 17.5f);
            if (s.tripDistanceKm >= 1.0f && s.tripAvgKmPerL >= 5f && s.tripAvgKmPerL <= 35f) {
                rollingKml = 0.7f * rollingKml + 0.3f * s.tripAvgKmPerL;
                prefs.edit().putFloat("rolling_kml", rollingKml).apply();
            }
            s.estimatedRangeKm = Math.max(0, Math.round(s.fuelRemainingL * rollingKml));
        }

        float oilDueAt = prefs.getFloat("due_oil_km", s.odometerKm + 10000f);
        float airDueAt = prefs.getFloat("due_air_km", s.odometerKm + 20000f);
        float majorDueAt = prefs.getFloat("due_major_km", s.odometerKm + 40000f);

        s.oilDueInKm = oilDueAt - s.odometerKm;
        s.airFilterDueInKm = airDueAt - s.odometerKm;
        s.majorServiceDueInKm = majorDueAt - s.odometerKm;

        List<String> due = new ArrayList<>();
        if (s.oilDueInKm <= 0f) due.add("Oil Service OVERDUE");
        else if (s.oilDueInKm <= 500f) due.add("Oil due in " + Math.round(s.oilDueInKm) + " km");

        if (s.airFilterDueInKm <= 0f) due.add("Air/Plugs OVERDUE");
        else if (s.airFilterDueInKm <= 500f) due.add("Air/Plugs in " + Math.round(s.airFilterDueInKm) + " km");

        if (s.majorServiceDueInKm <= 0f) due.add("Major Service OVERDUE");
        else if (s.majorServiceDueInKm <= 500f) due.add("Major Svc in " + Math.round(s.majorServiceDueInKm) + " km");

        s.serviceAlertText = due.isEmpty() ? "All Services OK" : android.text.TextUtils.join(" • ", due);
    }

    public void setOdometerKm(ObdSnapshot s, float newOdoKm, boolean resetScheduleIfUnset) {
        float prevOdo = s.odometerKm;
        s.odometerKm = Math.max(0f, newOdoKm);
        SharedPreferences.Editor ed = prefs.edit().putFloat("odo_km", s.odometerKm);
        if (resetScheduleIfUnset || prevOdo < 1f) {
            ed.putFloat("due_oil_km", s.odometerKm + 10000f);
            ed.putFloat("due_air_km", s.odometerKm + 20000f);
            ed.putFloat("due_major_km", s.odometerKm + 40000f);
        }
        ed.apply();
        recomputeServiceAndTank(s);
    }

    public void markServiced(ObdSnapshot s, String type) {
        SharedPreferences.Editor ed = prefs.edit();
        if ("oil".equals(type)) {
            ed.putFloat("due_oil_km", s.odometerKm + 10000f);
        } else if ("air".equals(type)) {
            ed.putFloat("due_air_km", s.odometerKm + 20000f);
        } else if ("major".equals(type)) {
            ed.putFloat("due_major_km", s.odometerKm + 40000f);
        }
        ed.apply();
        recomputeServiceAndTank(s);
    }

    public void setFuelLevelLiters(ObdSnapshot s, float liters) {
        s.fuelCalibrated = true;
        s.fuelRemainingL = Math.max(0f, Math.min(s.tankCapacityL, liters));
        saveVehicleState(s);
        recomputeServiceAndTank(s);
    }

    public void refillFullTank(ObdSnapshot s) {
        setFuelLevelLiters(s, s.tankCapacityL);
    }

    public void addFuelLiters(ObdSnapshot s, float liters) {
        s.fuelCalibrated = true;
        s.fuelRemainingL = Math.max(0f, Math.min(s.tankCapacityL, s.fuelRemainingL + liters));
        saveVehicleState(s);
        recomputeServiceAndTank(s);
    }

    public synchronized void appendTrip(TripRecord rec) {
        if (rec == null || (rec.distanceKm < 0.02f && rec.driveSec < 15 && rec.idleSec < 30)) {
            return;
        }
        List<TripRecord> list = loadTrips();
        list.add(0, rec);
        while (list.size() > MAX_TRIPS) {
            list.remove(list.size() - 1);
        }
        JSONArray arr = new JSONArray();
        for (TripRecord t : list) {
            try { arr.put(t.toJson()); } catch (Exception ignored) {}
        }
        File f = new File(ctx.getFilesDir(), TRIPS_FILE);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    public synchronized List<TripRecord> loadTrips() {
        List<TripRecord> out = new ArrayList<>();
        File f = new File(ctx.getFilesDir(), TRIPS_FILE);
        if (!f.exists()) return out;
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            JSONArray arr = new JSONArray(bos.toString("UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                out.add(TripRecord.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public String formatTripHistoryText() {
        List<TripRecord> list = loadTrips();
        if (list.isEmpty()) {
            return "No saved trips yet.\nAuto-recorder saves trips automatically after driving >= 20m or when engine turns off.";
        }
        SimpleDateFormat sdf = new SimpleDateFormat("dd MMM HH:mm", Locale.US);
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(list.size(), 15);
        for (int i = 0; i < limit; i++) {
            TripRecord t = list.get(i);
            String when = sdf.format(new Date(t.endMs > 0 ? t.endMs : t.startMs));
            long mins = Math.max(1L, (t.driveSec + t.idleSec) / 60L);
            sb.append(String.format(Locale.US,
                    "%s  |  %.2f km  |  %.1f km/L  |  %.2f L  |  %dm  |  Max %dkm/h\n",
                    when, t.distanceKm, t.avgKml, t.fuelUsedL, mins, t.maxSpeed));
        }
        return sb.toString().trim();
    }
}
