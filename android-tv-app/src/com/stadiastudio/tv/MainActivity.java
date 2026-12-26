package com.stadiastudio.tv;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

public class MainActivity extends Activity implements StadiaGattBridge.Listener {
    private static final int COL_BG       = 0xFF0D1117;
    private static final int COL_CARD     = 0xFF161B22;
    private static final int COL_PANEL    = 0xFF0F141A;
    private static final int COL_BORDER   = 0xFF30363D;
    private static final int COL_TEXT     = 0xFFF0F6FC;
    private static final int COL_MUTED    = 0xFF8B949E;
    private static final int COL_ORANGE   = 0xFFFF5238;
    private static final int COL_GREEN    = 0xFF10B981;
    private static final int COL_BTN      = 0xFF21262D;

    private StadiaGattBridge bridge;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Live input state
    private int activeInputDeviceId = -1;
    private String inputSourceName = "Waiting for controller...";
    private long eventCountWindow = 0;
    private long windowStartMs = System.currentTimeMillis();
    private int inputHz = 0;
    private int lastBatteryPct = -1;

    // Test rumble slider values (0..100)
    private int testLeftPct = 80;
    private int testRightPct = 45;

    // Hardware Tuning profile (sent via 0xA5 0x5A)
    private int cfgLedMode = 0;       // 0..3
    private int cfgRumbleGain = 100;  // 0..100
    private int cfgStickCurve = 0;    // 0..2
    private int cfgLayoutSwap = 0;    // 0=Xbox, 1=Nintendo
    private int cfgTurboMask = 0;     // rep[3] & 0x7E: A=0x40, B=0x20, X=0x10, Y=0x08, LB=0x04, RB=0x02

    // Tabs
    private int currentTab = 0;
    private final Button[] tabButtons = new Button[4];
    private final View[] tabPages = new View[4];

    // Header widgets
    private TextView txtPadBadge, txtBattBadge, txtGattBadge, txtHzBadge;
    private Button btnSwitchPad;

    // Tab 1 widgets
    private ControllerVisualizerView viz;
    private final Button[] cwBtns = new Button[4];
    private TextView txtTestL, txtTestR, txtSigSource, txtSigBatt, txtSigHz, txtSigSticks, txtSigTriggers, txtSigProfile, txtSigGatt;
    private View barTestL, barTestR;

    // Tab 2 widgets
    private final Button[] ledBtns = new Button[4];
    private final Button[] curveBtns = new Button[3];
    private final Button[] layoutBtns = new Button[2];
    private final Button[] turboBtns = new Button[6];
    private static final int[] TURBO_BITS = { 0x40, 0x20, 0x10, 0x08, 0x04, 0x02 };
    private static final String[] TURBO_LABELS = { "A", "B", "X", "Y", "LB", "RB" };
    private TextView txtGainVal, txtTxStatus;
    private View barGain;

    // Tab 3 widgets
    private CircularityView circView;

    // Tab 4 widgets
    private TextView txtDeviceInfo;

