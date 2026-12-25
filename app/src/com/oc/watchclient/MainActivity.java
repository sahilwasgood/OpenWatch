package com.oc.watchclient;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    // NoiseFit-inspired: navy gradient header, stat rings, heart/stress cards, bottom nav.
    // DaFit-inspired: big-number stat tiles, device cards with quick actions.
    TextView fbStat, nfStat, fbHrBig, fbStepsLine, nfBig, payloadLine, tail, fbTimingLine, stressBig, syncLine, tileBatt, tileAutoHr, tileSteps, tileSleep, tileNfBatt, coinPill, updStatusTxt;
    View fbPill, nfPill, hrDot;
    RingView stepsRing, distRing, calRing, battRing;
    TextView stepsRingTxt, distRingTxt, calRingTxt, fbRingTextRef;
    SparkView spark;
    LinearLayout tabHome, tabDevices, tabLog, tabHealth, tabFaces;
    Button navHome, navDev, navLog, navHealth, navFaces;
    TextView avgHrTxt, maxHrTxt, zonesTxt, facesOut, moveStepsVal, moveDistVal, moveCalVal, perWatchTxt;
    TextView detailTitle, detailStats, detailAnalysis, aiStatusTxt;
    DetailChart detailChart;
    Button detailMeasureBtn;
    String detailMetric = "hr", lastLocalAnalysis = "";
    View moveStepsFill, moveDistFill, moveCalFill;
    Switch swFb, swNf;
    Handler h = new Handler(Looper.getMainLooper());
    float dens;
    final List<View> blobs = new ArrayList<>();
    ValueAnimator blobAnim;

    static class RingView extends View {
        float progress = 0f;
        int colA = Color.rgb(56, 225, 255), colB = Color.rgb(64, 170, 255);
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        RingView(android.content.Context c) { super(c); init(); }
        RingView(android.content.Context c, int a, int b) { super(c); colA = a; colB = b; init(); }
        void init() {
            track.setStyle(Paint.Style.STROKE); track.setStrokeWidth(20f); track.setColor(Color.argb(55, 255, 255, 255)); track.setStrokeCap(Paint.Cap.ROUND);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(20f); arc.setStrokeCap(Paint.Cap.ROUND);
        }
        void setProgress(float p) { progress = Math.max(0f, Math.min(1f, p)); invalidate(); }
        @Override protected void onSizeChanged(int w, int hh, int ow, int oh) {
            super.onSizeChanged(w, hh, ow, oh);
            arc.setShader(new android.graphics.SweepGradient(w / 2f, hh / 2f, new int[]{colA, colB}, null));
        }
        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            float w = getWidth(), hh = getHeight();
            float r = Math.min(w, hh) / 2f - 14f;
            RectF box = new RectF(w / 2f - r, hh / 2f - r, w / 2f + r, hh / 2f + r);
            cv.drawArc(box, 0, 360, false, track);
            cv.drawArc(box, -90, 360 * progress, false, arc);
        }
    }
    static class SparkView extends View {
        List<Integer> vals = new ArrayList<>();
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        SparkView(android.content.Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(5f); line.setColor(Color.rgb(255, 107, 129)); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
            fill.setColor(Color.argb(45, 255, 107, 129));
            dot.setColor(Color.rgb(255, 107, 129));
        }
        void setVals(List<Integer> v) { vals = new ArrayList<>(v); invalidate(); }
        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            if (vals.size() < 2) return;
            float w = getWidth(), hh = getHeight();
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (int v : vals) { min = Math.min(min, v); max = Math.max(max, v); }
            if (max == min) max = min + 10;
            Path path = new Path(), fillPath = new Path();
            for (int i = 0; i < vals.size(); i++) {
                float x = w * i / (vals.size() - 1f);
                float y = hh - 8 - (vals.get(i) - min) * (hh - 16) / (max - min);
                if (i == 0) { path.moveTo(x, y); fillPath.moveTo(x, hh); fillPath.lineTo(x, y); }
                else { path.lineTo(x, y); fillPath.lineTo(x, y); }
                if (i == vals.size() - 1) fillPath.lineTo(x, hh);
            }
            fillPath.close();
            cv.drawPath(fillPath, fill);
            cv.drawPath(path, line);
            float ly = hh - 8 - (vals.get(vals.size() - 1) - min) * (hh - 16) / (max - min);
            cv.drawCircle(w - 6, ly, 8f, dot);
        }
    }

    static class DetailChart extends View {
        int mode = 0; // 0 line, 1 bars, 2 sleep bands, 3 two-bars (BP)
        List<Integer> vals = new ArrayList<>();
        List<int[]> recs = new ArrayList<>();
        int barColor = Color.rgb(56, 225, 255);
        DetailChart(android.content.Context c) { super(c); }
        void setLine(List<Integer> v, int color) { mode = 0; vals = new ArrayList<>(v); barColor = color; invalidate(); }
        void setBars(List<Integer> v, int color) { mode = 1; vals = new ArrayList<>(v); barColor = color; invalidate(); }
        void setSleep(List<int[]> r) { mode = 2; recs = new ArrayList<>(r); invalidate(); }
        void setBp(int sys, int dia) { mode = 3; vals = new ArrayList<>(); if (sys > 0) vals.add(sys); if (dia > 0) vals.add(dia); invalidate(); }
        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            float w = getWidth(), hh = getHeight();
            Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG); grid.setColor(Color.argb(40, 255, 255, 255)); grid.setStrokeWidth(2f);
            for (int i = 1; i < 4; i++) { float y = hh * i / 4f; cv.drawLine(12, y, w - 12, y, grid); }
            if (mode == 2) {
                if (recs.isEmpty()) return;
                int[] cols = {Color.rgb(120, 130, 160), Color.rgb(140, 200, 255), Color.rgb(80, 120, 255), Color.rgb(190, 140, 255)};
                float laneH = hh / 4f;
                for (int i = 0; i < recs.size(); i++) {
                    int[] r = recs.get(i);
                    int t = r[0] & 3;
                    float x0 = w * ((r[1] * 60 + r[2]) / 1440f);
                    float x1;
                    if (i + 1 < recs.size()) {
                        int[] nx = recs.get(i + 1);
                        float nn = w * ((nx[1] * 60 + nx[2]) / 1440f);
                        x1 = nn > x0 ? nn : w;
                    } else x1 = Math.min(w, x0 + w * 0.03f);
                    Paint pp = new Paint(Paint.ANTI_ALIAS_FLAG); pp.setColor(cols[t]);
                    cv.drawRoundRect(x0, laneH * t + 8, Math.max(x0 + 4, x1 - 3), laneH * (t + 1) - 8, 8f, 8f, pp);
                }
                return;
            }
            if (vals.size() < 1) return;
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (int v : vals) { if (v > 0) { min = Math.min(min, v); max = Math.max(max, v); } }
            if (min == Integer.MAX_VALUE) return;
            if (mode == 0) { min = Math.min(min, 50); max = Math.max(max, 100); }
            if (max == min) max = min + 10;
            Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
            lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(5f); lp.setStrokeCap(Paint.Cap.ROUND); lp.setStrokeJoin(Paint.Join.ROUND); lp.setColor(barColor);
            Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG); fp.setColor(Color.argb(45, Color.red(barColor), Color.green(barColor), Color.blue(barColor)));
            if (mode == 1 || mode == 3) {
                float bw = w / Math.max(1, vals.size());
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG); bp.setColor(barColor);
                for (int i = 0; i < vals.size(); i++) {
                    int v = vals.get(i);
                    if (v <= 0) continue;
                    float bh = (v - min) * (hh - 24) / (max - min) + 6;
                    float x = i * bw + bw * 0.18f;
                    cv.drawRoundRect(x, hh - bh, x + bw * 0.64f, hh - 4, 8f, 8f, bp);
                }
            } else {
                Path path = new Path(), fillPath = new Path();
                int n = 0;
                for (int i = 0; i < vals.size(); i++) {
                    int v = vals.get(i);
                    if (v <= 0) continue;
                    float x = vals.size() <= 1 ? w / 2f : w * i / (float) (vals.size() - 1);
                    float y = hh - 10 - (v - min) * (hh - 20) / (max - min);
                    if (n == 0) { path.moveTo(x, y); fillPath.moveTo(x, hh); fillPath.lineTo(x, y); }
                    else { path.lineTo(x, y); fillPath.lineTo(x, y); }
                    n++;
                }
                if (n >= 2) { fillPath.lineTo(w, hh); fillPath.close(); cv.drawPath(fillPath, fp); cv.drawPath(path, lp); }
            }
        }
    }

    GradientDrawable cardBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(64f);
        d.setColor(Color.argb(72, 32, 48, 96));
        d.setStroke(2, Color.argb(70, 255, 255, 255));
        return d;
    }
    GradientDrawable pillBg(int argb) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(999f);
        d.setColor(argb);
        return d;
    }
    TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }
    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg());
        int p = Math.round(18 * dens);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        int m = Math.round(9 * dens);
        lp.setMargins(0, m, 0, m);
        c.setLayoutParams(lp);
        c.setElevation(5f);
        pressFx(c);
        return c;
    }
    void pressFx(View v) {
        v.setOnTouchListener((view, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.985f).scaleY(0.985f).setDuration(90).start();
            else if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) view.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            return false;
        });
    }
    Button chip(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setTextSize(14);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(999f);
        if (primary) { d.setColor(Color.rgb(56, 225, 255)); b.setTextColor(Color.rgb(6, 24, 48)); }
        else { d.setColor(Color.argb(30, 255, 255, 255)); d.setStroke(2, Color.argb(110, 255, 255, 255)); b.setTextColor(Color.WHITE); }
        b.setBackground(d);
        int pv = Math.round(10 * dens), ph = Math.round(16 * dens);
        b.setPadding(ph, pv, ph, pv);
        b.setOnClickListener(v -> v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        int m = Math.round(5 * dens);
        lp.setMargins(m, m, m, m);
        b.setLayoutParams(lp);
        pressFx(b);
        return b;
    }
    EditText input(String hint, String val, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setHintTextColor(Color.argb(150, 255, 255, 255));
        e.setText(val); e.setTextColor(Color.WHITE); e.setTextSize(15);
        e.setInputType(inputType);
        e.setBackground(pillBg(Color.argb(36, 255, 255, 255)));
        int ph = Math.round(14 * dens), pv = Math.round(9 * dens);
        e.setPadding(ph, pv, ph, pv);
        return e;
    }
    LinearLayout.LayoutParams halfParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        int m = Math.round(5 * dens);
        lp.setMargins(m, m, m, m);
        return lp;
    }
    static byte[] unhex(String s) {
        s = s == null ? "" : s.replaceAll("[^0-9a-fA-F]", "");
        if (s.length() % 2 == 1) s += "0";
        byte[] o = new byte[s.length() / 2];
        for (int i = 0; i < o.length; i++) o[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return o;
    }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } catch (Exception ignored) {}
        dens = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);

        FrameLayout bg = new FrameLayout(this);
        GradientDrawable grad = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(6, 13, 36), Color.rgb(11, 27, 69), Color.rgb(7, 18, 48)});
        grad.setShape(GradientDrawable.RECTANGLE);
        View g1 = new View(this); g1.setBackground(grad);
        bg.addView(g1, new FrameLayout.LayoutParams(-1, -1));
        int[][] blobDefs = {{-80, 120, 380, 56, 130, 255}, {620, 300, 460, 30, 90, 220}, {120, 1250, 560, 20, 160, 180}};
        for (int[] b : blobDefs) {
            View v = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(Color.argb(70, b[3], b[4], b[5]));
            v.setBackground(gd);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(b[2], b[2]);
            lp.leftMargin = b[0]; lp.topMargin = b[1];
            bg.addView(v, lp);
            blobs.add(v);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try { bg.setRenderEffect(RenderEffect.createBlurEffect(30f, 30f, Shader.TileMode.CLAMP)); } catch (Exception ignored) {}
        }
        root.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        // slow blob drift so the glass backdrop feels alive
        blobAnim = ValueAnimator.ofFloat(0f, 1f);
        blobAnim.setDuration(9000);
        blobAnim.setRepeatMode(ValueAnimator.REVERSE);
        blobAnim.setRepeatCount(ValueAnimator.INFINITE);
        blobAnim.addUpdateListener(a -> {
            float t = (Float) a.getAnimatedValue();
            for (int i = 0; i < blobs.size(); i++) {
                View v = blobs.get(i);
                double ph = i * 2.1;
                v.setTranslationX((float) (Math.sin(t * 6.28 + ph) * 26 * dens));
                v.setTranslationY((float) (Math.cos(t * 6.28 + ph) * 20 * dens));
            }
        });
        blobAnim.start();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * dens);
        col.setPadding(pad, pad, pad, Math.round(96 * dens));
        scroll.addView(col, new LinearLayout.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        // header (NoiseFit style)
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = tv("⌚", 20, Color.rgb(6, 24, 48), true);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable av = new GradientDrawable(); av.setShape(GradientDrawable.OVAL); av.setColor(Color.rgb(56, 225, 255));
        avatar.setBackground(av);
        int avSz = Math.round(46 * dens);
        header.addView(avatar, new LinearLayout.LayoutParams(avSz, avSz));
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(0, -2, 1f);
        htlp.leftMargin = Math.round(12 * dens);
        ht.setLayoutParams(htlp);
        ht.addView(tv("Today", 24, Color.WHITE, true));
        syncLine = tv("synced —", 13, Color.argb(190, 255, 255, 255), false);
        ht.addView(syncLine);
        header.addView(ht);
        TextView coin = tv("v—", 14, Color.rgb(30, 22, 0), true);
        coinPill = coin;
        coin.setGravity(Gravity.CENTER);
        coin.setBackground(pillBg(Color.rgb(255, 200, 87)));
        coin.setTag("coin");
        int cpv = Math.round(8 * dens), cph = Math.round(14 * dens);
        coin.setPadding(cph, cpv, cph, cpv);
        header.addView(coin);
        col.addView(header);
        payloadLine = tv("", 12, Color.argb(180, 255, 255, 255), false);
        col.addView(payloadLine);

        // (service Start/Stop lives in the Devices tab — global, not per-watch, not on Home)

        // ---------- HOME ----------
        tabHome = new LinearLayout(this);
        tabHome.setOrientation(LinearLayout.VERTICAL);
        col.addView(tabHome);

        LinearLayout rings = new LinearLayout(this);
        rings.setGravity(Gravity.CENTER);
        stepsRing = ringWithLabel(rings, "Steps", Color.rgb(56, 225, 255), Color.rgb(64, 170, 255));
        stepsRingTxt = (TextView) stepsRing.getTag();
        distRing = ringWithLabel(rings, "Distance", Color.rgb(55, 224, 160), Color.rgb(56, 225, 255));
        distRingTxt = (TextView) distRing.getTag();
        calRing = ringWithLabel(rings, "Calories", Color.rgb(255, 170, 80), Color.rgb(255, 107, 129));
        calRingTxt = (TextView) calRing.getTag();
        tabHome.addView(rings);

        tabHome.addView(tv("Heart & stress", 20, Color.WHITE, true));
        LinearLayout hsRow = new LinearLayout(this);
        LinearLayout hrCard = card();
        LinearLayout.LayoutParams hrCardLp = new LinearLayout.LayoutParams(0, -2, 1f);
        hrCardLp.rightMargin = Math.round(6 * dens);
        hrCard.setLayoutParams(hrCardLp);
        LinearLayout hrTop = new LinearLayout(this);
        hrTop.setGravity(Gravity.CENTER_VERTICAL);
        hrDot = new View(this);
        GradientDrawable hd = new GradientDrawable(); hd.setShape(GradientDrawable.OVAL); hd.setColor(Color.rgb(255, 107, 129));
        hrDot.setBackground(hd);
        int hdSz = Math.round(12 * dens);
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(hdSz, hdSz);
        hdlp.rightMargin = Math.round(8 * dens);
        hrDot.setLayoutParams(hdlp);
        hrTop.addView(hrDot);
        hrTop.addView(tv("Heart rate", 16, Color.WHITE, true));
        hrCard.addView(hrTop);
        fbHrBig = tv("— bpm", 26, Color.WHITE, true);
        hrCard.addView(fbHrBig);
        spark = new SparkView(this);
        spark.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.round(52 * dens)));
        hrCard.addView(spark);
        hrCard.setOnClickListener(v -> goDetail("hr"));
        hsRow.addView(hrCard);
        LinearLayout stCard = card();
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, -2, 1f);
        stLp.leftMargin = Math.round(6 * dens);
        stCard.setLayoutParams(stLp);
        stCard.addView(tv("Stress", 16, Color.WHITE, true));
        stressBig = tv("—", 26, Color.WHITE, true);
        stCard.addView(stressBig);
        stCard.addView(tv("all-day max", 12, Color.argb(180, 255, 255, 255), false));
        stCard.setOnClickListener(v -> goDetail("stress"));
        hsRow.addView(stCard);
        tabHome.addView(hsRow);

        // stat tiles (DaFit-style big numbers)
        tabHome.addView(tv("Today tiles", 20, Color.WHITE, true));
        LinearLayout tiles1 = new LinearLayout(this);
        tileBatt = tile(tiles1, "Battery", "—");
        tileAutoHr = tile(tiles1, "Auto-HR", "—");
        tabHome.addView(tiles1);
        LinearLayout tiles2 = new LinearLayout(this);
        tileSteps = tile(tiles2, "Steps goal", "—");
        tileSleep = tile(tiles2, "Sleep", "—");
        tabHome.addView(tiles2);
        LinearLayout tiles3 = new LinearLayout(this);
        tileNfBatt = tile(tiles3, "Noise battery", "—");
        TextView tileHomeActs = tile(tiles3, "Quick", "actions ↓");
        tabHome.addView(tiles3);
        if (tileSteps != null) tileSteps.setOnClickListener(v -> goDetail("steps"));
        if (tileSleep != null) tileSleep.setOnClickListener(v -> goDetail("sleep"));
        if (stressBig != null) stressBig.setOnClickListener(v -> goDetail("stress"));

        LinearLayout homeActs = new LinearLayout(this);
        Button bHr = chip("Measure HR", true);
        bHr.setOnClickListener(v -> enqueueFb("measure-hr", 0x6D, "00", 55000));
        Button bFind = chip("Find watch", false);
        bFind.setOnClickListener(v -> enqueueFb("find-watch", 0x61, "", 800));
        Button bTime = chip("Sync time", false);
        bTime.setOnClickListener(v -> enqueueFb("sync-time", 0x31, syncTimeHex(), 800));
        homeActs.addView(bHr); homeActs.addView(bFind); homeActs.addView(bTime);
        tabHome.addView(homeActs);
        tabHome.addView(tv("SpO₂ and sleep tiles update when the watch reports them (0x6B / 0x32).", 12, Color.argb(170, 255, 255, 255), false));

        // ---------- HEALTH ----------
        tabHealth = new LinearLayout(this);
        tabHealth.setOrientation(LinearLayout.VERTICAL);
        tabHealth.setVisibility(View.GONE);
        col.addView(tabHealth);
        buildHealthTab();

        // ---------- DEVICES ----------
        tabDevices = new LinearLayout(this);
        tabDevices.setOrientation(LinearLayout.VERTICAL);
        tabDevices.setVisibility(View.GONE);
        col.addView(tabDevices);
        buildDevicesTab();

        // ---------- FACES ----------
        tabFaces = new LinearLayout(this);
        tabFaces.setOrientation(LinearLayout.VERTICAL);
        tabFaces.setVisibility(View.GONE);
        col.addView(tabFaces);
        buildFacesTab();

        // ---------- LOG ----------
        tabLog = new LinearLayout(this);
        tabLog.setOrientation(LinearLayout.VERTICAL);
        tabLog.setVisibility(View.GONE);
        col.addView(tabLog);
        LinearLayout logTools = new LinearLayout(this);
        Button bCopy = chip("Copy log", true);
        bCopy.setOnClickListener(v -> { copyLog(); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        Button bDl = chip("Download", false);
        bDl.setOnClickListener(v -> { downloadLog(); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        Button bClr = chip("Clear", false);
        bClr.setOnClickListener(v -> { clearLog(); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        logTools.addView(bCopy); logTools.addView(bDl); logTools.addView(bClr);
        tabLog.addView(logTools);
        LinearLayout logCard = card();
        logCard.addView(tv("Live log", 18, Color.WHITE, true));
        tail = tv("", 11, Color.rgb(190, 235, 200), false);
        tail.setTypeface(android.graphics.Typeface.MONOSPACE);
        logCard.addView(tail);
        tabLog.addView(logCard);
        buildProfileCard(tabLog);
        buildServiceCard(tabLog);
        buildApiCard(tabLog);

        // bottom nav
        LinearLayout nav = new LinearLayout(this);
        nav.setBackground(pillBg(Color.argb(235, 10, 20, 48)));
        nav.setPadding(Math.round(10 * dens), Math.round(10 * dens), Math.round(10 * dens), Math.round(14 * dens));
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(-1, -2);
        navLp.gravity = Gravity.BOTTOM;
        navLp.setMargins(Math.round(14 * dens), 0, Math.round(14 * dens), Math.round(14 * dens));
        nav.setLayoutParams(navLp);
        navHome = navBtn("⌂ Home", true);
        navHealth = navBtn("♥ Health", false);
        navDev = navBtn("▣ Devices", false);
        navFaces = navBtn("◷ Faces", false);
        navLog = navBtn("⚙ Settings", false);
        navHome.setOnClickListener(v -> showTab(0));
        navHealth.setOnClickListener(v -> showTab(1));
        navDev.setOnClickListener(v -> showTab(2));
        navFaces.setOnClickListener(v -> showTab(3));
        navLog.setOnClickListener(v -> showTab(4));
        nav.addView(navHome); nav.addView(navHealth); nav.addView(navDev); nav.addView(navFaces); nav.addView(navLog);
        root.addView(nav);

        setContentView(root);
        requestPerms();

        View[] cards = {header, tabHome};
        for (int i = 0; i < cards.length; i++) {
            View c = cards[i];
            c.setAlpha(0f); c.setTranslationY(36f);
            final int delay = i * 110;
            c.postDelayed(() -> c.animate().alpha(1f).translationY(0f).setDuration(420).setInterpolator(new android.view.animation.OvershootInterpolator(0.6f)).start(), delay);
        }

        Runnable loop = new Runnable() {
            @Override public void run() {
                boolean fbConn = WatchService.fbConnected;
                boolean nfConn = WatchService.nfConnected;
                if (fbPill != null) fbPill.setBackground(pillBg(fbConn ? 0xFF37C978 : 0xFFE8B93E));
                if (nfPill != null) nfPill.setBackground(pillBg(nfConn ? 0xFF37C978 : 0xFFE8B93E));
                // Combined stats: steps/calories = SUM both watches; distance = FB (NF scale unverified); HR = avg of fresh readings; sleep = longer recording; stress = avg of available.
                int stepsTot = (WatchService.fbStepCount >= 0 ? WatchService.fbStepCount : 0) + (WatchService.nfStepCount >= 0 ? WatchService.nfStepCount : 0);
                boolean anySteps = WatchService.fbStepCount >= 0 || WatchService.nfStepCount >= 0;
                int calTot = (WatchService.fbCal >= 0 ? WatchService.fbCal : 0) + (WatchService.nfCal >= 0 ? WatchService.nfCal : 0);
                boolean anyCal = WatchService.fbCal >= 0 || WatchService.nfCal >= 0;
                if (stepsRing != null) stepsRing.setProgress(anySteps ? Math.min(1f, stepsTot / 10000f) : 0f);
                if (stepsRingTxt != null) stepsRingTxt.setText(anySteps ? String.valueOf(stepsTot) : "—");
                if (distRing != null) distRing.setProgress(WatchService.fbDistM >= 0 ? WatchService.fbDistM / 8000f : 0f);
                if (distRingTxt != null) distRingTxt.setText(WatchService.fbDistM >= 0 ? String.format(java.util.Locale.ROOT, "%.2f", WatchService.fbDistM / 1000.0) : "—");
                if (calRing != null) calRing.setProgress(anyCal ? Math.min(1f, calTot / 500f) : 0f);
                if (calRingTxt != null) calRingTxt.setText(anyCal ? String.valueOf(calTot) : "—");
                if (coinPill != null) coinPill.setText("v" + (WatchService.payloadVersion == null ? "—" : WatchService.payloadVersion.split("@")[0]));
                if (battRing != null) battRing.setProgress(WatchService.fbBattery >= 0 ? WatchService.fbBattery / 100f : 0f);
                if (fbRingTextRef != null) fbRingTextRef.setText(WatchService.fbBattery >= 0 ? WatchService.fbBattery + "%" : "—");
                if (spark != null) { synchronized (WatchService.fbHrHist) { spark.setVals(new ArrayList<>(WatchService.fbHrHist)); } }
                long nowMs = System.currentTimeMillis();
                boolean fbFresh = WatchService.fbHr >= 0 && nowMs - WatchService.fbHrMs < 15 * 60 * 1000;
                boolean nfFresh = WatchService.nfHr >= 0 && nowMs - WatchService.nfHrMs < 15 * 60 * 1000;
                if (fbHrBig != null) {
                    if (fbFresh && nfFresh) fbHrBig.setText(Math.round((WatchService.fbHr + WatchService.nfHr) / 2f) + " bpm avg");
                    else if (WatchService.fbHr >= 0) fbHrBig.setText(WatchService.fbHr + " bpm");
                    else if (WatchService.nfHr >= 0) fbHrBig.setText(WatchService.nfHr + " bpm");
                    else fbHrBig.setText("— bpm");
                }
                if (stressBig != null) {
                    int stAvg = -1;
                    if (WatchService.fbStressMax >= 0 && WatchService.nfStressMax >= 0) stAvg = Math.round((WatchService.fbStressMax + WatchService.nfStressMax) / 2f);
                    else if (WatchService.fbStressMax >= 0) stAvg = WatchService.fbStressMax;
                    else if (WatchService.nfStressMax >= 0) stAvg = WatchService.nfStressMax;
                    stressBig.setText(stAvg >= 0 ? String.valueOf(stAvg) : (WatchService.fbStressOn ? "on" : "—"));
                }
                if (hrDot != null) hrDot.setAlpha(WatchService.fbHr >= 0 ? (0.55f + 0.45f * (float) Math.abs(Math.sin(System.currentTimeMillis() / 480.0))) : 0.35f);
                if (fbStepsLine != null) fbStepsLine.setText("steps " + (WatchService.fbStepCount >= 0 ? WatchService.fbStepCount : "—"));
                if (fbTimingLine != null) fbTimingLine.setText("auto-HR " + (WatchService.fbTimingMin < 0 ? "—" : WatchService.fbTimingMin == 0 ? "off" : "every " + WatchService.fbTimingMin + " min") + "  ·  battery " + (WatchService.fbBattery >= 0 ? WatchService.fbBattery + "%" : "—"));
                if (tileBatt != null) tileBatt.setText(WatchService.fbBattery >= 0 ? WatchService.fbBattery + "%" : "—");
                if (tileAutoHr != null) tileAutoHr.setText(WatchService.fbTimingMin < 0 ? "—" : WatchService.fbTimingMin == 0 ? "off" : WatchService.fbTimingMin + " min");
                if (tileSteps != null) tileSteps.setText(anySteps ? stepsTot + " / 10000" + (WatchService.fbStepCount >= 0 && WatchService.nfStepCount >= 0 ? " (FB " + WatchService.fbStepCount + " + NF " + WatchService.nfStepCount + ")" : "") : "—");
                if (tileSleep != null) {
                    int slp = Math.max(WatchService.fbSleepMin, WatchService.nfSleepMin);
                    tileSleep.setText(slp > 0 ? (slp / 60) + "h " + (slp % 60) + "m" : "—");
                }
                if (tileNfBatt != null) tileNfBatt.setText(nfConn ? (WatchService.nfBattery >= 0 ? WatchService.nfBattery + "%" : "linked") : "off");
                if (fbStat != null) fbStat.setText("FB: " + WatchService.fbState);
                if (nfBig != null) nfBig.setText("off".equals(WatchService.nfState) ? "off" : (nfConn ? (WatchService.nfBattery >= 0 ? WatchService.nfBattery + "%" : "linked") : "searching…"));
                if (nfStat != null) nfStat.setText("NF: " + WatchService.nfState + "  ·  44:7C:37:AF:D1:1F");
                try {
                    List<Integer> hist;
                    synchronized (WatchService.fbHrHist) { hist = new ArrayList<>(WatchService.fbHrHist); }
                    if (!hist.isEmpty()) {
                        int sum = 0, mx = 0; int[] zones = new int[6];
                        for (int v : hist) {
                            sum += v; mx = Math.max(mx, v);
                            if (v >= 179) zones[5]++; else if (v >= 160) zones[4]++; else if (v >= 140) zones[3]++; else if (v >= 120) zones[2]++; else if (v >= 100) zones[1]++; else zones[0]++;
                        }
                        if (avgHrTxt != null) avgHrTxt.setText(Math.round(sum / (float) hist.size()) + " bpm");
                        if (maxHrTxt != null) maxHrTxt.setText(mx + " bpm");
                        if (zonesTxt != null) zonesTxt.setText("Zone 5  " + zones[5] + " samples · ≥179\nZone 4  " + zones[4] + " · ≥160\nZone 3  " + zones[3] + " · ≥140\nZone 2  " + zones[2] + " · ≥120\nZone 1  " + zones[1] + " · ≥100\nRest  " + zones[0] + " · <100");
                    }
                    setMoveBar(moveStepsFill, anySteps ? stepsTot / 10000f : 0f);
                    setMoveBar(moveDistFill, WatchService.fbDistM >= 0 ? WatchService.fbDistM / 8000f : 0f);
                    setMoveBar(moveCalFill, anyCal ? calTot / 500f : 0f);
                    if (perWatchTxt != null) perWatchTxt.setText(
                            "Fire-Boltt — steps " + (WatchService.fbStepCount >= 0 ? WatchService.fbStepCount : "—") + " · HR " + (WatchService.fbHr >= 0 ? WatchService.fbHr + " bpm" : "—") + " · batt " + (WatchService.fbBattery >= 0 ? WatchService.fbBattery + "%" : "—") +
                            "\nNoise NF2 — steps " + (WatchService.nfStepCount >= 0 ? WatchService.nfStepCount : "—") + " · HR " + (WatchService.nfHr >= 0 ? WatchService.nfHr + " bpm" : "—") + " · batt " + (WatchService.nfBattery >= 0 ? WatchService.nfBattery + "%" : "—") + (nfConn ? "" : "  (engine off/disconnected)"));
                } catch (Exception ignored) {}
                if (syncLine != null) syncLine.setText(WatchService.running ? "synced · live" : "service stopped");
                try {
                    boolean fbE = WatchService.prefEnabled(MainActivity.this, "fb_enabled", WatchService.payloadFbEnabled);
                    boolean nfE = WatchService.prefEnabled(MainActivity.this, "nf_enabled", WatchService.payloadNfEnabled);
                    if (swFb != null && swFb.isChecked() != fbE) swFb.setChecked(fbE);
                    if (swNf != null && swNf.isChecked() != nfE) swNf.setChecked(nfE);
                } catch (Exception ignored) {}
                if (payloadLine != null) {
                    long ago = WatchService.lastPayloadFetchMs == 0 ? -1 : (System.currentTimeMillis() - WatchService.lastPayloadFetchMs) / 1000;
                    payloadLine.setText("Payloads v" + WatchService.payloadVersion + (WatchService.payloadOk ? " · server OK" : " · built-in defaults") + (ago >= 0 ? " · fetched " + ago + "s ago" : "") + " · running=" + WatchService.running);
                }
                if (updStatusTxt != null) updStatusTxt.setText("Updates: " + WatchService.updateStatus);
                if (tabHealth != null && tabHealth.getVisibility() == View.VISIBLE) refreshDetail();
                try {
                    File f = new File(getExternalFilesDir(null), "watchclient.log");
                    if (f.exists() && tail != null) {
                        BufferedReader r = new BufferedReader(new FileReader(f));
                        List<String> lines = new ArrayList<>();
                        List<String> faceLines = new ArrayList<>();
                        String ln; while ((ln = r.readLine()) != null) {
                            lines.add(ln); if (lines.size() > 40) lines.remove(0);
                            if (ln.contains("QUERY_SUP_FACES") || ln.contains("QUERY_CUR_FACE") || ln.contains("QUERY_FACE_LAYOUT")) {
                                faceLines.add(ln); if (faceLines.size() > 8) faceLines.remove(0);
                            }
                        }
                        r.close();
                        tail.setText(String.join("\n", lines));
                        if (facesOut != null && !faceLines.isEmpty()) facesOut.setText(String.join("\n", faceLines));
                    }
                } catch (Exception ignored) {}
                h.postDelayed(this, 1000);
            }
        };
        h.post(loop);
    }

    TextView tile(LinearLayout parent, String label, String init) {
        LinearLayout c = card();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        int m = Math.round(6 * dens);
        lp.setMargins(m, m, m, m);
        c.setLayoutParams(lp);
        c.addView(tv(label, 13, Color.argb(190, 255, 255, 255), false));
        TextView v = tv(init, 22, Color.WHITE, true);
        c.addView(v);
        parent.addView(c);
        return v;
    }

    RingView ringWithLabel(LinearLayout parent, String label, int c1, int c2) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, -2, 1f);
        int m = Math.round(6 * dens);
        cellLp.setMargins(m, m, m, m);
        cell.setLayoutParams(cellLp);
        FrameLayout wrap = new FrameLayout(this);
        RingView ring = new RingView(this, c1, c2);
        int sz = Math.round(104 * dens);
        wrap.addView(ring, new FrameLayout.LayoutParams(sz, sz));
        TextView center = tv("—", 19, Color.WHITE, true);
        center.setGravity(Gravity.CENTER);
        wrap.addView(center, new FrameLayout.LayoutParams(sz, sz));
        ring.setTag(center);
        cell.addView(wrap);
        TextView lab = tv(label, 14, Color.argb(210, 255, 255, 255), false);
        lab.setGravity(Gravity.CENTER);
        cell.addView(lab);
        parent.addView(cell);
        return ring;
    }

    void showTab(int t) {
        tabHome.setVisibility(t == 0 ? View.VISIBLE : View.GONE);
        tabHealth.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        tabDevices.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        tabFaces.setVisibility(t == 3 ? View.VISIBLE : View.GONE);
        tabLog.setVisibility(t == 4 ? View.VISIBLE : View.GONE);
        int on = Color.rgb(56, 225, 255), off = Color.rgb(160, 175, 205);
        navHome.setTextColor(t == 0 ? on : off);
        navHealth.setTextColor(t == 1 ? on : off);
        navDev.setTextColor(t == 2 ? on : off);
        navFaces.setTextColor(t == 3 ? on : off);
        navLog.setTextColor(t == 4 ? on : off);
    }
    Button navBtn(String text, boolean active) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setTextSize(11.5f);
        b.setPadding(Math.round(4 * dens), Math.round(8 * dens), Math.round(4 * dens), Math.round(8 * dens));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setTextColor(active ? Color.rgb(56, 225, 255) : Color.rgb(160, 175, 205));
        b.setBackground(pillBg(Color.TRANSPARENT));
        b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        return b;
    }

    Switch engineSwitch(String label, String prefKey, boolean payloadDefault) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(15);
        SharedPreferences p = getSharedPreferences("engines", MODE_PRIVATE);
        boolean init = p.contains(prefKey) ? p.getBoolean(prefKey, payloadDefault) : payloadDefault;
        sw.setChecked(init);
        try {
            sw.setThumbTintList(ColorStateList.valueOf(Color.rgb(56, 225, 255)));
            sw.setTrackTintList(ColorStateList.valueOf(Color.argb(120, 120, 140, 180)));
        } catch (Exception ignored) {}
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            buttonView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            getSharedPreferences("engines", MODE_PRIVATE).edit().putBoolean(prefKey, isChecked).apply();
            // local feedback into the log file for traceability
            WatchService.log("UI", "engine " + prefKey + " -> " + isChecked);
        });
        return sw;
    }

    void buildDevicesTab() {
        LinearLayout fbCard = card();
        LinearLayout fbHead = new LinearLayout(this);
        fbHead.setGravity(Gravity.CENTER_VERTICAL);
        fbHead.addView(tv("Fire-Boltt 039", 20, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1f));
        fbPill = new View(this); fbPill.setBackground(pillBg(0xFF2F6F4F));
        int dotSz = Math.round(14 * dens);
        fbHead.addView(fbPill, new LinearLayout.LayoutParams(dotSz, dotSz));
        fbCard.addView(fbHead);
        fbCard.addView(engineSwitch("Fire-Boltt engine", "fb_enabled", WatchService.payloadFbEnabled));
        LinearLayout fbBody = new LinearLayout(this);
        fbBody.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout ringWrap = new FrameLayout(this);
        battRing = new RingView(this, Color.rgb(55, 224, 160), Color.rgb(64, 170, 255));
        int ringSz = Math.round(118 * dens);
        ringWrap.addView(battRing, new FrameLayout.LayoutParams(ringSz, ringSz));
        fbRingTextRef = tv("—", 24, Color.WHITE, true);
        fbRingTextRef.setGravity(Gravity.CENTER);
        ringWrap.addView(fbRingTextRef, new FrameLayout.LayoutParams(ringSz, ringSz));
        fbBody.addView(ringWrap);
        LinearLayout nums = new LinearLayout(this);
        nums.setOrientation(LinearLayout.VERTICAL);
        fbStepsLine = tv("steps —", 16, Color.argb(225, 255, 255, 255), false);
        nums.addView(fbStepsLine);
        fbTimingLine = tv("auto-HR —", 16, Color.argb(225, 255, 255, 255), false);
        nums.addView(fbTimingLine);
        fbBody.addView(nums);
        fbCard.addView(fbBody);
        fbStat = tv("idle", 13, Color.argb(200, 255, 255, 255), false);
        fbCard.addView(fbStat);
        LinearLayout acts = new LinearLayout(this);
        Button bHr = chip("Measure HR", true);
        bHr.setOnClickListener(v -> enqueueFb("measure-hr", 0x6D, "00", 55000));
        Button bFind = chip("Find watch", false);
        bFind.setOnClickListener(v -> enqueueFb("find-watch", 0x61, "", 800));
        Button bTime = chip("Sync time", false);
        bTime.setOnClickListener(v -> enqueueFb("sync-time", 0x31, syncTimeHex(), 800));
        acts.addView(bHr); acts.addView(bFind); acts.addView(bTime);
        fbCard.addView(acts);
        tabDevices.addView(fbCard);

        LinearLayout nfCard = card();
        LinearLayout nfHead = new LinearLayout(this);
        nfHead.setGravity(Gravity.CENTER_VERTICAL);
        nfHead.addView(tv("Noise NF 2", 20, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1f));
        nfPill = new View(this); nfPill.setBackground(pillBg(0xFF2F6F4F));
        nfHead.addView(nfPill, new LinearLayout.LayoutParams(dotSz, dotSz));
        nfCard.addView(nfHead);
        nfCard.addView(engineSwitch("Noise engine", "nf_enabled", WatchService.payloadNfEnabled));
        nfBig = tv("searching…", 30, Color.WHITE, true);
        nfCard.addView(nfBig);
        nfStat = tv("idle", 14, Color.argb(210, 255, 255, 255), false);
        nfCard.addView(nfStat);
        LinearLayout nacts = new LinearLayout(this);
        Button bNt = chip("Sync time", true);
        bNt.setOnClickListener(v -> enqueueNf("timesync48", 48, null));
        Button bNd = chip("DevInfo", false);
        bNd.setOnClickListener(v -> enqueueNf("devinfo32", 32, unhex("0820")));
        Button bNb = chip("Battery", false);
        bNb.setOnClickListener(v -> enqueueNf("battery33", 33, unhex("0821")));
        nacts.addView(bNt); nacts.addView(bNd); nacts.addView(bNb);
        nfCard.addView(nacts);
        tabDevices.addView(nfCard);

        // ---------- Fire-Boltt full controls (console parity) ----------
        LinearLayout fbCtl = card();
        fbCtl.addView(tv("Fire-Boltt controls", 18, Color.WHITE, true));
        fbCtl.addView(tv("Queries, measures and settings — same commands as the web console. Applies to the connected watch showing above.", 12, Color.argb(190, 255, 255, 255), false));
        LinearLayout r;
        r = chipRow(fbCtl);
        addFbChip(r, "DevInfo", 0xBA, "00", 800);
        addFbChip(r, "Firmware", 0x2E, "", 800);
        addFbChip(r, "Faces", 0x84, "", 800);
        addFbChip(r, "Alarms", 0xB9, "1504", 800);
        r = chipRow(fbCtl);
        addFbChip(r, "SpO2", 0x6B, "00", 20000);
        addFbChip(r, "BP", 0x69, "000000", 20000);
        addFbChip(r, "Steps cat", 0x59, "00", 800);
        addFbChip(r, "Past HR", 0x35, "00", 800);
        r = chipRow(fbCtl);
        Button bTim = chip("Timing HR cycle", false);
        bTim.setOnClickListener(v -> {
            int cur = getSharedPreferences("controls", MODE_PRIVATE).getInt("fb_timing_idx", 0);
            int[] vals = {1, 2, 4, 6, 0};
            int nv = vals[cur % vals.length];
            getSharedPreferences("controls", MODE_PRIVATE).edit().putInt("fb_timing_idx", cur + 1).apply();
            enqueueFb("timingHR-set", 0x1F, String.format(java.util.Locale.ROOT, "%02X", nv), 800);
            enqueueFb("timingHR-query", 0x2F, "", 800);
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        r.addView(bTim);
        addFbChip(r, "DND 22–07", 0x71, "16000700", 800);
        addFbChip(r, "Sedentary", 0x73, "1E640816", 800);
        r = chipRow(fbCtl);
        Button bVib = chip("Vibration cycle", false);
        bVib.setOnClickListener(v -> {
            int cur = getSharedPreferences("controls", MODE_PRIVATE).getInt("fb_vib_idx", 0);
            int nv = (cur % 3) + 1;
            getSharedPreferences("controls", MODE_PRIVATE).edit().putInt("fb_vib_idx", nv).apply();
            enqueueFb("vibration", 0xB8, String.format(java.util.Locale.ROOT, "01%02X", nv), 800);
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        r.addView(bVib);
        addFbChip(r, "Brightness", 0x7F, "02", 800);
        addFbChip(r, "Screen 15s", 0x7D, "0F", 800);
        r = chipRow(fbCtl);
        addFbChip(r, "Tap wake", 0x9C, "01", 800);
        addFbChip(r, "Pwr save on", 0x94, "01", 800);
        addFbChip(r, "Pwr save off", 0x94, "00", 800);
        r = chipRow(fbCtl);
        addFbChip(r, "Alarm adv set", 0xB9, "0500000101071e00007f", 1000);
        addFbChip(r, "Alarm adv del", 0xB9, "050200", 1000);
        tabDevices.addView(fbCtl);

        // ---------- Noise full controls (web-client parity) ----------
        LinearLayout nfCtl = card();
        nfCtl.addView(tv("Noise controls", 18, Color.WHITE, true));
        nfCtl.addView(tv("Monitoring, reminders and schedules — same builders as the NoiseClient web page. Work when NF 2 is linked (currently off).", 12, Color.argb(190, 255, 255, 255), false));
        String[][] nfBtns = {
            {"HR monitor", "hr215"}, {"Sedentary", "sed218"}, {"Drink water", "drink227"},
            {"Medication", "med224"}, {"Meals", "meals472"}, {"Wash hands", "wash475"},
            {"DND", "dnd230"}, {"Sleep mode", "sleep490"}, {"Alarm clock", "clock221"},
            {"Weather push", "weather128"}, {"Daily data", "daily113"}, {"HR data", "hr113"}, {"Sleep data", "sleep113"}
        };
        LinearLayout row2 = null;
        for (int i = 0; i < nfBtns.length; i++) {
            if (i % 3 == 0) row2 = chipRow(nfCtl);
            final String nm = nfBtns[i][1];
            Button bb = chip(nfBtns[i][0], false);
            bb.setOnClickListener(v -> enqueueNf(nm, 0, null));
            row2.addView(bb);
        }
        tabDevices.addView(nfCtl);

        // (global service controls live in Settings tab — see buildServiceCard)
    }

    void buildServiceCard(LinearLayout parent) {
        LinearLayout svcCard = card();
        svcCard.addView(tv("Service (both watches)", 18, Color.WHITE, true));
        svcCard.addView(tv("One background service drives both watches. Force-stop from Android Settings anytime — dies instantly, no auto-start on reboot.", 12, Color.argb(190, 255, 255, 255), false));
        LinearLayout srow = new LinearLayout(this);
        Button bStart = chip("Start service", true);
        bStart.setOnClickListener(v -> {
            Intent i = new Intent(this, WatchService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        Button bStop = chip("Stop service", false);
        bStop.setOnClickListener(v -> { stopService(new Intent(this, WatchService.class)); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        srow.addView(bStart); srow.addView(bStop);
        svcCard.addView(srow);
        updStatusTxt = tv("Updates: " + WatchService.updateStatus, 13, Color.argb(210, 255, 255, 255), false);
        svcCard.addView(updStatusTxt);
        Button bUpd = chip("Check for updates", false);
        bUpd.setOnClickListener(v -> { WatchService.checkUpdateAsync(MainActivity.this); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        svcCard.addView(bUpd);
        svcCard.addView(tv("Checks GitHub Releases hourly. Installs silently via Shizuku when available, otherwise opens the system installer.", 12, Color.argb(180, 255, 255, 255), false));
        parent.addView(svcCard);
    }

    View moveBar(LinearLayout parent, String label, int color) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView lab = tv(label, 15, Color.WHITE, false);
        row.addView(lab, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView val = tv("—", 15, Color.argb(210, 255, 255, 255), true);
        row.addView(val);
        parent.addView(row);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(pillBg(Color.argb(60, 255, 255, 255)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Math.round(7 * dens));
        blp.setMargins(0, Math.round(6 * dens), 0, Math.round(10 * dens));
        bar.setLayoutParams(blp);
        View fill = new View(this);
        fill.setBackground(pillBg(color));
        fill.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 0f));
        bar.addView(fill);
        parent.addView(bar);
        return fill;
    }
    void setMoveBar(View fill, float frac) {
        if (fill == null) return;
        float f = Math.max(0f, Math.min(1f, frac));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) fill.getLayoutParams();
        lp.weight = f * 100f;
        fill.setLayoutParams(lp);
        ViewParent p = fill.getParent();
        if (p instanceof View) ((View) p).requestLayout();
    }

    void buildHealthTab() {
        tabHealth.addView(tv("Health", 24, Color.WHITE, true));
        tabHealth.addView(tv("Combined from both watches · Today", 13, Color.argb(190, 255, 255, 255), false));

        LinearLayout moveCard = card();
        moveCard.addView(tv("Movement", 17, Color.WHITE, true));
        moveStepsFill = moveBar(moveCard, "Steps", Color.rgb(56, 225, 255));
        moveDistFill = moveBar(moveCard, "Distance", Color.rgb(55, 224, 160));
        moveCalFill = moveBar(moveCard, "Calories", Color.rgb(255, 170, 80));
        tabHealth.addView(moveCard);

        LinearLayout markers = card();
        markers.addView(tv("Fitness markers", 17, Color.WHITE, true));
        LinearLayout mrow = new LinearLayout(this);
        LinearLayout colAvg = new LinearLayout(this);
        colAvg.setOrientation(LinearLayout.VERTICAL);
        colAvg.addView(tv("Avg. heart rate", 13, Color.argb(190, 255, 255, 255), false));
        avgHrTxt = tv("— bpm", 20, Color.WHITE, true);
        colAvg.addView(avgHrTxt);
        LinearLayout.LayoutParams avgLp = new LinearLayout.LayoutParams(0, -2, 1f);
        colAvg.setLayoutParams(avgLp);
        LinearLayout colMax = new LinearLayout(this);
        colMax.setOrientation(LinearLayout.VERTICAL);
        colMax.addView(tv("Max heart rate", 13, Color.argb(190, 255, 255, 255), false));
        maxHrTxt = tv("— bpm", 20, Color.WHITE, true);
        colMax.addView(maxHrTxt);
        colMax.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        mrow.addView(colAvg); mrow.addView(colMax);
        markers.addView(mrow);
        zonesTxt = tv("", 14, Color.argb(225, 255, 255, 255), false);
        markers.addView(zonesTxt);
        tabHealth.addView(markers);

        LinearLayout perCard = card();
        perCard.addView(tv("By watch", 17, Color.WHITE, true));
        perWatchTxt = tv("—", 14, Color.argb(225, 255, 255, 255), false);
        perCard.addView(perWatchTxt);
        tabHealth.addView(perCard);

        LinearLayout acts = card();
        acts.addView(tv("Measure now (Fire-Boltt)", 17, Color.WHITE, true));
        LinearLayout arow = new LinearLayout(this);
        Button b1 = chip("HR", true); b1.setOnClickListener(v -> enqueueFb("measure-hr", 0x6D, "00", 55000));
        Button b2 = chip("SpO2", false); b2.setOnClickListener(v -> enqueueFb("measure-spo2", 0x6B, "00", 20000));
        Button b3 = chip("BP", false); b3.setOnClickListener(v -> enqueueFb("measure-bp", 0x69, "000000", 20000));
        arow.addView(b1); arow.addView(b2); arow.addView(b3);
        acts.addView(arow);
        acts.addView(tv("Heart-rate zones count samples from live measures (each ≈1 min apart while measuring). Sleep shows the longer of the two watches' recordings; steps/calories add both watches; HR/stress average fresh readings.", 12, Color.argb(180, 255, 255, 255), false));
        tabHealth.addView(acts);

        // tappable detail: chart + stats + analysis for the selected metric
        LinearLayout det = card();
        detailTitle = tv("Heart rate — detail", 19, Color.WHITE, true);
        det.addView(detailTitle);
        detailChart = new DetailChart(this);
        detailChart.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.round(168 * dens)));
        det.addView(detailChart);
        detailStats = tv("", 15, Color.argb(230, 255, 255, 255), false);
        det.addView(detailStats);
        detailAnalysis = tv("", 14, Color.argb(215, 220, 235, 255), false);
        det.addView(detailAnalysis);
        LinearLayout drow = new LinearLayout(this);
        Button bAi = chip("AI analysis", true);
        bAi.setOnClickListener(v -> askAi());
        detailMeasureBtn = chip("Measure HR", false);
        detailMeasureBtn.setOnClickListener(v -> detailMeasureAction());
        drow.addView(bAi); drow.addView(detailMeasureBtn);
        det.addView(drow);
        det.addView(tv("Tap HR / Stress / Sleep / Steps tiles on Home to switch this detail. AI analysis uses your API key from Settings (any OpenAI-compatible provider); without a key it shows the built-in analysis.", 12, Color.argb(170, 255, 255, 255), false));
        tabHealth.addView(det);
    }

    void goDetail(String metric) {
        detailMetric = metric;
        showTab(1);
        refreshDetail();
    }
    void detailMeasureAction() {
        switch (detailMetric) {
            case "hr":
                if (WatchService.fbMeasuring()) enqueueFb("measure-hr-cancel", 0x6D, "FF", 800);
                else enqueueFb("measure-hr", 0x6D, "00", 55000);
                break;
            case "stress":
                enqueueFb("stress-set", 0xB9, "1104", 700);
                enqueueFb("stress-hourly0", 0xB9, "110300", 700);
                enqueueFb("stress-hourly1", 0xB9, "110301", 700);
                break;
            case "sleep":
                enqueueFb("sleep-sync", 0x32, "", 1000);
                break;
            case "steps":
                enqueueFb("steps-cat0", 0x59, "00", 700);
                enqueueFb("steps-cat1", 0x59, "01", 700);
                break;
            case "bp":
                enqueueFb("measure-bp", 0x69, "000000", 20000);
                break;
            case "spo2":
                enqueueFb("measure-spo2", 0x6B, "00", 20000);
                break;
        }
    }
    String fmtMin(int mins) { return (mins / 60) + "h " + (mins % 60) + "m"; }
    void refreshDetail() {
        if (detailChart == null) return;
        try {
            String title = "", stats = "", analysis = "";
            if ("hr".equals(detailMetric)) {
                title = "Heart rate — detail (Fire-Boltt)";
                List<Integer> day = new ArrayList<>();
                int cnt = 0, sum = 0, mn = Integer.MAX_VALUE, mx = 0;
                int[] zones = new int[6];
                for (int v : WatchService.fbHrDay) {
                    day.add(v > 0 ? v : 0);
                    if (v > 0) { cnt++; sum += v; mn = Math.min(mn, v); mx = Math.max(mx, v); if (v >= 179) zones[5]++; else if (v >= 160) zones[4]++; else if (v >= 140) zones[3]++; else if (v >= 120) zones[2]++; else if (v >= 100) zones[1]++; else zones[0]++; }
                }
                if (cnt == 0) { synchronized (WatchService.fbHrHist) { day = new ArrayList<>(WatchService.fbHrHist); } cnt = day.size(); }
                detailChart.setLine(day, Color.rgb(255, 107, 129));
                if (cnt > 0) {
                    int avg = Math.round(sum / (float) Math.max(1, cnt));
                    stats = "samples " + cnt + " · avg " + avg + " · min " + (mn == Integer.MAX_VALUE ? "—" : mn) + " · max " + mx + " bpm" +
                            "\nzones(samples): ≥179 " + zones[5] + " · ≥160 " + zones[4] + " · ≥140 " + zones[3] + " · ≥120 " + zones[2] + " · ≥100 " + zones[1] + " · <100 " + zones[0];
                    analysis = hrAnalysis(day, cnt, avg, mn == Integer.MAX_VALUE ? 0 : mn, mx);
                } else stats = "No HR samples yet today — wear the watch and tap Measure HR.";
            } else if ("stress".equals(detailMetric)) {
                title = "Stress — detail (Fire-Boltt)";
                List<Integer> hrs = new ArrayList<>();
                int sum = 0, cnt = 0, mx = 0, peakH = -1, mn = Integer.MAX_VALUE;
                for (int i = 0; i < 48; i++) {
                    int v = WatchService.fbStressHourly[i];
                    hrs.add(v < 0 ? 0 : v);
                    if (v > 0) { cnt++; sum += v; mn = Math.min(mn, v); if (v > mx) { mx = v; peakH = i; } }
                }
                detailChart.setBars(hrs, Color.rgb(251, 191, 36));
                stats = cnt > 0 ? "half-hours " + cnt + " · avg " + Math.round(sum / (float) cnt) + " · min " + mn + " · max " + mx + (peakH >= 0 ? " at ~" + (peakH / 2) + ":00" : "") : "No stress samples yet — tap Measure (stress chain).";
                analysis = cnt > 0 ? stressAnalysis(hrs, cnt, sum, mx, peakH) : "";
            } else if ("sleep".equals(detailMetric)) {
                title = "Sleep — detail";
                List<int[]> recs;
                synchronized (WatchService.fbSleepRecs) { recs = new ArrayList<>(WatchService.fbSleepRecs); }
                detailChart.setSleep(recs);
                int deep = 0, light = 0, rem = 0;
                for (int i = 0; i + 1 < recs.size(); i++) {
                    int t0 = recs.get(i)[1] * 60 + recs.get(i)[2], t1 = recs.get(i + 1)[1] * 60 + recs.get(i + 1)[2];
                    int dur = t1 - t0; if (dur < 0) dur += 1440;
                    if (recs.get(i)[0] == 2) deep += dur; else if (recs.get(i)[0] == 3) rem += dur; else if (recs.get(i)[0] == 1) light += dur;
                }
                int tot = Math.max(WatchService.fbSleepMin, WatchService.nfSleepMin);
                stats = tot > 0 ? "total " + fmtMin(tot) + (deep + light + rem > 0 ? "\ndeep " + fmtMin(deep) + " · light " + fmtMin(light) + " · REM " + fmtMin(rem) : "") : "No sleep recorded yet — wear the watch overnight, then tap Measure (fetch).";
                analysis = tot > 0 ? sleepAnalysis(tot, deep, light, rem) : "";
            } else if ("steps".equals(detailMetric)) {
                title = "Steps — detail";
                List<Integer> buckets = new ArrayList<>();
                int totB = 0;
                for (int v : WatchService.fbStepBuckets) { buckets.add(Math.max(0, v)); if (v > 0) totB += v; }
                detailChart.setBars(buckets, Color.rgb(56, 225, 255));
                int tot = WatchService.fbStepCount >= 0 ? WatchService.fbStepCount : totB;
                stats = "today " + tot + " steps (FB) · buckets sum " + totB + (WatchService.nfStepCount >= 0 ? " · NF " + WatchService.nfStepCount : "");
                analysis = stepsAnalysis(tot);
            } else if ("bp".equals(detailMetric)) {
                title = "Blood pressure — detail";
                detailChart.setBp(WatchService.fbBpSys, WatchService.fbBpDia);
                stats = WatchService.fbBpSys > 0 ? WatchService.fbBpSys + " / " + WatchService.fbBpDia + " mmHg" : "No BP reading yet — tap Measure.";
                analysis = WatchService.fbBpSys > 0 ? bpAnalysis(WatchService.fbBpSys, WatchService.fbBpDia) : "";
            } else { // spo2
                title = "SpO₂ — detail";
                List<Integer> one = new ArrayList<>();
                if (WatchService.fbSpo2Val >= 0) one.add(WatchService.fbSpo2Val);
                detailChart.setBars(one, Color.rgb(96, 200, 255));
                stats = WatchService.fbSpo2Val >= 0 ? "latest " + WatchService.fbSpo2Val + "%" : "No SpO₂ reading yet — tap Measure.";
                analysis = WatchService.fbSpo2Val >= 0 ? spo2Analysis(WatchService.fbSpo2Val) : "";
            }
            if (detailTitle != null) detailTitle.setText(title);
            if (detailStats != null) detailStats.setText(stats);
            lastLocalAnalysis = analysis;
            if (detailAnalysis != null && !detailAnalysis.getText().toString().startsWith("AI:")) detailAnalysis.setText(analysis);
            if (detailMeasureBtn != null) {
                String lab;
                switch (detailMetric) {
                    case "hr": lab = WatchService.fbMeasuring() ? "Cancel measure" : "Measure now"; break;
                    case "stress": lab = "Fetch stress"; break;
                    case "sleep": lab = "Fetch sleep"; break;
                    case "steps": lab = "Fetch steps cat"; break;
                    case "bp": lab = "Measure BP"; break;
                    default: lab = "Measure SpO₂";
                }
                detailMeasureBtn.setText(lab);
            }
        } catch (Exception ignored) {}
    }
    String hrAnalysis(List<Integer> day, int cnt, int avg, int mn, int mx) {
        StringBuilder sb = new StringBuilder();
        sb.append("Average ").append(avg).append(" bpm across ").append(cnt).append(" samples. ");
        if (mn > 0 && mn < 60) sb.append("Lowest ").append(mn).append(" bpm looks like a resting/low reading. ");
        else if (mn >= 60) sb.append("No resting sample captured yet (wear it sitting still for a true resting value). ");
        if (mx >= 140) sb.append("Peak ").append(mx).append(" bpm suggests vigorous activity or strain at peak time. ");
        else if (mx >= 100) sb.append("Peak ").append(mx).append(" bpm = light-to-moderate activity. ");
        if (avg >= 60 && avg <= 100) sb.append("Average sits in the normal resting-to-light range.");
        else if (avg > 100) sb.append("Average is elevated — check sustained stress or recent exercise.");
        else if (avg > 0 && avg < 60) sb.append("Average is low — athletic resting profile or sensor gaps.");
        return sb.toString();
    }
    String stressAnalysis(List<Integer> hrs, int cnt, int sum, int mx, int peakH) {
        int avg = Math.round(sum / (float) Math.max(1, cnt));
        StringBuilder sb = new StringBuilder();
        sb.append("Average stress ").append(avg).append("/100, peak ").append(mx);
        if (peakH >= 0) sb.append(" around ").append(peakH / 2).append(":00");
        sb.append(". ");
        if (avg < 25) sb.append("Mostly calm day (0–25 = relaxed).");
        else if (avg < 50) sb.append("Moderate load — peaks are normal if brief.");
        else if (avg < 75) sb.append("High load for much of the day; look at what clusters around the peak hour.");
        else sb.append("Very high sustained stress — consider a break/reset today.");
        return sb.toString();
    }
    String sleepAnalysis(int tot, int deep, int light, int rem) {
        StringBuilder sb = new StringBuilder();
        sb.append("Total ").append(fmtMin(tot)).append(" (goal 8h). ");
        sb.append(tot >= 7 * 60 ? "Duration is in the healthy range. " : "Shorter than the usual 7–9h window — expect grogginess/debt. ");
        if (deep + light + rem > 0) {
            int pct = tot > 0 ? Math.round(deep * 100f / tot) : 0;
            sb.append("Deep ").append(fmtMin(deep)).append(" (").append(pct).append("%; typical 13–23%). ");
            sb.append("REM ").append(fmtMin(rem)).append(". ");
        }
        sb.append(tot < 6 * 60 ? "Try to bank an extra 60–90 min tonight to repay debt." : "Keep the same wind-down time to stabilize the rhythm.");
        return sb.toString();
    }
    String stepsAnalysis(int tot) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        float dayFrac = (c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)) / 1440f;
        int projected = dayFrac > 0.05 ? Math.round(tot / dayFrac) : tot;
        String s = "Today " + tot + " steps. ";
        if (dayFrac > 0.1) {
            s += "At the current pace you'd finish near " + projected + " steps";
            s += (projected >= 10000 ? " — on track for the 10k goal. Keep it up." : " — short of 10k; a brisk 20-min walk adds roughly 2,000.");
        } else s += "Still early in the day.";
        return s;
    }
    String bpAnalysis(int sys, int dia) {
        String cat;
        if (sys < 120 && dia < 80) cat = "Normal";
        else if (sys < 130 && dia < 80) cat = "Elevated";
        else if (sys < 140 || dia < 90) cat = "Stage 1 hypertension range";
        else if (sys < 180 || dia < 110) cat = "Stage 2 hypertension range";
        else cat = "Hypertensive crisis range — seek medical care promptly if accurate";
        return sys + "/" + dia + " mmHg = " + cat + " (AHA categories). Watch sensors are indicative only — confirm with a cuff if this matters clinically.";
    }
    String spo2Analysis(int v) {
        if (v >= 95) return v + "% is in the normal range (95–100%).";
        if (v >= 90) return v + "% is borderline low — re-measure seated, warm hands, still wrist.";
        return v + "% is low — re-measure; if it persists, get checked.";
    }
    String summarizeAll() {
        StringBuilder sb = new StringBuilder();
        sb.append("Fire-Boltt: battery ").append(WatchService.fbBattery).append("%, steps ").append(WatchService.fbStepCount)
          .append(", distance ").append(WatchService.fbDistM).append("m, calories ").append(WatchService.fbCal)
          .append(", latest HR ").append(WatchService.fbHr).append(" bpm, SpO2 ").append(WatchService.fbSpo2Val)
          .append("%, BP ").append(WatchService.fbBpSys).append("/").append(WatchService.fbBpDia)
          .append(", stress max ").append(WatchService.fbStressMax).append(", auto-HR every ").append(WatchService.fbTimingMin).append(" min");
        sb.append(". Noise NF2: ").append(WatchService.nfState).append(", steps ").append(WatchService.nfStepCount)
          .append(", battery ").append(WatchService.nfBattery).append("%.");
        sb.append(" Selected metric: ").append(detailMetric).append(". Local analysis: ").append(lastLocalAnalysis);
        return sb.toString();
    }
    void askAi() {
        SharedPreferences p = getSharedPreferences("api", MODE_PRIVATE);
        final String base = p.getString("base", "https://openrouter.ai/api/v1");
        final String model = p.getString("model", "openai/gpt-4o-mini");
        final String key = p.getString("key", "");
        if (detailAnalysis != null) detailAnalysis.setText("Asking AI…");
        new Thread(() -> {
            String result;
            try {
                if (key == null || key.isEmpty()) throw new Exception("No API key saved — add one in Settings (AI card).");
                String prompt = "You are a health-data analyst for a personal wearable dashboard. Analyze this smartwatch data concisely (max 120 words, friendly, no medical diagnosis, suggest general wellness actions): " + summarizeAll();
                JSONObject body = new JSONObject();
                body.put("model", model);
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "user").put("content", prompt));
                body.put("messages", msgs);
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(base.replaceAll("/+$", "") + "/chat/completions").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(15000); c.setReadTimeout(60000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("Authorization", "Bearer " + key);
                byte[] bs = body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                c.getOutputStream().write(bs);
                int code = c.getResponseCode();
                java.io.InputStream is = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8))) {
                    String ln; while ((ln = r.readLine()) != null) sb.append(ln);
                }
                c.disconnect();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code + ": " + sb.toString().substring(0, Math.min(300, sb.length())));
                JSONObject resp = new JSONObject(sb.toString());
                result = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
            } catch (Exception e) {
                result = "AI failed: " + e.getMessage() + "\n\nBuilt-in analysis:\n" + lastLocalAnalysis;
            }
            final String out = result;
            h.post(() -> { if (detailAnalysis != null) detailAnalysis.setText("AI: " + out); });
        }).start();
    }

    void buildFacesTab() {
        tabFaces.addView(tv("Watchfaces", 24, Color.WHITE, true));
        LinearLayout fc = card();
        fc.addView(tv("Fire-Boltt faces", 17, Color.WHITE, true));
        fc.addView(tv("Queries run over BLE; replies appear below and in the log (Settings tab).", 12, Color.argb(190, 255, 255, 255), false));
        LinearLayout r1 = new LinearLayout(this);
        Button bf1 = chip("Face list", true);
        bf1.setOnClickListener(v -> enqueueFb("face-list", 0x84, "", 800));
        Button bf2 = chip("Current face", false);
        bf2.setOnClickListener(v -> enqueueFb("cur-face", 0x29, "", 800));
        Button bf3 = chip("Face layout", false);
        bf3.setOnClickListener(v -> enqueueFb("face-layout", 0x39, "", 800));
        r1.addView(bf1); r1.addView(bf2); r1.addView(bf3);
        fc.addView(r1);
        facesOut = tv("No face info yet — tap Face list.", 13, Color.argb(225, 255, 255, 255), false);
        facesOut.setTypeface(android.graphics.Typeface.MONOSPACE);
        fc.addView(facesOut);
        tabFaces.addView(fc);

        LinearLayout nc = card();
        nc.addView(tv("Noise faces", 17, Color.WHITE, true));
        nc.addView(tv("Noise watchfaces are managed in the NoiseFit app store. Query the watch's built-in list:", 12, Color.argb(190, 255, 255, 255), false));
        LinearLayout r2 = new LinearLayout(this);
        Button bn = chip("Noise face list (80)", true);
        bn.setOnClickListener(v -> enqueueNf("watchfacelist", 80, unhex("0850")));
        r2.addView(bn);
        nc.addView(r2);
        tabFaces.addView(nc);
    }

    LinearLayout chipRow(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        parent.addView(r);
        return r;
    }
    void addFbChip(LinearLayout row, String label, int cmd, String payloadHex, int waitMs) {
        Button b = chip(label, false);
        b.setOnClickListener(v -> enqueueFb(label, cmd, payloadHex, waitMs));
        row.addView(b);
    }

    void buildProfileCard(LinearLayout parent) {
        LinearLayout pc = card();
        pc.addView(tv("Noise profile", 18, Color.WHITE, true));
        pc.addView(tv("Sent to the Noise watch (cmd 68). Values persist on this phone.", 12, Color.argb(190, 255, 255, 255), false));
        SharedPreferences p = getSharedPreferences("profile", MODE_PRIVATE);
        EditText eName = input("Name", p.getString("name", ""), InputType.TYPE_CLASS_TEXT);
        EditText eAge = input("Age", String.valueOf(p.getInt("age", 25)), InputType.TYPE_CLASS_NUMBER);
        EditText eHeight = input("Height cm", String.valueOf(p.getInt("height", 175)), InputType.TYPE_CLASS_NUMBER);
        EditText eWeight = input("Weight kg", String.valueOf(p.getFloat("weight", 70f)), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText eBirth = input("Birth year", String.valueOf(p.getInt("birth", 2000)), InputType.TYPE_CLASS_NUMBER);
        EditText eStep = input("Step goal", String.valueOf(p.getInt("stepgoal", 8000)), InputType.TYPE_CLASS_NUMBER);
        LinearLayout r1 = new LinearLayout(this);
        eAge.setLayoutParams(halfParams()); eHeight.setLayoutParams(halfParams());
        r1.addView(eAge); r1.addView(eHeight);
        LinearLayout r2 = new LinearLayout(this);
        eWeight.setLayoutParams(halfParams()); eBirth.setLayoutParams(halfParams());
        r2.addView(eWeight); r2.addView(eBirth);
        pc.addView(eName); pc.addView(r1); pc.addView(r2); pc.addView(eStep);
        Button bSex = chip(p.getInt("sex", 1) == 2 ? "Female" : "Male", false);
        final int[] sex = {p.getInt("sex", 1)};
        bSex.setOnClickListener(v -> { sex[0] = sex[0] == 1 ? 2 : 1; bSex.setText(sex[0] == 1 ? "Male" : "Female"); v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); });
        Button bSend = chip("Send profile (68)", true);
        bSend.setOnClickListener(v -> {
            try {
                SharedPreferences.Editor ed = p.edit();
                ed.putString("name", eName.getText().toString());
                ed.putInt("age", parseInt(eAge, 25));
                ed.putInt("height", parseInt(eHeight, 175));
                ed.putInt("birth", parseInt(eBirth, 2000));
                ed.putFloat("weight", parseFloat(eWeight, 70f));
                ed.putInt("sex", sex[0]);
                ed.putInt("stepgoal", parseInt(eStep, 8000));
                ed.apply();
            } catch (Exception ignored) {}
            enqueueNf("profile68", 68, null);
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        LinearLayout rr = new LinearLayout(this);
        rr.addView(bSex); rr.addView(bSend);
        pc.addView(rr);
        parent.addView(pc);
    }
    int parseInt(EditText e, int dflt) { try { return Integer.parseInt(e.getText().toString().trim()); } catch (Exception ex) { return dflt; } }
    float parseFloat(EditText e, float dflt) { try { return Float.parseFloat(e.getText().toString().trim()); } catch (Exception ex) { return dflt; } }

    void enqueueFb(String name, int cmd, String payloadHex, int waitMs) {
        WatchService.FbStep s = new WatchService.FbStep();
        s.name = name; s.cmd = cmd; s.payload = unhex(payloadHex); s.waitMs = waitMs;
        synchronized (WatchService.fbActions) { WatchService.fbActions.add(s); }
    }
    void enqueueNf(String name, int id, byte[] payload) {
        WatchService.NfStep s = new WatchService.NfStep();
        s.name = name; s.id = id; s.payload = payload; s.waitMs = 1000;
        s.timeSync = "timesync48".equals(name);
        synchronized (WatchService.nfActions) { WatchService.nfActions.add(s); }
    }
    String syncTimeHex() {
        long nowSec = System.currentTimeMillis() / 1000;
        long offSec = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000;
        long t = nowSec + offSec - 28800;
        return String.format(java.util.Locale.ROOT, "%08X08", t & 0xFFFFFFFFL);
    }

    String readLogText() {
        try {
            File f = new File(getExternalFilesDir(null), "watchclient.log");
            if (!f.exists()) return "";
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new FileReader(f));
            String ln; while ((ln = r.readLine()) != null) sb.append(ln).append("\n");
            r.close();
            if (sb.length() > 200000) return sb.substring(sb.length() - 200000);
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
    void buildApiCard(LinearLayout parent) {
        LinearLayout pc = card();
        pc.addView(tv("AI analysis (optional)", 18, Color.WHITE, true));
        pc.addView(tv("Any OpenAI-compatible provider (OpenAI, OpenRouter, Groq…). Key stays on this phone, never logged. Without a key, built-in local analysis is used.", 12, Color.argb(190, 255, 255, 255), false));
        SharedPreferences p = getSharedPreferences("api", MODE_PRIVATE);
        EditText eBase = input("Base URL", p.getString("base", "https://openrouter.ai/api/v1"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText eModel = input("Model", p.getString("model", "openai/gpt-4o-mini"), InputType.TYPE_CLASS_TEXT);
        EditText eKey = input("API key", p.getString("key", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pc.addView(eBase); pc.addView(eModel); pc.addView(eKey);
        aiStatusTxt = tv("", 13, Color.argb(210, 255, 255, 255), false);
        pc.addView(aiStatusTxt);
        LinearLayout r = new LinearLayout(this);
        Button bSave = chip("Save API settings", true);
        bSave.setOnClickListener(v -> {
            getSharedPreferences("api", MODE_PRIVATE).edit()
                    .putString("base", eBase.getText().toString().trim())
                    .putString("model", eModel.getText().toString().trim())
                    .putString("key", eKey.getText().toString().trim())
                    .apply();
            if (aiStatusTxt != null) aiStatusTxt.setText("Saved.");
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        Button bTest = chip("Test connection", false);
        bTest.setOnClickListener(v -> {
            final String base = eBase.getText().toString().trim();
            final String key = eKey.getText().toString().trim();
            if (aiStatusTxt != null) aiStatusTxt.setText("Testing…");
            new Thread(() -> {
                String msg;
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(base.replaceAll("/+$", "") + "/models").openConnection();
                    c.setConnectTimeout(12000); c.setReadTimeout(12000);
                    if (!key.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + key);
                    int code = c.getResponseCode();
                    msg = "HTTP " + code + (code >= 200 && code < 300 ? " · OK, key/provider accepted" : " · check base URL / key");
                    c.disconnect();
                } catch (Exception e) { msg = "Test failed: " + e.getMessage(); }
                final String m = msg;
                h.post(() -> { if (aiStatusTxt != null) aiStatusTxt.setText(m); });
            }).start();
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        });
        r.addView(bSave); r.addView(bTest);
        pc.addView(r);
        parent.addView(pc);
    }

    void copyLog() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("OC Watch log", readLogText()));
            Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(this, "Copy failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    void downloadLog() {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "watchclient-log-" + System.currentTimeMillis() + ".txt");
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/OCWatch");
            Uri uri = getContentResolver().insert(MediaStore.Files.getContentUri("external"), cv);
            if (uri == null) throw new Exception("MediaStore insert null");
            OutputStream os = getContentResolver().openOutputStream(uri);
            os.write(readLogText().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            os.close();
            Toast.makeText(this, "Saved to Downloads/OCWatch", Toast.LENGTH_LONG).show();
        } catch (Exception e) { Toast.makeText(this, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    void clearLog() {
        try {
            File f = new File(getExternalFilesDir(null), "watchclient.log");
            new java.io.FileWriter(f, false).close();
            if (tail != null) tail.setText("");
            Toast.makeText(this, "Log cleared", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Toast.makeText(this, "Clear failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        try { if (blobAnim != null) blobAnim.cancel(); } catch (Exception ignored) {}
        h.removeCallbacksAndMessages(null);
    }

    void requestPerms() {
        if (Build.VERSION.SDK_INT >= 31) {
            List<String> need = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_CONNECT);
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS);
            if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
        }
    }
}
