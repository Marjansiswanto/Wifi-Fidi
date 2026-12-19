package id.fidi.wifiscanner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.location.*;
import android.net.wifi.*;
import android.os.*;
import android.provider.Settings;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WifiManager wifi;
    private LocationManager locationManager;
    private WebView web;
    private TextView status, locationText, summary;
    private LinearLayout results;
    private final ArrayList<ScanResult> rows = new ArrayList<>();
    private Location fix;
    private ScanDb db;
    private BroadcastReceiver receiver;
    private boolean lastScanFresh = false;
    private long lastScanWallTime = 0L;
    private String locationProvider = "unavailable";
    private static final int REQ_PERM = 41, REQ_EXPORT = 42;
    private final SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        wifi = (WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
        locationManager = (LocationManager)getSystemService(LOCATION_SERVICE);
        db = new ScanDb(this);
        buildUi();
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                readResults(i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false));
            }
        };
        IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, filter);
        requestNeededPermissions();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff1f5f9);
        root.setPadding(10, 10, 10, 6);
        TextView title = new TextView(this);
        title.setText("FIDI-SCIE WiFi Radar Map"); title.setTextSize(21);
        title.setTypeface(null, 1); title.setTextColor(0xff12304a); root.addView(title);
        status = new TextView(this); status.setText("Memeriksa izin dan sensor..."); status.setTextSize(12); root.addView(status);
        locationText = new TextView(this); locationText.setText("GNSS: menunggu fix"); locationText.setTextSize(12); root.addView(locationText);
        LinearLayout buttons = new LinearLayout(this);
        Button scan = new Button(this); scan.setText("SCAN WIFI"); scan.setOnClickListener(v -> startScan());
        Button locate = new Button(this); locate.setText("GNSS"); locate.setOnClickListener(v -> startLocation());
        Button history = new Button(this); history.setText("RIWAYAT"); history.setOnClickListener(v -> showHistoryDialog());
        Button export = new Button(this); export.setText("CSV"); export.setOnClickListener(v -> chooseExport());
        buttons.addView(scan, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(locate, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(history, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(export, new LinearLayout.LayoutParams(0, -2, 1)); root.addView(buttons);
        web = new WebView(this);
        WebSettings ws = web.getSettings(); ws.setJavaScriptEnabled(true); ws.setDomStorageEnabled(true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() { @Override public void onPageFinished(WebView v, String u) { updateWeb(); } });
        web.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        web.loadUrl("file:///android_asset/map.html");
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1.2f));
        summary = new TextView(this); summary.setText("AP teramati: 0"); summary.setTypeface(null, 1); root.addView(summary);
        ScrollView scroll = new ScrollView(this); results = new LinearLayout(this); results.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(results); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 0.8f));
        setContentView(root); renderResults();
    }

    private class AndroidBridge {
        @JavascriptInterface public void ready() { runOnUiThread(() -> updateWeb()); }
        @JavascriptInterface public void requestScan() { runOnUiThread(() -> startScan()); }
        @JavascriptInterface public void requestHistory() { runOnUiThread(() -> sendHistoryToWeb()); }
        @JavascriptInterface public void requestCurrentData() { runOnUiThread(() -> updateWeb()); }
    }

    private void requestNeededPermissions() {
        ArrayList<String> p = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (!p.isEmpty()) requestPermissions(p.toArray(new String[0]), REQ_PERM);
        else { status.setText("Siap. Aktifkan Wi-Fi dan Location, lalu scan."); startLocation(); }
    }
    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (r == REQ_PERM) { if (hasLocationPermission()) { status.setText("Izin tersedia. Menunggu GNSS dan Wi-Fi."); startLocation(); }
            else status.setText("Izin lokasi ditolak. Android memerlukan izin lokasi untuk hasil scan Wi-Fi."); }
    }
    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
               checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private void startLocation() {
        if (!hasLocationPermission()) return;
        try {
            boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            locationProvider = fine ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            if (!locationManager.isProviderEnabled(locationProvider)) {
                locationText.setText(fine ? "GNSS belum aktif. Aktifkan Location/GPS." : "Provider jaringan belum aktif; ini bukan fix GNSS."); return;
            }
            Location last = locationManager.getLastKnownLocation(locationProvider);
            if (last != null) updateFix(last);
            locationManager.requestLocationUpdates(locationProvider, 2000L, 2f, locationListener, Looper.getMainLooper());
        } catch (SecurityException e) { locationText.setText("Izin lokasi tidak mencukupi: " + e.getMessage()); }
          catch (Exception e) { locationText.setText("Lokasi: " + e.getMessage()); }
    }
    private final LocationListener locationListener = new LocationListener() { @Override public void onLocationChanged(Location l) { updateFix(l); } };
    private long fixAgeMs(Location l) {
        if (l == null) return -1L;
        long elapsed = l.getElapsedRealtimeNanos();
        if (elapsed > 0L) return Math.max(0L, (SystemClock.elapsedRealtimeNanos() - elapsed) / 1000000L);
        return Math.max(0L, System.currentTimeMillis() - l.getTime());
    }
    private void updateFix(Location l) {
        fix = new Location(l); locationProvider = l.getProvider() == null ? "unknown" : l.getProvider();
        long age = fixAgeMs(l);
        String kind = LocationManager.GPS_PROVIDER.equals(locationProvider) ? "GNSS/GPS" : "NETWORK (bukan GNSS)";
        locationText.setText(String.format(Locale.US, "%s: %.6f, %.6f | ±%s m | usia fix %d s",
            kind, l.getLatitude(), l.getLongitude(), l.hasAccuracy() ? String.format(Locale.US, "%.1f", l.getAccuracy()) : "N/A", age < 0 ? -1 : age / 1000));
        updateWeb();
    }
    private void startScan() {
        if (!hasLocationPermission()) { requestNeededPermissions(); return; }
        if (!wifi.isWifiEnabled()) { status.setText("Wi-Fi belum aktif. Aktifkan Wi-Fi lalu ulangi."); startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); return; }
        if (Build.VERSION.SDK_INT >= 28 && !locationManager.isLocationEnabled()) { status.setText("Location Android belum aktif."); startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); return; }
        status.setText("Meminta scan kepada Android...");
        boolean accepted = wifi.startScan();
        if (!accepted) { status.setText("Permintaan scan tidak diterima; hasil berikut mungkin cache."); readResults(false); }
    }
    private void readResults(boolean fresh) {
        if (!hasLocationPermission()) return;
        try {
            List<ScanResult> found = wifi.getScanResults(); rows.clear(); if (found != null) rows.addAll(found);
            Collections.sort(rows, (a, b) -> Integer.compare(b.level, a.level));
            long now = System.currentTimeMillis(); lastScanFresh = fresh; lastScanWallTime = now;
            db.saveBatch(rows, fix, now, fresh);
            status.setText((fresh ? "SCAN BARU DILAPORKAN ANDROID" : "DATA TERAKHIR / MUNGKIN CACHED") + " · " + stamp.format(new Date(now)));
            renderResults(); updateWeb();
        } catch (SecurityException e) { status.setText("Android menolak akses hasil scan: " + e.getMessage()); }
    }
    private int channel(int f) {
        if (f >= 2412 && f <= 2472) return (f - 2407) / 5;
        if (f == 2484) return 14;
        if (f >= 5000 && f < 5900) return (f - 5000) / 5;
        if (f >= 5955 && f <= 7115) return (f - 5950) / 5;
        return 0;
    }
    private String band(int f) { if (f >= 2400 && f < 2500) return "2.4 GHz"; if (f >= 4900 && f < 5925) return "5 GHz"; if (f >= 5925 && f <= 7125) return "6 GHz"; return "Unknown"; }
    private long radioAgeMs(ScanResult r) {
        if (r == null || r.timestamp <= 0L) return -1L;
        return Math.max(0L, (SystemClock.elapsedRealtimeNanos() / 1000L - r.timestamp) / 1000L);
    }
    private void renderResults() {
        results.removeAllViews(); summary.setText("AP teramati: " + rows.size() + " | Data dari WifiManager");
        if (rows.isEmpty()) { TextView e = new TextView(this); e.setText("NO DATA — tekan SCAN WIFI."); e.setPadding(8, 18, 8, 18); results.addView(e); return; }
        int n = 1;
        for (ScanResult r : rows) {
            LinearLayout card = new LinearLayout(this); card.setOrientation(1); card.setPadding(10, 8, 10, 8); card.setBackgroundColor(0xffffffff);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, 4, 0, 4); results.addView(card, lp);
            String ssid = r.SSID == null || r.SSID.isEmpty() ? "<Hidden SSID>" : r.SSID;
            line(card, String.format(Locale.US, "%02d  %s", n++, ssid), true);
            line(card, "BSSID: " + safe(r.BSSID), false);
            line(card, "RSSI: " + r.level + " dBm | " + band(r.frequency) + " | " + r.frequency + " MHz", false);
            line(card, "Channel: " + (channel(r.frequency) == 0 ? "N/A" : channel(r.frequency)), false);
            line(card, "Security: " + safe(r.capabilities), false);
            long age = radioAgeMs(r); line(card, "Usia hasil radio: " + (age >= 0 ? (age / 1000.0) + " detik" : "N/A"), false);
            line(card, "Batch: " + (lastScanFresh ? "fresh broadcast" : "cached / belum terkonfirmasi"), false);
        }
    }
    private void line(LinearLayout p, String t, boolean h) { TextView v = new TextView(this); v.setText(t); v.setTextSize(h ? 15 : 12); v.setTextColor(h ? 0xff17324d : 0xff425466); if (h) v.setTypeface(null, 1); p.addView(v); }
    private String safe(String s) { return s == null ? "N/A" : s; }

    private JSONObject currentFixJson() throws Exception {
        JSONObject j = new JSONObject();
        if (fix == null) { j.put("valid", false); return j; }
        j.put("valid", true); j.put("lat", fix.getLatitude()); j.put("lon", fix.getLongitude());
        j.put("provider", locationProvider); j.put("accuracyM", fix.hasAccuracy() ? fix.getAccuracy() : JSONObject.NULL);
        j.put("fixTimeMs", fix.getTime()); j.put("fixAgeMs", fixAgeMs(fix));
        j.put("isGpsProvider", LocationManager.GPS_PROVIDER.equals(locationProvider));
        return j;
    }
    private void updateWeb() {
        if (web == null) return;
        try {
            JSONArray aps = new JSONArray();
            for (ScanResult r : rows) {
                JSONObject a = new JSONObject(); a.put("ssid", r.SSID == null ? "" : r.SSID); a.put("bssid", r.BSSID == null ? "" : r.BSSID);
                a.put("rssi", r.level); a.put("freq", r.frequency); a.put("channel", channel(r.frequency));
                a.put("ageMs", radioAgeMs(r)); a.put("fresh", lastScanFresh); a.put("capabilities", safe(r.capabilities)); aps.put(a);
            }
            JSONObject batch = new JSONObject(); batch.put("observedAtMs", lastScanWallTime); batch.put("fresh", lastScanFresh);
            batch.put("source", "WifiManager.getScanResults");
            String script = "window.receiveAndroidData(" + aps.toString() + "," + currentFixJson().toString() + "," + batch.toString() + ");";
            web.post(() -> web.evaluateJavascript(script, null));
        } catch (Exception e) { status.setText("Gagal mengirim data ke WebView: " + e.getMessage()); }
    }
    private void chooseExport() {
        if (rows.isEmpty()) { status.setText("NO DATA — tidak ada hasil untuk diekspor."); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE, "fidi_wifi_survey_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv");
        startActivityForResult(i, REQ_EXPORT);
    }
    @Override protected void onActivityResult(int r, int c, Intent d) {
        super.onActivityResult(r, c, d);
        if (r == REQ_EXPORT && c == RESULT_OK && d != null && d.getData() != null) {
            try (OutputStream out = getContentResolver().openOutputStream(d.getData()); OutputStreamWriter w = new OutputStreamWriter(out, "UTF-8")) {
                w.write("source,batch_status,ssid,bssid,rssi_dbm,frequency_mhz,band,channel,capabilities,observation_lat,observation_lon,location_provider,gnss_accuracy_m,fix_time_ms,fix_age_ms,radio_age_ms,observed_at_ms,exported_at_utc\n");
                String exported = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());
                for (ScanResult x : rows) {
                    long age = radioAgeMs(x);
                    w.write(csv("Android WifiManager.getScanResults") + "," + csv(lastScanFresh ? "fresh_broadcast" : "cached_or_not_confirmed") + "," + csv(x.SSID) + "," + csv(x.BSSID) + "," + x.level + "," + x.frequency + "," + csv(band(x.frequency)) + "," + channel(x.frequency) + "," + csv(x.capabilities) + "," + (fix == null ? "" : fix.getLatitude()) + "," + (fix == null ? "" : fix.getLongitude()) + "," + csv(locationProvider) + "," + (fix != null && fix.hasAccuracy() ? fix.getAccuracy() : "") + "," + (fix == null ? "" : fix.getTime()) + "," + (fix == null ? "" : fixAgeMs(fix)) + "," + (age >= 0 ? age : "") + "," + lastScanWallTime + "," + csv(exported) + "\n");
                }
                w.flush(); status.setText("CSV tersimpan; metadata lokasi dan usia hasil radio disertakan.");
            } catch (Exception e) { status.setText("Ekspor gagal: " + e.getMessage()); }
        }
    }
    private String csv(String s) { if (s == null) s = ""; return "\"" + s.replace("\"", "\"\"") + "\""; }

    private void showHistoryDialog() {
        List<String> labels = db.recentBatches(50);
        if (labels.isEmpty()) { new AlertDialog.Builder(this).setTitle("Riwayat SQLite").setMessage("Belum ada batch pengamatan tersimpan.").setPositiveButton("TUTUP", null).show(); return; }
        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Riwayat pengamatan · 50 batch terakhir").setItems(items, (dialog, which) -> showBatchDetails(which)).setNegativeButton("TUTUP", null).show();
    }
    private void showBatchDetails(int index) {
        List<Long> ids = db.recentBatchIds(50); if (index < 0 || index >= ids.size()) return;
        String details = db.batchDetails(ids.get(index));
        new AlertDialog.Builder(this).setTitle("Detail batch SQLite").setMessage(details).setPositiveButton("OK", null).show();
    }
    private void sendHistoryToWeb() {
        try {
            JSONArray h = db.historyJson(50);
            web.evaluateJavascript("window.receiveHistory(" + h.toString() + ");", null);
        } catch (Exception e) { status.setText("Riwayat gagal dibaca: " + e.getMessage()); }
    }

    @Override protected void onDestroy() {
        super.onDestroy(); if (receiver != null) try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        if (locationManager != null) try { locationManager.removeUpdates(locationListener); } catch (Exception ignored) {}
        if (web != null) web.destroy(); if (db != null) db.close();
    }

    private static class ScanDb extends SQLiteOpenHelper {
        private static final int DB_VERSION = 4;
        ScanDb(Context c) { super(c, "fidi_wifi_survey.db", null, DB_VERSION); }
        @Override public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE scan_batches(id INTEGER PRIMARY KEY AUTOINCREMENT, observed_at INTEGER NOT NULL, ap_count INTEGER NOT NULL, scan_fresh INTEGER NOT NULL, location_provider TEXT, latitude REAL, longitude REAL, accuracy REAL, fix_time_ms INTEGER, fix_age_ms INTEGER)");
            d.execSQL("CREATE TABLE observations(id INTEGER PRIMARY KEY AUTOINCREMENT, batch_id INTEGER, ssid TEXT, bssid TEXT, rssi INTEGER, frequency INTEGER, capabilities TEXT, latitude REAL, longitude REAL, accuracy REAL, observed_at INTEGER NOT NULL, scan_fresh INTEGER NOT NULL DEFAULT 0, radio_age_ms INTEGER NOT NULL DEFAULT -1, location_provider TEXT, fix_time_ms INTEGER, fix_age_ms INTEGER)");
            d.execSQL("CREATE INDEX idx_observations_time ON observations(observed_at)"); d.execSQL("CREATE INDEX idx_observations_bssid ON observations(bssid)");
            d.execSQL("CREATE INDEX idx_observations_batch ON observations(batch_id)"); d.execSQL("CREATE INDEX idx_batches_time ON scan_batches(observed_at)");
        }
        private boolean hasColumn(SQLiteDatabase d, String table, String col) {
            try (Cursor c = d.rawQuery("PRAGMA table_info(" + table + ")", null)) { int n = c.getColumnIndex("name"); while (c.moveToNext()) if (col.equals(c.getString(n))) return true; }
            return false;
        }
        private void ensure(SQLiteDatabase d, String table, String col, String def) { if (!hasColumn(d, table, col)) d.execSQL("ALTER TABLE " + table + " ADD COLUMN " + col + " " + def); }
        @Override public void onUpgrade(SQLiteDatabase d, int oldVersion, int newVersion) {
            ensure(d, "observations", "scan_fresh", "INTEGER NOT NULL DEFAULT 0");
            ensure(d, "observations", "radio_age_ms", "INTEGER NOT NULL DEFAULT -1");
            ensure(d, "observations", "batch_id", "INTEGER");
            ensure(d, "observations", "location_provider", "TEXT");
            ensure(d, "observations", "fix_time_ms", "INTEGER");
            ensure(d, "observations", "fix_age_ms", "INTEGER");
            d.execSQL("CREATE TABLE IF NOT EXISTS scan_batches(id INTEGER PRIMARY KEY AUTOINCREMENT, observed_at INTEGER NOT NULL, ap_count INTEGER NOT NULL, scan_fresh INTEGER NOT NULL, location_provider TEXT, latitude REAL, longitude REAL, accuracy REAL, fix_time_ms INTEGER, fix_age_ms INTEGER)");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_observations_time ON observations(observed_at)");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_observations_bssid ON observations(bssid)");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_observations_batch ON observations(batch_id)");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_batches_time ON scan_batches(observed_at)");
        }
        void saveBatch(List<ScanResult> list, Location loc, long t, boolean fresh) {
            SQLiteDatabase d = getWritableDatabase(); d.beginTransaction();
            try {
                String provider = loc == null ? "unavailable" : loc.getProvider();
                long fixTime = loc == null ? 0L : loc.getTime();
                long fixAge = -1L;
                if (loc != null) { long elapsed = loc.getElapsedRealtimeNanos(); fixAge = elapsed > 0 ? Math.max(0L, (SystemClock.elapsedRealtimeNanos() - elapsed) / 1000000L) : Math.max(0L, System.currentTimeMillis() - fixTime); }
                android.content.ContentValues b = new android.content.ContentValues(); b.put("observed_at", t); b.put("ap_count", list.size()); b.put("scan_fresh", fresh ? 1 : 0); b.put("location_provider", provider); b.put("fix_time_ms", fixTime); b.put("fix_age_ms", fixAge);
                if (loc != null) { b.put("latitude", loc.getLatitude()); b.put("longitude", loc.getLongitude()); if (loc.hasAccuracy()) b.put("accuracy", loc.getAccuracy()); }
                long batchId = d.insertOrThrow("scan_batches", null, b);
                for (ScanResult r : list) {
                    android.content.ContentValues v = new android.content.ContentValues(); v.put("batch_id", batchId); v.put("ssid", r.SSID); v.put("bssid", r.BSSID); v.put("rssi", r.level); v.put("frequency", r.frequency); v.put("capabilities", r.capabilities);
                    if (loc != null) { v.put("latitude", loc.getLatitude()); v.put("longitude", loc.getLongitude()); if (loc.hasAccuracy()) v.put("accuracy", loc.getAccuracy()); }
                    v.put("observed_at", t); v.put("scan_fresh", fresh ? 1 : 0); v.put("radio_age_ms", r.timestamp > 0 ? Math.max(0L, (SystemClock.elapsedRealtimeNanos() / 1000L - r.timestamp) / 1000L) : -1L);
                    v.put("location_provider", provider); v.put("fix_time_ms", fixTime); v.put("fix_age_ms", fixAge); d.insertOrThrow("observations", null, v);
                }
                d.setTransactionSuccessful();
            } finally { d.endTransaction(); }
        }
        List<Long> recentBatchIds(int limit) {
            ArrayList<Long> out = new ArrayList<>(); try (Cursor c = getReadableDatabase().rawQuery("SELECT id FROM scan_batches ORDER BY observed_at DESC LIMIT ?", new String[]{String.valueOf(limit)})) { while (c.moveToNext()) out.add(c.getLong(0)); } return out;
        }
        List<String> recentBatches(int limit) {
            ArrayList<String> out = new ArrayList<>(); try (Cursor c = getReadableDatabase().rawQuery("SELECT id,observed_at,ap_count,scan_fresh,location_provider FROM scan_batches ORDER BY observed_at DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
                while (c.moveToNext()) { String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(c.getLong(1))); out.add("#" + c.getLong(0) + " · " + when + " · " + c.getInt(2) + " AP · " + (c.getInt(3) == 1 ? "fresh" : "cached/unknown") + " · " + c.getString(4)); }
            } return out;
        }
        String batchDetails(long id) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT observed_at,ap_count,scan_fresh,location_provider,latitude,longitude,accuracy,fix_age_ms FROM scan_batches WHERE id=?", new String[]{String.valueOf(id)})) {
                if (!c.moveToFirst()) return "Batch tidak ditemukan.";
                String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(c.getLong(0)));
                return "Waktu observasi: " + when + "\nAP: " + c.getInt(1) + "\nStatus scan: " + (c.getInt(2) == 1 ? "fresh broadcast" : "cached / belum terkonfirmasi") + "\nProvider lokasi: " + c.getString(3) + "\nKoordinat pengamat: " + (c.isNull(4) ? "N/A" : c.getDouble(4) + ", " + c.getDouble(5)) + "\nAkurasi: " + (c.isNull(6) ? "N/A" : c.getDouble(6) + " m") + "\nUsia fix: " + c.getLong(7) + " ms\n\nKoordinat adalah posisi perangkat saat observasi, bukan lokasi pemancar Wi-Fi.";
            }
        }
        JSONArray historyJson(int limit) throws Exception {
            JSONArray a = new JSONArray(); try (Cursor c = getReadableDatabase().rawQuery("SELECT id,observed_at,ap_count,scan_fresh,location_provider,latitude,longitude,accuracy,fix_age_ms FROM scan_batches ORDER BY observed_at DESC LIMIT ?", new String[]{String.valueOf(limit)})) {
                while (c.moveToNext()) { JSONObject j = new JSONObject(); j.put("id", c.getLong(0)); j.put("observedAtMs", c.getLong(1)); j.put("apCount", c.getInt(2)); j.put("fresh", c.getInt(3) == 1); j.put("provider", c.getString(4)); j.put("lat", c.isNull(5) ? JSONObject.NULL : c.getDouble(5)); j.put("lon", c.isNull(6) ? JSONObject.NULL : c.getDouble(6)); j.put("accuracyM", c.isNull(7) ? JSONObject.NULL : c.getDouble(7)); j.put("fixAgeMs", c.getLong(8)); a.put(j); }
            } return a;
        }
    }
}