    private final Runnable uiRefreshTask = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            long elapsed = now - windowStartMs;
            if (elapsed >= 500L) {
                inputHz = (int) ((eventCountWindow * 1000L) / elapsed);
                eventCountWindow = 0;
                windowStartMs = now;
            }
            updateTelemetry();
            handler.postDelayed(this, 250L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("stadia_studio_tv", MODE_PRIVATE);
        bridge = new StadiaGattBridge(this, this);

        setContentView(buildRootLayout());
        loadProfileForActiveMac();
        refreshAllButtonStates();
        switchTab(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        bridge.start();
        handler.postDelayed(uiRefreshTask, 250L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(uiRefreshTask);
        bridge.stopRumble(activeInputDeviceId);
        bridge.stop();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable cardBg(int color, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) d.setStroke(dp(1), strokeColor);
        return d;
    }

    private StateListDrawable btnBg(int normalColor, int focusedColor) {
        StateListDrawable sld = new StateListDrawable();
        GradientDrawable foc = new GradientDrawable();
        foc.setColor(focusedColor);
        foc.setCornerRadius(dp(8));
        foc.setStroke(dp(2), Color.WHITE);
        GradientDrawable nor = new GradientDrawable();
        nor.setColor(normalColor);
        nor.setCornerRadius(dp(8));
        nor.setStroke(dp(1), COL_BORDER);
        sld.addState(new int[]{ android.R.attr.state_focused }, foc);
        sld.addState(new int[]{ android.R.attr.state_pressed }, foc);
        sld.addState(new int[]{}, nor);
        return sld;
    }

    private Button makeBtn(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        b.setTextColor(COL_TEXT);
        b.setBackground(btnBg(primary ? COL_ORANGE : COL_BTN, primary ? 0xFFFF6D54 : 0xFF30363D));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setMinimumHeight(dp(36));
        b.setMinimumWidth(0);
        b.setFocusable(true);
        return b;
    }

    private TextView makeLabel(String text, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        return tv;
    }

    private View buildRootLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COL_BG);
        root.setPadding(dp(24), dp(16), dp(24), dp(16));

        root.addView(buildHeader());

        View divider = new View(this);
        divider.setBackgroundColor(COL_BORDER);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dlp.setMargins(0, dp(12), 0, dp(12));
        root.addView(divider, dlp);

        FrameLayout content = new FrameLayout(this);
        tabPages[0] = buildControllerTab();
        tabPages[1] = buildTuningTab();
        tabPages[2] = buildCircularityTab();
        tabPages[3] = buildCombosTab();
        for (View p : tabPages) {
            content.addView(p, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        root.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        // Left title stack
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = makeLabel("Google Stadia Controller  •  v4.6-studio  •  0xA5/0xA6 BLE GATT", 10.5f, COL_GREEN, true);
        TextView title = makeLabel("Stadia Studio TV", 23f, COL_TEXT, true);
        left.addView(eyebrow);
        left.addView(title);

        // Status pills row
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setPadding(0, dp(6), 0, 0);
        pills.setGravity(Gravity.CENTER_VERTICAL);

        txtPadBadge = makePill("No Pad", COL_BTN, COL_MUTED);
        txtBattBadge = makePill("BAT --%", COL_BTN, COL_MUTED);
        txtHzBadge = makePill("0 Hz", COL_BTN, COL_MUTED);
        txtGattBadge = makePill("HID ONLY", COL_BTN, COL_MUTED);

        addPill(pills, txtPadBadge);
        addPill(pills, txtBattBadge);
        addPill(pills, txtHzBadge);
        addPill(pills, txtGattBadge);

        btnSwitchPad = makeBtn("Switch Pad", false);
        btnSwitchPad.setTextSize(11f);
        btnSwitchPad.setSingleLine(true);
        btnSwitchPad.setPadding(dp(12), dp(2), dp(12), dp(2));
        btnSwitchPad.setMinimumHeight(dp(28));
        btnSwitchPad.setOnClickListener(v -> {
            List<BluetoothDevice> list = bridge.getDevices();
            if (list.size() > 1) {
                int next = (bridge.getActiveIndex() + 1) % list.size();
                bridge.selectDevice(next);
                loadProfileForActiveMac();
                refreshAllButtonStates();
            } else {
                bridge.refreshDevices();
                bridge.connectActive();
            }
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
        swlp.setMarginStart(dp(6));
        pills.addView(btnSwitchPad, swlp);
        left.addView(pills);

        header.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Right tab bar card
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackground(cardBg(COL_CARD, COL_BORDER, 10));
        tabBar.setPadding(dp(5), dp(5), dp(5), dp(5));

        String[] names = { "Controller", "Hardware Tuning", "Circularity", "Combos" };
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = makeBtn(names[i], false);
            b.setOnClickListener(v -> switchTab(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36));
            if (i > 0) lp.setMarginStart(dp(6));
            tabButtons[i] = b;
            tabBar.addView(b, lp);
        }
        header.addView(tabBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return header;
    }

    private TextView makePill(String text, int bg, int fg) {
        TextView tv = makeLabel(text, 10.5f, fg, true);
        tv.setBackground(cardBg(bg, COL_BORDER, 6));
        tv.setPadding(dp(8), dp(3), dp(8), dp(3));
        return tv;
    }

    private void addPill(LinearLayout row, TextView tv) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        row.addView(tv, lp);
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 4; i++) {
            tabPages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabButtons[i].setBackground(btnBg(i == idx ? COL_ORANGE : COL_CARD, i == idx ? 0xFFFF6D54 : COL_BTN));
        }
        if (idx == 1 && barGain != null) {
            barGain.post(() -> setBarFill(barGain, cfgRumbleGain));
        }
    }

    private View buildControllerTab() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        // Left card: Colorway + Vector Visualizer
        LinearLayout leftCard = new LinearLayout(this);
        leftCard.setOrientation(LinearLayout.VERTICAL);
        leftCard.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        leftCard.setPadding(dp(16), dp(14), dp(16), dp(12));

        leftCard.addView(makeLabel("Interactive Google Stadia Controller Visualizer", 14.5f, COL_TEXT, true));
        leftCard.addView(makeLabel("Press any button, trigger or stick on your controller (use L1 / R1 to switch tabs)", 10.5f, COL_MUTED, false));

        LinearLayout cwRow = new LinearLayout(this);
        cwRow.setOrientation(LinearLayout.HORIZONTAL);
        cwRow.setPadding(0, dp(8), 0, dp(6));
        String[] cwNames = { "Clearly White", "Wasabi", "Just Black", "Founder's" };
        for (int i = 0; i < 4; i++) {
            final int cw = i;
            Button b = makeBtn(cwNames[i], false);
            b.setTextSize(11f);
            b.setPadding(dp(10), dp(4), dp(10), dp(4));
            b.setOnClickListener(v -> {
                viz.setColorway(cw);
                updateColorwayButtons(cw);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            if (i > 0) lp.setMarginStart(dp(6));
            cwBtns[i] = b;
            cwRow.addView(b, lp);
        }
        leftCard.addView(cwRow);
        updateColorwayButtons(0);

        viz = new ControllerVisualizerView(this);
        leftCard.addView(viz, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.45f);
        lclp.setMarginEnd(dp(14));
        row.addView(leftCard, lclp);

        // Right card: Rumble Test + Telemetry
        LinearLayout rightCard = new LinearLayout(this);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        rightCard.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        rightCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        rightCard.addView(makeLabel("Rumble Test & Live Input State", 14.5f, COL_TEXT, true));
        rightCard.addView(makeLabel("Direct dual-motor pulse via 0xA6 0x5A (fallback: VibratorManager).", 10.5f, COL_MUTED, false));

        // Left motor control
        LinearLayout lmHead = new LinearLayout(this);
        lmHead.setPadding(0, dp(8), 0, dp(2));
        lmHead.addView(makeLabel("Left heavy motor (Strong)", 11.5f, COL_TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        txtTestL = makeLabel(testLeftPct + "%", 11.5f, COL_ORANGE, true);
        lmHead.addView(txtTestL);
        rightCard.addView(lmHead);
        barTestL = addStepperBar(rightCard, COL_ORANGE, testLeftPct, delta -> {
            testLeftPct = Math.max(0, Math.min(100, testLeftPct + delta));
            txtTestL.setText(testLeftPct + "%");
            setBarFill(barTestL, testLeftPct);
        });

        // Right motor control
        LinearLayout rmHead = new LinearLayout(this);
        rmHead.setPadding(0, dp(6), 0, dp(2));
        rmHead.addView(makeLabel("Right light motor (Weak)", 11.5f, COL_TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        txtTestR = makeLabel(testRightPct + "%", 11.5f, COL_GREEN, true);
        rmHead.addView(txtTestR);
        rightCard.addView(rmHead);
        barTestR = addStepperBar(rightCard, COL_GREEN, testRightPct, delta -> {
            testRightPct = Math.max(0, Math.min(100, testRightPct + delta));
            txtTestR.setText(testRightPct + "%");
            setBarFill(barTestR, testRightPct);
        });

        // Pulse / Stop buttons
        LinearLayout pulseRow = new LinearLayout(this);
        pulseRow.setPadding(0, dp(8), 0, dp(8));
        Button btnPulse = makeBtn("Pulse 1.4s", true);
        btnPulse.setOnClickListener(v -> {
            bridge.sendRumblePulse(testLeftPct, testRightPct, 1400L, activeInputDeviceId);
            viz.rumbleL = testLeftPct / 100f;
            viz.rumbleR = testRightPct / 100f;
            viz.invalidate();
            handler.postDelayed(() -> {
                viz.rumbleL = 0f;
                viz.rumbleR = 0f;
                viz.invalidate();
            }, 1450L);
        });
        Button btnStop = makeBtn("Stop", false);
        btnStop.setOnClickListener(v -> {
            bridge.stopRumble(activeInputDeviceId);
            viz.rumbleL = 0f;
            viz.rumbleR = 0f;
            viz.invalidate();
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        plp.setMarginEnd(dp(8));
        pulseRow.addView(btnPulse, plp);
        pulseRow.addView(btnStop, new LinearLayout.LayoutParams(0, dp(38), 0.7f));
        rightCard.addView(pulseRow);

        // Active Input Signals panel
        LinearLayout sigBox = new LinearLayout(this);
        sigBox.setOrientation(LinearLayout.VERTICAL);
        sigBox.setBackground(cardBg(COL_PANEL, COL_BORDER, 10));
        sigBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        sigBox.addView(makeLabel("Active Input Signals", 12f, COL_TEXT, true));
        txtSigSource   = addSigRow(sigBox, "Input source", "Waiting...");
        txtSigBatt     = addSigRow(sigBox, "Battery (0x180F)", "--%");
        txtSigHz       = addSigRow(sigBox, "Polling rate", "0 Hz");
        txtSigSticks   = addSigRow(sigBox, "LS / RS", "0.00, 0.00  |  0.00, 0.00");
        txtSigTriggers = addSigRow(sigBox, "Triggers (L2/R2)", "0% / 0%");
        txtSigProfile  = addSigRow(sigBox, "Active profile", "Linear • Xbox • 100%");
        txtSigGatt     = addSigRow(sigBox, "BLE GATT bridge", "HID ONLY");
        rightCard.addView(sigBox, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        row.addView(rightCard, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        return row;
    }

    private interface IntConsumer { void accept(int v); }

    private View addStepperBar(LinearLayout parent, int color, int initialPct, IntConsumer onDelta) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        Button minus = makeBtn("-", false);
        minus.setPadding(dp(10), 0, dp(10), 0);
        minus.setOnClickListener(v -> onDelta.accept(-10));
        row.addView(minus, new LinearLayout.LayoutParams(dp(38), dp(28)));

        FrameLayout track = new FrameLayout(this);
        track.setBackground(cardBg(0xFF21262D, COL_BORDER, 6));
        View fill = new View(this);
        fill.setBackground(cardBg(color, 0, 6));
        track.addView(fill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(14), 1f);
        tlp.setMargins(dp(8), 0, dp(8), 0);
        row.addView(track, tlp);

        Button plus = makeBtn("+", false);
        plus.setPadding(dp(10), 0, dp(10), 0);
        plus.setOnClickListener(v -> onDelta.accept(10));
        row.addView(plus, new LinearLayout.LayoutParams(dp(38), dp(28)));

        parent.addView(row);
        track.post(() -> setBarFill(fill, initialPct));
        return fill;
    }

    private void setBarFill(View fill, int pct) {
        View parent = (View) fill.getParent();
        if (parent == null) return;
        int pw = parent.getWidth();
        if (pw <= 0) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fill.getLayoutParams();
        lp.width = (pw * Math.max(0, Math.min(100, pct))) / 100;
        fill.setLayoutParams(lp);
    }

    private TextView addSigRow(LinearLayout parent, String key, String val) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(2), 0, dp(1));
        r.addView(makeLabel(key, 10.5f, COL_MUTED, false), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView tv = makeLabel(val, 10.5f, COL_TEXT, true);
        r.addView(tv);
        parent.addView(r);
        return tv;
    }

    private View buildTuningTab() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        // Left column: LED Ring Mode + Global Rumble Gain + Stick Curve
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        left.setPadding(dp(16), dp(14), dp(16), dp(14));

        left.addView(makeLabel("LED Ring Mode (TI LP5562)", 14f, COL_TEXT, true));
        LinearLayout ledRow = new LinearLayout(this);
        ledRow.setPadding(0, dp(8), 0, dp(14));
        String[] ledNames = { "0: White", "1: Reactive", "2: Dark", "3: Stealth" };
        for (int i = 0; i < 4; i++) {
            final int m = i;
            Button b = makeBtn(ledNames[i], false);
            b.setTextSize(12f);
            b.setSingleLine(true);
            b.setOnClickListener(v -> { cfgLedMode = m; applyAndSaveConfig(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            ledBtns[i] = b;
            ledRow.addView(b, lp);
        }
        left.addView(ledRow);

        LinearLayout gainHead = new LinearLayout(this);
        gainHead.addView(makeLabel("Global Rumble Gain (USB + BLE)", 14f, COL_TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        txtGainVal = makeLabel(cfgRumbleGain + "%", 14f, COL_ORANGE, true);
        gainHead.addView(txtGainVal);
        left.addView(gainHead);
        barGain = addStepperBar(left, COL_ORANGE, cfgRumbleGain, delta -> {
            cfgRumbleGain = Math.max(0, Math.min(100, cfgRumbleGain + delta));
            applyAndSaveConfig();
        });

        TextView curveTitle = makeLabel("Stick Sensitivity Curve", 14f, COL_TEXT, true);
        curveTitle.setPadding(0, dp(18), 0, dp(8));
        left.addView(curveTitle);
        LinearLayout curveRow = new LinearLayout(this);
        String[] curveNames = { "Linear (Stock)", "Smooth (50/50)", "Aggressive" };
        for (int i = 0; i < 3; i++) {
            final int m = i;
            Button b = makeBtn(curveNames[i], false);
            b.setOnClickListener(v -> { cfgStickCurve = m; applyAndSaveConfig(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            curveBtns[i] = b;
            curveRow.addView(b, lp);
        }
        left.addView(curveRow);

        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.1f);
        llp.setMarginEnd(dp(14));
        row.addView(left, llp);

        // Right column: Layout Swap + Hardware Turbo + Send button
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        right.setPadding(dp(16), dp(14), dp(16), dp(14));

        right.addView(makeLabel("Button Layout", 14f, COL_TEXT, true));
        LinearLayout layRow = new LinearLayout(this);
        layRow.setPadding(0, dp(8), 0, dp(14));
        String[] layNames = { "Xbox (A/B/X/Y)", "Nintendo (B/A/Y/X)" };
        for (int i = 0; i < 2; i++) {
            final int m = i;
            Button b = makeBtn(layNames[i], false);
            b.setOnClickListener(v -> { cfgLayoutSwap = m; applyAndSaveConfig(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 0) lp.setMarginStart(dp(8));
            layoutBtns[i] = b;
            layRow.addView(b, lp);
        }
        right.addView(layRow);

        right.addView(makeLabel("Hardware Turbo (~15.6 Hz)", 14f, COL_TEXT, true));
        LinearLayout tRow1 = new LinearLayout(this);
        tRow1.setPadding(0, dp(8), 0, dp(6));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = makeBtn(TURBO_LABELS[i], false);
            b.setOnClickListener(v -> { cfgTurboMask ^= TURBO_BITS[idx]; applyAndSaveConfig(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            turboBtns[i] = b;
            tRow1.addView(b, lp);
        }
        right.addView(tRow1);

        LinearLayout tRow2 = new LinearLayout(this);
        tRow2.setPadding(0, 0, 0, dp(16));
        for (int i = 4; i < 6; i++) {
            final int idx = i;
            Button b = makeBtn(TURBO_LABELS[i], false);
            b.setOnClickListener(v -> { cfgTurboMask ^= TURBO_BITS[idx]; applyAndSaveConfig(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 4) lp.setMarginStart(dp(6));
            turboBtns[i] = b;
            tRow2.addView(b, lp);
        }
        Button btnClearTurbo = makeBtn("Clear All Turbo", false);
        btnClearTurbo.setOnClickListener(v -> { cfgTurboMask = 0; applyAndSaveConfig(); });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(38), 1.4f);
        clp.setMarginStart(dp(8));
        tRow2.addView(btnClearTurbo, clp);
        right.addView(tRow2);

        Button btnSend = makeBtn("Send to Controller (0xA5 0x5A)", true);
        btnSend.setOnClickListener(v -> applyAndSaveConfig());
        right.addView(btnSend, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)));

        txtTxStatus = makeLabel("Changes apply live over BLE GATT (requires v4.6-studio firmware).", 11f, COL_MUTED, false);
        txtTxStatus.setPadding(0, dp(10), 0, 0);
        right.addView(txtTxStatus);

        row.addView(right, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        return row;
    }

    private View buildCircularityTab() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(makeLabel("Stick Circularity Test", 15f, COL_TEXT, true));
        titles.addView(makeLabel("Rotate both sticks slowly around the outer rim. 8–15% average rim variance is normal.", 11f, COL_MUTED, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnReset = makeBtn("Reset Trace", true);
        btnReset.setOnClickListener(v -> circView.reset());
        head.addView(btnReset);
        card.addView(head);

        circView = new CircularityView(this);
        card.addView(circView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return card;
    }

    private View buildCombosTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg(COL_CARD, COL_BORDER, 12));
        card.setPadding(dp(20), dp(16), dp(20), dp(16));

        card.addView(makeLabel("Hardware Combos Cheat-Sheet (Built Into Firmware)", 15f, COL_TEXT, true));
        String[][] rows = {
            { "Capture",                       "Xbox Share button (BLE)" },
            { "Capture + Assistant",           "Live battery level LED color for 2.5 s" },
            { "Assistant (Short Tap)",         "Cycle 4 LED modes (White / Reactive / Dark / Stealth)" },
            { "Assistant (Hold)",              "Sniper Mode (50% right-stick sensitivity)" },
            { "Assistant + D-Pad Up / Down",   "Rumble gain (100% / 60% / 30% / 0% OFF)" },
            { "Assistant + D-Pad Left / Right","Stick curve (Linear / Smooth / Aggressive)" },
            { "Assistant + A/B/X/Y/LB/RB",     "Toggle Hardware Turbo (~15.6 Hz)" },
            { "Assistant + L3 / R3",           "Clear all Turbo buttons" },
            { "Assistant + Menu (≡)",          "Swap layout Xbox ↔ Nintendo (A↔B, X↔Y)" },
        };
        for (String[] r : rows) {
            LinearLayout lr = new LinearLayout(this);
            lr.setPadding(0, dp(6), 0, dp(6));
            TextView k = makeLabel(r[0], 12.5f, COL_ORANGE, true);
            lr.addView(k, new LinearLayout.LayoutParams(dp(270), LinearLayout.LayoutParams.WRAP_CONTENT));
            lr.addView(makeLabel(r[1], 12.5f, COL_TEXT, false));
            card.addView(lr);
        }

        txtDeviceInfo = makeLabel("Connected GATT devices: scanning...", 11.5f, COL_MUTED, false);
        txtDeviceInfo.setPadding(0, dp(16), 0, 0);
        card.addView(txtDeviceInfo);

        sv.addView(card);
        return sv;
    }

    private void updateColorwayButtons(int active) {
        for (int i = 0; i < 4; i++) {
            cwBtns[i].setBackground(btnBg(i == active ? COL_ORANGE : COL_BTN, i == active ? 0xFFFF6D54 : 0xFF30363D));
        }
    }

    private void refreshAllButtonStates() {
        for (int i = 0; i < 4; i++) {
            ledBtns[i].setBackground(btnBg(i == cfgLedMode ? COL_ORANGE : COL_BTN, 0xFF30363D));
        }
        for (int i = 0; i < 3; i++) {
            curveBtns[i].setBackground(btnBg(i == cfgStickCurve ? COL_GREEN : COL_BTN, 0xFF30363D));
        }
        for (int i = 0; i < 2; i++) {
            layoutBtns[i].setBackground(btnBg(i == cfgLayoutSwap ? COL_ORANGE : COL_BTN, 0xFF30363D));
        }
        for (int i = 0; i < 6; i++) {
            boolean on = (cfgTurboMask & TURBO_BITS[i]) != 0;
            turboBtns[i].setBackground(btnBg(on ? COL_ORANGE : COL_BTN, 0xFF30363D));
        }
        txtGainVal.setText(cfgRumbleGain + "%");
        if (barGain != null) barGain.post(() -> setBarFill(barGain, cfgRumbleGain));
    }

    private void loadProfileForActiveMac() {
        String mac = bridge.getActiveMac();
        cfgLedMode    = prefs.getInt(mac + "_led", 0);
        cfgRumbleGain = prefs.getInt(mac + "_gain", 100);
        cfgStickCurve = prefs.getInt(mac + "_curve", 0);
        cfgLayoutSwap = prefs.getInt(mac + "_swap", 0);
        cfgTurboMask  = prefs.getInt(mac + "_turbo", 0);
    }

    private void applyAndSaveConfig() {
        String mac = bridge.getActiveMac();
        prefs.edit()
            .putInt(mac + "_led", cfgLedMode)
            .putInt(mac + "_gain", cfgRumbleGain)
            .putInt(mac + "_curve", cfgStickCurve)
            .putInt(mac + "_swap", cfgLayoutSwap)
            .putInt(mac + "_turbo", cfgTurboMask)
            .apply();
        refreshAllButtonStates();
        boolean ok = bridge.sendStudioConfig(cfgLedMode, cfgRumbleGain, cfgStickCurve, cfgLayoutSwap, cfgTurboMask);
        txtTxStatus.setText(ok
            ? "Sent 0xA5 0x5A live to " + mac + "  ✓"
            : "Saved locally (" + bridge.getStatusText() + ") — connect v4.6-studio pad to push live.");
        txtTxStatus.setTextColor(ok ? COL_GREEN : COL_MUTED);
    }

    private void updateTelemetry() {
        txtHzBadge.setText(inputHz + " Hz");
        txtSigSource.setText(inputSourceName);
        txtSigBatt.setText(lastBatteryPct >= 0 ? (lastBatteryPct + "%") : "--%");
        txtSigHz.setText(inputHz + " Hz");
        txtSigSticks.setText(String.format("%.2f, %.2f  |  %.2f, %.2f", viz.lx, viz.ly, viz.rx, viz.ry));
        txtSigTriggers.setText(String.format("%d%% / %d%%", Math.round(viz.lt * 100f), Math.round(viz.rt * 100f)));
        String curve = cfgStickCurve == 0 ? "Linear" : (cfgStickCurve == 1 ? "Smooth" : "Aggressive");
        String lay = cfgLayoutSwap == 0 ? "Xbox" : "Nintendo";
        txtSigProfile.setText(curve + " • " + lay + " • " + cfgRumbleGain + "%");
        txtSigGatt.setText(bridge.getStatusText());
        txtSigGatt.setTextColor(bridge.isGattReady() ? COL_GREEN : COL_MUTED);
    }

    // ---- StadiaGattBridge.Listener ----
    @Override
    public void onDevicesChanged(List<BluetoothDevice> devices, int activeIndex) {
        if (devices.isEmpty()) {
            txtPadBadge.setText("No Pad");
            txtDeviceInfo.setText("No bonded Xbox Wireless Controller / Stadia pads found.");
        } else {
            BluetoothDevice d = devices.get(activeIndex);
            txtPadBadge.setText("#" + (activeIndex + 1) + "/" + devices.size() + "  " + d.getAddress().substring(12));
            StringBuilder sb = new StringBuilder("Bonded controllers (" + devices.size() + "):\n");
            for (int i = 0; i < devices.size(); i++) {
                BluetoothDevice dev = devices.get(i);
                sb.append(i == activeIndex ? "  ▸ " : "    ")
                  .append("#").append(i + 1).append("  ")
                  .append(StadiaGattBridge.safeName(dev))
                  .append("  [").append(dev.getAddress()).append("]\n");
            }
            txtDeviceInfo.setText(sb.toString().trim());
        }
    }

    @Override
    public void onGattStatus(String status, boolean ready) {
        txtGattBadge.setText(status);
        txtGattBadge.setTextColor(ready ? COL_GREEN : COL_MUTED);
        txtGattBadge.setBackground(cardBg(ready ? 0x2210B981 : COL_BTN, ready ? COL_GREEN : COL_BORDER, 6));
    }

    @Override
    public void onBatteryLevel(int percent) {
        lastBatteryPct = percent;
        txtBattBadge.setText("BAT " + percent + "%");
        int col = percent >= 40 ? COL_GREEN : (percent >= 15 ? 0xFFF59E0B : COL_ORANGE);
        txtBattBadge.setTextColor(col);
    }

    @Override
    public void onLog(String msg) {
        if (txtTxStatus != null) {
            txtTxStatus.setText(msg);
        }
    }

    // ---- Live Gamepad Input Visualization + Tab Switching ----
    private boolean isGamepadEvent(InputDevice dev) {
        if (dev == null) return false;
        int src = dev.getSources();
        return (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private void recordSource(InputDevice dev) {
        if (dev == null) return;
        activeInputDeviceId = dev.getId();
        String desc = dev.getDescriptor();
        String shortDesc = (desc != null && desc.length() >= 4) ? desc.substring(0, 4) : "";
        inputSourceName = dev.getName() + " (#" + dev.getId() + (shortDesc.isEmpty() ? "" : ":" + shortDesc) + ")";
        eventCountWindow++;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (isGamepadEvent(ev.getDevice())) {
            recordSource(ev.getDevice());
            viz.lx = ev.getAxisValue(MotionEvent.AXIS_X);
            viz.ly = ev.getAxisValue(MotionEvent.AXIS_Y);
            viz.rx = ev.getAxisValue(MotionEvent.AXIS_Z);
            viz.ry = ev.getAxisValue(MotionEvent.AXIS_RZ);
            float l2 = ev.getAxisValue(MotionEvent.AXIS_LTRIGGER);
            float r2 = ev.getAxisValue(MotionEvent.AXIS_RTRIGGER);
            if (l2 == 0f) l2 = ev.getAxisValue(MotionEvent.AXIS_BRAKE);
            if (r2 == 0f) r2 = ev.getAxisValue(MotionEvent.AXIS_GAS);
            viz.lt = l2;
            viz.rt = r2;
            viz.dpadX = ev.getAxisValue(MotionEvent.AXIS_HAT_X);
            viz.dpadY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y);
            viz.invalidate();
            circView.updateSticks(viz.lx, viz.ly, viz.rx, viz.ry);
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        boolean down = ev.getAction() == KeyEvent.ACTION_DOWN;
        int code = ev.getKeyCode();

        if (down && ev.getRepeatCount() == 0) {
            if (code == KeyEvent.KEYCODE_BUTTON_L1) {
                viz.btnL1 = false;
                viz.btnR1 = false;
                switchTab((currentTab + 3) % 4);
                viz.invalidate();
                return true;
            } else if (code == KeyEvent.KEYCODE_BUTTON_R1) {
                viz.btnL1 = false;
                viz.btnR1 = false;
                switchTab((currentTab + 1) % 4);
                viz.invalidate();
                return true;
            }
        }
        if (isGamepadEvent(ev.getDevice())) {
            recordSource(ev.getDevice());
            switch (code) {
                case KeyEvent.KEYCODE_BUTTON_A: viz.btnA = down; break;
                case KeyEvent.KEYCODE_BUTTON_B: viz.btnB = down; break;
                case KeyEvent.KEYCODE_BUTTON_X: viz.btnX = down; break;
                case KeyEvent.KEYCODE_BUTTON_Y: viz.btnY = down; break;
                case KeyEvent.KEYCODE_BUTTON_L1: viz.btnL1 = down; break;
                case KeyEvent.KEYCODE_BUTTON_R1: viz.btnR1 = down; break;
                case KeyEvent.KEYCODE_BUTTON_THUMBL: viz.btnL3 = down; break;
                case KeyEvent.KEYCODE_BUTTON_THUMBR: viz.btnR3 = down; break;
                case KeyEvent.KEYCODE_BUTTON_SELECT: viz.btnView = down; break;
                case KeyEvent.KEYCODE_BUTTON_START:  viz.btnMenu = down; break;
                case KeyEvent.KEYCODE_BUTTON_MODE:   viz.btnStadia = down; break;
                case KeyEvent.KEYCODE_MEDIA_RECORD:
                case KeyEvent.KEYCODE_CAPTIONS:      viz.btnShare = down; break;
                case KeyEvent.KEYCODE_DPAD_UP:
                    if ((ev.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) viz.dpadY = down ? -1f : 0f;
                    break;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if ((ev.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) viz.dpadY = down ?  1f : 0f;
                    break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if ((ev.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) viz.dpadX = down ? -1f : 0f;
                    break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if ((ev.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) viz.dpadX = down ?  1f : 0f;
                    break;
            }
            viz.invalidate();
        }
        return super.dispatchKeyEvent(ev);
    }
}
