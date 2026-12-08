package com.roados.obd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full OBD-II + Mode 02 Freeze Frame + Mode 06 + Mode 09 + Suzuki Mode 21 parser,
 * Speed-Density fuel economy & tank integrator, 5MT gear estimator, and 24x7 Mechanic Advisor
 * tailored for the 2018 Maruti Suzuki WagonR 1.0 K10B VXi+(O) Stingray (ECM 33920-67LD2).
 */
public class WagonRK10bEngine {
    // Suzuki K10B 998 cc 3-cylinder specs & 5-speed MT ratios (155/65 R14)
    private static final float ENGINE_DISP_L = 0.998f;
    private static final float DEFAULT_VE_PCT = 84.0f;
    private static final float PETROL_AFR = 14.7f;
    private static final float PETROL_DENSITY_G_PER_L = 745.0f;
    private static final float TIRE_CIRC_M = 1.751f;
    private static final float FINAL_DRIVE = 4.388f;
    private static final float[] GEAR_RATIOS = {3.545f, 1.904f, 1.280f, 0.966f, 0.783f};

    private static final Map<String, String> SUZUKI_DTC = new HashMap<>();
    static {
        SUZUKI_DTC.put("P0105", "MAP Sensor Circuit");
        SUZUKI_DTC.put("P0106", "MAP Sensor Range/Performance");
        SUZUKI_DTC.put("P0107", "MAP Sensor Circuit Low");
        SUZUKI_DTC.put("P0108", "MAP Sensor Circuit High");
        SUZUKI_DTC.put("P0112", "Intake Air Temp Circuit Low");
        SUZUKI_DTC.put("P0113", "Intake Air Temp Circuit High");
        SUZUKI_DTC.put("P0116", "Coolant Temp Range/Performance");
        SUZUKI_DTC.put("P0117", "Coolant Temp Circuit Low");
        SUZUKI_DTC.put("P0118", "Coolant Temp Circuit High");
        SUZUKI_DTC.put("P0121", "Throttle Position Sensor Range");
        SUZUKI_DTC.put("P0122", "Throttle Position Circuit Low");
        SUZUKI_DTC.put("P0123", "Throttle Position Circuit High");
        SUZUKI_DTC.put("P0130", "O2 Sensor B1S1 Circuit");
        SUZUKI_DTC.put("P0131", "O2 Sensor B1S1 Low Voltage");
        SUZUKI_DTC.put("P0132", "O2 Sensor B1S1 High Voltage");
        SUZUKI_DTC.put("P0133", "O2 Sensor B1S1 Slow Response");
        SUZUKI_DTC.put("P0135", "O2 Sensor B1S1 Heater Circuit");
        SUZUKI_DTC.put("P0136", "O2 Sensor B1S2 Circuit");
        SUZUKI_DTC.put("P0141", "O2 Sensor B1S2 Heater Circuit");
        SUZUKI_DTC.put("P0171", "System Too Lean (Bank 1)");
        SUZUKI_DTC.put("P0172", "System Too Rich (Bank 1)");
        SUZUKI_DTC.put("P0300", "Random/Multiple Cylinder Misfire");
        SUZUKI_DTC.put("P0301", "Cylinder 1 Misfire Detected");
        SUZUKI_DTC.put("P0302", "Cylinder 2 Misfire Detected");
        SUZUKI_DTC.put("P0303", "Cylinder 3 Misfire Detected");
        SUZUKI_DTC.put("P0325", "Knock Sensor Circuit");
        SUZUKI_DTC.put("P0335", "Crankshaft Position Sensor");
        SUZUKI_DTC.put("P0340", "Camshaft Position Sensor");
        SUZUKI_DTC.put("P0420", "Catalyst System Efficiency Below Threshold");
        SUZUKI_DTC.put("P0443", "EVAP Purge Control Valve Circuit");
        SUZUKI_DTC.put("P0500", "Vehicle Speed Sensor");
        SUZUKI_DTC.put("P0505", "Idle Air Control System");
        SUZUKI_DTC.put("P0560", "System Voltage Malfunction");
        SUZUKI_DTC.put("P0601", "ECM Internal Memory Checksum");
        SUZUKI_DTC.put("P0700", "Transmission Control System");
        SUZUKI_DTC.put("U0100", "Lost Comm with ECM/PCM");
        SUZUKI_DTC.put("U0121", "Lost Comm with ABS");
    }

