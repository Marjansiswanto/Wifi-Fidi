package id.fidi.wifiscanner;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.List;

/** Local, append-only observation store for MO-CAIE cell measurements. */
public final class CellularAnchorDb extends SQLiteOpenHelper {
    public CellularAnchorDb(Context context) { super(context, "fidi_cellular_anchor.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE cell_observations (id INTEGER PRIMARY KEY AUTOINCREMENT, rat TEXT NOT NULL, operator_numeric TEXT, operator_name TEXT, mcc TEXT, mnc TEXT, cell_id TEXT, area_code TEXT, physical_id TEXT, channel INTEGER, registration_state TEXT, dbm INTEGER, rsrp INTEGER, rsrq INTEGER, sinr INTEGER, rssi INTEGER, observer_lat REAL, observer_lon REAL, observer_accuracy_m REAL, observed_at_ms INTEGER NOT NULL, radio_timestamp_ns INTEGER, source_api TEXT NOT NULL)");
        db.execSQL("CREATE INDEX idx_cell_obs_time ON cell_observations(observed_at_ms)");
        db.execSQL("CREATE INDEX idx_cell_obs_identity ON cell_observations(rat,operator_numeric,area_code,cell_id)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }

    public void save(List<CellularAnchorEngine.CellRecord> records, android.location.Location observer) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (CellularAnchorEngine.CellRecord r : records) {
                ContentValues v = new ContentValues();
                v.put("rat", r.rat); v.put("operator_numeric", r.operatorNumeric); v.put("operator_name", r.operatorName);
                v.put("mcc", r.mcc); v.put("mnc", r.mnc); v.put("cell_id", r.cellId); v.put("area_code", r.areaCode);
                v.put("physical_id", r.physicalId); putInt(v, "channel", r.channel); v.put("registration_state", r.registeredState);
                putInt(v, "dbm", r.dbm); putInt(v, "rsrp", r.rsrp); putInt(v, "rsrq", r.rsrq);
                putInt(v, "sinr", r.sinr); putInt(v, "rssi", r.rssi);
                if (observer != null) {
                    v.put("observer_lat", observer.getLatitude()); v.put("observer_lon", observer.getLongitude());
                    if (observer.hasAccuracy()) v.put("observer_accuracy_m", observer.getAccuracy());
                }
                v.put("observed_at_ms", r.observedAtMs); v.put("radio_timestamp_ns", r.radioTimestampNs);
                v.put("source_api", "Android TelephonyManager.getAllCellInfo");
                db.insertOrThrow("cell_observations", null, v);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private static void putInt(ContentValues values, String key, Integer value) {
        if (value == null) values.putNull(key); else values.put(key, value);
    }
    private static void putInt(ContentValues values, String key, String value) {
        if (value == null || value.isEmpty()) values.putNull(key);
        else try { values.put(key, Integer.parseInt(value)); } catch (NumberFormatException e) { values.putNull(key); }
    }
}
