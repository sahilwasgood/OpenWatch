package com.oc.watchclient;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class WatchService extends Service {
    static final String TAG = "OCWATCH";
    static final String PAYLOAD_URL = "https://sahilwasgood.github.io/OpenWatch/payloads.json";
    static final String PAYLOAD_FALLBACK = "http://127.0.0.1:8443/payloads.json";
    static final String RELEASES_API = "https://api.github.com/repos/sahilwasgood/OpenWatch/releases/latest";
    public static volatile String updateStatus = "not checked yet";
    static final String LOG_URL = "http://127.0.0.1:8443/log";
    public static volatile String fbState = "idle", nfState = "idle";
    public static volatile boolean running = false;
    public static volatile int fbBattery = -1, fbHr = -1, nfHr = -1;
    public static volatile int fbStepCount = -1, fbDistM = -1, fbCal = -1, fbTimingMin = -1, nfBattery = -1, fbStressMax = -1, fbSpo2 = -1, fbSleepMin = -1;
    public static volatile int nfStepCount = -1, nfDist = -1, nfCal = -1, nfSleepMin = -1, nfStressMax = -1;
    public static volatile long fbHrMs = 0, nfHrMs = 0, fbMeasuringUntil = 0;
    public static volatile int fbSpo2Val = -1, fbBpSys = -1, fbBpDia = -1;
    public static final int[] fbHrDay = new int[1440];
    public static final int[] fbStressHourly = new int[48];
    public static final int[] fbStepBuckets = new int[48];
    public static final List<int[]> fbSleepRecs = new ArrayList<>();
    static { java.util.Arrays.fill(fbHrDay, -1); java.util.Arrays.fill(fbStressHourly, -1); java.util.Arrays.fill(fbStepBuckets, -1); }
    public static boolean fbMeasuring() { return System.currentTimeMillis() < fbMeasuringUntil; }
    public static volatile boolean fbStressOn = false;
    public static final ArrayDeque<Integer> fbHrHist = new ArrayDeque<>();
    public static final ArrayDeque<FbStep> fbActions = new ArrayDeque<>();
    public static final ArrayDeque<NfStep> nfActions = new ArrayDeque<>();
    public static volatile boolean fbConnected = false, nfConnected = false;
    public static volatile boolean payloadFbEnabled = true, payloadNfEnabled = true;
    public static volatile boolean payloadOk = false;
    static boolean prefEnabled(Context s, String key, boolean payloadDefault) {
        try {
            android.content.SharedPreferences p = s.getSharedPreferences("engines", MODE_PRIVATE);
            if (p.contains(key)) return p.getBoolean(key, payloadDefault);
        } catch (Exception ignored) {}
        return payloadDefault;
    }
    public static volatile long lastPayloadFetchMs = 0;
    static volatile File logFile;

    // ---------------- log sink ----------------
    static final SimpleDateFormat TSF = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    static final java.util.concurrent.ExecutorService netExec = Executors.newSingleThreadExecutor();
    static synchronized void log(String tag, String s) {
        String line = TSF.format(new Date()) + " [" + tag + "] " + s;
        Log.d(TAG, line);
        try {
            if (logFile != null) {
                FileWriter w = new FileWriter(logFile, true);
                w.write(line + "\n"); w.close();
            }
        } catch (Exception ignored) {}
        netExec.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(LOG_URL).openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(3000); c.setReadTimeout(3000);
                try (OutputStream os = c.getOutputStream()) { os.write((line + "\n").getBytes(StandardCharsets.UTF_8)); }
                c.getResponseCode(); c.disconnect();
            } catch (Exception ignored) {}
        });
    }
    static String hex(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02X", x & 0xFF));
        return sb.toString();
    }
    static byte[] unhex(String s) {
        s = s == null ? "" : s.replaceAll("[^0-9a-fA-F]", "");
        if (s.length() % 2 == 1) s += "0";
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return o;
    }
    static int le16(byte[] b, int off) { return ((b[off + 1] & 0xFF) << 8) | (b[off] & 0xFF); }

    // ---------------- payloads ----------------
    static class FbStep { String name; int cmd; byte[] payload; int waitMs; }
    static class NfStep { String name; int id; byte[] payload; int waitMs; boolean timeSync; }
    static volatile List<FbStep> fbSteps = new ArrayList<>();
    static volatile List<FbStep> fbOnceSteps = new ArrayList<>();
    static volatile List<NfStep> nfSteps = new ArrayList<>();
    static volatile String payloadVersion = "";

    static int parseCmd(String s) {
        s = s.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) return Integer.parseInt(s.substring(2), 16);
        return Integer.parseInt(s);
    }
    static boolean fetchPayloads(String tag) {
        String[] urls = {PAYLOAD_URL, PAYLOAD_FALLBACK};
        Exception lastErr = null;
        for (String u : urls) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(4000);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String ln; while ((ln = r.readLine()) != null) sb.append(ln);
            }
            c.disconnect();
            JSONObject root = new JSONObject(sb.toString());
            payloadFbEnabled = root.optBoolean("firebolttEnabled", true);
            payloadNfEnabled = root.optBoolean("noiseEnabled", true);
            String ver = root.optString("version", "?") + "@" + sb.length();
            List<FbStep> fb = new ArrayList<>();
            JSONArray ja = root.optJSONArray("fireboltt");
            if (ja != null) for (int i = 0; i < ja.length(); i++) {
                JSONObject o = ja.getJSONObject(i);
                FbStep s = new FbStep();
                s.name = o.optString("name", "fb" + i);
                s.cmd = parseCmd(o.getString("cmd"));
                s.payload = unhex(o.optString("payload", ""));
                s.waitMs = o.optInt("waitMs", 800);
                fb.add(s);
            }
            List<NfStep> nf = new ArrayList<>();
            JSONArray na = root.optJSONArray("noisefit");
            if (na != null) for (int i = 0; i < na.length(); i++) {
                JSONObject o = na.getJSONObject(i);
                NfStep s = new NfStep();
                s.name = o.optString("name", "nf" + i);
                s.id = o.optInt("id", 0);
                s.timeSync = "timesync48".equals(s.name) || o.optBoolean("timeSync", false);
                s.payload = s.timeSync ? null : unhex(o.optString("payload", ""));
                s.waitMs = o.optInt("waitMs", 1000);
                nf.add(s);
            }
            List<FbStep> fbo = new ArrayList<>();
            JSONArray jo = root.optJSONArray("firebolttOnce");
            if (jo != null) for (int i = 0; i < jo.length(); i++) {
                JSONObject o = jo.getJSONObject(i);
                FbStep s = new FbStep();
                s.name = o.optString("name", "fbo" + i);
                s.cmd = parseCmd(o.getString("cmd"));
                s.payload = unhex(o.optString("payload", ""));
                s.waitMs = o.optInt("waitMs", 800);
                fbo.add(s);
            }
            boolean changed = !ver.equals(payloadVersion);
            payloadOk = true;
            lastPayloadFetchMs = System.currentTimeMillis();
            if (changed) {
                payloadVersion = ver;
                fbSteps = fb; nfSteps = nf; fbOnceSteps = fbo;
                log(tag, "payloads updated fb=" + fb.size() + " fbOnce=" + fbo.size() + " nf=" + nf.size() + " ver=" + ver);
            }
            return changed;
            } catch (Exception e) {
                lastErr = e;
                log(tag, "payload fetch failed from " + u + ": " + e);
            }
        }
        payloadOk = false;
        return false;
    }
    // ---------------- auto-updater (GitHub Releases) ----------------
    static int verCodeOf(String tag) {
        try {
            String[] p = tag.replaceFirst("^v", "").split("\\.");
            int maj = p.length > 0 ? Integer.parseInt(p[0]) : 0;
            int min = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            int pat = p.length > 2 ? Integer.parseInt(p[2].replaceAll("[^0-9].*$", "")) : 0;
            return maj * 10000 + min * 100 + pat;
        } catch (Exception e) { return -1; }
    }
    static void checkUpdateAsync(final Context ctx) {
        new Thread(() -> {
            try {
                updateStatus = "checking…";
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES_API).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", "OCWatchClient");
                c.setRequestProperty("Accept", "application/vnd.github+json");
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                    String ln; while ((ln = r.readLine()) != null) sb.append(ln);
                }
                c.disconnect();
                JSONObject rel = new JSONObject(sb.toString());
                String tag = rel.optString("tag_name", "");
                int remote = verCodeOf(tag);
                int local = -1;
                try { local = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode; } catch (Exception ignored) {}
                String localVer = "";
                try { localVer = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Exception ignored) {}
                int localCmp = verCodeOf(localVer);
                log("SVC", "update check: local=" + localVer + "(" + localCmp + ") remote=" + tag + "(" + remote + ")");
                if (remote <= localCmp) { updateStatus = "up to date (" + tag + ")"; return; }
                String apkUrl = null;
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String nm = a.optString("name", "");
                    if (nm.endsWith(".apk")) { apkUrl = a.optString("browser_download_url"); break; }
                }
                if (apkUrl == null) { updateStatus = "no APK asset in " + tag; log("SVC", updateStatus); return; }
                updateStatus = "downloading " + tag + "…";
                File out = new File(ctx.getCacheDir(), "update-" + tag + ".apk");
                if (out.exists() && out.length() > 10000) {
                    log("SVC", "update already downloaded: " + out.getAbsolutePath());
                    updateStatus = "downloaded " + tag + " (cached) — installing…";
                    if (tryShizukuInstall(out)) { updateStatus = "installing " + tag + " via Shizuku…"; }
                    else updateStatus = "downloaded " + tag + " — open the file to install";
                    return;
                }
                HttpURLConnection dc = (HttpURLConnection) new URL(apkUrl).openConnection();
                dc.setConnectTimeout(15000); dc.setReadTimeout(60000);
                dc.setRequestProperty("User-Agent", "OCWatchClient");
                try (java.io.InputStream is = dc.getInputStream(); java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                dc.disconnect();
                log("SVC", "update downloaded " + out.getAbsolutePath() + " size=" + out.length());
                updateStatus = "downloaded " + tag + " — installing…";
                if (tryShizukuInstall(out)) {
                    updateStatus = "installing " + tag + " via Shizuku…";
                    return;
                }
                // fallback: system installer intent (user taps Install)
                try {
                    Intent vi = new Intent(Intent.ACTION_VIEW);
                    vi.setDataAndType(android.net.Uri.fromFile(out), "application/vnd.android.package-archive");
                    vi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    ctx.startActivity(vi);
                    updateStatus = "installer opened for " + tag + " — tap Install";
                } catch (Exception e) {
                    updateStatus = "downloaded " + tag + " to cache; open installer manually (" + out.getAbsolutePath() + ")";
                    log("SVC", "installer intent failed: " + e);
                }
            } catch (Exception e) {
                updateStatus = "check failed: " + e.getMessage();
                log("SVC", "update check failed: " + e);
            }
        }).start();
    }
    static boolean tryShizukuInstall(File apk) {
        try {
            Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
            Object ping = shizuku.getMethod("pingBinder").invoke(null);
            if (!Boolean.TRUE.equals(ping)) { log("SVC", "shizuku: binder not alive"); return false; }
            int perm = (Integer) shizuku.getMethod("checkSelfPermission").invoke(null);
            if (perm != 0) { log("SVC", "shizuku: permission not granted (" + perm + ")"); return false; }
            Method np = null;
            for (Method m : shizuku.getMethods()) if (m.getName().equals("newProcess")) { np = m; break; }
            if (np == null) { log("SVC", "shizuku: newProcess missing"); return false; }
            Process p = (Process) np.invoke(null, new Object[]{new String[]{"pm", "install", "-r", apk.getAbsolutePath()}});
            int rc = p.waitFor();
            log("SVC", "shizuku pm install rc=" + rc);
            return rc == 0;
        } catch (Throwable e) {
            log("SVC", "shizuku install unavailable: " + e);
            return false;
        }
    }

    static void defaultPayloads() {
        if (!fbSteps.isEmpty()) return;
        List<FbStep> fb = new ArrayList<>();
        Object[][] d = {{"timingHR-query", 0x2F, ""}, {"timingHR-set-5min", 0x1F, "01"}, {"hr-measure", 0x6D, "00"}, {"alarms-query", 0xB9, "1504"}};
        for (Object[] r : d) { FbStep s = new FbStep(); s.name = (String) r[0]; s.cmd = (Integer) r[1]; s.payload = unhex((String) r[2]); s.waitMs = 800; fb.add(s); }
        fbSteps = fb;
        List<NfStep> nf = new ArrayList<>();
        NfStep a = new NfStep(); a.name = "cmd0-mtu"; a.id = 0; a.payload = unhex("9A0600"); a.waitMs = 1000; nf.add(a);
        NfStep b = new NfStep(); b.name = "devinfo32"; b.id = 32; b.payload = unhex("0820"); b.waitMs = 1000; nf.add(b);
        NfStep cc = new NfStep(); cc.name = "battery33"; cc.id = 33; cc.payload = unhex("0821"); cc.waitMs = 1000; nf.add(cc);
        nfSteps = nf;
    }

    // ==================== service core ====================
    BluetoothAdapter adapter;
    HandlerThread worker;
    Handler handler;
    FbEngine fb;
    NfEngine nf;

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        try { logFile = new File(getExternalFilesDir(null), "watchclient.log"); } catch (Exception ignored) {}
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm.getAdapter();
        worker = new HandlerThread("watch-worker");
        worker.start();
        handler = new Handler(worker.getLooper());
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("watch", "Watch link", NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "watch")
                : new Notification.Builder(this);
        Notification n = nb.setContentTitle("OpenWatch").setContentText("Fire-Boltt + Noise link running").setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build();
        if (Build.VERSION.SDK_INT >= 29) {
            try { startForeground(1080, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE); }
            catch (Exception e) { startForeground(1080, n); }
        } else startForeground(1080, n);
        log("SVC", "service created, adapter=" + (adapter != null));
        defaultPayloads();
        handler.post(() -> fetchPayloads("SVC"));
        fb = new FbEngine(this);
        nf = new NfEngine(this);
        Thread t1 = new Thread(fb, "fb-engine"); t1.start();
        Thread t2 = new Thread(nf, "nf-engine"); t2.start();
        ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor();
        sched.scheduleAtFixedRate(() -> { if (running) fetchPayloads("SVC"); }, 60, 60, TimeUnit.SECONDS);
        sched.schedule(() -> { if (running) checkUpdateAsync(WatchService.this); }, 30, TimeUnit.SECONDS);
        sched.scheduleAtFixedRate(() -> { if (running) checkUpdateAsync(WatchService.this); }, 3600, 3600, TimeUnit.SECONDS);
        // periodic notification text update (promoted ongoing / island chip content)
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                try {
                    NotificationManager nm2 = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    Notification.Builder b2 = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(WatchService.this, "watch") : new Notification.Builder(WatchService.this);
                    String txt = "FB " + fbState + (fbHr >= 0 ? " · " + fbHr + "bpm" : "") + (fbBattery >= 0 ? " · " + fbBattery + "%" : "")
                            + "  |  NF " + nfState;
                    Notification nn = b2.setContentTitle("OpenWatch").setContentText(txt).setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build();
                    nm2.notify(1080, nn);
                } catch (Exception ignored) {}
                handler.postDelayed(this, 20000);
            }
        }, 20000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public void onDestroy() {
        running = false;
        nmStop();
        try { if (fb != null) fb.close(); } catch (Exception ignored) {}
        try { if (nf != null) nf.close(); } catch (Exception ignored) {}
        super.onDestroy();
    }
    void nmStop() {}
    @Override public IBinder onBind(Intent intent) { return null; }

    // ==================== shared GATT helpers ====================
    boolean writeChar(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data) {
        if (g == null || c == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                int r = g.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                return r == BluetoothGatt.GATT_SUCCESS;
            }
            c.setValue(data);
            c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            return g.writeCharacteristic(c);
        } catch (Exception e) { return false; }
    }

    // ==================== Fire-Boltt (MoYoung CRP) engine ====================
    class FbEngine implements Runnable {
        final WatchService svc;
        BluetoothGatt gatt;
        BluetoothGattCharacteristic fee2, fee3, fee1;
        final byte[] rxbuf = new byte[4096];
        int rxLen = 0;
        final Map<Integer, String> NAMES = new HashMap<>();
        FbEngine(WatchService s) {
            svc = s;
            Object[][] n = {{0x02,"?batt2"},{0x11,"SET_ALARM"},{0x12,"SET_USER_INFO"},{0x14,"SET_HAND"},{0x15,"SET_DISP_FUNC"},{0x16,"SET_GOAL"},{0x17,"SET_TIME_SYS"},{0x1A,"SET_METRIC"},{0x1B,"SET_LANG"},{0x1D,"SET_SEDENTARY"},{0x1E,"SET_DEV_VER"},{0x1F,"SET_TIMING_HR"},{0x21,"QUERY_ALARM"},{0x26,"QUERY_GOAL"},{0x27,"QUERY_TIME_SYS"},{0x29,"QUERY_CUR_FACE"},{0x2A,"QUERY_METRIC"},{0x2B,"QUERY_LANG"},{0x2C,"QUERY_OTHERMSG"},{0x2D,"QUERY_SEDENTARY"},{0x2E,"QUERY_DEV_VER"},{0x2F,"QUERY_TIMING_HR"},{0x31,"SYNC_TIME"},{0x32,"SYNC_SLEEP"},{0x33,"SYNC_PAST_SS"},{0x34,"QUERY_LAST_DYN"},{0x35,"QUERY_PAST_HR1"},{0x36,"QUERY_PAST_HR2"},{0x37,"QUERY_MOV_HR"},{0x39,"QUERY_FACE_LAYOUT"},{0x3A,"QUERY_SLEEP_ACTION"},{0x41,"SEND_MESSAGE"},{0x42,"SET_WF"},{0x43,"SET_WTODAY"},{0x44,"SET_MUSIC_INFO"},{0x45,"SET_WLOC"},{0x51,"SHUTDOWN"},{0x61,"FIND_WATCH"},{0x62,"FIND_PHONE"},{0x63,"HS_DFU"},{0x64,"WANT_WEATHER"},{0x66,"CAMERA"},{0x67,"PHONE_OP"},{0x68,"START_DYN"},{0x69,"BP"},{0x6B,"SPO2"},{0x6D,"HR"},{0x6F,"ECG"},{0x71,"SET_DND"},{0x72,"SET_QVT"},{0x73,"SET_REMIND"},{0x75,"SET_WOMEN"},{0x78,"SET_BREATH"},{0x7B,"SET_MUSIC_STATE"},{0x7D,"SET_SCREEN"},{0x7F,"SET_BRIGHT"},{0x84,"QUERY_SUP_FACES"},{0x94,"SET_PWRSAVE"},{0x9C,"SET_TAPWAKE"},{0xA4,"QUERY_PWRSAVE"},{0xAB,"HIST_HRBPBO"},{0xAC,"Q_TAPWAKE"},{0xB2,"WORKOUT_V2"},{0xB3,"AGPS"},{0xB4,"WF_CTRL"},{0xB5,"SET_SUNRISE"},{0xB6,"DAY_SYNC"},{0xB7,"FILE_ACK"},{0xB8,"VIBRATION"},{0xB9,"ADV_Q"},{0xBA,"DEVINFO"},{0xBB,"ADV_SET"},{0x83,"QUERY_MOVE_REM"},{0x85,"QUERY_WOMEN"},{0x81,"QUERY_DND"},{0x82,"QUERY_QV_TIME"},{0xF9,"KEEPALIVE_A"},{0xFA,"KEEPALIVE_B"}};
            for (Object[] r : n) NAMES.put((Integer) r[0], (String) r[1]);
        }
        String nm(int c) { String s = NAMES.get(c); return s != null ? s : ("0x" + Integer.toHexString(c)); }

        @Override public void run() {
            while (running) {
                try {
                    if (!prefEnabled(svc, "fb_enabled", payloadFbEnabled)) {
                        fbConnected = false; fbState = "off";
                        close(); sleep(3000); continue;
                    }
                    fbState = "seeking";
                    BluetoothDevice dev = findDevice();
                    if (dev == null) { log("FB", "device not found, retry in 10s"); sleep(10000); continue; }
                    log("FB", "connecting " + dev.getAddress() + " name=" + safeName(dev));
                    if (!connect(dev)) { log("FB", "connect failed, retry in 5s"); sleep(5000); continue; }
                    fbState = "connected";
                    log("FB", "connected, running steps");
                    readFee1();
                    // immediate HR measure so value/home populates fast after (re)connect
                    if (!fbMeasuring()) { execStep(new FbStep() {{ name = "connect-hr"; cmd = 0x6D; payload = new byte[]{0}; waitMs = 0; }}); }
                    runOnceSteps();
                    runSteps();
                    close();
                    fbState = "disconnected";
                    log("FB", "session ended, reconnect in 3s");
                    sleep(3000);
                } catch (Exception e) {
                    log("FB", "engine exc " + e);
                    close();
                    sleep(5000);
                }
            }
            fbState = "stopped";
        }
        String safeName(BluetoothDevice d) { try { return d.getName(); } catch (Exception e) { return "?"; } }
        void sleep(long ms) { try { Thread.sleep(ms); } catch (Exception ignored) {} }

        BluetoothDevice findDevice() {
            try {
                for (BluetoothDevice d : adapter.getBondedDevices()) {
                    String n = safeName(d);
                    if (n != null && (n.contains("MOYOUNG") || n.contains("FireBoltt") || n.contains("Fire") || n.endsWith("039"))) {
                        log("FB", "bonded match " + n + " " + d.getAddress());
                        return d;
                    }
                }
            } catch (Exception e) { log("FB", "bonded scan exc " + e); }
            // scan by FEEA service
            final BluetoothDevice[] found = new BluetoothDevice[1];
            final CountDownLatch latch = new CountDownLatch(1);
            ScanCallback cb = new ScanCallback() {
                @Override public void onScanResult(int t, ScanResult r) {
                    found[0] = r.getDevice();
                    log("FB", "scan found " + safeName(found[0]) + " " + found[0].getAddress());
                    latch.countDown();
                }
            };
            try {
                BluetoothLeScanner sc = adapter.getBluetoothLeScanner();
                List<ScanFilter> fs = new ArrayList<>();
                fs.add(new ScanFilter.Builder().setServiceUuid(android.os.ParcelUuid.fromString("0000feea-0000-1000-8000-00805f9b34fb")).build());
                sc.startScan(fs, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
                if (!latch.await(15, TimeUnit.SECONDS)) log("FB", "scan timeout");
                try { sc.stopScan(cb); } catch (Exception ignored) {}
            } catch (Exception e) { log("FB", "scan exc " + e); }
            return found[0];
        }

        volatile CountDownLatch connLatch = new CountDownLatch(1);
        volatile boolean connOk = false;
        boolean connect(BluetoothDevice dev) {
            connLatch = new CountDownLatch(1);
            connOk = false;
            try {
                gatt = dev.connectGatt(svc, false, cb, BluetoothDevice.TRANSPORT_LE);
            } catch (Exception e) {
                gatt = dev.connectGatt(svc, false, cb);
            }
            try { return connLatch.await(20, TimeUnit.SECONDS) && connOk; }
            catch (Exception e) { return false; }
        }

        final BluetoothGattCallback cb = new BluetoothGattCallback() {
            @Override public void onConnectionStateChange(BluetoothGatt g, int st, int ns) {
                log("FB", "connState status=" + st + " state=" + ns);
                if (ns == BluetoothProfile.STATE_CONNECTED) {
                    connOk = true; fbConnected = true;
                    try { g.requestMtu(512); } catch (Exception ignored) {}
                    g.discoverServices();
                } else if (ns == BluetoothProfile.STATE_DISCONNECTED) {
                    connOk = false; fbConnected = false;
                    connLatch.countDown();
                }
            }
            @Override public void onMtuChanged(BluetoothGatt g, int mtu, int st) { log("FB", "mtu=" + mtu); }
            @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
                log("FB", "services status=" + st);
                fee2 = fee3 = null;
                for (BluetoothGattService s : g.getServices()) {
                    String su = s.getUuid().toString();
                    log("FB", " svc " + su);
                    for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                        String cu = c.getUuid().toString();
                        if (cu.startsWith("0000fee2")) fee2 = c;
                        else if (cu.startsWith("0000fee3")) fee3 = c;
                        else if (cu.startsWith("0000fee1")) fee1 = c;
                        if ((c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 && fee3 != c) {
                            enableNotify(g, c);
                        }
                    }
                }
                if (fee3 != null) enableNotify(g, fee3);
                // battery via standard char if present
                BluetoothGattService bs = g.getService(UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb"));
                if (bs != null) {
                    BluetoothGattCharacteristic bc = bs.getCharacteristic(UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb"));
                    if (bc != null) {
                        try { g.readCharacteristic(bc); } catch (Exception ignored) {}
                    }
                }
                connLatch.countDown();
            }
            @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
                byte[] v = c.getValue();
                log("FB", "read " + c.getUuid() + " = " + hex(v));
                if (c == fee1 && v != null && v.length >= 9) {
                    fbStepCount = u24le(v, 0); fbDistM = u24le(v, 3); fbCal = u24le(v, 6);
                    log("FB", "FEE1 steps=" + fbStepCount + " distM=" + fbDistM + " cal=" + fbCal);
                }
                if (c.getUuid().toString().contains("2a19") && v != null && v.length >= 1) fbBattery = v[0] & 0xFF;
            }
            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { onNotify(c, v); }
            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { onNotify(c, c.getValue()); }
        };
        void enableNotify(BluetoothGatt g, BluetoothGattCharacteristic c) {
            try {
                g.setCharacteristicNotification(c, true);
                BluetoothGattDescriptor d = c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
                if (d != null) { d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); g.writeDescriptor(d); }
                log("FB", "notify on " + c.getUuid());
            } catch (Exception e) { log("FB", "notify fail " + c.getUuid() + " " + e); }
        }
        void onNotify(BluetoothGattCharacteristic c, byte[] v) {
            if (v == null || v.length == 0) return;
            if (c == fee3) {
                synchronized (rxbuf) {
                    int avail = rxbuf.length - rxLen;
                    if (v.length > avail) { System.arraycopy(rxbuf, 0, rxbuf, 0, rxLen); }
                    int copy = Math.min(v.length, rxbuf.length - rxLen);
                    System.arraycopy(v, 0, rxbuf, rxLen, copy);
                    rxLen += copy;
                    parseFrames();
                }
            } else {
                if (c.getUuid().toString().contains("2a19") && v.length >= 1) fbBattery = v[0] & 0xFF;
                log("FB", "notify " + c.getUuid() + " len=" + v.length + " hex=" + hex(v));
            }
        }
        void parseFrames() {
            while (rxLen >= 5) {
                if ((rxbuf[0] & 0xFF) != 0xFE || (rxbuf[1] & 0xFF) != 0xEA) { shift(1); continue; }
                int len = (((rxbuf[2] - 0x20) & 0xFF) << 8) | (rxbuf[3] & 0xFF);
                if (len < 5 || len > 620) { shift(1); continue; }
                if (rxLen < len) break;
                byte[] f = new byte[len];
                System.arraycopy(rxbuf, 0, f, 0, len);
                shift(len);
                int cmd = f[4] & 0xFF;
                byte[] p = new byte[len - 5];
                System.arraycopy(f, 5, p, 0, p.length);
                log("FB", "RX " + nm(cmd) + "(0x" + Integer.toHexString(cmd) + ") [" + hex(p) + "]");
                if (cmd == 0xF9) sendFrame(0xFA, new byte[0]);
                if (cmd == 0x6D && p.length >= 1 && p[0] != (byte) 0xFF) {
                    fbHr = p[0] & 0xFF; fbHrMs = System.currentTimeMillis(); fbMeasuringUntil = 0;
                    synchronized (fbHrHist) { fbHrHist.addLast(fbHr); while (fbHrHist.size() > 60) fbHrHist.removeFirst(); }
                    log("FB", "HR bpm=" + fbHr);
                }
                if (cmd == 0x6B && p.length >= 1) fbSpo2Val = p[0] & 0xFF;
                if (cmd == 0x69 && p.length >= 3) { fbBpSys = p[1] & 0xFF; fbBpDia = p[2] & 0xFF; }
                if (cmd == 0x35 && p.length >= 2) {
                    int arg = p[0] & 0xFF;
                    if (arg < 4) for (int i = 1; i < p.length && arg * 72 + (i - 1) < 1440; i++) {
                        int v = p[i] & 0xFF;
                        fbHrDay[arg * 72 + i - 1] = (v >= 30 && v <= 220) ? v : -1;
                    }
                }
                if (cmd == 0x36 && p.length >= 2) {
                    int arg = p[0] & 0xFF;
                    if (arg < 20) for (int i = 1; i < p.length && arg * 72 + (i - 1) < 1440; i++) {
                        int v = p[i] & 0xFF;
                        fbHrDay[arg * 72 + i - 1] = (v >= 30 && v <= 220) ? v : -1;
                    }
                }
                if (cmd == 0x59 && p.length >= 3) {
                    int arg = p[0] & 0xFF;
                    if (arg < 2) for (int i = 0; i < 24 && 2 + i * 2 + 1 < p.length; i++) {
                        fbStepBuckets[arg * 24 + i] = (p[1 + i * 2] & 0xFF) | ((p[2 + i * 2] & 0xFF) << 8);
                    }
                }
                if (cmd == 0x32 && p.length >= 6) {
                    // sleep records [type][h][m]... duration of record i = until next record time (same night, wraps midnight)
                    synchronized (fbSleepRecs) {
                        fbSleepRecs.clear();
                        for (int i = 0; i + 2 < p.length; i += 3) fbSleepRecs.add(new int[]{p[i] & 0xFF, p[i + 1] & 0xFF, p[i + 2] & 0xFF});
                    }
                    int total = 0;
                    for (int i = 0; i + 6 <= p.length; i += 3) {
                        int t0 = (p[i] & 0xFF), h0 = (p[i + 1] & 0xFF), m0 = (p[i + 2] & 0xFF);
                        int t1 = (p[i + 3] & 0xFF), h1 = (p[i + 4] & 0xFF), m1 = (p[i + 5] & 0xFF);
                        if (t0 == 0) continue;
                        int dur = (h1 * 60 + m1) - (h0 * 60 + m0);
                        if (dur < 0) dur += 1440;
                        total += dur;
                    }
                    if (total > 0) fbSleepMin = total;
                }
                if (cmd == 0x2F && p.length >= 1) fbTimingMin = (p[0] & 0xFF) * 5;
                if (cmd == 0xB9 && p.length >= 4 && p[0] == 0x11) {
                    if (p[1] == 4) fbStressOn = p[2] != 0;
                    else if (p[1] == 3) {
                        int mx = 0;
                        int flag = p[2] & 0xFF;
                        for (int i = 3; i < p.length; i++) {
                            int v = Math.min(120, p[i] & 0x7F);
                            mx = Math.max(mx, v);
                            int idx = flag * 24 + (i - 3);
                            if (idx >= 0 && idx < 48) fbStressHourly[idx] = v;
                        }
                        fbStressMax = mx;
                    }
                }
            }
        }
        void shift(int n) {
            System.arraycopy(rxbuf, n, rxbuf, 0, rxLen - n);
            rxLen -= n;
        }
        byte[] frame(int cmd, byte[] p) {
            int n = 5 + p.length;
            byte[] f = new byte[n];
            f[0] = (byte) 0xFE; f[1] = (byte) 0xEA;
            f[2] = (byte) (0x20 + ((n >> 8) & 0xFF)); f[3] = (byte) (n & 0xFF);
            f[4] = (byte) cmd;
            System.arraycopy(p, 0, f, 5, p.length);
            return f;
        }
        synchronized boolean sendFrame(int cmd, byte[] p) {
            if (gatt == null || fee2 == null) return false;
            byte[] f = frame(cmd, p);
            boolean ok = true;
            for (int o = 0; o < f.length; o += 244) {
                int end = Math.min(f.length, o + 244);
                byte[] part = new byte[end - o];
                System.arraycopy(f, o, part, 0, part.length);
                ok = writeChar(gatt, fee2, part) && ok;
                if (end < f.length) sleep(30);
            }
            if (!ok) {
                sleep(300);
                ok = true;
                for (int o = 0; o < f.length; o += 244) {
                    int end = Math.min(f.length, o + 244);
                    byte[] part = new byte[end - o];
                    System.arraycopy(f, o, part, 0, part.length);
                    ok = writeChar(gatt, fee2, part) && ok;
                    if (end < f.length) sleep(30);
                }
            }
            log("FB", "TX " + nm(cmd) + "(0x" + Integer.toHexString(cmd) + ") [" + hex(p) + "] ok=" + ok);
            return ok;
        }
        void runOnceSteps() {
            for (FbStep s : fbOnceSteps) {
                if (!running || !connOk) break;
                fbState = "once:" + s.name;
                execStep(s);
                sleepInterruptible(Math.max(350, s.waitMs));
            }
        }
        int u24le(byte[] v, int off) { return (v[off] & 0xFF) | ((v[off + 1] & 0xFF) << 8) | ((v[off + 2] & 0xFF) << 16); }
        boolean isMeasureStart(int cmd, byte[] p) { return cmd == 0x6D && p != null && p.length >= 1 && p[0] == 0; }
        boolean isMeasureCancel(int cmd, byte[] p) { return cmd == 0x6D && p != null && p.length >= 1 && p[0] == (byte) 0xFF; }
        boolean execStep(FbStep s) {
            if (isMeasureStart(s.cmd, s.payload) && fbMeasuring()) {
                log("FB", "SKIP " + s.name + " (already measuring)");
                return false;
            }
            boolean ok = sendFrame(s.cmd, s.payload);
            if (isMeasureStart(s.cmd, s.payload)) fbMeasuringUntil = System.currentTimeMillis() + 65000;
            if (isMeasureCancel(s.cmd, s.payload)) fbMeasuringUntil = 0;
            return ok;
        }
        void drainActions() {
            FbStep a;
            synchronized (fbActions) { a = fbActions.poll(); }
            if (a != null) {
                log("FB", "ACTION " + a.name);
                execStep(a);
            }
        }
        void sleepInterruptible(long ms) {
            long end = System.currentTimeMillis() + ms;
            while (running && connOk && System.currentTimeMillis() < end) {
                drainActions();
                sleep(Math.min(150, Math.max(10, end - System.currentTimeMillis())));
            }
        }
        void readFee1() {
            try { if (gatt != null && fee1 != null) gatt.readCharacteristic(fee1); } catch (Exception ignored) {}
        }
        void runSteps() {
            while (running && connOk && gatt != null) {
                drainActions();
                List<FbStep> steps = fbSteps;
                if (steps.isEmpty()) { sleep(5000); continue; }
                for (FbStep s : steps) {
                    if (!running || !connOk) break;
                    drainActions();
                    fbState = "step:" + s.name;
                    execStep(s);
                    sleepInterruptible(Math.max(350, s.waitMs));
                }
                readFee1();
            }
        }
        void close() {
            try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Exception ignored) {}
            gatt = null; fee2 = fee3 = null; rxLen = 0;
        }
    }

    // ==================== Noise (Zhbracelet Apricot) engine ====================
    class NfEngine implements Runnable {
        final WatchService svc;
        static final String ADDR = "44:7C:37:AF:D1:1F";
        final UUID SVC_PROTO = UUID.fromString("16186f00-0000-1000-8000-00807f9b34fb");
        final UUID SVC_AA01 = UUID.fromString("0000aa01-0000-1000-8000-00805f9b34fb");
        BluetoothGatt gatt;
        BluetoothDevice device;
        int mtu = 23;
        final ArrayDeque<BluetoothGattCharacteristic> notifyQ = new ArrayDeque<>();
        final ArrayDeque<Object[]> writeQ = new ArrayDeque<>();
        boolean writeBusy = false;
        byte[] txPayload; int txTotal;
        byte[][] rxChunks; int rxTotal, rxGot;
        volatile CountDownLatch cmdLatch;
        volatile byte[] cmdResult;
        volatile boolean bondedNow = false;
        boolean bindDoneSession = false;
        boolean notifyDone = false;
        BroadcastReceiver bondRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(i.getAction())) {
                    int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                    log("NF", "BOND_STATE=" + st);
                    if (st == BluetoothDevice.BOND_BONDED) bondedNow = true;
                    else if (st == BluetoothDevice.BOND_NONE) bondedNow = false;
                }
            }
        };
        NfEngine(WatchService s) { svc = s; }

        @Override public void run() {
            try { svc.registerReceiver(bondRx, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)); } catch (Exception ignored) {}
            while (running) {
                try {
                    if (!prefEnabled(svc, "nf_enabled", payloadNfEnabled)) {
                        nfConnected = false; nfState = "off";
                        close(); sleep(3000); continue;
                    }
                    nfState = "seeking";
                    device = adapter.getRemoteDevice(ADDR);
                    bondedNow = device.getBondState() == BluetoothDevice.BOND_BONDED;
                    log("NF", "connecting " + ADDR + " bonded=" + bondedNow);
                    if (!connect(device)) { log("NF", "connect failed retry 10s"); sleep(10000); continue; }
                    nfState = "connected";
                    bindDoneSession = false;
                    log("NF", "connected, running steps");
                    runSteps();
                    close();
                    nfState = "disconnected";
                    sleep(3000);
                } catch (Exception e) {
                    log("NF", "engine exc " + e);
                    close();
                    sleep(5000);
                }
            }
            nfState = "stopped";
            try { svc.unregisterReceiver(bondRx); } catch (Exception ignored) {}
        }
        void sleep(long ms) { try { Thread.sleep(ms); } catch (Exception ignored) {} }

        volatile CountDownLatch connLatch = new CountDownLatch(1);
        volatile boolean connOk = false;
        boolean connect(BluetoothDevice dev) {
            connLatch = new CountDownLatch(1); connOk = false;
            try { gatt = dev.connectGatt(svc, false, cb, BluetoothDevice.TRANSPORT_LE); }
            catch (Exception e) { gatt = dev.connectGatt(svc, false, cb); }
            try { return connLatch.await(25, TimeUnit.SECONDS) && connOk; } catch (Exception e) { return false; }
        }

        final BluetoothGattCallback cb = new BluetoothGattCallback() {
            @Override public void onConnectionStateChange(BluetoothGatt g, int st, int ns) {
                log("NF", "connState status=" + st + " state=" + ns);
                if (ns == BluetoothProfile.STATE_CONNECTED) {
                    connOk = true; nfConnected = true; notifyDone = false;
                    try { g.requestMtu(247); } catch (Exception ignored) {}
                    g.discoverServices();
                } else if (ns == BluetoothProfile.STATE_DISCONNECTED) {
                    connOk = false; nfConnected = false;
                    connLatch.countDown();
                }
            }
            @Override public void onMtuChanged(BluetoothGatt g, int m, int st) {
                mtu = m;
                log("NF", "mtu=" + m);
                // do NOT enable notify here: services may not be discovered yet (race -> empty queue)
            }
            @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
                log("NF", "services status=" + st + " count=" + (g.getServices() != null ? g.getServices().size() : 0));
                if (st != BluetoothGatt.GATT_SUCCESS) { connLatch.countDown(); return; }
                if (g.getService(SVC_PROTO) == null) { log("NF", "no proto service yet"); }
                connLatch.countDown();
                if (!notifyDone) enableAllNotify();
            }
            @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) { enableNextNotify(); }
            @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
                synchronized (writeQ) { writeBusy = false; }
                pumpWrites();
            }
            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { onNotify(c.getUuid(), v); }
            @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { onNotify(c.getUuid(), c.getValue()); }
        };

        synchronized void enableAllNotify() {
            if (gatt == null || notifyDone) return;
            notifyDone = true;
            notifyQ.clear();
            BluetoothGattService ps = gatt.getService(SVC_PROTO);
            if (ps != null) {
                for (int i = 1; i <= 5; i++) {
                    BluetoothGattCharacteristic c = ps.getCharacteristic(UUID.fromString("16186f0" + i + "-0000-1000-8000-00807f9b34fb"));
                    if (c != null) notifyQ.add(c);
                }
            }
            BluetoothGattService as = gatt.getService(SVC_AA01);
            if (as != null) {
                BluetoothGattCharacteristic c = as.getCharacteristic(UUID.fromString("0000aa03-0000-1000-8000-00805f9b34fb"));
                if (c != null) notifyQ.add(c);
            }
            log("NF", "enableNotify queue=" + notifyQ.size());
            enableNextNotify();
        }
        synchronized void enableNextNotify() {
            BluetoothGattCharacteristic c = notifyQ.poll();
            if (c == null || gatt == null) return;
            try {
                gatt.setCharacteristicNotification(c, true);
                BluetoothGattDescriptor d = c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
                if (d != null) {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    gatt.writeDescriptor(d);
                } else enableNextNotify();
            } catch (Exception e) { enableNextNotify(); }
        }

        void enqueueWrite(UUID chr, byte[] data, String label) {
            synchronized (writeQ) { writeQ.add(new Object[]{chr, data, label}); }
            pumpWrites();
        }
        void pumpWrites() {
            Object[] t;
            synchronized (writeQ) {
                if (writeBusy) return;
                t = writeQ.poll();
                if (t != null) writeBusy = true;
            }
            if (t == null) return;
            if (gatt == null) { synchronized (writeQ) { writeBusy = false; } return; }
            UUID chr = (UUID) t[0]; byte[] data = (byte[]) t[1]; String label = (String) t[2];
            BluetoothGattService s = gatt.getService(SVC_PROTO);
            if (s == null) s = gatt.getService(SVC_AA01);
            BluetoothGattCharacteristic c = s != null ? s.getCharacteristic(chr) : null;
            if (c == null) { log("NF", "write char missing " + chr); synchronized (writeQ) { writeBusy = false; } pumpWrites(); return; }
            boolean ok = writeChar(gatt, c, data);
            log("NF", "WRITE " + label + " len=" + data.length + " ok=" + ok + " hex=" + hex(data));
            if (!ok) {
                synchronized (writeQ) { writeBusy = false; }
                handler.postDelayed(this::pumpWrites, 50);
            }
            // safety reset if write callback never comes
            handler.postDelayed(() -> { synchronized (writeQ) { if (writeBusy) { writeBusy = false; } } pumpWrites(); }, 3000);
        }

        int protoIdOf(byte[] b) {
            Integer v = fieldVarint(b, 1);
            return v != null ? v : 0;
        }
        Integer fieldVarint(byte[] b, int want) {
            int pos = 0;
            while (pos < b.length) {
                long tag = 0; int shift = 0;
                while (pos < b.length) { int x = b[pos++] & 0xFF; tag |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) break; shift += 7; }
                int f = (int) (tag >>> 3), w = (int) (tag & 7);
                if (w == 0) {
                    long v = 0; shift = 0;
                    while (pos < b.length) { int x = b[pos++] & 0xFF; v |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) break; shift += 7; }
                    if (f == want) return (int) v;
                } else if (w == 2) {
                    long len = 0; shift = 0;
                    while (pos < b.length) { int x = b[pos++] & 0xFF; len |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) break; shift += 7; }
                    pos += len;
                } else if (w == 1) pos += 8;
                else if (w == 5) pos += 4;
                else break;
            }
            return null;
        }
        byte[] fldFloat(int num, float val) {
            if (val == 0) return new byte[0];
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            putVar(o, (num << 3) | 5);
            int bits = Float.floatToRawIntBits(val);
            o.write(bits & 0xFF); o.write((bits >> 8) & 0xFF); o.write((bits >> 16) & 0xFF); o.write((bits >> 24) & 0xFF);
            return o.toByteArray();
        }
        byte[] buildProfile68() {
            android.content.SharedPreferences p = svc.getSharedPreferences("profile", Context.MODE_PRIVATE);
            String name = p.getString("name", "");
            int age = p.getInt("age", 25), height = p.getInt("height", 175), birth = p.getInt("birth", 2000);
            float weight = p.getFloat("weight", 70f);
            int sex = p.getInt("sex", 1), maxhr = p.getInt("maxhr", 190);
            int stepG = p.getInt("stepgoal", 8000), calG = p.getInt("calgoal", 500), distG = p.getInt("distgoal", 8);
            int standG = p.getInt("standgoal", 12), actG = p.getInt("actgoal", 30), sleepG = p.getInt("sleepgoal", 480);
            byte[] prof = cat(
                    fldVar(1, height), fldFloat(2, weight), fldVar(3, birth), fldVar(4, age),
                    fldVar(5, sex), fldVar(6, maxhr), fldVar(7, calG), fldVar(8, stepG),
                    fldVar(9, distG), fldVar(10, standG), fldVar(12, sleepG), fldVar(13, actG),
                    name.isEmpty() ? new byte[0] : fldStr(18, name));
            // SEWear{68, userSettings(6){user_profile(5)}}
            return cat(fldVar(1, 68), fldBytes(6, fldBytes(5, prof)));
        }
        int packedSum(byte[] b) {
            int pos = 0, sum = 0;
            while (pos < b.length) {
                long v = 0; int sh = 0;
                while (pos < b.length) { int x = b[pos++] & 0xFF; v |= (long) (x & 0x7F) << sh; if ((x & 0x80) == 0) break; sh += 7; }
                sum += (int) v;
            }
            return sum;
        }
        android.content.SharedPreferences ctl() { return svc.getSharedPreferences("controls", Context.MODE_PRIVATE); }
        byte[] settingTime(String hm) {
            String s = hm == null || hm.isEmpty() ? "00:00" : hm;
            String[] parts = s.split(":");
            int h = 0, m = 0;
            try { h = Integer.parseInt(parts[0]); } catch (Exception ignored) {}
            try { m = parts.length > 1 ? Integer.parseInt(parts[1]) : 0; } catch (Exception ignored) {}
            return cat(fldVar(1, h), fldVar(2, m)); // SESettingTime hour1 minuter2 (second/ms default 0)
        }
        byte[] sewMenu(int id, int menuField, byte[] sub) {
            return cat(fldVar(1, id), fldBytes(15, fldBytes(menuField, sub)));
        }
        byte[] buildDaily113(int type) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            byte[] time = cat(fldVar(1, cal.get(java.util.Calendar.YEAR)), fldVar(2, cal.get(java.util.Calendar.MONTH) + 1),
                    fldVar(3, cal.get(java.util.Calendar.DAY_OF_MONTH)), fldVar(4, cal.get(java.util.Calendar.HOUR_OF_DAY)),
                    fldVar(5, cal.get(java.util.Calendar.MINUTE)), fldVar(6, cal.get(java.util.Calendar.SECOND)));
            byte[] typeId = cat(fldBytes(1, time), fldVar(2, type));
            byte[] fit = fldBytes(1, typeId);
            return cat(fldVar(1, 113), fldBytes(9, fit));
        }
        byte[] buildHr215() {
            android.content.SharedPreferences p = ctl();
            byte[] sub = cat(fldVar(1, p.getInt("hr_mode", 0)), fldVar(2, p.getInt("hr_freq", 10)),
                    fldVar(3, p.getInt("hr_warn", 0)), fldVar(4, p.getInt("hr_warnval", 120)),
                    fldVar(5, p.getInt("hr_sportwarn", 0)), fldVar(6, p.getInt("hr_sportval", 150)),
                    fldVar(7, p.getInt("hr_cont", 0)), fldVar(8, p.getInt("hr_lowval", 50)));
            return sewMenu(215, 3, sub);
        }
        byte[] buildReminder(int id, int menuField, boolean withNoon) {
            android.content.SharedPreferences p = ctl();
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] a;
            a = fldVar(1, p.getInt("rem_on", 1)); o.write(a, 0, a.length);
            a = fldBytes(2, settingTime(p.getString("rem_start", "08:00"))); o.write(a, 0, a.length);
            a = fldBytes(3, settingTime(p.getString("rem_end", "22:00"))); o.write(a, 0, a.length);
            a = fldVar(4, p.getInt("rem_freq", 60)); o.write(a, 0, a.length);
            if (withNoon) {
                a = fldVar(5, p.getInt("rem_noon", 0)); o.write(a, 0, a.length);
                a = fldBytes(6, settingTime(p.getString("rem_noonS", "12:00"))); o.write(a, 0, a.length);
                a = fldBytes(7, settingTime(p.getString("rem_noonE", "13:00"))); o.write(a, 0, a.length);
            }
            return sewMenu(id, menuField, o.toByteArray());
        }
        byte[] buildDnd230() {
            android.content.SharedPreferences p = ctl();
            byte[] sub = cat(fldVar(1, p.getInt("dnd_on", 0)), fldBytes(2, settingTime(p.getString("dnd_s", "22:00"))),
                    fldBytes(3, settingTime(p.getString("dnd_e", "07:00"))), fldVar(4, p.getInt("dnd_smart", 0)));
            return sewMenu(230, 8, sub);
        }
        byte[] buildSleep490() {
            android.content.SharedPreferences p = ctl();
            byte[] sub = cat(fldVar(1, p.getInt("slm_on", 0)), fldBytes(2, settingTime(p.getString("slm_s", "23:00"))),
                    fldBytes(3, settingTime(p.getString("slm_e", "07:00"))), fldVar(4, p.getInt("slm_rem", 0)),
                    fldVar(5, p.getInt("slm_smart", 0)), fldVar(6, p.getInt("slm_dim", 0)));
            return sewMenu(490, 27, sub);
        }
        byte[] buildClock221() {
            android.content.SharedPreferences p = ctl();
            byte[] data = cat(fldBytes(1, settingTime(p.getString("clk_t", "07:00"))), fldVar(2, p.getInt("clk_mask", 127)),
                    fldVar(3, p.getInt("clk_en", 1)), fldStr(4, p.getString("clk_name", "Alarm")), fldVar(5, p.getInt("clk_label", 0)));
            byte[] item = cat(fldVar(1, p.getInt("clk_id", 0)), fldBytes(2, data));
            byte[] list = fldBytes(1, item);
            return sewMenu(221, 5, list);
        }
        byte[] buildWeather128() {
            android.content.SharedPreferences p = ctl();
            java.util.Calendar cal = java.util.Calendar.getInstance();
            byte[] pub = cat(fldVar(1, cal.get(java.util.Calendar.YEAR)), fldVar(2, cal.get(java.util.Calendar.MONTH) + 1),
                    fldVar(3, cal.get(java.util.Calendar.DAY_OF_MONTH)), fldVar(4, cal.get(java.util.Calendar.HOUR_OF_DAY)),
                    fldVar(5, cal.get(java.util.Calendar.MINUTE)), fldVar(6, cal.get(java.util.Calendar.SECOND)));
            String city = p.getString("wx_city", "Delhi");
            byte[] wid = cat(fldBytes(1, pub), fldStr(2, city), fldStr(3, city));
            byte[] data = cat(fldVar(1, p.getInt("wx_now", 28)), fldVar(2, p.getInt("wx_low", 21)), fldVar(3, p.getInt("wx_high", 33)),
                    fldVar(4, p.getInt("wx_hum", 40)), fldVar(5, p.getInt("wx_id", 0)), fldVar(7, p.getInt("wx_wind", 5)),
                    fldStr(8, p.getString("wx_windinfo", "NW")), fldVar(9, p.getInt("wx_rain", 10)),
                    fldVar(10, p.getInt("wx_uv", 5)), fldVar(11, p.getInt("wx_pow", 2)), fldVar(12, p.getInt("wx_vis", 10)));
            byte[] hourly = cat(fldBytes(1, wid), fldBytes(2, fldBytes(1, data)));
            return cat(fldVar(1, 128), fldBytes(10, fldBytes(1, hourly)));
        }
        byte[] cmd0Payload() { return new byte[]{(byte) 0x9A, 0x06, 0x00}; }
        byte[] timeSyncPayload() {
            long nowSec = System.currentTimeMillis() / 1000;
            java.util.TimeZone tz = java.util.TimeZone.getDefault();
            int offsetQ = tz.getRawOffset() / 3600000 * 4 + tz.getRawOffset() % 3600000 / 900000;
            // SETimeSet{timestamp=1, offset=2, timeFormat=3(24h=1)} inside SESystemTime{time_set=1} inside SEWear{systemTime=5,id=48}
            java.io.ByteArrayOutputStream ts = new java.io.ByteArrayOutputStream();
            putVar(ts, (1 << 3) | 0); putVar(ts, nowSec);
            putVar(ts, (2 << 3) | 0); putVar(ts, offsetQ);
            putVar(ts, (3 << 3) | 0); putVar(ts, 1);
            byte[] tsb = ts.toByteArray();
            java.io.ByteArrayOutputStream sys = new java.io.ByteArrayOutputStream();
            putVar(sys, (1 << 3) | 2); putVar(sys, tsb.length); sys.write(tsb, 0, tsb.length);
            byte[] sysb = sys.toByteArray();
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            putVar(o, (1 << 3) | 0); putVar(o, 48);
            putVar(o, (5 << 3) | 2); putVar(o, sysb.length); o.write(sysb, 0, sysb.length);
            return o.toByteArray();
        }
        void putVar(java.io.ByteArrayOutputStream o, long v) {
            v = v & 0xFFFFFFFFFFFFFFFFL;
            while (true) {
                int b = (int) (v & 0x7F); v >>>= 7;
                if (v == 0) { o.write(b); return; }
                o.write(b | 0x80);
            }
        }

        // send one SEWear payload; waits for matching-id complete reply (or derived parser id)
        byte[] sendSeWear(int expectId, byte[] payload, long timeoutMs) {
            cmdResult = null;
            cmdLatch = new CountDownLatch(1);
            final CountDownLatch latch = cmdLatch;
            txPayload = payload;
            int chunkSize = Math.max(18, mtu - 2);
            txTotal = Math.max(1, (payload.length + chunkSize - 1) / chunkSize);
            enqueueWrite(UUID.fromString("16186f02-0000-1000-8000-00807f9b34fb"), new byte[]{0, 0, 0, 0, (byte) txTotal, (byte) (txTotal >> 8)}, "tx-announce");
            try { latch.await(timeoutMs, TimeUnit.MILLISECONDS); } catch (Exception ignored) {}
            return cmdResult;
        }
        void sendTxChunks() {
            int chunkSize = Math.max(18, mtu - 2);
            for (int i = 1; i <= txTotal; i++) {
                int from = (i - 1) * chunkSize;
                int to = Math.min(txPayload.length, from + chunkSize);
                byte[] pkt = new byte[(to - from) + 2];
                pkt[0] = (byte) (i & 0xFF); pkt[1] = (byte) ((i >> 8) & 0xFF);
                System.arraycopy(txPayload, from, pkt, 2, to - from);
                enqueueWrite(UUID.fromString("16186f02-0000-1000-8000-00807f9b34fb"), pkt, "tx-chunk " + i + "/" + txTotal);
            }
        }
        void resendTxChunk(int idx) {
            int chunkSize = Math.max(18, mtu - 2);
            int from = (idx - 1) * chunkSize;
            if (from < 0 || from >= txPayload.length) return;
            int to = Math.min(txPayload.length, from + chunkSize);
            byte[] pkt = new byte[(to - from) + 2];
            pkt[0] = (byte) (idx & 0xFF); pkt[1] = (byte) ((idx >> 8) & 0xFF);
            System.arraycopy(txPayload, from, pkt, 2, to - from);
            enqueueWrite(UUID.fromString("16186f02-0000-1000-8000-00807f9b34fb"), pkt, "tx-resend " + idx);
        }

        void onNotify(UUID u, byte[] v) {
            if (v == null) v = new byte[0];
            String s = u.toString();
            log("NF", "NOTIFY " + (s.startsWith("16186f") ? s.substring(0, 8) : s.substring(0, 8)) + " len=" + v.length + " hex=" + hex(v));
            try {
                if (s.startsWith("16186f02")) {
                    if (v.length >= 6 && v[0] == 0 && v[1] == 0 && v[2] == 1 && v[3] == 1) { if (txPayload != null) sendTxChunks(); }
                    else if (v.length >= 6 && v[0] == 0 && v[1] == 0 && v[2] == 1 && v[3] == 5) resendTxChunk(le16(v, 4));
                } else if (s.startsWith("16186f01")) {
                    handleRx01(v);
                }
            } catch (Exception e) { log("NF", "notify exc " + e); }
        }
        void handleRx01(byte[] v) {
            UUID c01 = UUID.fromString("16186f01-0000-1000-8000-00807f9b34fb");
            if (v.length >= 6 && v[0] == 0 && v[1] == 0 && v[2] == 0 && v[3] == 0) {
                rxTotal = le16(v, 4);
                rxChunks = new byte[rxTotal][];
                rxGot = 0;
                enqueueWrite(c01, new byte[]{0, 0, 1, 1, 0, 0}, "rx-ready");
                return;
            }
            if (v.length < 2 || rxChunks == null) return;
            int cur = le16(v, 0);
            if (cur < 1 || cur > rxTotal) return;
            byte[] data = new byte[v.length - 2];
            System.arraycopy(v, 2, data, 0, data.length);
            rxChunks[cur - 1] = data;
            rxGot++;
            if (rxGot >= rxTotal) {
                int tot = 0;
                for (byte[] c : rxChunks) tot += (c != null ? c.length : 0);
                byte[] full = new byte[tot];
                int p = 0;
                for (byte[] c : rxChunks) if (c != null) { System.arraycopy(c, 0, full, p, c.length); p += c.length; }
                enqueueWrite(c01, new byte[]{0, 0, 1, 0, 0, 0}, "rx-done-ack");
                log("NF", "RX COMPLETE len=" + full.length + " hex=" + hex(full));
                try {
                    int pid = protoIdOf(full);
                    if (pid == 113) {
                        byte[] fit = nestedField(full, 9);
                        byte[] daily = fit != null ? nestedField(fit, 4) : null;
                        if (daily != null) {
                            byte[] sd = nestedField(daily, 3);
                            if (sd != null) nfStepCount = packedSum(sd);
                            byte[] dd = nestedField(daily, 5);
                            if (dd != null) nfDist = packedSum(dd);
                            byte[] cd = nestedField(daily, 7);
                            if (cd != null) nfCal = packedSum(cd);
                            Integer ts = fieldVarint(daily, 9);
                            if (ts != null) nfStepCount = ts;
                            Integer tc = fieldVarint(daily, 10);
                            if (tc != null) nfCal = tc;
                            log("NF", "daily113 steps=" + nfStepCount + " dist=" + nfDist + " cal=" + nfCal);
                        }
                        byte[] cont = fit != null ? nestedField(fit, 6) : null;
                        if (cont != null) {
                            // continuous HR data: last nonzero packed sample as latest HR approx
                            int last = 0;
                            int pos = 0;
                            while (pos < cont.length) {
                                long vv = 0; int sh = 0;
                                while (pos < cont.length) { int x = cont[pos++] & 0xFF; vv |= (long) (x & 0x7F) << sh; if ((x & 0x80) == 0) break; sh += 7; }
                                if (vv > 0 && vv < 250) last = (int) vv;
                            }
                            if (last > 0) { nfHr = last; nfHrMs = System.currentTimeMillis(); log("NF", "contHR approx=" + last); }
                        }
                    }
                    if (pid == 32) {
                        byte[] dev = nestedField(full, 4);
                        byte[] info = dev != null ? nestedField(dev, 1) : null;
                        byte[] bs = info != null ? nestedField(info, 5) : null;
                        Integer bv = bs != null ? fieldVarint(bs, 1) : null;
                        if (bv != null) { nfBattery = bv; log("NF", "devinfo battery=" + bv); }
                    }
                } catch (Exception ignored) {}
                cmdResult = full;
                CountDownLatch l = cmdLatch;
                if (l != null) l.countDown();
                rxChunks = null; rxTotal = 0; rxGot = 0;
            }
        }

        // --- bind sequence (after SMP bond + cmd0 ok): 17 id-only -> (key?) -> 17 bind_check -> 18 bind_result ---
        void doBindSequence() {
            try {
                log("NF", "BINDSEQ start");
                byte[] r17 = sendSeWear(17, new byte[]{0x08, 0x11}, 8000);
                log("NF", "bind17 id-only -> " + (r17 == null ? "TIMEOUT" : hex(r17)));
                String key = extractBindKey(r17);
                if (key != null && key.length() > 0) {
                    log("NF", "bind key from watch: " + key);
                    byte[] r2 = sendSeWear(17, buildBindCheck17(key), 8000);
                    log("NF", "bind17 key -> " + (r2 == null ? "TIMEOUT" : hex(r2)));
                }
                byte[] r18 = sendSeWear(18, buildBindResult18(ADDR), 8000);
                log("NF", "bindResult18 -> " + (r18 == null ? "TIMEOUT" : hex(r18)));
            } catch (Exception e) { log("NF", "bindseq exc " + e); }
        }
        byte[] fldBytes(int num, byte[] data) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            putVar(o, (num << 3) | 2); putVar(o, data.length); o.write(data, 0, data.length);
            return o.toByteArray();
        }
        byte[] fldStr(int num, String s) { return fldBytes(num, s.getBytes(StandardCharsets.UTF_8)); }
        byte[] fldVar(int num, long v) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            putVar(o, (num << 3) | 0); putVar(o, v);
            return o.toByteArray();
        }
        byte[] cat(byte[]... parts) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            for (byte[] p : parts) o.write(p, 0, p.length);
            return o.toByteArray();
        }
        byte[] buildBindCheck17(String key) {
            byte[] check = fldStr(2, key); // SEBindCheck{bind_random_key=2} (device_verify=false omitted)
            byte[] acct = fldBytes(2, check); // SEBindAccount{bind_check=2}
            return cat(fldVar(1, 17), fldBytes(3, acct)); // SEWear{id=17, bindAccount=3}
        }
        byte[] buildBindResult18(String userId) {
            byte[] res = fldStr(2, userId); // SEBindResult{user_id=2} (SUCCESS=0, ANDROID=0 omitted)
            byte[] acct = fldBytes(3, res); // SEBindAccount{bind_result=3}
            return cat(fldVar(1, 18), fldBytes(3, acct));
        }
        String extractBindKey(byte[] sew) {
            try {
                byte[] ba = nestedField(sew, 3);
                if (ba == null) return null;
                byte[] bc = nestedField(ba, 2);
                if (bc == null) return null;
                byte[] k = nestedField(bc, 2);
                if (k == null) return null;
                return new String(k, StandardCharsets.UTF_8);
            } catch (Exception e) { return null; }
        }
        // first length-delimited field payload for field number, or null
        byte[] nestedField(byte[] b, int want) {
            int pos = 0;
            while (pos < b.length) {
                long tag = 0; int shift = 0;
                while (pos < b.length) { int x = b[pos++] & 0xFF; tag |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) break; shift += 7; }
                int f = (int) (tag >>> 3), w = (int) (tag & 7);
                if (w == 0) {
                    while (pos < b.length) { int x = b[pos++] & 0xFF; if ((x & 0x80) == 0) break; }
                } else if (w == 2) {
                    long len = 0; shift = 0;
                    while (pos < b.length) { int x = b[pos++] & 0xFF; len |= (long) (x & 0x7F) << shift; if ((x & 0x80) == 0) break; shift += 7; }
                    if (f == want) {
                        byte[] out = new byte[(int) len];
                        System.arraycopy(b, pos, out, 0, (int) len);
                        return out;
                    }
                    pos += len;
                } else if (w == 1) pos += 8;
                else if (w == 5) pos += 4;
                else break;
            }
            return null;
        }

        boolean bond() {
            log("NF", "createBond(LE) bonded=" + bondedNow);
            if (bondedNow) {
                // stale record after watch factory reset: drop it first, then re-bond
                try {
                    Method rm = BluetoothDevice.class.getMethod("removeBond");
                    log("NF", "removeBond(stale) -> " + rm.invoke(device));
                    long dl = System.currentTimeMillis() + 10000;
                    while (running && bondedNow && System.currentTimeMillis() < dl) sleep(500);
                } catch (Exception e) { log("NF", "removeBond failed " + e); }
            }
            try {
                Method m = BluetoothDevice.class.getMethod("createBond", int.class);
                Object r = m.invoke(device, 1);
                log("NF", "createBond(1) -> " + r);
            } catch (Exception e) {
                try {
                    Method m2 = BluetoothDevice.class.getMethod("createBond");
                    log("NF", "createBond() -> " + m2.invoke(device));
                } catch (Exception e2) { log("NF", "createBond failed " + e2); return false; }
            }
            long deadline = System.currentTimeMillis() + 90000;
            while (running && !bondedNow && System.currentTimeMillis() < deadline) sleep(1000);
            return bondedNow;
        }

        void runSteps() {
            boolean bondRetried = false;
            while (running && connOk && gatt != null) {
                List<NfStep> steps = nfSteps;
                if (steps.isEmpty()) { sleep(5000); continue; }
                for (NfStep s : steps) {
                    if (!running || !connOk) break;
                    NfStep act;
                    synchronized (nfActions) { act = nfActions.poll(); }
                    if (act != null) { log("NF", "ACTION " + act.name); s = act; }
                    nfState = "step:" + s.name;
                    byte[] payload;
                    if (s.timeSync) payload = timeSyncPayload();
                    else if ("profile68".equals(s.name)) payload = buildProfile68();
                    else if ("daily113".equals(s.name)) payload = buildDaily113(0);
                    else if ("sleep113".equals(s.name)) payload = buildDaily113(1);
                    else if ("hr113".equals(s.name)) payload = buildDaily113(2);
                    else if ("hr215".equals(s.name)) payload = buildHr215();
                    else if ("sed218".equals(s.name)) payload = buildReminder(218, 4, true);
                    else if ("drink227".equals(s.name)) payload = buildReminder(227, 7, true);
                    else if ("med224".equals(s.name)) payload = buildReminder(224, 6, false);
                    else if ("meals472".equals(s.name)) payload = buildReminder(472, 21, false);
                    else if ("wash475".equals(s.name)) payload = buildReminder(475, 22, true);
                    else if ("dnd230".equals(s.name)) payload = buildDnd230();
                    else if ("sleep490".equals(s.name)) payload = buildSleep490();
                    else if ("clock221".equals(s.name)) payload = buildClock221();
                    else if ("weather128".equals(s.name)) payload = buildWeather128();
                    else if (s.id == 0 && (s.payload == null || s.payload.length == 0)) payload = cmd0Payload();
                    else payload = s.payload;
                    log("NF", "SEND " + s.name + " id=" + s.id + " payload=" + hex(payload));
                    byte[] r = sendSeWear(s.id, payload, 12000);
                    if (r == null && s.id == 0 && !bondRetried && connOk) {
                        bondRetried = true;
                        log("NF", "cmd0 silent -> bonding (tap Yes on watch)");
                        if (bond()) {
                            log("NF", "bonded -> resend cmd0");
                            r = sendSeWear(0, cmd0Payload(), 12000);
                        }
                    }
                    log("NF", "STEP " + s.name + " -> " + (r == null ? "TIMEOUT" : ("reply len=" + r.length + " hex=" + hex(r))));
                    if (r != null && s.id == 0 && !bindDoneSession) {
                        bindDoneSession = true;
                        doBindSequence();
                    }
                    sleep(Math.max(350, s.waitMs));
                }
                if (connOk) sleep(2000);
            }
        }
        void close() {
            try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Exception ignored) {}
            gatt = null;
            synchronized (writeQ) { writeQ.clear(); writeBusy = false; }
            rxChunks = null;
        }
    }
}
