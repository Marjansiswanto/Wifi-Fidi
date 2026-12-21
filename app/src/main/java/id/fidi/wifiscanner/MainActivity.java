package id.fidi.wifiscanner;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.location.*;
import android.net.wifi.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WifiManager wifi; private LocationManager locationManager; private WebView mapView;
    private TextView status, summary, locationText; private LinearLayout results;
    private final ArrayList<ScanResult> rows=new ArrayList<>(); private Location fix;
    private ScanDb db; private CellularAnchorDb cellularDb; private TextView cellularSummary; private LinearLayout cellularResults; private BroadcastReceiver receiver; private Button scanButton; private boolean lastScanFresh=false; private long lastScanWallTime=0;
    private static final int REQ_PERM=41, REQ_EXPORT=42;
    private String locationProvider=LocationManager.GPS_PROVIDER;
    private final SimpleDateFormat stamp=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US);

    @Override public void onCreate(Bundle b){super.onCreate(b); wifi=(WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE); locationManager=(LocationManager)getSystemService(LOCATION_SERVICE); db=new ScanDb(this); cellularDb=new CellularAnchorDb(this); buildUi();
        receiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){readResults(i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED,false));}};
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),Context.RECEIVER_NOT_EXPORTED); else registerReceiver(receiver,new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        requestNeededPermissions();
    }
    private void buildUi(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xfff1f5f9);root.setPadding(12,12,12,8);
        TextView title=new TextView(this);title.setText("FIDI-SCIE WiFi Radar Map");title.setTextSize(22);title.setTypeface(null,1);title.setTextColor(0xff12304a);root.addView(title);
        status=new TextView(this);status.setText("Memeriksa izin dan sensor...");status.setTextSize(13);status.setPadding(0,8,0,4);root.addView(status);
        locationText=new TextView(this);locationText.setText("GNSS: menunggu posisi");locationText.setTextSize(12);root.addView(locationText);
        LinearLayout buttons=new LinearLayout(this);scanButton=new Button(this);scanButton.setText("SCAN WIFI");scanButton.setOnClickListener(v->startScan());Button locate=new Button(this);locate.setText("POSISI SAYA");locate.setOnClickListener(v->startLocation());Button export=new Button(this);export.setText("EKSPOR CSV");export.setOnClickListener(v->chooseExport());buttons.addView(scanButton,new LinearLayout.LayoutParams(0,-2,1));buttons.addView(locate,new LinearLayout.LayoutParams(0,-2,1));buttons.addView(export,new LinearLayout.LayoutParams(0,-2,1));root.addView(buttons);Button cellScan=new Button(this);cellScan.setText("SCAN CELLULAR / BTS");cellScan.setOnClickListener(v->scanCellular());root.addView(cellScan);
        mapView=new WebView(this);mapView.getSettings().setJavaScriptEnabled(true);mapView.getSettings().setDomStorageEnabled(true);mapView.setWebChromeClient(new WebChromeClient());mapView.setWebViewClient(new WebViewClient(){@Override public void onPageFinished(WebView view,String url){updateMap();}});mapView.addJavascriptInterface(new Object(){@JavascriptInterface public void ready(){}},"AndroidBridge");mapView.loadUrl("file:///android_asset/map.html");root.addView(mapView,new LinearLayout.LayoutParams(-1,0,1.15f));
        summary=new TextView(this);summary.setText("AP teramati: 0");summary.setTextSize(14);summary.setTypeface(null,1);root.addView(summary);
        ScrollView scroll=new ScrollView(this);results=new LinearLayout(this);results.setOrientation(LinearLayout.VERTICAL);scroll.addView(results);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));cellularSummary=new TextView(this);cellularSummary.setText("MO-CAIE: belum ada observasi cellular");cellularSummary.setTextSize(14);cellularSummary.setTypeface(null,1);root.addView(cellularSummary);ScrollView cellScroll=new ScrollView(this);cellularResults=new LinearLayout(this);cellularResults.setOrientation(LinearLayout.VERTICAL);cellScroll.addView(cellularResults);root.addView(cellScroll,new LinearLayout.LayoutParams(-1,0,0.75f));setContentView(root);render();
    }
    private void requestNeededPermissions(){ArrayList<String> p=new ArrayList<>();if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)p.add(Manifest.permission.ACCESS_FINE_LOCATION);if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)p.add(Manifest.permission.ACCESS_COARSE_LOCATION);if(!p.isEmpty())requestPermissions(p.toArray(new String[0]),REQ_PERM);else{status.setText("Siap. Aktifkan Wi-Fi dan Location, lalu scan.");startLocation();}}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==REQ_PERM){if(hasLocationPermission()){status.setText("Izin tersedia. Menunggu GNSS dan Wi-Fi.");startLocation();}else status.setText("Izin lokasi ditolak. Scan Wi-Fi memerlukan izin lokasi pada Android ini.");}}
    private boolean hasLocationPermission(){return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    private boolean hasCellularPermissions(){return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.READ_PHONE_STATE)==PackageManager.PERMISSION_GRANTED;}
    private void startLocation(){
        if(!hasLocationPermission())return;
        try{
            boolean fine=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
            locationProvider=fine?LocationManager.GPS_PROVIDER:LocationManager.NETWORK_PROVIDER;
            if(!locationManager.isProviderEnabled(locationProvider)){
                locationText.setText(fine?"GNSS belum aktif. Aktifkan Location/GPS Android.":"Provider lokasi jaringan belum aktif.");
                return;
            }
            Location last=locationManager.getLastKnownLocation(locationProvider);
            if(last!=null)updateFix(last);
            locationManager.requestLocationUpdates(locationProvider,2000,2f,locationListener,Looper.getMainLooper());
        }catch(SecurityException e){locationText.setText("Izin lokasi tidak mencukupi: "+e.getMessage());}
        catch(Exception e){locationText.setText("Lokasi: "+e.getMessage());}
    }
    private final LocationListener locationListener=new LocationListener(){@Override public void onLocationChanged(Location l){updateFix(l);}};
    private void updateFix(Location l){fix=new Location(l);locationText.setText(String.format(Locale.US,"GNSS: %.6f, %.6f | akurasi %s",l.getLatitude(),l.getLongitude(),l.hasAccuracy()?String.format(Locale.US,"%.1f m",l.getAccuracy()):"N/A"));updateMap();}
    private void startScan(){if(!hasLocationPermission()){requestNeededPermissions();return;}if(!wifi.isWifiEnabled()){status.setText("Wi-Fi belum aktif. Aktifkan Wi-Fi lalu ulangi.");startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));return;}if(Build.VERSION.SDK_INT>=28&&!locationManager.isLocationEnabled()){status.setText("Location Android belum aktif.");startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));return;}status.setText("Meminta scan kepada Android...");boolean accepted=wifi.startScan();if(!accepted){status.setText("Permintaan scan tidak diterima. Membaca hasil terakhir yang tersedia.");readResults(false);}}
    private void readResults(boolean fresh){if(!hasLocationPermission())return;try{List<ScanResult> found=wifi.getScanResults();rows.clear();if(found!=null)rows.addAll(found);Collections.sort(rows,(a,b)->Integer.compare(b.level,a.level));long now=System.currentTimeMillis();lastScanFresh=fresh;lastScanWallTime=now;db.save(rows,fix,now,fresh);status.setText((fresh?"SCAN BARU DILAPORKAN ANDROID":"DATA TERAKHIR / MUNGKIN CACHED")+" · "+stamp.format(new Date(now)));render();updateMap();}catch(SecurityException e){status.setText("Android menolak akses hasil scan: "+e.getMessage());}}
    private void scanCellular(){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q){status.setText("MO-CAIE memerlukan Android 10/API 29 atau lebih baru.");return;}
        if(!hasCellularPermissions()){requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.READ_PHONE_STATE},REQ_PERM);status.setText("Berikan izin lokasi presisi dan status telepon, lalu tekan SCAN CELLULAR / BTS kembali.");return;}
        try{
            List<CellularAnchorEngine.CellRecord> cells=CellularAnchorEngine.collect(this);
            cellularDb.save(cells,fix);
            cellularResults.removeAllViews();
            cellularSummary.setText("MO-CAIE | Cell dilaporkan Android: "+cells.size()+" | Serving/registered: "+countRegistered(cells)+" | Non-registered: "+(cells.size()-countRegistered(cells)));
            if(cells.isEmpty()){line(cellularResults,"Tidak ada cell info yang dilaporkan modem/API saat ini. Ini bukan bukti tidak ada BTS di sekitar.",false);}
            for(CellularAnchorEngine.CellRecord r:cells){
                line(cellularResults,r.displayLine(),true);
                line(cellularResults,"Physical ID: "+r.physicalId+" | Channel: "+r.channel+" | RSRP: "+val(r.rsrp)+" | RSRQ: "+val(r.rsrq)+" | SINR: "+val(r.sinr),false);
                line(cellularResults,"Observer GNSS: "+(fix==null?"belum tersedia":String.format(Locale.US,"%.6f, %.6f (±%.1f m)",fix.getLatitude(),fix.getLongitude(),fix.hasAccuracy()?fix.getAccuracy():-1)),false);
            }
            status.setText("Observasi cellular disimpan lokal. Sumber: Android Telephony API.");
        }catch(SecurityException e){status.setText("Izin cellular ditolak/tidak tersedia: "+e.getMessage());}
        catch(Exception e){status.setText("MO-CAIE gagal membaca cell info: "+e.getMessage());}
    }
    private int countRegistered(List<CellularAnchorEngine.CellRecord> cells){int n=0;for(CellularAnchorEngine.CellRecord r:cells)if("SERVING_OR_REGISTERED".equals(r.registeredState))n++;return n;}
    private String val(Integer v){return v==null?"N/A":v.toString();}
    private int channel(int f){if(f>=2412&&f<=2472)return(f-2407)/5;if(f==2484)return 14;if(f>=5000&&f<5900)return(f-5000)/5;if(f>=5955&&f<=7115)return(f-5950)/5;return 0;}
    private String band(int f){if(f>=2400&&f<2500)return"2.4 GHz";if(f>=4900&&f<5925)return"5 GHz";if(f>=5925&&f<=7125)return"6 GHz";return"Unknown";}
    private void render(){results.removeAllViews();summary.setText("AP teramati: "+rows.size()+" | Tidak ada filter SSID/RSSI");if(rows.isEmpty()){TextView e=new TextView(this);e.setText("NO DATA — tekan SCAN WIFI untuk meminta hasil terbaru dari Android.");e.setPadding(8,18,8,18);results.addView(e);return;}int n=1;for(ScanResult r:rows){LinearLayout card=new LinearLayout(this);card.setOrientation(1);card.setPadding(10,8,10,8);card.setBackgroundColor(0xffffffff);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,4,0,4);results.addView(card,lp);String s=(r.SSID==null||r.SSID.isEmpty())?"<Hidden SSID>":r.SSID;line(card,String.format(Locale.US,"%02d  %s",n++,s),true);line(card,"BSSID: "+safe(r.BSSID),false);line(card,"RSSI: "+r.level+" dBm | "+band(r.frequency)+" | "+r.frequency+" MHz",false);line(card,"Channel: "+(channel(r.frequency)==0?"N/A":channel(r.frequency)),false);long ageMs=scanAgeMs(r);line(card,"Security: "+safe(r.capabilities),false);line(card,"Usia hasil radio: "+(ageMs>=0?(ageMs/1000.0)+" detik":"tidak tersedia"),false);line(card,"Status batch: "+(lastScanFresh?"hasil baru dilaporkan Android":"hasil terakhir / mungkin cached"),false);line(card,"Lokasi: "+(fix==null?"Belum ada GNSS":"titik pengamatan HP"),false);}}
    private void line(LinearLayout p,String t,boolean h){TextView v=new TextView(this);v.setText(t);v.setTextSize(h?16:13);v.setTextColor(h?0xff17324d:0xff425466);if(h)v.setTypeface(null,1);p.addView(v);}
    private String safe(String s){return s==null?"N/A":s;}
    private long scanAgeMs(ScanResult r){if(r==null||r.timestamp<=0)return -1;long nowUs=SystemClock.elapsedRealtimeNanos()/1000L;return Math.max(0L,(nowUs-r.timestamp)/1000L);}
    private void updateMap(){
        if(mapView==null)return;
        final String lat=fix==null?"null":Double.toString(fix.getLatitude());
        final String lon=fix==null?"null":Double.toString(fix.getLongitude());
        final String acc=fix!=null&&fix.hasAccuracy()?Float.toString(fix.getAccuracy()):"null";
        JSONArray aps=new JSONArray();
        try{
            for(ScanResult r:rows){
                JSONObject item=new JSONObject();
                item.put("ssid",r.SSID==null?"":r.SSID);
                item.put("bssid",r.BSSID==null?"":r.BSSID);
                item.put("rssi",r.level);
                item.put("freq",r.frequency);
                item.put("channel",channel(r.frequency));
                item.put("ageMs",scanAgeMs(r));
                item.put("fresh",lastScanFresh);
                aps.put(item);
            }
        }catch(Exception e){status.setText("Gagal menyiapkan data peta: "+e.getMessage());return;}
        final String script="window.showData("+lat+","+lon+","+acc+","+aps.toString()+");";
        mapView.post(()->mapView.evaluateJavascript(script,null));
    }
    private void chooseExport(){if(rows.isEmpty()){status.setText("NO DATA — tidak ada hasil untuk diekspor.");return;}Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("text/csv");i.putExtra(Intent.EXTRA_TITLE,"fidi_wifi_survey_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+".csv");startActivityForResult(i,REQ_EXPORT);}
    @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==REQ_EXPORT&&c==RESULT_OK&&d!=null&&d.getData()!=null){try(OutputStream out=getContentResolver().openOutputStream(d.getData());OutputStreamWriter w=new OutputStreamWriter(out,"UTF-8")){w.write("source,scan_batch_status,ssid,bssid,rssi_dbm,frequency_mhz,band,channel,capabilities,observation_lat,observation_lon,gnss_accuracy_m,radio_result_age_ms,radio_observed_at_utc,exported_at_utc\n");SimpleDateFormat utc=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",Locale.US);utc.setTimeZone(TimeZone.getTimeZone("UTC"));String exported=utc.format(new Date());for(ScanResult x:rows){long age=scanAgeMs(x);String observed=age>=0?utc.format(new Date(System.currentTimeMillis()-age)):"";w.write(csv("Android WifiManager.getScanResults")+","+csv(lastScanFresh?"fresh_broadcast":"cached_or_not_confirmed")+","+csv(x.SSID)+","+csv(x.BSSID)+","+x.level+","+x.frequency+","+csv(band(x.frequency))+","+channel(x.frequency)+","+csv(x.capabilities)+","+(fix==null?"":fix.getLatitude())+","+(fix==null?"":fix.getLongitude())+","+(fix!=null&&fix.hasAccuracy()?fix.getAccuracy():"")+","+(age>=0?age:"")+","+csv(observed)+","+csv(exported)+"\n");}w.flush();status.setText("CSV berhasil disimpan pada lokasi yang Anda pilih. Status scan dan usia hasil radio disertakan.");}catch(Exception e){status.setText("Ekspor gagal: "+e.getMessage());}}}
    private String csv(String s){if(s==null)s="";return"\""+s.replace("\"","\"\"")+"\"";}
    @Override protected void onDestroy(){super.onDestroy();if(receiver!=null)try{unregisterReceiver(receiver);}catch(Exception ignored){}if(locationManager!=null)try{locationManager.removeUpdates(locationListener);}catch(Exception ignored){}if(db!=null)db.close();if(cellularDb!=null)cellularDb.close();}
    private static class ScanDb extends SQLiteOpenHelper{
        private static final int DB_VERSION=3;
        ScanDb(Context c){super(c,"fidi_wifi_survey.db",null,DB_VERSION);}
        @Override public void onCreate(SQLiteDatabase d){
            d.execSQL("CREATE TABLE observations(id INTEGER PRIMARY KEY AUTOINCREMENT, ssid TEXT, bssid TEXT, rssi INTEGER, frequency INTEGER, capabilities TEXT, latitude REAL, longitude REAL, accuracy REAL, observed_at INTEGER NOT NULL, scan_fresh INTEGER NOT NULL DEFAULT 0, radio_age_ms INTEGER NOT NULL DEFAULT -1)");
            d.execSQL("CREATE INDEX idx_observations_time ON observations(observed_at)");
            d.execSQL("CREATE INDEX idx_observations_bssid ON observations(bssid)");
        }
        private boolean hasColumn(SQLiteDatabase d,String column){
            try(Cursor c=d.rawQuery("PRAGMA table_info(observations)",null)){
                int name=c.getColumnIndex("name");
                while(c.moveToNext())if(column.equals(c.getString(name)))return true;
            }
            return false;
        }
        private void ensureColumn(SQLiteDatabase d,String column,String definition){
            if(!hasColumn(d,column))d.execSQL("ALTER TABLE observations ADD COLUMN "+column+" "+definition);
        }
        @Override public void onUpgrade(SQLiteDatabase d,int oldVersion,int newVersion){
            ensureColumn(d,"scan_fresh","INTEGER NOT NULL DEFAULT 0");
            ensureColumn(d,"radio_age_ms","INTEGER NOT NULL DEFAULT -1");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_observations_time ON observations(observed_at)");
            d.execSQL("CREATE INDEX IF NOT EXISTS idx_observations_bssid ON observations(bssid)");
        }
        void save(List<ScanResult> list,Location l,long t,boolean fresh){
            SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
            try{
                for(ScanResult r:list){
                    android.content.ContentValues v=new android.content.ContentValues();
                    v.put("ssid",r.SSID);v.put("bssid",r.BSSID);v.put("rssi",r.level);
                    v.put("frequency",r.frequency);v.put("capabilities",r.capabilities);
                    if(l!=null){v.put("latitude",l.getLatitude());v.put("longitude",l.getLongitude());if(l.hasAccuracy())v.put("accuracy",l.getAccuracy());}
                    v.put("observed_at",t);v.put("scan_fresh",fresh?1:0);
                    v.put("radio_age_ms",r.timestamp>0?Math.max(0L,(SystemClock.elapsedRealtimeNanos()/1000L-r.timestamp)/1000L):-1L);
                    d.insertOrThrow("observations",null,v);
                }
                d.setTransactionSuccessful();
            }finally{d.endTransaction();}
        }
    }
}