    private float veScalePct = DEFAULT_VE_PCT;
    private int shiftRpmThreshold = 5800;
    private int coolantWarnC = 102;
    private long lastIntegrationMs = 0L;
    private long perfLaunchStartMs = 0L;
    private boolean perf60Captured = false;
    private boolean perf100Captured = false;

    public float lastDeltaKm = 0f;
    public float lastDeltaFuelL = 0f;

    public void setVeScalePct(float ve) {
        this.veScalePct = Math.max(50f, Math.min(120f, ve));
    }

    public void setShiftRpmThreshold(int rpm) {
        this.shiftRpmThreshold = Math.max(2500, Math.min(7000, rpm));
    }

    public void setCoolantWarnC(int tempC) {
        this.coolantWarnC = Math.max(90, Math.min(120, tempC));
    }

    public void resetTrip(ObdSnapshot s) {
        s.tripDistanceKm = 0f;
        s.tripFuelUsedL = 0f;
        s.tripAvgKmPerL = 0f;
        s.tripDriveSec = 0L;
        s.tripIdleSec = 0L;
        s.maxSpeedKmh = 0;
        s.maxRpm = 0;
        s.tripMaxCoolantC = -999;
        s.tripMinVolt = 99f;
        lastIntegrationMs = 0L;
    }

    public void armPerformanceTimer(ObdSnapshot s) {
        perfLaunchStartMs = 0L;
        perf60Captured = false;
        perf100Captured = false;
        s.zeroTo60Sec = 0f;
        s.zeroTo100Sec = 0f;
        s.perfState = (s.speedKmh <= 1) ? "ARMED (AT 0)" : "SLOW TO 0 TO ARM";
    }

    public boolean applyResponse(ObdSnapshot s, String cmd, String rawReply) {
        if (rawReply == null) return false;
        String clean = rawReply.replace(">", "").trim();
        if (clean.isEmpty() || clean.contains("NO DATA") || clean.contains("ERROR")
                || clean.contains("UNABLE") || clean.contains("?")) {
            return false;
        }

        String upCmd = cmd.trim().toUpperCase(Locale.US);
        if ("ATRV".equals(upCmd)) {
            String digits = clean.replaceAll("[^0-9.]", "");
            if (!digits.isEmpty()) {
                try {
                    s.voltageV = Float.parseFloat(digits);
                    return true;
                } catch (NumberFormatException ignored) {}
            }
            return false;
        }

        // Strip CAN multi-frame line prefixes ("0:", "1:", etc.) and length lines ("013", "01B")
        String cleanedLines = cleanMultiFrameHex(clean);
        String hex = cleanedLines.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
        if (hex.length() < 4) return false;

        if ("03".equals(upCmd) || "07".equals(upCmd)) {
            String expected = "03".equals(upCmd) ? "43" : "47";
            int idx = findServicePayload(hex, expected);
            if (idx < 0) return false;
            List<String> dtcs = decodeDtcs(hex.substring(idx + 2));
            if ("03".equals(upCmd)) s.storedDtcs = dtcs;
            else s.pendingDtcs = dtcs;
            return true;
        }

        if ("0904".equals(upCmd)) {
            int idx = hex.indexOf("4904");
            if (idx >= 0 && hex.length() > idx + 6) {
                String asciiHex = hex.substring(idx + 6); // skip 49 04 01
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i + 2 <= asciiHex.length(); i += 2) {
                    int ch = Integer.parseInt(asciiHex.substring(i, i + 2), 16);
                    if (ch >= 32 && ch <= 126) sb.append((char) ch);
                }
                if (sb.length() > 0) {
                    s.calId = sb.toString().trim();
                    return true;
                }
            }
            return false;
        }

        if ("0601".equals(upCmd)) {
            int idx = hex.indexOf("4601");
            if (idx >= 0) {
                s.mode06Summary = "B1S1 O2 Monitor Raw: " + hex.substring(idx, Math.min(hex.length(), idx + 28));
                return true;
            }
            return false;
        }

        if (upCmd.startsWith("01") && upCmd.length() >= 4) {
            String pidHex = upCmd.substring(2, 4);
            String marker = "41" + pidHex;
            int idx = findServicePayload(hex, marker);
            if (idx < 0) return false;
            String payload = hex.substring(idx + 4);
            return applyMode01Pid(s, pidHex, payload);
        }

