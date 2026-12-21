package id.fidi.wifiscanner;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.CellIdentity;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * FIDI-SCIE MO-CAIE (read-only Android cellular observation adapter).
 * Collects cell records exposed by Android's public Telephony APIs.
 * It does not force network scans or claim that all nearby operators are visible.
 */
public final class CellularAnchorEngine {
    private CellularAnchorEngine() {}

    public static final class CellRecord {
        public String rat = "UNKNOWN";
        public String operatorNumeric = "";
        public String mcc = "";
        public String mnc = "";
        public String cellId = "";
        public String areaCode = "";
        public String physicalId = "";
        public String channel = "";
        public String registeredState = "NON_SERVING";
        public String operatorName = "";
        public Integer dbm;
        public Integer rsrp;
        public Integer rsrq;
        public Integer sinr;
        public Integer rssi;
        public long observedAtMs;
        public long radioTimestampNs;

        public String stableKey() {
            return rat + "|" + operatorNumeric + "|" + areaCode + "|" + cellId + "|" + physicalId + "|" + channel;
        }

        public String displayLine() {
            return String.format(Locale.US,
                    "%s | %s | MCC/MNC %s/%s | Cell %s | Area %s | %s | %s dBm",
                    rat, operatorName.isEmpty() ? "Operator N/A" : operatorName,
                    mcc, mnc, cellId, areaCode, registeredState,
                    dbm == null ? "N/A" : dbm.toString());
        }
    }

    public static List<CellRecord> collect(Context context) throws SecurityException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw new UnsupportedOperationException("Pengumpulan MO-CAIE memerlukan Android 10/API 29 atau lebih baru.");
        }
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Izin lokasi presisi diperlukan untuk membaca identitas cell.");
        }
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) throw new IllegalStateException("TelephonyManager tidak tersedia pada perangkat ini.");

        List<CellInfo> cells = tm.getAllCellInfo();
        List<CellRecord> out = new ArrayList<>();
        if (cells == null) return out;
        long now = System.currentTimeMillis();
        for (CellInfo info : cells) {
            if (info == null) continue;
            CellRecord r = new CellRecord();
            r.observedAtMs = now;
            r.radioTimestampNs = info.getTimeStamp();
            r.registeredState = info.isRegistered() ? "SERVING_OR_REGISTERED" : "NEIGHBOR_OR_NON_REGISTERED";

            if (info instanceof CellInfoLte) {
                CellInfoLte ci = (CellInfoLte) info;
                CellIdentityLte id = ci.getCellIdentity();
                r.operatorName = alphaName(id);
                CellSignalStrengthLte ss = ci.getCellSignalStrength();
                r.rat = "LTE"; r.cellId = intText(id.getCi()); r.areaCode = intText(id.getTac());
                r.mcc = nullText(id.getMccString()); r.mnc = nullText(id.getMncString());
                r.physicalId = intText(id.getPci()); r.channel = intText(id.getEarfcn());
                r.dbm = validSignal(ss.getDbm()); r.rsrp = validSignal(ss.getRsrp());
                r.rsrq = validSignal(ss.getRsrq()); r.sinr = validSignal(ss.getRssnr());
            } else if (info instanceof CellInfoWcdma) {
                CellInfoWcdma ci = (CellInfoWcdma) info;
                CellIdentityWcdma id = ci.getCellIdentity();
                r.operatorName = alphaName(id);
                CellSignalStrengthWcdma ss = ci.getCellSignalStrength();
                r.rat = "WCDMA"; r.cellId = intText(id.getCid()); r.areaCode = intText(id.getLac());
                r.mcc = nullText(id.getMccString()); r.mnc = nullText(id.getMncString());
                r.physicalId = intText(id.getPsc()); r.channel = intText(id.getUarfcn());
                r.dbm = validSignal(ss.getDbm());
            } else if (info instanceof CellInfoGsm) {
                CellInfoGsm ci = (CellInfoGsm) info;
                CellIdentityGsm id = ci.getCellIdentity();
                r.operatorName = alphaName(id);
                CellSignalStrengthGsm ss = ci.getCellSignalStrength();
                r.rat = "GSM"; r.cellId = intText(id.getCid()); r.areaCode = intText(id.getLac());
                r.mcc = nullText(id.getMccString()); r.mnc = nullText(id.getMncString());
                r.physicalId = intText(id.getBsic()); r.channel = intText(id.getArfcn());
                r.dbm = validSignal(ss.getDbm()); r.rssi = validSignal(ss.getDbm());
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info instanceof CellInfoNr) {
                CellInfoNr ci = (CellInfoNr) info;
                CellIdentityNr id = (CellIdentityNr) ci.getCellIdentity();
                r.operatorName = alphaName(id);
                CellSignalStrengthNr ss = (CellSignalStrengthNr) ci.getCellSignalStrength();
                r.rat = "NR_5G"; r.cellId = longText(id.getNci()); r.areaCode = intText(id.getTac());
                r.mcc = nullText(id.getMccString()); r.mnc = nullText(id.getMncString());
                r.physicalId = intText(id.getPci()); r.channel = intText(id.getNrarfcn());
                r.dbm = validSignal(ss.getDbm()); r.rsrp = validSignal(ss.getSsRsrp());
                r.rsrq = validSignal(ss.getSsRsrq()); r.sinr = validSignal(ss.getSsSinr());
            } else {
                r.rat = info.getClass().getSimpleName();
                CellIdentity id = info.getCellIdentity();
                if (id != null) {
                    r.operatorName = alphaName(id);
                }
                CellSignalStrength ss = info.getCellSignalStrength();
                if (ss != null) r.dbm = validSignal(ss.getDbm());
            }
            r.operatorNumeric = (r.mcc + r.mnc).trim();
            if (r.operatorName.isEmpty()) r.operatorName = "Unknown / not exposed";
            out.add(r);
        }
        return out;
    }

    private static String alphaName(CellIdentity id) {
        CharSequence name = id.getOperatorAlphaLong();
        return name == null ? "" : name.toString();
    }
    private static Integer validSignal(int value) { return value == Integer.MAX_VALUE ? null : value; }
    private static String intText(int value) { return value == Integer.MAX_VALUE || value < 0 ? "" : Integer.toString(value); }
    private static String longText(long value) { return value < 0 ? "" : Long.toString(value); }
    private static String nullText(String value) { return value == null ? "" : value; }
}
