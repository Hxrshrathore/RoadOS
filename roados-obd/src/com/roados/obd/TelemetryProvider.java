package com.roados.obd;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * Exports live WagonR OBD-II telemetry, 35L tank quantity, service reminders,
 * freeze frame status, and 24x7 mechanic score to the RoadOS Launcher.
 */
public class TelemetryProvider extends ContentProvider {
    public static final String AUTHORITY = "com.roados.obd.telemetry";
    public static final Uri LIVE_URI = Uri.parse("content://" + AUTHORITY + "/live");
    public static final String METHOD_GET_SNAPSHOT = "get_snapshot";

    private static volatile ObdSnapshot latestSnapshot = new ObdSnapshot();

    public static void publish(ObdSnapshot snapshot) {
        latestSnapshot = snapshot;
    }

    public static ObdSnapshot getLatest() {
        return latestSnapshot;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_GET_SNAPSHOT.equals(method)) {
            return latestSnapshot.toBundle();
        }
        return super.call(method, arg, extras);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        ObdSnapshot s = latestSnapshot;
        MatrixCursor mc = new MatrixCursor(new String[]{
                "bt_connected", "ecu_online", "rpm", "speed_kmh", "gear",
                "coolant_c", "voltage_v", "km_per_l", "trip_km", "trip_avg_kml",
                "dtc_count", "mil_on", "fuel_remaining_l", "estimated_range_km",
                "mechanic_score", "service_alert", "status_text", "timestamp_ms"
        });
        mc.addRow(new Object[]{
                s.btConnected ? 1 : 0,
                s.ecuOnline ? 1 : 0,
                s.rpm,
                s.speedKmh,
                s.gear,
                s.coolantTempC,
                s.voltageV,
                s.instantKmPerL,
                s.tripDistanceKm,
                s.tripAvgKmPerL,
                s.dtcCount,
                s.milOn ? 1 : 0,
                s.fuelRemainingL,
                s.estimatedRangeKm,
                s.mechanicScore,
                s.serviceAlertText,
                s.statusText,
                s.timestampMs
        });
        return mc;
    }

    @Override public String getType(Uri uri) { return "vnd.android.cursor.item/vnd.com.roados.obd.telemetry"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