        return false;
    }

    public String parseFreezeFrameField(String cmd, String rawReply) {
        if (rawReply == null || rawReply.contains("NO DATA") || rawReply.contains("ERROR")) return null;
        String hex = cleanMultiFrameHex(rawReply.replace(">", "")).replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.US);
        if (cmd.length() < 4) return null;
        String pidHex = cmd.substring(2, 4);
        int idx = hex.indexOf("42" + pidHex);
        if (idx < 0 || hex.length() < idx + 6) return null;
        // Skip "42" + PID + frameNum(2 hex)
        String payload = hex.substring(idx + 6);
        int[] b = toBytes(payload);
        if (b.length == 0) return null;

        switch (pidHex) {
            case "02":
                if (b.length < 2) return null;
                List<String> dtc = decodeDtcs(payload.substring(0, 4));
                return dtc.isEmpty() ? "NONE" : dtc.get(0);
            case "04": return String.format(Locale.US, "Load: %.0f%%", b[0] * 100f / 255f);
            case "05": return "Coolant: " + (b[0] - 40) + "C";
            case "06": return String.format(Locale.US, "STFT: %+.1f%%", (b[0] - 128) * 100f / 128f);
            case "07": return String.format(Locale.US, "LTFT: %+.1f%%", (b[0] - 128) * 100f / 128f);
            case "0B": return "MAP: " + b[0] + " kPa";
            case "0C": return b.length >= 2 ? ("RPM: " + (((b[0] * 256) + b[1]) / 4)) : null;
            case "0D": return "Speed: " + b[0] + " km/h";
            case "0E": return String.format(Locale.US, "Timing: %.1f deg", (b[0] / 2.0f) - 64.0f);
            case "0F": return "IAT: " + (b[0] - 40) + "C";
            case "11": return String.format(Locale.US, "Throttle: %.0f%%", b[0] * 100f / 255f);
            default: return null;
        }
    }

    private static String cleanMultiFrameHex(String raw) {
        StringBuilder sb = new StringBuilder();
        String[] lines = raw.replace("\r", "\n").split("\n");
        for (String ln : lines) {
            String t = ln.trim();
            if (t.isEmpty()) continue;
            // Skip ISO-TP length line like "013" or "01B"
            if (t.length() == 3 && t.matches("[0-9A-Fa-f]{3}")) continue;
            int colon = t.indexOf(':');
            if (colon == 1 && Character.isDigit(t.charAt(0))) {
                sb.append(t.substring(2));
            } else {
                sb.append(t);
            }
        }
        return sb.toString();
    }

    private int findServicePayload(String hex, String marker) {
        if (hex.startsWith(marker)) return 0;
        if (hex.length() > 7 && (hex.startsWith("7E8") || hex.startsWith("7E9") || hex.startsWith("7EA"))) {
            int pos = hex.indexOf(marker, 3);
            if (pos >= 3 && pos <= 7) return pos;
        }
        return hex.indexOf(marker);
    }

    private boolean applyMode01Pid(ObdSnapshot s, String pidHex, String payload) {
        int[] b = toBytes(payload);
        if (b.length == 0) return false;

        switch (pidHex) {
            case "01":
                s.milOn = (b[0] & 0x80) != 0;
                s.dtcCount = b[0] & 0x7F;
                if (b.length >= 4) {
                    decodeReadiness(s, b[1], b[2], b[3]);
                }
                return true;
            case "03":
                switch (b[0]) {
                    case 0: s.fuelSystemStatus = "OFF (IGN ON)"; break;
                    case 1: s.fuelSystemStatus = "OPEN (COLD)"; break;
                    case 2: s.fuelSystemStatus = "CLOSED LOOP"; break;
                    case 4: s.fuelSystemStatus = "OPEN (LOAD)"; break;
                    case 8: s.fuelSystemStatus = "OPEN (FAULT)"; break;
                    case 16: s.fuelSystemStatus = "CLOSED (FAULT)"; break;
                    default: s.fuelSystemStatus = "STATE 0x" + Integer.toHexString(b[0]); break;
                }
                return true;
            case "04": s.engineLoadPct = b[0] * 100f / 255f; return true;
            case "05": s.coolantTempC = b[0] - 40; return true;
            case "06": s.stftPct = (b[0] - 128) * 100f / 128f; return true;
            case "07": s.ltftPct = (b[0] - 128) * 100f / 128f; return true;
            case "0B": s.mapKpa = b[0]; return true;
            case "0C":
                if (b.length < 2) return false;
                s.rpm = ((b[0] * 256) + b[1]) / 4;
                if (s.rpm > s.maxRpm) s.maxRpm = s.rpm;
                return true;
            case "0D":
                s.speedKmh = b[0];
                if (s.speedKmh > s.maxSpeedKmh) s.maxSpeedKmh = s.speedKmh;
                return true;
            case "0E": s.timingAdvanceDeg = (b[0] / 2.0f) - 64.0f; return true;
            case "0F": s.intakeAirTempC = b[0] - 40; return true;
            case "11":
                float rawTps = b[0] * 100f / 255f;
                // WagonR K10B TPS rests at ~16% idle stop and ~75% at WOT; map cleanly to 0..100%
                float calTps = ((rawTps - 16.0f) / (75.0f - 16.0f)) * 100.0f;
                s.throttlePct = Math.max(0f, Math.min(100f, calTps));
                return true;
            case "13":
                s.o2SensorsPresent = String.format(Locale.US, "B1:%s%s",
                        (b[0] & 0x01) != 0 ? "S1 " : "", (b[0] & 0x02) != 0 ? "S2" : "");
                return true;
            case "14": s.o2Bank1S1V = b[0] / 200f; return true;
            case "15": s.o2Bank1S2V = b[0] / 200f; return true;
            case "1C":
                s.obdStandard = (b[0] == 6) ? "EOBD" : ("STD 0x" + Integer.toHexString(b[0]));
                return true;
            case "1F":
                if (b.length < 2) return false;
                s.engineRunTimeSec = (b[0] * 256) + b[1];
                return true;
            case "21":
                if (b.length < 2) return false;
                s.distWithMilKm = (b[0] * 256) + b[1];
                return true;
            case "2E": s.evapPurgePct = b[0] * 100f / 255f; return true;
            case "30": s.warmupsSinceClear = b[0]; return true;
            case "31":
                if (b.length < 2) return false;
                s.distSinceClearKm = (b[0] * 256) + b[1];
                return true;
            case "33": s.baroKpa = b[0]; return true;
            case "42":
                if (b.length < 2) return false;
                s.voltageV = ((b[0] * 256) + b[1]) / 1000f;
                return true;
            case "43":
                if (b.length < 2) return false;
                s.absLoadPct = ((b[0] * 256) + b[1]) * 100f / 255f;
                return true;
            case "45": s.relThrottlePct = b[0] * 100f / 255f; return true;
            default: return false;
        }
    }

    private void decodeReadiness(ObdSnapshot s, int b1, int b2, int b3) {
        int total = 0;
        int ready = 0;
        List<String> inc = new ArrayList<>();

        // Byte B: bits 0,1,2 supported; bits 4,5,6 incomplete
        String[] baseNames = {"Misfire", "FuelSys", "Comp"};
        for (int i = 0; i < 3; i++) {
            if ((b1 & (1 << i)) != 0) {
                total++;
                if ((b1 & (1 << (i + 4))) == 0) ready++;
                else inc.add(baseNames[i]);
            }
        }
        // Bytes C/D spark monitors: Bit0 Cat, Bit5 O2, Bit6 O2Htr
        int[] bits = {0, 5, 6};
        String[] sparkNames = {"Cat", "O2", "O2Htr"};
        for (int i = 0; i < bits.length; i++) {
            int mask = 1 << bits[i];
            if ((b2 & mask) != 0) {
                total++;
                if ((b3 & mask) == 0) ready++;
                else inc.add(sparkNames[i]);
            }
        }
        s.readyMonitorsCount = ready;
        s.totalMonitorsCount = total;
        s.readinessSummary = ready + "/" + total + " Ready"
                + (inc.isEmpty() ? " (All Pass)" : " (Pending: " + android.text.TextUtils.join(",", inc) + ")");
    }

    public void updateDerived(ObdSnapshot s, long nowMs) {
        s.timestampMs = nowMs;
        lastDeltaKm = 0f;
        lastDeltaFuelL = 0f;
        s.gear = estimateGear(s.rpm, s.speedKmh);

        if (s.coolantTempC > s.tripMaxCoolantC && s.coolantTempC > -100) {
            s.tripMaxCoolantC = s.coolantTempC;
        }
        if (s.voltageV > 1.0f && s.voltageV < s.tripMinVolt) {
            s.tripMinVolt = s.voltageV;
        }

        // Speed-density fuel flow (L/h)
        if (s.rpm > 200 && s.mapKpa > 0) {
            boolean dfco = (s.speedKmh >= 15 && s.rpm >= 1200 && s.throttlePct <= 2.5f && s.mapKpa <= 26);
            s.fuelCutOff = dfco;
            if (dfco) {
                s.fuelFlowLph = 0f;
            } else {
                float iatK = (s.intakeAirTempC > -100) ? (s.intakeAirTempC + 273.15f) : 303.15f;
                float imap = s.rpm * (s.mapKpa / iatK);
                float mafGs = (imap / 120.0f) * (veScalePct / 100.0f) * ENGINE_DISP_L * (28.97f / 8.31447f);
                float trimMult = 1.0f + ((s.stftPct + s.ltftPct) / 100.0f);
                trimMult = Math.max(0.75f, Math.min(1.25f, trimMult));
                float fuelGs = (mafGs / PETROL_AFR) * trimMult;
                s.fuelFlowLph = (fuelGs * 3.6f) / PETROL_DENSITY_G_PER_L;
            }
        } else {
            s.fuelCutOff = false;
            s.fuelFlowLph = 0f;
        }

        if (s.speedKmh >= 3 && s.fuelFlowLph > 0.02f) {
            s.instantKmPerL = Math.min(99.9f, s.speedKmh / s.fuelFlowLph);
            s.instantLPer100Km = Math.min(99.9f, (s.fuelFlowLph * 100f) / s.speedKmh);
        } else if (s.fuelCutOff && s.speedKmh >= 15) {
            s.instantKmPerL = 99.9f;
            s.instantLPer100Km = 0f;
        } else {
            s.instantKmPerL = 0f;
            s.instantLPer100Km = 0f;
        }

        // Trip integration + deltas for 35L tank & odometer
        if (lastIntegrationMs > 0 && s.ecuOnline) {
            float dtSec = (nowMs - lastIntegrationMs) / 1000.0f;
            if (dtSec > 0f && dtSec < 5.0f && s.rpm > 200) {
                float dKm = (s.speedKmh * dtSec) / 3600.0f;
                float dFuel = (s.fuelFlowLph * dtSec) / 3600.0f;
                lastDeltaKm = dKm;
                lastDeltaFuelL = dFuel;

                s.tripDistanceKm += dKm;
                s.tripFuelUsedL += dFuel;
                if (s.speedKmh >= 2) {
                    s.tripDriveSec += Math.round(dtSec);
                } else {
                    s.tripIdleSec += Math.round(dtSec);
                }
                if (s.tripFuelUsedL > 0.005f && s.tripDistanceKm > 0.02f) {
                    s.tripAvgKmPerL = Math.min(99.9f, s.tripDistanceKm / s.tripFuelUsedL);
                }
            }
        }
        lastIntegrationMs = nowMs;

        // 0-60 / 0-100 performance timer
        if (s.speedKmh <= 1 && "SLOW TO 0 TO ARM".equals(s.perfState)) {
            s.perfState = "ARMED (AT 0)";
        } else if (s.speedKmh >= 3 && "ARMED (AT 0)".equals(s.perfState)) {
            perfLaunchStartMs = nowMs;
            s.perfState = "RUNNING";
        } else if ("RUNNING".equals(s.perfState) && perfLaunchStartMs > 0) {
            float elapsed = (nowMs - perfLaunchStartMs) / 1000.0f;
            if (!perf60Captured && s.speedKmh >= 60) {
                s.zeroTo60Sec = elapsed;
                perf60Captured = true;
            }
            if (!perf100Captured && s.speedKmh >= 100) {
                s.zeroTo100Sec = elapsed;
                perf100Captured = true;
                s.perfState = "DONE";
            } else if (s.speedKmh == 0 && elapsed > 1.5f) {
                s.perfState = perf60Captured ? "DONE" : "ABORTED";
            }
        }

        evaluateMechanicHealth(s);
    }

    private void evaluateMechanicHealth(ObdSnapshot s) {
        int score = 100;
        List<String> alerts = new ArrayList<>();
        StringBuilder rpt = new StringBuilder();

        if (!s.ecuOnline) {
            s.mechanicScore = score;
            s.mechanicReport = "Waiting for ECU link (Ignition ON)...";
            s.alerts = alerts;
            return;
        }

        // 1. Electrical & Charging
        String elecLine;
        if (s.voltageV <= 1f) {
            elecLine = "Battery/Alt  : Reading...";
        } else if (s.rpm > 500) {
            if (s.voltageV < 13.0f) {
                score -= 20;
                alerts.add(String.format(Locale.US, "WEAK ALT %.1fV", s.voltageV));
                elecLine = String.format(Locale.US, "Charging     : WARN (%.1fV — Check alternator/belt)", s.voltageV);
            } else if (s.voltageV > 14.9f) {
                score -= 15;
                alerts.add(String.format(Locale.US, "OVERCHARGE %.1fV", s.voltageV));
                elecLine = String.format(Locale.US, "Charging     : WARN (%.1fV — High regulator)", s.voltageV);
            } else {
                elecLine = String.format(Locale.US, "Charging     : HEALTHY (%.2fV)", s.voltageV);
            }
        } else {
            if (s.voltageV < 11.7f) {
                score -= 20;
                alerts.add(String.format(Locale.US, "LOW BATTERY %.1fV", s.voltageV));
                elecLine = String.format(Locale.US, "Battery Rest : CRITICAL (%.2fV — Charge/Replace)", s.voltageV);
            } else if (s.voltageV < 12.1f) {
                score -= 8;
                elecLine = String.format(Locale.US, "Battery Rest : FAIR (%.2fV — Slightly low)", s.voltageV);
            } else {
                elecLine = String.format(Locale.US, "Battery Rest : GOOD (%.2fV)", s.voltageV);
            }
        }
        rpt.append(elecLine).append("\n");

        // 2. Thermal / Cooling
        String cltLine;
        if (s.coolantTempC <= -100) {
            cltLine = "Cooling Sys  : Reading...";
        } else if (s.coolantTempC >= coolantWarnC) {
            score -= 30;
            alerts.add("OVERHEAT " + s.coolantTempC + "C");
            cltLine = "Cooling Sys  : OVERHEAT (" + s.coolantTempC + "C — Check fan/coolant!)";
        } else if (s.coolantTempC < 60 && s.rpm > 3200) {
            score -= 5;
            alerts.add("COLD HIGH RPM (" + s.coolantTempC + "C)");
            cltLine = "Cooling Sys  : WARMING (" + s.coolantTempC + "C — Ease off throttle)";
        } else if (s.engineRunTimeSec > 600 && s.coolantTempC < 72) {
            score -= 10;
            cltLine = "Cooling Sys  : SLOW WARMUP (" + s.coolantTempC + "C — Check thermostat)";
        } else {
            cltLine = "Cooling Sys  : NORMAL (" + s.coolantTempC + "C, IAT " + s.intakeAirTempC + "C)";
        }
        rpt.append(cltLine).append("\n");

        // 3. Fuel Mixture (STFT + LTFT)
        float totalTrim = s.stftPct + s.ltftPct;
        String fuelLine;
        if (Math.abs(totalTrim) > 15f) {
            score -= 18;
            alerts.add(String.format(Locale.US, "TRIM ALERT %+.1f%%", totalTrim));
            fuelLine = String.format(Locale.US, "Fuel Mixture : WARN (%+.1f%% — Check vacuum/filter/injectors)", totalTrim);
        } else if (Math.abs(totalTrim) > 10f) {
            score -= 8;
            fuelLine = String.format(Locale.US, "Fuel Mixture : DRIFT (%+.1f%% STFT+LTFT)", totalTrim);
        } else {
            fuelLine = String.format(Locale.US, "Fuel Mixture : BALANCED (STFT %+.1f%%, LTFT %+.1f%%)", s.stftPct, s.ltftPct);
        }
        rpt.append(fuelLine).append("\n");

        // 4. Intake Vacuum (MAP) at idle
        String vacLine;
        if (s.rpm >= 600 && s.rpm <= 1050 && s.throttlePct < 18f && s.mapKpa > 0) {
            if (s.mapKpa > 48) {
                score -= 10;
                vacLine = "Idle Vacuum  : HIGH MAP (" + s.mapKpa + " kPa — Check vacuum/AC load)";
            } else {
                vacLine = "Idle Vacuum  : TIGHT (" + s.mapKpa + " kPa / Baro " + s.baroKpa + " kPa)";
            }
        } else {
            vacLine = "Intake MAP   : " + s.mapKpa + " kPa (Baro " + s.baroKpa + " kPa)";
        }
        rpt.append(vacLine).append("\n");

        // 5. DTCs & Shift & Service & Fuel Range
        if (s.milOn || s.dtcCount > 0 || !s.storedDtcs.isEmpty()) {
            score -= 25;
            alerts.add("MIL / " + Math.max(s.dtcCount, s.storedDtcs.size()) + " DTC");
            rpt.append("ECU Faults   : MIL ").append(s.milOn ? "ON" : "OFF")
                    .append(" (Stored: ").append(s.storedDtcs.size())
                    .append(", Pending: ").append(s.pendingDtcs.size()).append(")\n");
        } else {
            rpt.append("ECU Faults   : CLEAN (0 DTCs • Readiness ").append(s.readinessSummary).append(")\n");
        }

        if (!s.fuelCalibrated) {
            rpt.append("Fuel Tank    : Uncalibrated (ECM has no float PID — set Low E / Full)\n");
        } else if (s.fuelRemainingL <= 4.5f) {
            alerts.add(String.format(Locale.US, "LOW FUEL %.1fL", s.fuelRemainingL));
            rpt.append(String.format(Locale.US, "Fuel Tank    : LOW (%.1f L left, ~%d km)\n", s.fuelRemainingL, s.estimatedRangeKm));
        } else {
            rpt.append(String.format(Locale.US, "Fuel Tank    : %.1f / %.0f L (~%d km range)\n", s.fuelRemainingL, s.tankCapacityL, s.estimatedRangeKm));
        }

        if (s.oilDueInKm <= 0f || s.airFilterDueInKm <= 0f || s.majorServiceDueInKm <= 0f) {
            score -= 10;
            alerts.add(s.serviceAlertText);
        } else if (s.oilDueInKm <= 500f) {
            alerts.add(s.serviceAlertText);
        }
        rpt.append("Service      : ").append(s.serviceAlertText);

        if (s.rpm >= shiftRpmThreshold) {
            alerts.add("SHIFT (" + s.rpm + " RPM)");
        }

        s.mechanicScore = Math.max(0, Math.min(100, score));
        s.mechanicReport = rpt.toString();
        s.alerts = alerts;
    }

    private String estimateGear(int rpm, int speedKmh) {
        if (rpm < 300 || speedKmh < 2) return "N";
        float wheelRpmPerKmh = (1000f / 60f) / TIRE_CIRC_M;
        float actualRatio = rpm / (speedKmh * wheelRpmPerKmh * FINAL_DRIVE);
        int bestGear = 0;
        float bestErr = 999f;
        for (int i = 0; i < GEAR_RATIOS.length; i++) {
            float err = Math.abs(actualRatio - GEAR_RATIOS[i]) / GEAR_RATIOS[i];
            if (err < bestErr) {
                bestErr = err;
                bestGear = i + 1;
            }
        }
        return (bestErr <= 0.18f) ? String.valueOf(bestGear) : "-";
    }

    private List<String> decodeDtcs(String payloadHex) {
        List<String> out = new ArrayList<>();
        int start = 0;
        if (payloadHex.length() >= 6 && payloadHex.length() % 4 == 2) {
            start = 2;
        }
        for (int i = start; i + 4 <= payloadHex.length(); i += 4) {
            String word = payloadHex.substring(i, i + 4);
            if ("0000".equals(word)) continue;
            int first = Integer.parseInt(word.substring(0, 1), 16);
            char[] prefix = {'P', 'C', 'B', 'U'};
            char p = prefix[(first >> 2) & 0x3];
            int second = first & 0x3;
            String code = "" + p + second + word.substring(1);
            String desc = SUZUKI_DTC.get(code);
            out.add(desc != null ? (code + " — " + desc) : code);
        }
        return out;
    }

    private static int[] toBytes(String hex) {
        int n = hex.length() / 2;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
