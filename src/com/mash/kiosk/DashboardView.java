package com.mash.kiosk;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

public class DashboardView extends View {

    public interface SettingsCallback {
        void onSettingsRequested(String newIp, int newPort, String newNode0Ip, String newPin);
        String getIp();
        int getPort();
        String getNode0Ip();
        String getOtaPin();
        void onCommand(String tag, String cmd);
        void onNode0Reboot();
        void onL2(int kind, String body);
        String getL2Setting(String key);
        void onL2Setting(String key, String value);
        /** Keyboard bridge to the laptop agent: 0 probe, 1 sel, 2 type, 3 key, 4 replace, 5 clip-post. */
        void onKb(int kind, String jsonBody);
        Context getContext();
        boolean isStatusBarEnabled();
        void onStatusBarChanged(boolean enabled);
    }

    final SettingsCallback callback;
    final L2Panel l2;
    private final Paint bg = new Paint();
    private final Paint panel = new Paint();
    private final Paint panelBorder = new Paint();
    private final Paint titleText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bigValue = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint okDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint errDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint meshDot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcFg = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile int cpuTemp = -1, gpuTemp = -1, cpuTotalLoad = -1, gpuLoad = -1;
    private volatile float memUsedBytes = -1, memTotalBytes = -1;
    private volatile long lastDataRealtime = 0;
    private volatile long lastSuccessful = 0;
    // freshness per source: separate clocks are the single source of truth for mode switching
    private volatile long lastPcOkRealtime = 0;
    private volatile long lastMeshOkRealtime = 0;
    private volatile String pcIpAddress = "0.0.0.0";
    private volatile int pcPortNumber = 8088;
    private volatile String node0Address = "192.168.1.50";
    private volatile boolean onlineMode = false;

    // Mode 2 (node0 direct)
    private volatile int meshCpuLoad = -1;         // cpu_load_x10 / 10
    private volatile int meshRamUsedPercent = -1;  // 100 - free_pct
    private volatile long meshUptimeS = -1;
    private volatile int meshTaskTotal = -1;
    private volatile boolean meshFresh = false;
    private volatile boolean meshRoute = false;
    private volatile String meshTag = "node0";

    // Desktop-parity readouts (kiosk-v2 payload / full fallback)
    private volatile int cpuHot = -1, gpuHot = -1;
    private volatile float gpuPowerW = -1, gpuClockCore = -1, gpuClockMem = -1;
    private volatile float memCtrlLoad = -1, busLoad = -1, pcieRxMb = -1, pcieTxMb = -1;
    private volatile String gpuName = "";

    // Smart-home climate (node0 /climate — Kheater AHT30 + zone, desktop HeaterClimatePanel parity)
    private volatile float climIntT = -100, climExtT = -100, climEffT = -100, climHum = -1;
    private volatile int climSource = -1;        // 0 none, 1 internal, 2 zone
    private volatile boolean climZoneEnabled = false, climHave = false, climStale = true;
    private volatile String climSourceMac = "";
    private volatile long climOkRealtime = 0;    // last /climate reply from node0
    private volatile int climIntAgeS = -1, climExtAgeS = -1;

    // Heater relay + zone-save status (HP1/HZ1 seen in results)
    private volatile int relayIntervalS = -1;    // 10/30/60, -1 unknown
    private volatile float relayHystC = -1;
    private volatile boolean zoneEnabled = false, zoneSaved = false, zoneApplied = false, zoneHave = false;
    private volatile int zoneRev = -1;

    // Weather (PC-agent /api/weather proxy, open-meteo)
    private volatile float wOutT = -100, wOutH = -1, wWind = -1, wHMax = -100, wHMin = -100, wPrProb = -1;
    private volatile long wOkRealtime = 0;

    // --- MASH3 page (page 6) state, fed by PC /api/mash3 ---
    private volatile boolean mash3CoordOk = false;
    private volatile String mash3CoordError = "";
    private volatile int mash3Succeeded = -1;
    private volatile int mash3Failed = -1;
    private volatile int mash3Running = -1;
    private volatile int mash3Cancelled = -1;
    private volatile boolean mash3Paused = false;
    private volatile String[] mash3InboxRows = null;
    private volatile boolean mash3ProvOpenrouter = false;
    private volatile boolean mash3ProvGroq = false;
    private volatile boolean mash3ProvMistral = false;
    private volatile boolean mash3ProvCloudflare = false;
    private volatile String mash3MistralMode = "";
    private volatile float mash3CreditEur = -1f;
    private volatile float mash3SpentEur = -1f;
    private volatile float mash3RemainingEur = -1f;
    private volatile long mash3Stamp = 0;
    private volatile boolean mash3GateKnown = false;
    private volatile boolean mash3GateAllowed = false;
    private volatile String mash3GateReason = "";
    private volatile int mash3CodexWeekly = -1;
    private volatile long mash3CodexReset = 0;

    // --- Keyboard bridge (page 8): laptop field draft + /api/kb endpoint state ---
    private final android.graphics.RectF[] kbRects = new android.graphics.RectF[6];
    private volatile boolean kbAvailable = false;
    private volatile long kbStamp = 0;            // last successful /api/kb round-trip
    private volatile boolean kbBusy = false;      // one sel/replace/clip op in flight
    private volatile String kbResult = "";
    private volatile long kbResultAt = 0;
    private volatile String kbText = "";           // mirror of the laptop field draft
    private String kbSentText = "";               // UI thread only: fragment already streamed

    // --- REBOOT NODE0 two-tap button (MESH page) ---
    private volatile long node0RebootArmedAt = 0;
    private volatile boolean node0RebootBusy = false;
    private volatile String node0RebootResult = null;
    private volatile long node0RebootResultAt = 0;

    // Air quality (open-meteo air-quality API)
    private volatile float aqIdx = -1, aqPm25 = -1, aqPm10 = -1;
    private volatile long aqOkRealtime = 0;

    // Climate history for the HOME trend chart (~1 h at one sample per minute)
    private static final int CLIM_HIST = 72;
    private final float[] climHistT = new float[CLIM_HIST];
    private final float[] climHistH = new float[CLIM_HIST];
    private int climHistLen = 0;
    private int climHistTick = 0;

    // 24h climate history ring (page 5): one sample per minute, persisted to a
    // file on the tablet so the graph survives kiosk restarts. Wall-clock stamps
    // keep the time axis honest across reloads.
    private static final int HIST24 = 1440;
    private final float[] h24T = new float[HIST24];
    private final float[] h24H = new float[HIST24];
    private final long[] h24Wall = new long[HIST24];
    private int h24Head = 0, h24Count = 0;
    private boolean h24Loaded = false;
    private int h24SaveTick = 0;

    // ROOT reboot awareness: uptime drop in /nodes => amber banner on the SYSTEM
    // strip for ~6 min so the user knows the renegotiation wait is expected.
    private volatile long rootRebootWallMs = 0;

    // Control tiles on HOME (quick action tiles): LAMPK / HUMIDIFIER / KPOWERLED / GARLAND.
    // Tap = action command (blocked while the tile's command is in flight, status shows "..."),
    // long-press = read-only echo status command (never changes the relay state).
    private static final int TILES = 4;
    private final int[] tileX = new int[TILES];
    private final int[] tileY = new int[TILES];
    private final int[] tileW = new int[TILES];
    private final int[] tileH = new int[TILES];
    private final long[] tileFlashMs = new long[TILES];
    private final String[] tileLabels = {"LAMPK", "HUMIDIFIER", "KPOWERLED", "GARLAND"};
    private final String[] tileTags = {"lampk", "humidifier", "kPowerLed", "garland"};
    // echo = firmware read-only status command (safe to press any time)
    private final String[] tileEcho = {"lamech", "echo_turb", "pwech", null};
    private final boolean[] tileBusy = new boolean[TILES];     // command in flight
    private final String[] tileStatus = new String[TILES];    // last result, null = none yet
    private final String[] tileReplySeen = new String[TILES]; // last live node reply adopted

    // Buttons inside the tiles (flat list, hit rects recomputed on each draw)
    private static final int CTL = 8;
    private static final int[] ctlTileOf = {0, 1, 1, 1, 1, 2, 2, 3};
    private static final String[] ctlLabels = {"TOGGLE", "MASTER", "POMP", "FLOW", "ION", "ON", "OFF", "TOGGLE"};
    private static final String[] ctlCmds = {"lam", "huOn", "pomp", "flow", "ion", "powled1", "powled0", "garland"};
    private final int[] ctlX = new int[CTL];
    private final int[] ctlY = new int[CTL];
    private final int[] ctlW = new int[CTL];
    private final int[] ctlH = new int[CTL];
    private final long[] ctlFlashMs = new long[CTL];
    // in-flight touch state for the control tiles (tap vs long-press)
    private int pressedTile = -1;
    private int pressedBtn = -1;
    private boolean pressLongFired = false;
    private Runnable pendingLongPress;
    private int downX, downY;

    // Pages: 0 = HOME (smart home), 1 = MASH (PC resources), 2 = MESH (node sensors)
    private volatile int page = 0;

    // Mesh node sensors (node0 /sensors cache)
    private static final int MAX_NODES = 8;
    private final String[] nodeTag = new String[MAX_NODES];
    private final boolean[] nodeOnline = new boolean[MAX_NODES];
    private final int[] nodePing = new int[MAX_NODES];
    private final int[] nodeRtt = new int[MAX_NODES];
    private final boolean[] nodeRel = new boolean[MAX_NODES];
    private final long[] nodeAgeMs = new long[MAX_NODES];
    private final String[] nodeVals = new String[MAX_NODES];
    private final String[] nodeReply = new String[MAX_NODES];
    private final long[] nodeUpS = new long[MAX_NODES];      // uptime from /nodes
    private final int[] nodeLayer = new int[MAX_NODES];      // mesh layer from /nodes
    private final boolean[] nodeFromNodes = new boolean[MAX_NODES]; // /nodes owns presence
    private volatile int nodeCount = 0;
    private volatile long nodesOkRealtime = 0;               // last /nodes reply
    private volatile long nodesOkWallMs = 0;                // wall clock of last /nodes reply

    // SYSTEM strip (HOME): /nodes fleet health snapshot, rendered from onNodes data only
    private static final String NODE0_MAC = "b43a45a7868c";
    private volatile long sysN0UpS = -1;            // node0 uptime_s from /nodes
    private volatile boolean sysN0UpValid = false;  // node0 uptime_valid
    private volatile int sysChildren = 0;           // fleet children total (mac != node0)
    private volatile int sysChildrenOnline = 0;     // children with v2_age_ms < 120000
    private volatile int sysRouteCount = -1;        // root route_table_count
    private volatile int sysWorstRttMs = -1;        // max rtt_ms among online children
    private volatile String sysStaleTags = "";      // tags of stale children (capped)

    private float lastTouchX = -1;
    private float lastTouchY = -1;


    /** Find the slot for a tag or append it; nodeCount only grows per session. */
    private int slotForNode(String tag) {
        for (int i = 0; i < nodeCount; i++) {
            if (tag.equals(nodeTag[i])) return i;
        }
        if (nodeCount < MAX_NODES) {
            nodeTag[nodeCount] = tag;
            nodeVals[nodeCount] = "";
            nodeReply[nodeCount] = "";
            return nodeCount++;
        }
        return MAX_NODES - 1;
    }
    private volatile long sensorsOkRealtime = 0;
    private final int[] nodeBtnX = new int[MAX_NODES];
    private final int[] nodeBtnY = new int[MAX_NODES];
    private final int[] nodeBtnW = new int[MAX_NODES];
    private final int[] nodeBtnH = new int[MAX_NODES];

    // Shared paints/typefaces (avoid per-frame allocation on a 1 GB device)
    private final Paint headPaint = new Paint();
    private final Typeface lightBold = Typeface.create("sans-serif-light", Typeface.BOLD);

    // Node0 extended smart-home telemetry (extended /tasks fields)
    private static final int MAX_TASKS = 64;
    private final String[] taskName = new String[MAX_TASKS];
    private final int[] taskPrio = new int[MAX_TASKS];
    private final int[] taskFreeWords = new int[MAX_TASKS];
    private final float[] taskCpu = new float[MAX_TASKS];
    private volatile int taskCount = 0;
    private volatile int psramFree = -1, psramTotal = -1, psramMinFree = -1;
    private volatile long flashChip = -1, appUsed = -1, appPartition = -1;
    private volatile int nvsUsed = -1, nvsFreeE = -1, nvsTotal = -1;
    private volatile int ramMinFree = -1, ramInternalFree = -1, ramInternalTotal = -1;
    private volatile long ramFreeBytesMeshRaw = -1, ramTotalBytesMeshRaw = -1;

    // Rolling history for the compute-load chart (one sample per PC poll)
    private static final int HIST = 72;
    private final float[] histCpu = new float[HIST];
    private final float[] histGpu = new float[HIST];
    private int histLen = 0;

    public DashboardView(Context context, SettingsCallback cb) {
        super(context);
        this.callback = cb;
        this.l2 = new L2Panel(this);
        if (cb != null) {
            pcIpAddress = cb.getIp();
            pcPortNumber = cb.getPort();
            if (cb.getNode0Ip() != null) node0Address = cb.getNode0Ip();
        }
        init();
    }

    private void init() {
        bg.setColor(Color.parseColor("#0A0E14"));
        panel.setColor(Color.parseColor("#121821"));
        panelBorder.setColor(Color.parseColor("#1F2937"));
        panelBorder.setStyle(Paint.Style.STROKE);
        panelBorder.setStrokeWidth(3f);

        titleText.setColor(Color.parseColor("#FF6A00"));
        titleText.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        titleText.setTextSize(sp(30));

        bigValue.setColor(Color.parseColor("#E5E9F0"));
        bigValue.setTypeface(Typeface.create("sans-serif-light", Typeface.BOLD));
        bigValue.setTextSize(sp(84));

        label.setColor(Color.parseColor("#7C8899"));
        label.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        label.setTextSize(sp(22));

        small.setColor(Color.parseColor("#4C5566"));
        small.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        small.setTextSize(sp(17));

        okDot.setColor(Color.parseColor("#3DDC84"));
        errDot.setColor(Color.parseColor("#FF4A4A"));
        meshDot.setColor(Color.parseColor("#FFA733"));

        arcBg.setColor(Color.parseColor("#1A2130"));
        arcBg.setStyle(Paint.Style.STROKE);
        arcBg.setStrokeWidth(dp(10));
        arcFg.setStyle(Paint.Style.STROKE);
        arcFg.setStrokeWidth(dp(10));
        arcFg.setColor(Color.parseColor("#FF6A00"));


        setOnLongClickListener(new OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                // User rule: the settings dialog must NOT pop up from a stray
                // long-press anywhere. It opens ONLY from the "MASH" header
                // title corner (top-left).
                if (lastTouchX >= 0 && lastTouchX < dp(190) && lastTouchY >= 0 && lastTouchY < sp(58)) {
                    showSettings();
                    return true;
                }
                return false;
            }
        });
        setLongClickable(true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getAction();
        int x = (int) event.getX();
        int y = (int) event.getY();
        int w = getWidth();
        int h = getHeight();
        if (action == MotionEvent.ACTION_DOWN) {
            lastTouchX = x;
            lastTouchY = y;
            android.util.Log.d("MASH", "touch x=" + x + " y=" + y + " w=" + w + " h=" + h);
            if (page == 0) {
                int tile = hitTile(x, y);
                if (tile >= 0) {
                    // tile press: tap on a button = action, long-press = echo status.
                    // Consumed here (no super) so the global settings long-press
                    // does not fire on top of the tile gesture.
                    beginCtlPress(tile, hitCtlButton(x, y), x, y);
                    return true;
                }
            }
            if (page == 7) {
                if (l2.handleTap(x, y)) {
                    return true;
                }
            }
            if (page == 8) {
                for (int i = 0; i < kbRects.length; i++) {
                    if (kbRects[i] != null && kbRects[i].contains(x, y)) {
                        kbTap(i);
                        return true;
                    }
                }
            }
            if (page == 2) {
                int[] rb = node0RebootRect(w, h);
                if (rb != null && x >= rb[0] && x <= rb[0] + rb[2]
                        && y >= rb[1] && y <= rb[1] + rb[3]) {
                    long nowMs = android.os.SystemClock.elapsedRealtime();
                    boolean armed = node0RebootArmedAt > 0 && nowMs - node0RebootArmedAt < 5000;
                    if (armed && !node0RebootBusy) {
                        node0RebootArmedAt = 0;
                        node0RebootBusy = true;
                        node0RebootResult = null;
                        if (callback != null) {
                            android.util.Log.i("MASH", "node0 reboot CONFIRMED (2nd tap)");
                            callback.onNode0Reboot();
                        }
                    } else {
                        node0RebootArmedAt = nowMs;
                    }
                    postInvalidate();
                    return true;
                }
                for (int i = 0; i < nodeCount && i < MAX_NODES; i++) {
                    if (nodeBtnX[i] > 0 && x >= nodeBtnX[i] && x <= nodeBtnX[i] + nodeBtnW[i]
                            && y >= nodeBtnY[i] && y <= nodeBtnY[i] + nodeBtnH[i]) {
                        String act = nodeAction(nodeTag[i]);
                        if (act != null && callback != null) {
                            android.util.Log.i("MASH", "node action " + nodeTag[i] + " -> " + act);
                            callback.onCommand(nodeTag[i], act);
                        }
                        return true;
                    }
                }
            }
            if (w > 0 && x > w - dp(112)) {
                int btnH = railBtnH(h);
                int gap = dp(8);
                int total = btnH * 9 + gap * 8;
                int by = (h - total) / 2;
                for (int i = 0; i < 9; i++) {
                    int y0 = by + i * (btnH + gap);
                    if (y >= y0 && y <= y0 + btnH) {
                        page = i;
                        if (i == 7) {
                            l2.requestStatus();
                        }
                        if (i == 8) {
                            requestKbProbe();
                        }
                        postInvalidate();
                        return true;
                    }
                }
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (pressedTile >= 0) {
                int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (Math.abs(x - downX) > slop || Math.abs(y - downY) > slop) {
                    clearCtlPress();
                }
            }
        } else if (action == MotionEvent.ACTION_UP) {
            if (pressedTile >= 0) {
                int btn = pressedBtn;
                boolean fired = pressLongFired;
                clearCtlPress();
                if (!fired && btn >= 0 && hitCtlButton(x, y) == btn) {
                    sendCtl(btn);
                }
                postInvalidate();
                return true;
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            if (pressedTile >= 0) {
                clearCtlPress();
            }
        }
        return super.onTouchEvent(event);
    }

    /** HOME control tile hit test; -1 when the point is outside every tile. */
    private int hitTile(int x, int y) {
        for (int i = 0; i < TILES; i++) {
            if (tileW[i] > 0 && x >= tileX[i] && x <= tileX[i] + tileW[i]
                    && y >= tileY[i] && y <= tileY[i] + tileH[i]) {
                return i;
            }
        }
        return -1;
    }

    /** Button hit test inside the tiles; -1 when the point hits no button. */
    private int hitCtlButton(int x, int y) {
        for (int i = 0; i < CTL; i++) {
            if (ctlW[i] > 0 && x >= ctlX[i] && x <= ctlX[i] + ctlW[i]
                    && y >= ctlY[i] && y <= ctlY[i] + ctlH[i]) {
                return i;
            }
        }
        return -1;
    }

    /** Remember which tile/button the finger went down on and arm the
     *  long-press timer (echo status). The action fires on ACTION_UP. */
    private void beginCtlPress(final int tile, int btn, int x, int y) {
        pressedTile = tile;
        pressedBtn = btn;
        pressLongFired = false;
        downX = x;
        downY = y;
        pendingLongPress = new Runnable() {
            @Override
            public void run() {
                if (pressedTile != tile) return;
                pressLongFired = true;
                clearCtlPress();
                sendTileEcho(tile);
            }
        };
        postDelayed(pendingLongPress, 550);
        postInvalidate();
    }

    private void clearCtlPress() {
        if (pendingLongPress != null) {
            removeCallbacks(pendingLongPress);
            pendingLongPress = null;
        }
        pressedTile = -1;
        pressedBtn = -1;
        pressLongFired = false;
        postInvalidate();
    }

    /** Fire a button action; ignored while a command of this tile is in flight. */
    private void sendCtl(int btn) {
        int tile = ctlTileOf[btn];
        if (tileBusy[tile]) return;
        if (callback == null) return;
        tileReplySeen[tile] = nodeReplyForTag(tileTags[tile]);
        tileBusy[tile] = true;
        long now = android.os.SystemClock.elapsedRealtime();
        tileFlashMs[tile] = now;
        ctlFlashMs[btn] = now;
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        android.util.Log.i("MASH", "ctl " + tileLabels[tile] + " " + ctlCmds[btn]);
        callback.onCommand(tileTags[tile], ctlCmds[btn]);
        postInvalidate();
    }

    /** Long-press: read-only echo status (no relay state change). */
    private void sendTileEcho(int tile) {
        if (tileEcho[tile] == null || tileBusy[tile]) return;
        if (callback == null) return;
        tileReplySeen[tile] = nodeReplyForTag(tileTags[tile]);
        tileBusy[tile] = true;
        tileFlashMs[tile] = android.os.SystemClock.elapsedRealtime();
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        android.util.Log.i("MASH", "echo " + tileLabels[tile] + " " + tileEcho[tile]);
        callback.onCommand(tileTags[tile], tileEcho[tile]);
        postInvalidate();
    }

    /** Result of a /cmd dispatched through onCommand (action or echo). */
    public void onCommandResult(String tag, String cmd, String result) {
        for (int t = 0; t < TILES; t++) {
            if (tileTags[t].equals(tag)) {
                tileBusy[t] = false;
                tileStatus[t] = formatCtlResult(result);
                postInvalidate();
                return;
            }
        }
        // tags without a HOME tile (MESH page ACT buttons): nothing to update
    }

    /** node0 /cmd replies an ack envelope {"ok":true,"id":N} once the command
     *  is queued to the node; the node's own reply arrives later via /sensors. */
    private static String formatCtlResult(String result) {
        if (result == null) return "no reply";
        String r = result.trim();
        if (r.length() == 0) return "no reply";
        try {
            JSONObject j = new JSONObject(r);
            if (j.optBoolean("ok", false)) return "OK #" + j.optInt("id", -1);
            return "err";
        } catch (Exception ignored) {
        }
        return trimStatus(r);
    }

    /** Steady-state tile status from the node's live last_reply (/sensors). */
    private static String formatNodeReply(int tile, String reply) {
        String r = reply.trim();
        if (r.length() == 0) return null;
        if (tile == 0) {          // lampk: "La1" = on, "La0" = off
            if (r.contains("La1")) return "ON";
            if (r.contains("La0")) return "OFF";
        }
        if (tile == 2) {          // kPowerLed telemetry: "feedpowled1"/"feedpowled0"
            if (r.contains("powled1")) return "ON";
            if (r.contains("powled0")) return "OFF";
        }
        return trimStatus(r);
    }

    private static String trimStatus(String r) {
        r = r.trim();
        if (r.length() > 16) r = r.substring(0, 16);
        return r;
    }

    /** Raw live last_reply for a tag ("" when the node is not in /sensors). */
    private String nodeReplyForTag(String tag) {
        for (int i = 0; i < nodeCount && i < MAX_NODES; i++) {
            if (tag.equals(nodeTag[i])) {
                String rep = nodeReply[i];
                return rep == null ? "" : rep.trim();
            }
        }
        return "";
    }

    private void showSettings() {
        final Context context = callback != null ? callback.getContext() : null;
        if (context == null) {
            return;
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) dip(20), (int) dip(12), (int) dip(20), (int) dip(6));

        final EditText ip = new EditText(context);
        ip.setHint("PC IP");
        ip.setText(pcIpAddress);
        ip.setSingleLine(true);
        box.addView(ip);

        final EditText port = new EditText(context);
        port.setHint("PC Port");
        port.setText(String.valueOf(pcPortNumber));
        port.setSingleLine(true);
        box.addView(port);

        final EditText node0 = new EditText(context);
        node0.setHint("Node0 IP (https)");
        String node0Ip = callback != null && callback.getNode0Ip() != null ? callback.getNode0Ip() : node0Address;
        node0Address = node0Ip;
        node0.setText(node0Ip);
        node0.setSingleLine(true);
        box.addView(node0);

        final EditText pin = new EditText(context);
        pin.setHint("Node0 PIN (optional - LAN is trusted)");
        pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pin.setText(callback != null && callback.getOtaPin() != null ? callback.getOtaPin() : "");
        pin.setSingleLine(true);
        box.addView(pin);

        final android.widget.CheckBox statusBarBox = new android.widget.CheckBox(context);
        statusBarBox.setText("Pull-down shade allowed (brightness)");
        statusBarBox.setChecked(callback != null && callback.isStatusBarEnabled());
        box.addView(statusBarBox);

        new AlertDialog.Builder(context)
                .setTitle("MASH Panel — Settings")
                .setView(box)
                .setPositiveButton("Save", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String nip = ip.getText().toString().trim();
                        String nport = port.getText().toString().trim();
                        int parsed = pcPortNumber;
                        try {
                            parsed = Integer.parseInt(nport);
                        } catch (Exception ignored) {
                        }
                        pcIpAddress = nip;
                        pcPortNumber = parsed;
                        node0Address = node0.getText().toString().trim();
                        if (callback != null) {
                            callback.onSettingsRequested(nip, parsed, node0Address,
                                    pin.getText().toString().trim());
                            callback.onStatusBarChanged(statusBarBox.isChecked());
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    public void onData(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray arr = root.optJSONArray("sensors");
            if (arr == null) {
                parseKiosk(root);
                return;
            }
            int newCpuTemp = -1, newGpuTemp = -1, newCpuLoad = -1, newGpuLoad = -1;
            float newCpuHot = -1, newGpuHot = -1, newGpuPower = -1, newGpuClock = -1, newGpuMemClock = -1;
            float newMcLoad = -1, newBusLoad = -1, newPcieRx = -1, newPcieTx = -1;
            String newGpuName = null;
            float memUsedSensor = -1, memFreeOrAvail = -1;
            boolean sawPhysicalMemory = false;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject s = arr.optJSONObject(i);
                    if (s == null) continue;
                    String hwType = opt(s, "hardwareType");
                    String sensorType = opt(s, "sensorType");
                    String name = opt(s, "name");
                    String ident = opt(s, "identifier");
                    float value = (float) s.optDouble("value", -1);
                    if ("/intelcpu/0/temperature/8".equals(ident)) { newCpuTemp = Math.round(value); }
                    else if ("/intelcpu/0/temperature/0".equals(ident)) { newCpuHot = value; }
                    else if (ident != null && ident.startsWith("/intelcpu/0/load/")) {
                        if (newCpuLoad < 0 && "CPU Total".equals(name)) newCpuLoad = Math.round(value);
                    }
                    if (hwType != null && (hwType.equals("GpuNvidia") || hwType.equals("GpuIntel") || hwType.equals("GpuAmd"))) {
                        if (newGpuName == null && hwType.startsWith("Gpu")) newGpuName = opt(s, "hardwareName");
                        if ("GPU Core".equals(name)) {
                            if ("Temperature".equals(sensorType)) newGpuTemp = Math.round(value);
                            else if ("Load".equals(sensorType)) newGpuLoad = Math.round(value);
                            else if ("Clock".equals(sensorType)) newGpuClock = value;
                        } else if ("GPU Hot Spot".equals(name) && "Temperature".equals(sensorType)) {
                            newGpuHot = Math.round(value);
                        } else if ("GPU Package".equals(name) && "Power".equals(sensorType)) {
                            newGpuPower = value;
                        } else if ("GPU Memory Controller".equals(name) && "Load".equals(sensorType)) {
                            newMcLoad = value;
                        } else if ("GPU Bus".equals(name) && "Load".equals(sensorType)) {
                            newBusLoad = value;
                        } else if ("GPU Memory".equals(name) && "Clock".equals(sensorType)) {
                            newGpuMemClock = value;
                        } else if ("Throughput".equals(sensorType)) {
                            if ("GPU PCIe Rx".equals(name)) newPcieRx = value / 1048576f;
                            else if ("GPU PCIe Tx".equals(name)) newPcieTx = value / 1048576f;
                        }
                    }
                    if (hwType != null && hwType.startsWith("Memory") && "Data".equals(sensorType)) {
                        sawPhysicalMemory = true;
                        if ("/ram/data/0".equals(ident)) { memUsedSensor = value; }
                        else if ("/ram/data/1".equals(ident)) { memFreeOrAvail = value; }
                    }
                }
                // Fallback: pick any Cpu Temperature sensor
                if (newCpuTemp < 0) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject s = arr.optJSONObject(i);
                        if (s == null) continue;
                        if (opt(s, "sensorType").equals("Temperature") && "Cpu".equals(opt(s, "hardwareType"))) {
                            float value = (float) s.optDouble("value", -1);
                            if (value > 0) { newCpuTemp = Math.round(value); break; }
                        }
                    }
                }
                if (sawPhysicalMemory && memUsedSensor >= 0) {
                    memUsedBytes = memUsedSensor;
                    memTotalBytes = memUsedSensor + memFreeOrAvail;
                }
                // PC and mesh are independent domains now (pages 1/2); no wipes here
                if (newCpuTemp > 0) cpuTemp = newCpuTemp;
                if (newCpuHot > 0) cpuHot = Math.round(newCpuHot);
                if (newGpuTemp > 0) gpuTemp = newGpuTemp;
                if (newGpuHot > 0) gpuHot = Math.round(newGpuHot);
                if (newCpuLoad >= 0) cpuTotalLoad = newCpuLoad;
                if (newGpuLoad >= 0) gpuLoad = newGpuLoad;
                if (newGpuPower > 0) gpuPowerW = newGpuPower;
                if (newGpuClock > 0) gpuClockCore = newGpuClock;
                if (newGpuMemClock > 0) gpuClockMem = newGpuMemClock;
                if (newMcLoad >= 0) memCtrlLoad = newMcLoad;
                if (newBusLoad >= 0) busLoad = newBusLoad;
                if (newPcieRx >= 0) pcieRxMb = newPcieRx;
                if (newPcieTx >= 0) pcieTxMb = newPcieTx;
                if (newGpuName != null) gpuName = newGpuName;
                pushHistory(cpuTotalLoad, gpuLoad);
                android.util.Log.i("MASH", "parsed cpuT=" + newCpuTemp + " gpuT=" + newGpuTemp
                        + " cpuL=" + newCpuLoad + " gpuL=" + newGpuLoad
                        + " ram=" + memUsedSensor + " n=" + arr.length());
            }
            lastPcOkRealtime = android.os.SystemClock.elapsedRealtime();
            lastDataRealtime = lastPcOkRealtime;
            lastSuccessful = System.currentTimeMillis();
            onlineMode = true;
            postInvalidate();
        } catch (Exception ignored) {
            onlineMode = false;
            postInvalidate();
        }
    }

    /** Compact agent payload: {"ts","cpuT",...} (values in same units as full sensors). */
    private void parseKiosk(JSONObject root) {
        try {
            int cpuT = root.optInt("cpuT", -1);
            int cpuHotV = root.optInt("cpuHot", -1);
            int gpuT = root.optInt("gpuT", -1);
            int gpuHotV = root.optInt("gpuHot", -1);
            float cpuL = (float) root.optDouble("cpuL", -1);
            float gpuL = (float) root.optDouble("gpuL", -1);
            float ramU = (float) root.optDouble("ramU", -1);
            float ramA = (float) root.optDouble("ramA", -1);
            if (cpuT > 0) cpuTemp = cpuT;
            if (cpuHotV > 0) cpuHot = cpuHotV;
            if (gpuT > 0) gpuTemp = gpuT;
            if (gpuHotV > 0) gpuHot = Math.round(gpuHotV);
            if (cpuL >= 0) cpuTotalLoad = Math.round(cpuL);
            if (gpuL >= 0) gpuLoad = Math.round(gpuL);
            if (ramU >= 0) {
                memUsedBytes = ramU;
                memTotalBytes = ramA > 0 ? ramU + ramA : -1;
            }
            gpuPowerW = (float) root.optDouble("gpuP", -1);
            gpuClockCore = (float) root.optDouble("gpuC", -1);
            gpuClockMem = (float) root.optDouble("gpuMC", -1);
            memCtrlLoad = (float) root.optDouble("mcL", -1);
            busLoad = (float) root.optDouble("busL", -1);
            pcieRxMb = (float) root.optDouble("pcieRX", -1);
            pcieTxMb = (float) root.optDouble("pcieTX", -1);
            gpuName = root.optString("gpuN", "");
            pushHistory(cpuTotalLoad, gpuLoad);
            lastPcOkRealtime = android.os.SystemClock.elapsedRealtime();
            lastDataRealtime = lastPcOkRealtime;
            lastSuccessful = System.currentTimeMillis();
            onlineMode = true;
            postInvalidate();
        } catch (Exception ignored) {
            onlineMode = false;
            postInvalidate();
        }
    }

    private void pushHistory(int cpuL, int gpuL) {
        if (histLen >= HIST) {
            System.arraycopy(histCpu, 1, histCpu, 0, HIST - 1);
            System.arraycopy(histGpu, 1, histGpu, 0, HIST - 1);
            histLen = HIST - 1;
        }
        histCpu[histLen] = cpuL >= 0 ? cpuL : 0f;
        histGpu[histLen] = gpuL >= 0 ? gpuL : 0f;
        histLen++;
    }

    public void onFailure() {
        // node0 mesh fetch failed this cycle: wipe only mesh-derived fields.
        // PC metrics are NOT cleared here — they have their own freshness window
        // (lastPcOkRealtime, 7 s) and would flicker to n/a on every node0 hiccup.
        meshCpuLoad = -1;
        meshRamUsedPercent = -1;
        meshUptimeS = -1;
        meshTaskTotal = -1;
        meshFresh = false;
        meshRoute = false;
        lastMeshOkRealtime = 0;
        postInvalidate();
    }

    /** Mode 2: node0 mesh data body (raw /tasks JSON). */
    public void onMeshData(String body) {
        try {
            JSONObject root = new JSONObject(body);
            boolean valid = root.optBoolean("valid", false);
            if (valid) {
                int cpuX10 = root.optInt("cpu_load_x10", -1);
                if (cpuX10 >= 0) {
                    meshCpuLoad = Math.round(cpuX10 / 10f);
                }
                long ramFree = root.optLong("ram_free_bytes", -1);
                long ramTotal = root.optLong("ram_total_bytes", -1);
                if (ramFree >= 0 && ramTotal > 0) {
                    meshRamUsedPercent = (int) Math.round(100.0 * (ramTotal - ramFree) / ramTotal);
                }
                meshUptimeS = root.optLong("uptime_s", -1);
                meshTaskTotal = root.optInt("task_total", -1);
                meshFresh = root.optBoolean("fresh", false);
                meshRoute = root.optBoolean("route_ready", false);
                ramFreeBytesMeshRaw = root.optLong("ram_free_bytes", -1);
                ramTotalBytesMeshRaw = root.optLong("ram_total_bytes", -1);
                meshTag = root.optString("tag", "node0");
                onlineMode = true;
                lastMeshOkRealtime = android.os.SystemClock.elapsedRealtime();
                lastDataRealtime = lastMeshOkRealtime;
                lastSuccessful = System.currentTimeMillis();

                // Extended smart-home telemetry: PSRAM, flash, NVS, task list
                JSONArray tasks = root.optJSONArray("tasks");
                int count = tasks == null ? 0 : Math.min(tasks.length(), MAX_TASKS);
                taskCount = count;
                for (int i = 0; i < count; i++) {
                    JSONObject t = tasks.optJSONObject(i);
                    if (t == null) continue;
                    taskName[i] = t.optString("name", "?");
                    taskPrio[i] = t.optInt("prio", 0);
                    taskFreeWords[i] = t.optInt("free_words", 0);
                    taskCpu[i] = (float) t.optDouble("cpu_x10", 0) / 10f;
                }
                psramFree = root.optInt("ram_psram_free_bytes", -1);
                psramTotal = root.optInt("ram_psram_total_bytes", -1);
                psramMinFree = root.optInt("ram_psram_min_free_bytes", -1);
                flashChip = root.optLong("flash_chip_bytes", -1);
                appUsed = root.optLong("app_used_bytes", -1);
                appPartition = root.optLong("app_partition_bytes", -1);
                nvsUsed = root.optInt("nvs_used_entries", -1);
                nvsFreeE = root.optInt("nvs_free_entries", -1);
                nvsTotal = root.optInt("nvs_total_entries", -1);
                ramMinFree = root.optInt("ram_min_free_bytes", -1);
                ramInternalFree = root.optInt("ram_internal_free_bytes", -1);
                ramInternalTotal = root.optInt("ram_internal_total_bytes", -1);
            }
            postInvalidate();
        } catch (Exception ignored) {
            postInvalidate();
        }
    }

    /** node0 /climate payload (heater_climate_cache.json): Kheater AHT30 + zone + relay. */
    public void onClimate(String body) {
        try {
            JSONObject root = new JSONObject(body);
            boolean have = root.optBoolean("valid", false);
            long ageMs = root.optLong("age_ms", -1);
            if (have) {
                climIntT = (float) root.optDouble("int_t_c", -100);
                climExtT = (float) root.optDouble("ext_t_c", -100);
                climEffT = (float) root.optDouble("eff_t_c", -100);
                climHum = (float) root.optDouble("int_h_pct", -1);
                // firmware sends strings ("internal"/"zone"/"none"), mirror desktop HeaterClimate.ts
                String climSrc = root.optString("source", "");
                climSource = "internal".equals(climSrc) ? 1
                        : "zone".equals(climSrc) ? 2
                        : climSrc.length() == 0 ? -1 : 0;
                if (climSource >= 0 || root.has("zone_enabled")) {
                    climZoneEnabled = root.optBoolean("zone_enabled", false);
                }
                climSourceMac = root.optString("source_mac", "");
                int intAge = root.optInt("int_age_s", -1);
                int extAge = root.optInt("ext_age_s", -1);
                climIntAgeS = intAge;
                climExtAgeS = extAge;
                // staleness rule mirrors desktop: <10s internal, <30s zone sample
                climStale = ageMs < 0 || ageMs > 45000
                        || (climSource == 2 ? extAge < 0 || extAge > 30 : intAge < 0 || intAge > 10);
                if (climIntT > -100 || climEffT > -100) climHave = true;

                // Effective temp lost: fall back to int/ext rather than showing leftovers
                if (climEffT <= -100) {
                    float fb = climSource == 2 ? climExtT : climIntT;
                    if (fb > -100) climEffT = fb;
                }
                // History sample for the HOME trend chart: one per minute of live data
                climHistTick++;
                if (climHistTick >= 6) {
                    climHistTick = 0;
                    float t = climSource == 2 && climExtT > -100 ? climExtT : (climEffT > -100 ? climEffT : climIntT);
                    if (t > -100) {
                        int at = climHistLen < CLIM_HIST ? climHistLen : CLIM_HIST - 1;
                        if (climHistLen < CLIM_HIST) climHistLen++;
                        for (int i = 0; i < at; i++) {
                            climHistT[i] = climHistT[i + 1];
                            climHistH[i] = climHistH[i + 1];
                        }
                        climHistT[at] = t;
                        climHistH[at] = climHum >= 0 ? climHum : 0;

                        // 24h ring (page 5): same sample, persistent
                        hist24EnsureLoaded();
                        if (!climStale) {
                            h24T[h24Head] = t;
                            h24H[h24Head] = climHum >= 0 ? climHum : -1;
                            h24Wall[h24Head] = System.currentTimeMillis();
                            h24Head = (h24Head + 1) % HIST24;
                            if (h24Count < HIST24) h24Count++;
                            if (++h24SaveTick >= 15) {   // persist ~every 15 min
                                h24SaveTick = 0;
                                hist24Save();
                            }
                        }
                    }
                }
            }
            JSONObject relay = root.optJSONObject("relay");
            if (relay != null && relay.optBoolean("valid", false)) {
                relayIntervalS = relay.optInt("interval_s", -1);
                relayHystC = (float) relay.optDouble("hysteresis_c", -1);
            }
            JSONObject zone = root.optJSONObject("zone");
            if (zone != null && zone.optBoolean("valid", false)) {
                zoneSaved = zone.optBoolean("saved", false);
                zoneApplied = zone.optBoolean("applied", false);
                zoneEnabled = zone.optBoolean("enabled", false);
                zoneRev = zone.optInt("revision", -1);
                zoneHave = true;
            }
            climOkRealtime = android.os.SystemClock.elapsedRealtime();
            postInvalidate();
        } catch (Exception ignored) {
            postInvalidate();
        }
    }

    /** PC-agent /api/weather payload (open-meteo via agent proxy). */
    public void onWeather(String body) {
        try {
            JSONObject root = new JSONObject(body);
            if (!root.optBoolean("ok", false)) return;
            double v;
            v = root.optDouble("outT", -100);
            if (v > -100) wOutT = (float) v;
            v = root.optDouble("outH", -1);
            if (v >= 0) wOutH = (float) v;
            v = root.optDouble("wind", -1);
            if (v >= 0) wWind = (float) v;
            v = root.optDouble("hMax", -100);
            if (v > -100) wHMax = (float) v;
            v = root.optDouble("hMin", -100);
            if (v > -100) wHMin = (float) v;
            v = root.optDouble("prProb", -1);
            if (v >= 0) wPrProb = (float) v;
            wOkRealtime = android.os.SystemClock.elapsedRealtime();
            postInvalidate();
        } catch (Exception ignored) {
        }
    }

    /** Snapshot from PC agent /api/mash3 (MASH3 distributed compute). */
    public void onMash3(String body) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(body);
            mash3Stamp = android.os.SystemClock.elapsedRealtime();
            org.json.JSONObject coord = root.optJSONObject("coordinator");
            if (coord != null && coord.optBoolean("ok", false)) {
                mash3CoordOk = true;
                mash3CoordError = "";
                org.json.JSONObject status = coord.optJSONObject("status");
                if (status != null) {
                    org.json.JSONObject counts = status.optJSONObject("counts");
                    if (counts != null) {
                        mash3Succeeded = counts.optInt("SUCCEEDED", -1);
                        mash3Failed = counts.optInt("FAILED", -1);
                        mash3Running = counts.optInt("RUNNING", -1);
                        mash3Cancelled = counts.optInt("CANCELLED", -1);
                    }
                    mash3Paused = status.optBoolean("paused", false);
                }
                org.json.JSONObject inbox = coord.optJSONObject("inbox");
                org.json.JSONArray targets = inbox == null ? null : inbox.optJSONArray("targets");
                if (targets != null) {
                    java.util.ArrayList<String> rows = new java.util.ArrayList<String>();
                    for (int i = 0; i < targets.length(); i++) {
                        org.json.JSONObject t = targets.optJSONObject(i);
                        if (t == null) continue;
                        String project = opt(t, "project");
                        String mark = t.optBoolean("delivery_effective", false) ? "\u25b6" : "\u2014";
                        rows.add(project + " \u00b7 " + mark + " \u00b7 cont " + t.optInt("continuation", 0)
                                + " \u00b7 pend " + t.optInt("pending", 0));
                    }
                    mash3InboxRows = rows.toArray(new String[0]);
                }
            } else {
                mash3CoordOk = false;
                mash3CoordError = coord == null ? "" : opt(coord, "error");
                mash3Succeeded = mash3Failed = mash3Running = mash3Cancelled = -1;
                mash3InboxRows = null;
            }
            org.json.JSONObject hosted = root.optJSONObject("hosted");
            if (hosted != null) {
                org.json.JSONObject prov = hosted.optJSONObject("providers");
                if (prov != null) {
                    mash3ProvOpenrouter = prov.optBoolean("openrouter", false);
                    mash3ProvGroq = prov.optBoolean("groq", false);
                    mash3ProvMistral = prov.optBoolean("mistral", false);
                    mash3ProvCloudflare = prov.optBoolean("cloudflare", false);
                }
                org.json.JSONObject pol = hosted.optJSONObject("mistral_policy");
                if (pol != null) {
                    mash3MistralMode = opt(pol, "mode");
                    if (pol.has("credit_eur")) mash3CreditEur = (float) pol.optDouble("credit_eur", -1.0);
                }
            }
            org.json.JSONObject budget = root.optJSONObject("mistral_budget");
            if (budget != null) {
                if (budget.has("spent_eur")) mash3SpentEur = (float) budget.optDouble("spent_eur", -1.0);
                else if (budget.has("spent")) mash3SpentEur = (float) budget.optDouble("spent", -1.0);
                if (budget.has("remaining_eur")) mash3RemainingEur = (float) budget.optDouble("remaining_eur", -1.0);
                else if (budget.has("remaining")) mash3RemainingEur = (float) budget.optDouble("remaining", -1.0);
                if (budget.has("credit_eur")) mash3CreditEur = (float) budget.optDouble("credit_eur", -1.0);
            } else {
                mash3SpentEur = 0f;
                mash3RemainingEur = mash3CreditEur;
            }
            org.json.JSONObject auto = root.optJSONObject("auto");
            if (auto != null) {
                org.json.JSONObject lim = auto.optJSONObject("limits");
                if (lim != null) {
                    mash3GateAllowed = lim.optBoolean("allowed", false);
                    mash3GateReason = opt(lim, "reason");
                    mash3GateKnown = true;
                }
                org.json.JSONObject quota = auto.optJSONObject("quota");
                org.json.JSONObject buckets = quota == null ? null : quota.optJSONObject("buckets");
                org.json.JSONObject codex = buckets == null ? null : buckets.optJSONObject("codex");
                if (codex != null) {
                    org.json.JSONObject weekly = codex.optJSONObject("secondary");
                    if (weekly != null) {
                        mash3CodexWeekly = weekly.optInt("usedPercent", -1);
                        mash3CodexReset = (long) weekly.optDouble("resetsAt", 0);
                    }
                }
            }
            postInvalidate();
        } catch (Exception e) {
            android.util.Log.w("MASH3", "parse fail: " + e + " | body100: "
                    + (body == null ? "null" : body.substring(0, Math.min(100, body.length()))));
        }
    }

    private static String opt(JSONObject obj, String key) {
        return obj.optString(key, "");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.drawPaint(bg);

        // Header strip
        headPaint.setColor(Color.parseColor("#0D1219"));
        canvas.drawRect(0, 0, w, sp(58), headPaint);
        canvas.drawText("MASH", dp(24), sp(40), titleText);
        canvas.drawText("PANEL", dp(24) + titleText.measureText("MASH") + dp(10), sp(40), label);

        long now = android.os.SystemClock.elapsedRealtime();
        boolean pcFresh = lastPcOkRealtime > 0 && (now - lastPcOkRealtime) < 7000;
        boolean meshFresh = lastMeshOkRealtime > 0 && (now - lastMeshOkRealtime) < 22000;
        boolean isMesh = !pcFresh && meshFresh;
        Paint dot = pcFresh ? okDot : (meshFresh ? meshDot : errDot);
        String modeLabel = pcFresh ? "PC ONLINE" : (isMesh ? "MESH " + meshTag : "OFFLINE");
        canvas.drawCircle(w - dp(170), sp(30), dp(7), dot);
        canvas.drawText(modeLabel, w - dp(156), sp(36), small);
        String hostInfo = pcIpAddress + ":" + pcPortNumber;
        float widthText = small.measureText(hostInfo);
        canvas.drawText(hostInfo, w - dp(24) - widthText, sp(15), small);

        // Four big panels: CPU T, GPU T, RAM used, CPU Load
        int gapX = dp(18);
        int topPad = (int) sp(72);
        int panelW = (w - gapX * 3) / 2;
        int panelH = (h - topPad - dp(32) - gapX) / 2;
        boolean isMeshMode = isMesh;

        if (page == 0) {
            // Page 1: HOME - smart home (Kheater climate + weather + node0 health)
            drawSmarthome(canvas, w, h, topPad, meshFresh);
        } else if (page == 2) {
            // Page 3: MESH - per-node sensor cards from node0 /sensors cache
            drawMeshPage(canvas, w, h, topPad);
        } else if (page == 3) {
            // Page 4: LOG - tail of node0 RAM log ring (/log)
            drawLogPage(canvas, w, h, topPad);
        } else if (page == 4) {
            // Page 5: ГРАФ - 24h climate history (persistent ring buffer)
            drawHistoryPage(canvas, w, h, topPad);
        } else if (page == 5) {
            // Page 6: MASH3 - distributed compute (Pi coordinator + hosted providers)
            drawMash3Page(canvas, w, h, topPad);
        } else if (page == 6) {
            // Page 7: MAP - live state of every system entry point
            drawMapPage(canvas, w, h, topPad);
        } else if (page == 7) {
            // Page 8: L2 - AI contact with live house context
            l2.draw(canvas, w, h, topPad);
        } else if (page == 8) {
            // Page 9: КЛАВ - live typing handoff tablet -> laptop focused field
            drawKbPage(canvas, w, h, topPad);
        } else if (isMeshMode) {
            // Page 2, PC-down fallback: mesh summary cards
            drawCard(canvas, dp(12), topPad, panelW, panelH, "MESH CPU",
                    meshCpuLoad >= 0 ? meshCpuLoad + " %" : "n/a",
                    meshCpuLoad >= 0 ? loadColor(meshCpuLoad) : Color.parseColor("#4C5566"));
            drawCard(canvas, dp(12) + panelW + gapX, topPad, panelW, panelH, "MESH RAM",
                    meshRamUsedPercent >= 0 ? meshRamUsedPercent + " %" : "n/a",
                    meshRamUsedPercent >= 0 ? loadColor(meshRamUsedPercent) : Color.parseColor("#4C5566"));
            String up;
            if (meshUptimeS >= 0) {
                long days = meshUptimeS / 86400;
                long hours = (meshUptimeS % 86400) / 3600;
                up = days > 0 ? (days + "d " + hours + "h") : (hours + "h " + ((meshUptimeS % 3600) / 60) + "m");
            } else {
                up = "n/a";
            }
            drawCard(canvas, dp(12), topPad + panelH + gapX, panelW, panelH, "UPTIME",
                    up, Color.parseColor("#9A6BFF"));
            drawCard(canvas, dp(12) + panelW + gapX, topPad + panelH + gapX, panelW, panelH, "TASKS",
                    meshTaskTotal >= 0 ? String.valueOf(meshTaskTotal) : "n/a",
                    Color.parseColor("#3D8BFD"));
        } else {
            // Page 2: MASH - PC resource monitor (desktop port)
            int side = dp(12);
            int contentW = w - side * 2 - dp(112); // leave room for page buttons on the right edge
            int gap = dp(14);
            int meterW = (contentW - gap * 3) / 4;
            int row1H = dp(150);
            int row2H = dp(112);
            int y3 = topPad + row1H + gap + row2H + gap;
            int row3H = h - y3 - dp(34);

            int ramPct = -1;
            if (memUsedBytes >= 0 && memTotalBytes > 0) {
                ramPct = Math.round(100f * memUsedBytes / memTotalBytes);
            }
            String ramDetail = memUsedBytes >= 0 && memTotalBytes > 0
                    ? fmtBytes(memUsedBytes) + " / " + fmtBytes(memTotalBytes)
                    : "waiting";

            drawMeter(canvas, side, topPad, meterW, row1H, "CPU",
                    cpuTotalLoad >= 0 ? cpuTotalLoad + " %" : "n/a",
                    cpuTotalLoad >= 0 ? loadColor(cpuTotalLoad) : Color.parseColor("#4C5566"),
                    cpuTotalLoad,
                    cpuTemp > 0 ? cpuTemp + "C / max " + (cpuHot > 0 ? cpuHot : cpuTemp) + "C / 6C-12T" : "waiting");
            drawMeter(canvas, side + (meterW + gap), topPad, meterW, row1H, "RAM",
                    ramPct >= 0 ? ramPct + " %" : "n/a",
                    ramPct >= 0 ? loadColor(ramPct) : Color.parseColor("#4C5566"),
                    ramPct,
                    ramDetail);
            drawMeter(canvas, side + (meterW + gap) * 2, topPad, meterW, row1H, "GPU",
                    gpuLoad >= 0 ? gpuLoad + " %" : "n/a",
                    gpuLoad >= 0 ? loadColor(gpuLoad) : Color.parseColor("#4C5566"),
                    gpuLoad,
                    gpuTemp > 0 ? gpuTemp + "C / hot " + (gpuHot > 0 ? gpuHot : gpuTemp) + "C / " + fmtW(gpuPowerW) : "waiting");
            drawMeter(canvas, side + (meterW + gap) * 3, topPad, meterW, row1H, "PCIe",
                    busLoad >= 0 ? Math.round(busLoad) + " %" : "n/a",
                    busLoad >= 0 ? loadColor(Math.round(busLoad)) : Color.parseColor("#4C5566"),
                    busLoad,
                    pcieTxMb >= 0 ? "TX " + fmtMb(pcieTxMb) + " / RX " + fmtMb(pcieRxMb) : "waiting");

            drawThermalStrip(canvas, side, topPad + row1H + gap, contentW, row2H);

            int chartW = (contentW - gap) * 55 / 100;
            int sysW = contentW - gap - chartW;
            drawChart(canvas, side, y3, chartW, row3H);
            drawSystem(canvas, side + chartW + gap, y3, sysW, row3H);
        }

        // Footer line
        long lastStamp = lastSuccessful;
        String foot = lastStamp > 0
                ? ("Last data: " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date(lastStamp)))
                : "Waiting for data...";
        canvas.drawText(foot, dp(12), h - dp(12), small);

        drawPageButtons(canvas, w, h);
    }

    /** Fixed page buttons on the right edge: HOME (1) and MASH (2). */
    /** Fixed page buttons on the right edge: HOME (1), MASH (2), MESH (3), LOG (4), ГРАФ (5). */
    private void drawPageButtons(Canvas canvas, int w, int h) {
        int btnW = dp(92);
        int btnH = railBtnH(h);
        int gap = dp(8);
        int bx = w - btnW - dp(10);
        int total = btnH * 9 + gap * 8;
        int by = (h - total) / 2;
        drawPageButton(canvas, bx, by, btnW, btnH, "1", "HOME", page == 0);
        drawPageButton(canvas, bx, by + btnH + gap, btnW, btnH, "2", "MASH", page == 1);
        drawPageButton(canvas, bx, by + (btnH + gap) * 2, btnW, btnH, "3", "MESH", page == 2);
        drawPageButton(canvas, bx, by + (btnH + gap) * 3, btnW, btnH, "4", "LOG", page == 3);
        drawPageButton(canvas, bx, by + (btnH + gap) * 4, btnW, btnH, "5", "ГРАФ", page == 4);
        drawPageButton(canvas, bx, by + (btnH + gap) * 5, btnW, btnH, "6", "MASH3", page == 5);
        drawPageButton(canvas, bx, by + (btnH + gap) * 6, btnW, btnH, "7", "КАРТА", page == 6);
        drawPageButton(canvas, bx, by + (btnH + gap) * 7, btnW, btnH, "8", "L2", page == 7);
        drawPageButton(canvas, bx, by + (btnH + gap) * 8, btnW, btnH, "9", "КЛАВ", page == 8);
    }

    /** Adaptive rail button height: 9 buttons must always fit the screen height.
     *  On dense displays (dp-scale 4/3 on the tablet) the fixed dp(64) rail
     *  overflows and the last page button gets clipped off-screen. */
    private int railBtnH(int viewH) {
        int gap = dp(8);
        int btnH = dp(64);
        int total = btnH * 9 + gap * 8;
        if (total > viewH - dp(8)) {
            btnH = (viewH - dp(8) - gap * 8) / 9;
        }
        return btnH;
    }

    private void drawPageButton(Canvas canvas, int x, int y, int w, int h, String num, String lbl, boolean active) {
        RectF rect = new RectF(x, y, x + w, y + h);
        if (active) {
            canvas.drawRoundRect(rect, dp(14), dp(14), panel);
            Paint border = new Paint(panelBorder);
            border.setColor(Color.parseColor("#FF6A00"));
            border.setStrokeWidth(dp(3));
            canvas.drawRoundRect(rect, dp(14), dp(14), border);
        } else {
            Paint dim = new Paint(panel);
            dim.setColor(Color.parseColor("#0D1219"));
            canvas.drawRoundRect(rect, dp(14), dp(14), dim);
            canvas.drawRoundRect(rect, dp(14), dp(14), panelBorder);
        }
        Paint numPaint = new Paint(bigValue);
        numPaint.setTextSize(sp(34));
        numPaint.setColor(active ? Color.parseColor("#FF6A00") : Color.parseColor("#4C5566"));
        canvas.drawText(num, x + dp(14), y + dp(42), numPaint);
        Paint l = new Paint(label);
        l.setTextSize(sp(15));
        l.setColor(active ? Color.parseColor("#E5E9F0") : Color.parseColor("#4C5566"));
        canvas.drawText(lbl, x + dp(14), y + h - dp(14), l);
    }

    /** node0 /sensors payload: per-node link + parsed sensor readings. */
    private volatile String[] logLines = new String[0];
    private volatile long logOkRealtime = 0;

    /** Tail of node0 /log ring; keep the last 40 lines. */
    public void onLog(String body) {
        if (body == null) return;
        String[] parts = body.split("\n");
        int keep = 40;
        int off = parts.length > keep ? parts.length - keep : 0;
        int n = parts.length - off;
        String[] out = new String[n];
        for (int i = 0; i < n; i++) {
            String s = parts[off + i];
            if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
            out[i] = s;
        }
        logLines = out;
        logOkRealtime = android.os.SystemClock.elapsedRealtime();
    }

    /** Air quality from open-meteo (aqi = european index, pm2_5/pm10 ug/m3). */
    public void onAirQuality(String body) {
        if (body == null) return;
        try {
            JSONObject root = new JSONObject(body);
            if (!root.optBoolean("ok", false)) return;
            aqIdx = (float) root.optDouble("aqi", -1);
            aqPm25 = (float) root.optDouble("pm25", -1);
            aqPm10 = (float) root.optDouble("pm10", -1);
            aqOkRealtime = android.os.SystemClock.elapsedRealtime();
        } catch (Exception ignored) {
        }
    }

    public void onSensors(String body) {        try {
            JSONObject root = new JSONObject(body);
            JSONArray nodes = root.optJSONArray("nodes");
            if (nodes == null) return;
            for (int i = 0; i < nodes.length() && i < MAX_NODES; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                int slot = slotForNode(n.optString("tag", "?"));
                // /nodes is the presence authority; /sensors keeps values only.
                if (!nodeFromNodes[slot]) nodeOnline[slot] = n.optBoolean("online", false);
                nodePing[slot] = n.optInt("ping_ms", 0);
                nodeRtt[slot] = n.optInt("rtt_ms", 0);
                nodeRel[slot] = n.optBoolean("reliable_ready", false);
                nodeAgeMs[slot] = n.optLong("age_ms", -1);
                nodeReply[slot] = n.optString("last_reply", "");
                JSONObject sn = n.optJSONObject("sensors");
                nodeVals[slot] = formatNodeSensors(nodeTag[slot], sn);
            }
            sensorsOkRealtime = android.os.SystemClock.elapsedRealtime();
            // HOME control tiles: adopt the node's live last_reply as the steady
            // status once it changes (the node answers a /cmd over V2 and the
            // /sensors cache carries its reply; until then keep the ack line).
            for (int s = 0; s < nodeCount && s < MAX_NODES; s++) {
                String tag = nodeTag[s];
                for (int t = 0; t < TILES; t++) {
                    if (!tileTags[t].equals(tag) || tileBusy[t]) continue;
                    String rep = nodeReply[s] == null ? "" : nodeReply[s].trim();
                    if (rep.length() > 0 && !rep.equals(tileReplySeen[t])) {
                        String fmt = formatNodeReply(t, rep);
                        if (fmt != null) {
                            tileReplySeen[t] = rep;
                            tileStatus[t] = fmt;
                        }
                    }
                }
            }
            postInvalidate();
        } catch (Exception ignored) {
            postInvalidate();
        }
    }

    /** node0 /nodes (full fleet table): merges Kheater + garland (absent from
     *  /sensors) and refreshes link stats + online presence for every node. */
    public void onNodes(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONArray nodes = root.optJSONArray("nodes");
            if (nodes == null) return;
            boolean[] seen = new boolean[MAX_NODES];
            int childrenSeen = 0;
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String tag = n.optString("tag", "?");
                if ("node0".equals(tag) || "?".equals(tag)) continue;
                childrenSeen++;
                int slot = slotForNode(tag);
                seen[slot] = true;
                long v2Age = n.optLong("v2_age_ms", -1);
                // Sparse nodes (garland relay) can go ~1 min between V2 events;
                // route_up drops fast on a real power-off, so a generous v2_age
                // window avoids harsh offline flicker on the dashboard.
                boolean up = n.optBoolean("route_up", false)
                        && v2Age >= 0 && v2Age < 120000;
                nodeOnline[slot] = up;
                nodeFromNodes[slot] = true;
                nodeUpS[slot] = n.optLong("uptime_s", -1);
                nodeLayer[slot] = n.optInt("layer", 0);
                int rtt = n.optInt("rtt_ms", 0);
                if (rtt > 0) nodeRtt[slot] = rtt;
                if (n.optBoolean("reliable_ready", false)) nodeRel[slot] = true;
                if (nodeAgeMs[slot] < 0 && v2Age >= 0) nodeAgeMs[slot] = v2Age;
            }
            // Ghost sweep: /nodes owns presence, so a slot that /nodes no longer
            // lists has been renamed (e.g. "mesh" -> "garland" after OTA) or left
            // the fleet. Compaction only runs on a poll that saw >=1 child, so a
            // malformed-but-parsed empty body can never blank the node list.
            // Slots created from /sensors alone (nodeFromNodes == false) are kept.
            if (childrenSeen > 0) {
                int write = 0;
                for (int i = 0; i < nodeCount; i++) {
                    if (nodeFromNodes[i] && !seen[i]) continue; // ghost: drop
                    if (write != i) {
                        nodeTag[write] = nodeTag[i];
                        nodeOnline[write] = nodeOnline[i];
                        nodePing[write] = nodePing[i];
                        nodeRtt[write] = nodeRtt[i];
                        nodeRel[write] = nodeRel[i];
                        nodeAgeMs[write] = nodeAgeMs[i];
                        nodeVals[write] = nodeVals[i];
                        nodeReply[write] = nodeReply[i];
                        nodeUpS[write] = nodeUpS[i];
                        nodeLayer[write] = nodeLayer[i];
                        nodeFromNodes[write] = nodeFromNodes[i];
                        nodeBtnX[write] = nodeBtnX[i];
                        nodeBtnY[write] = nodeBtnY[i];
                        nodeBtnW[write] = nodeBtnW[i];
                        nodeBtnH[write] = nodeBtnH[i];
                    }
                    write++;
                }
                if (write != nodeCount) nodeCount = write;
            }
            // SYSTEM strip stats: node0 uptime + children online/stale + routes + worst rtt
            int total = 0, online = 0, worst = -1;
            StringBuilder staleTags = new StringBuilder();
            for (int i = 0; i < nodes.length(); i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String mac = n.optString("mac", "");
                String tag = n.optString("tag", "");
                if (NODE0_MAC.equalsIgnoreCase(mac) || "node0".equals(tag)) {
                    boolean upValidNow = n.optBoolean("uptime_valid", false);
                    long upNow = n.optLong("uptime_s", -1);
                    // reboot detection: big drop vs the previous poll = fresh root
                    if (sysN0UpValid && sysN0UpS > 90 && upValidNow
                            && upNow >= 0 && upNow * 2 < sysN0UpS) {
                        rootRebootWallMs = System.currentTimeMillis();
                    }
                    sysN0UpValid = upValidNow;
                    sysN0UpS = upNow;
                    continue;
                }
                total++;
                long v2Age = n.optLong("v2_age_ms", -1);
                if (v2Age >= 0 && v2Age < 120000) {
                    online++;
                    int rtt = n.optInt("rtt_ms", -1);
                    if (rtt > worst) worst = rtt;
                } else if (tag.length() > 0 && !"?".equals(tag)) {
                    if (staleTags.length() > 0) staleTags.append(", ");
                    staleTags.append(tag);
                }
            }
            sysChildren = total;
            sysChildrenOnline = online;
            sysWorstRttMs = worst;
            sysRouteCount = root.optInt("route_table_count", -1);
            sysStaleTags = capStaleTags(staleTags.toString());
            nodesOkRealtime = android.os.SystemClock.elapsedRealtime();
            nodesOkWallMs = System.currentTimeMillis();
            postInvalidate();
        } catch (Exception ignored) {
            postInvalidate();
        }
    }

    /** Cap the stale-tag list at two names + "+N" so the strip never overflows. */
    private static String capStaleTags(String tags) {
        if (tags.length() == 0) return "";
        String[] parts = tags.split(", ");
        if (parts.length <= 2) return tags;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts[i]);
        }
        sb.append(" +").append(parts.length - 2);
        return sb.toString();
    }

    private static String fmt(double v, String unit, int decimals) {
        return String.format(java.util.Locale.US, "%." + decimals + "f%s", v, unit);
    }

    private static String formatNodeSensors(String tag, JSONObject s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        if ("esp_mixer".equals(tag)) {
            if (has(s, "ppm")) sb.append("CO2 ").append(Math.round(s.optDouble("ppm"))).append("  ");
            if (has(s, "temp_c")) sb.append(fmt(s.optDouble("temp_c"), "C", 1)).append("  ");
            if (has(s, "hum_pct")) sb.append(Math.round(s.optDouble("hum_pct"))).append("%  ");
            if (has(s, "lux")) sb.append(Math.round(s.optDouble("lux"))).append("lx");
        } else if ("humidifier".equals(tag)) {
            if (has(s, "pm1")) sb.append("PM1 ").append(fmt(s.optDouble("pm1"), "", 1)).append(" ");
            if (has(s, "pm25")) sb.append("PM2.5 ").append(fmt(s.optDouble("pm25"), "", 1)).append(" ");
            if (has(s, "pm10")) sb.append("PM10 ").append(fmt(s.optDouble("pm10"), "", 1));
            if (has(s, "pump") || has(s, "flow") || has(s, "ion") || has(s, "turbo")) {
                if (sb.length() > 0) sb.append("  ");
                sb.append("pump ").append(onoff(s, "pump"))
                  .append(" flow ").append(onoff(s, "flow"))
                  .append(" ion ").append(onoff(s, "ion"))
                  .append(" t").append(s.optInt("turbo", -1));
            }
            if (has(s, "water")) {
                if (sb.length() > 0) sb.append("  ");
                sb.append("water ").append(s.optInt("water", -1));
            }
        } else if ("choinka".equals(tag)) {
            if (has(s, "choinka_level")) sb.append("level ").append(s.optInt("choinka_level", -1)).append("  ");
            if (has(s, "choinka_pump")) sb.append("pump ").append(onoff(s, "choinka_pump"));
        } else if ("lampk".equals(tag)) {
            sb.append("lamp ").append(onoff(s, "lamp"));
        } else if ("kPowerLed".equals(tag)) {
            sb.append("powled ").append(onoff(s, "powled"));
        } else {
            sb.append(s.toString());
        }
        return sb.toString().trim();
    }

    private static boolean has(JSONObject s, String k) {
        return !s.isNull(k);
    }

    private static String onoff(JSONObject s, String k) {
        double v = s.optDouble(k, -1);
        return v < 0 ? "?" : (v != 0 ? "on" : "off");
    }

    /** Page 4: LOG - tail of the node0 RAM log ring. */
    private void drawLogPage(Canvas canvas, int w, int h, int topPad) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112);
        int panelH = h - topPad - dp(34);
        RectF rect = new RectF(side, topPad, side + contentW, topPad + panelH);
        canvas.drawRoundRect(rect, dp(10), dp(10), panel);
        canvas.drawRoundRect(rect, dp(10), dp(10), panelBorder);
        canvas.drawText("NODE0 LOG (tail)", side + dp(14), topPad + dp(30), titleText);
        boolean live = logOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - logOkRealtime < 30000;
        Paint lp = new Paint(small);
        float lh = sp(20);
        float y = topPad + dp(58);
        String[] lines = logLines;
        if (lines.length == 0) {
            canvas.drawText(live ? "waiting for /log..." : "node0 /log unreachable", side + dp(14), y, label);
            return;
        }
        int maxLines = (int) ((topPad + panelH - dp(10) - y) / lh);
        int start = Math.max(0, lines.length - Math.max(1, maxLines));
        for (int i = start; i < lines.length; i++) {
            String ln = lines[i];
            if (ln.length() > 118) ln = ln.substring(0, 118);
            if (ln.contains(" E (")) lp.setColor(Color.parseColor("#FF4A4A"));
            else if (ln.contains(" W (")) lp.setColor(Color.parseColor("#FFA733"));
            else if (ln.contains("Guru") || ln.contains("Backtrace")) lp.setColor(Color.parseColor("#FF4A4A"));
            else lp.setColor(Color.parseColor("#9AA4B2"));
            canvas.drawText(ln, side + dp(14), y, lp);
            y += lh;
        }
    }

    /** Page 3: MESH - grid of node cards (tag, link, sensors). */
    private void drawMeshPage(Canvas canvas, int w, int h, int topPad) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112);
        int gap = dp(12);
        int cols = 4;
        int rows = 2;
        int cardW = (contentW - gap * (cols - 1)) / cols;
        int cardH = (h - topPad - dp(34) - dp(60) - gap - gap * (rows - 1)) / rows;
        boolean live = sensorsOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - sensorsOkRealtime < 30000
                || nodesOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - nodesOkRealtime < 60000;
        for (int i = 0; i < nodeCount && i < cols * rows; i++) {
            int cx = side + (i % cols) * (cardW + gap);
            int cy = topPad + (i / cols) * (cardH + gap);
            drawNodeCard(canvas, cx, cy, cardW, cardH, i, live);
        }
        if (nodeCount == 0) {
            canvas.drawText(live ? "waiting for node0 tables..." : "node0 unreachable",
                    side, topPad + dp(40), label);
        }
        drawNode0RebootButton(canvas, w, h, side, contentW);
    }

    /** Bottom strip of the MESH page: REBOOT NODE0 with a two-tap confirm. */
    private int[] node0RebootRect(int w, int h) {
        int bh = dp(52);
        return new int[]{dp(12), h - dp(34) - bh, w - dp(12) - dp(112) - dp(12), bh};
    }

    private void drawNode0RebootButton(Canvas canvas, int w, int h, int side, int contentW) {
        int[] r = node0RebootRect(w, h);
        RectF rect = new RectF(r[0], r[1], r[0] + r[2], r[1] + r[3]);
        drawPanel(canvas, r[0], r[1], r[2], r[3]);
        long nowMs = android.os.SystemClock.elapsedRealtime();
        boolean armed = node0RebootArmedAt > 0 && nowMs - node0RebootArmedAt < 5000;
        Paint border = new Paint(panelBorder);
        border.setStrokeWidth(dp(2));
        border.setColor(armed ? Color.parseColor("#F07178")
                : (node0RebootBusy ? Color.parseColor("#F4BD52") : Color.parseColor("#3D5273")));
        canvas.drawRoundRect(rect, dp(14), dp(14), border);
        label.setColor(armed ? Color.parseColor("#F07178") : Color.parseColor("#E8ECF4"));
        String title = armed
                ? "\u041f\u0406\u0414\u0422\u0412\u0415\u0420\u0414\u0418 \u0420\u0415\u0411\u0423\u0422 NODE0 (" + (5 - (nowMs - node0RebootArmedAt) / 1000) + "\u0441)"
                : "REBOOT NODE0 \u00b7 2 \u0442\u0430\u043f\u0438 \u0434\u043b\u044f \u043f\u0456\u0434\u0442\u0432\u0435\u0440\u0434\u0436\u0435\u043d\u043d\u044f";
        canvas.drawText(title, r[0] + dp(18), r[1] + dp(24), label);
        if (node0RebootBusy) {
            small.setColor(Color.parseColor("#F4BD52"));
            canvas.drawText("\u0432\u0456\u0434\u043f\u0440\u0430\u0432\u043a\u0430...", r[0] + dp(18), r[1] + dp(46), small);
        } else if (node0RebootResult != null) {
            boolean ok = node0RebootResult.contains("\"ok\":true");
            small.setColor(ok ? Color.parseColor("#45D483") : Color.parseColor("#F07178"));
            String msg = ok ? "OK: node0 \u043f\u0435\u0440\u0435\u0437\u0430\u0432\u0430\u043d\u0442\u0430\u0436\u0443\u0454\u0442\u044c\u0441\u044f"
                    : ("FAIL: " + node0RebootResult);
            if (msg.length() > 90) msg = msg.substring(0, 90);
            canvas.drawText(msg, r[0] + dp(18), r[1] + dp(46), small);
        } else {
            small.setColor(Color.parseColor("#8A93A6"));
            canvas.drawText("\u0447\u0435\u0440\u0435\u0437 MashAgent (PIN \u043d\u0430 \u043d\u043e\u0443\u0442\u0456, \u043d\u0435 \u043d\u0430 \u043f\u043b\u0430\u043d\u0448\u0435\u0442\u0456)", r[0] + dp(18), r[1] + dp(46), small);
        }
    }

    /** Reboot relay result from the PC agent (msg 11). */
    public void onNode0RebootResult(String body) {
        node0RebootBusy = false;
        node0RebootResult = body == null ? "no_response" : body;
        node0RebootResultAt = android.os.SystemClock.elapsedRealtime();
        postInvalidate();
    }

    private static String nodeAction(String tag) {
        if ("lampk".equals(tag)) return "lam";
        if ("kPowerLed".equals(tag)) return "powled";
        if ("humidifier".equals(tag)) return "pomp";
        if ("choinka".equals(tag)) return "choinka.status";
        if ("esp_mixer".equals(tag)) return "sens_echo";
        if ("Kheater".equals(tag)) return "heater.status";
        if ("garland".equals(tag)) return "garland"; // toggle relay
        return null;
    }

    private void drawNodeCard(Canvas canvas, int x, int y, int w, int h, int i, boolean live) {
        drawPanel(canvas, x, y, w, h);
        int gray = Color.parseColor("#4C5566");
        int col = nodeOnline[i] ? (live ? Color.parseColor("#3DDC84") : Color.parseColor("#FFA733"))
                                : Color.parseColor("#FF4A4A");
        canvas.drawCircle(x + dp(18), y + dp(22), dp(6), dotPaint(col));
        Paint t = new Paint(label);
        t.setColor(Color.parseColor("#E5E9F0"));
        t.setTextSize(sp(19));
        String tag = nodeTag[i] != null ? nodeTag[i] : "?";
        if (t.measureText(tag) > w - dp(44)) t.setTextSize(Math.max(sp(12), sp(19) * (w - dp(44)) / t.measureText(tag)));
        canvas.drawText(tag, x + dp(30), y + dp(28), t);
        String act = nodeAction(tag);
        if (act != null) {
            int bw = dp(46), bh = dp(26);
            int bx = x + w - bw - dp(10), by = y + dp(10);
            nodeBtnX[i] = bx; nodeBtnY[i] = by; nodeBtnW[i] = bw; nodeBtnH[i] = bh;
            Paint bp = new Paint(panel);
            bp.setColor(Color.parseColor("#1F2937"));
            RectF br = new RectF(bx, by, bx + bw, by + bh);
            canvas.drawRoundRect(br, dp(6), dp(6), bp);
            Paint bl = new Paint(small);
            bl.setTextSize(sp(13));
            bl.setColor(Color.parseColor("#FF6A00"));
            String lbl = "ACT";
            canvas.drawText(lbl, bx + (bw - bl.measureText(lbl)) / 2, by + bh - dp(7), bl);
        } else {
            nodeBtnX[i] = -1;
        }

        Paint s = new Paint(small);
        s.setTextSize(sp(14));
        s.setColor(gray);
        StringBuilder linkB = new StringBuilder();
        if (!nodeOnline[i]) {
            linkB.append("offline");
        } else {
            if (nodeLayer[i] > 0) linkB.append("L").append(nodeLayer[i]).append(" ");
            if (nodeRtt[i] > 0) linkB.append("rtt ").append(nodeRtt[i]).append("ms");
        }
        if (nodeUpS[i] >= 0) {
            long upS = nodeUpS[i];
            linkB.append("  up ");
            if (upS >= 86400) linkB.append(upS / 86400).append("d");
            else if (upS >= 3600) linkB.append(upS / 3600).append("h").append((upS % 3600) / 60).append("m");
            else linkB.append(upS / 60).append("m");
        }
        String link = linkB.toString().trim();
        if (link.length() == 0) link = "link ok";
        canvas.drawText(link, x + dp(14), y + dp(50), s);
        if (nodeRel[i]) {
            String v2 = "v2";
            canvas.drawText(v2, x + w - dp(14) - s.measureText(v2), y + dp(50), s);
        }

        Paint v = new Paint(small);
        v.setTextSize(sp(16));
        v.setColor(Color.parseColor("#B8C2CC"));
        String vals = nodeVals[i] != null && nodeVals[i].length() > 0 ? nodeVals[i] : "no sensors";
        float vs = sp(16);
        if (v.measureText(vals) > w - dp(28)) vs = Math.max(sp(11), vs * (w - dp(28)) / v.measureText(vals));
        v.setTextSize(vs);
        canvas.drawText(vals, x + dp(14), y + h - dp(30), v);

        Paint r = new Paint(small);
        r.setTextSize(sp(12));
        r.setColor(gray);
        String age = nodeAgeMs[i] >= 0 && nodeAgeMs[i] > 0
                ? ageLabel((int) Math.min(65534, nodeAgeMs[i] / 1000)) : "no data";
        String rep = nodeReply[i] != null ? nodeReply[i] : "";
        if (rep.length() > 18) rep = rep.substring(0, 18);
        String bottom = age + (rep.length() > 0 ? "  " + rep : "");
        if (r.measureText(bottom) > w - dp(28)) {
            r.setTextSize(Math.max(sp(10), sp(12) * (w - dp(28)) / r.measureText(bottom)));
        }
        canvas.drawText(bottom, x + dp(14), y + h - dp(12), r);
    }

    private Paint dotPaint(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        return p;
    }

    /** Page 1: HOME - smart home. Climate hero (Kheater AHT30 + zone via node0
     *  /climate cache), weather band (PC-agent proxy), node0 mesh health. */
    private void drawSmarthome(Canvas canvas, int w, int h, int topPad, boolean meshLive) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112); // leave room for page buttons on the right edge
        int gap = dp(14);
        int meterW = (contentW - gap * 4) / 5;
        int row1H = dp(150);

        // Server-side ages alone freeze when node0 goes silent; require a recent reply too
        // (we poll /climate every ~10 s, so 60 s without one means stale).
        boolean climateLive = !climStale && climHave
                && climOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - climOkRealtime < 60000;
        int gray = Color.parseColor("#4C5566");

        // --- Row 1: climate hero cards
        float roomT = climHave && climSource == 2 ? climExtT : climEffT;
        float shownT = roomT > -100 ? roomT : climEffT;
        String roomVal = climHave && shownT > -100 ? String.format(java.util.Locale.US, "%.1f C", shownT) : "--";
        int roomColor = climateLive && shownT > -100 ? climateTempColor(shownT) : gray;
        drawMeter(canvas, side, topPad, meterW, row1H, "TEMP ROOM",
                roomVal, roomColor,
                shownT > -100 ? tempProgress(shownT) : -1f,
                climateSourceLabel() + (climateLive ? " / " + ageLabel(climSource == 2 ? climExtAgeS : climIntAgeS) : " / stale"));

        String intVal = climHave && climIntT > -100 ? String.format(java.util.Locale.US, "%.1f C", climIntT) : "--";
        drawMeter(canvas, side + (meterW + gap), topPad, meterW, row1H, "AHT30",
                intVal, climateLive && climIntT > -100 ? climateTempColor(climIntT) : gray,
                climIntT > -100 ? tempProgress(climIntT) : -1f,
                "chip" + (climateLive ? " / " + ageLabel(climIntAgeS) : " / stale"));

        String humVal = climHave && climHum >= 0 ? Math.round(climHum) + " %" : "--";
        int humColor = climateLive && climHum >= 0 ? (climHum >= 30 && climHum <= 60
                ? Color.parseColor("#3DDC84") : Color.parseColor("#FFA733")) : gray;
        drawMeter(canvas, side + (meterW + gap) * 2, topPad, meterW, row1H, "HUMIDITY",
                humVal, humColor, climHum >= 0 ? climHum : -1f,
                climateLive && climHum >= 0 ? "comfort 30-60%" : "AHT30 humidity stale");

        String heatVal = relayIntervalS > 0 ? relayIntervalS + " s" : "n/a";
        drawMeter(canvas, side + (meterW + gap) * 3, topPad, meterW, row1H, "HEATER",
                heatVal, relayIntervalS > 0 ? Color.parseColor("#FF6A00") : gray,
                -1f,
                relayIntervalS > 0 ? "hyst " + String.format(java.util.Locale.US, "%.1f C", relayHystC)
                        + " / zone " + (climZoneEnabled ? "ON" : "off")
                        : "Kheater relay");

        // NODES: one-glance mesh health (ADHD-friendly: no need to read logs)
        int onlineNodes = 0;
        for (int i = 0; i < nodeCount && i < MAX_NODES; i++) if (nodeOnline[i]) onlineNodes++;
        String nodesVal = nodeCount > 0 ? onlineNodes + "/" + nodeCount : "--";
        int nodesColor;
        if (!meshLive) nodesColor = Color.parseColor("#FF4A4A");
        else if (nodeCount > 0 && onlineNodes < nodeCount) nodesColor = Color.parseColor("#FFA733");
        else nodesColor = Color.parseColor("#3DDC84");
        String upShort;
        if (meshUptimeS >= 86400) upShort = (meshUptimeS / 86400) + "d";
        else if (meshUptimeS >= 0) upShort = (meshUptimeS / 3600) + "h" + ((meshUptimeS % 3600) / 60) + "m";
        else upShort = "--";
        drawMeter(canvas, side + (meterW + gap) * 4, topPad, meterW, row1H, "NODES",
                nodesVal, nodesColor,
                nodeCount > 0 ? 100f * onlineNodes / nodeCount : -1f,
                meshLive ? "node0 up " + upShort : "node0 offline");

        // --- Row 2: SYSTEM strip (mesh health snapshot from the /nodes fleet table).
        // The landscape page (1280x800) was already full, so the rows below the hero
        // meters now share the band above the footer: a one-line strip plus slightly
        // shorter chart/tiles rows (weather untouched), scaled down if they overflow.
        int gapR = dp(11);
        int stripH = dp(46);
        int row2H = dp(96);
        int row3H = dp(78);
        int row4H = dp(100); // control tiles: title + buttons + result line
        int availR = (h - dp(34)) - (topPad + row1H);
        int needR = stripH + row2H + row3H + row4H + gapR * 4;
        if (needR > availR && needR > 0) {
            int k = Math.max(0, availR - gapR * 4) * 1000 / (stripH + row2H + row3H + row4H);
            stripH = stripH * k / 1000;
            row2H = row2H * k / 1000;
            row3H = row3H * k / 1000;
            row4H = row4H * k / 1000;
        }
        int yS = topPad + row1H + gapR;
        drawSystemStrip(canvas, side, yS, contentW, stripH);

        // --- Row 3: weather band
        int y2 = yS + stripH + gapR;
        drawWeatherStrip(canvas, side, y2, contentW, row2H);

        // --- Row 3: climate trend chart (temp + humidity, ~1 h)
        int y3 = y2 + row2H + gapR;
        drawClimateChart(canvas, side, y3, contentW, row3H);

        // --- Row 4: control tiles (lampk / humidifier / kPowerLed / garland)
        int y4 = y3 + row3H + gapR;
        drawControlTiles(canvas, side, y4, contentW, row4H);

        // --- Row 5: node0 mesh health + heater zone status
        int y5 = y4 + row4H + gapR;
        int row5H = h - y5 - dp(34);
        if (row5H > dp(80)) {
            int nodeW = (contentW - gapR) * 60 / 100;
            drawNode0Panel(canvas, side, y5, nodeW, row5H, meshLive);
            drawZonePanel(canvas, side + nodeW + gapR, y5, contentW - gapR - nodeW, row5H);
        }
    }

    /** Temp + humidity trend, one point per minute, ~72 min window. */
    private void drawClimateChart(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("CLIMATE 1H", x + dp(16), y + dp(26), label);
        Paint tip = new Paint(small);
        tip.setTextSize(sp(13));
        String tipStr = climHistLen + " samples";
        canvas.drawText(tipStr, x + w - dp(16) - tip.measureText(tipStr), y + dp(26), tip);

        int padL = dp(14), padR = dp(10), padT = dp(34), padB = dp(10);
        int cx = x + padL, cy = y + padT;
        int cw = w - padL - padR, ch = h - padT - padB;
        Paint grid = new Paint(panelBorder);
        grid.setStrokeWidth(2f);
        for (int i = 0; i <= 2; i++) {
            float gy = cy + ch * i / 2f;
            canvas.drawLine(cx, gy, cx + cw, gy, grid);
        }
        if (climHistLen < 2) {
            canvas.drawText("collecting samples...", cx + dp(6), cy + ch / 2, label);
            return;
        }
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setStyle(Paint.Style.STROKE);
        tp.setStrokeWidth(dp(3));
        Paint hp = new Paint(tp);
        tp.setColor(Color.parseColor("#FF6A00"));
        hp.setColor(Color.parseColor("#55B8EF"));
        // temp scale -10..40, humidity 0..100
        float lastT = 0, lastH = 0;
        for (int i = 0; i < climHistLen; i++) {
            float px = cx + cw * i / (float) (CLIM_HIST - 1);
            float ty = cy + ch - (climHistT[i] + 10f) / 50f * ch;
            float hy = cy + ch - climHistH[i] / 100f * ch;
            if (i > 0) {
                canvas.drawLine(px - cw / (float) (CLIM_HIST - 1), lastT, px, ty, tp);
                canvas.drawLine(px - cw / (float) (CLIM_HIST - 1), lastH, px, hy, hp);
            }
            lastT = ty;
            lastH = hy;
        }
        Paint lab = new Paint(small);
        lab.setTextSize(sp(13));
        lab.setColor(Color.parseColor("#FF6A00"));
        String tNow = String.format(java.util.Locale.US, "%.1f C", climHistT[climHistLen - 1]);
        canvas.drawText(tNow, x + w - dp(10) - lab.measureText(tNow) - dp(60), cy + dp(16), lab);
        lab.setColor(Color.parseColor("#55B8EF"));
        String hNow = Math.round(climHistH[climHistLen - 1]) + " %";
        canvas.drawText(hNow, x + w - dp(10) - lab.measureText(hNow), cy + dp(16), lab);
    }

    /** Control tiles on HOME: LAMPK / HUMIDIFIER / KPOWERLED / GARLAND.
     *  Tap a button -> node0 /cmd action (tile locks + "..." until the reply);
     *  long-press the tile -> read-only echo status command. */
    private void drawControlTiles(Canvas canvas, int x, int y, int w, int h) {
        int gap = dp(14);
        int tw = (w - gap * (TILES - 1)) / TILES;
        long now = android.os.SystemClock.elapsedRealtime();
        for (int t = 0; t < TILES; t++) {
            int tx = x + t * (tw + gap);
            tileX[t] = tx;
            tileY[t] = y;
            tileW[t] = tw;
            tileH[t] = h;
            boolean busy = tileBusy[t];
            RectF rect = new RectF(tx, y, tx + tw, y + h);
            canvas.drawRoundRect(rect, dp(14), dp(14), panel);
            Paint border = new Paint(panelBorder);
            if (now - tileFlashMs[t] < 700) {
                border.setColor(Color.parseColor("#3DDC84"));
                border.setStrokeWidth(dp(4));
            }
            canvas.drawRoundRect(rect, dp(14), dp(14), border);

            String status = busy ? "..."
                    : (tileStatus[t] != null ? tileStatus[t]
                    : (tileEcho[t] != null ? "hold: status" : "tap: toggle"));

            // title
            Paint tp = new Paint(label);
            tp.setTextSize(sp(17));
            String ttl = tileLabels[t];
            if (tp.measureText(ttl) > tw - dp(24)) {
                tp.setTextSize(Math.max(sp(11), sp(17) * (tw - dp(24)) / tp.measureText(ttl)));
            }
            canvas.drawText(ttl, tx + dp(12), y + dp(20), tp);

            int pad = dp(10);
            int bx0 = tx + pad;
            int bw = tw - pad * 2;
            int top = y + dp(24);
            if (t == 1) {
                // HUMIDIFIER: status on the title row (right), MASTER + POMP/FLOW/ION below
                Paint st = statusPaint(status, busy);
                float avail = tw - dp(24) - tp.measureText(ttl) - dp(8);
                if (st.measureText(status) > avail) {
                    st.setTextSize(Math.max(sp(9), sp(13) * Math.max(dp(40), avail) / st.measureText(status)));
                }
                canvas.drawText(status, tx + tw - dp(12) - st.measureText(status), y + dp(20), st);
                int zoneH = (y + h - dp(8)) - top;
                int mainH = zoneH * 55 / 100;
                int smallH = zoneH - mainH - dp(4);
                int sw = (bw - dp(4) * 2) / 3;
                int sy = top + mainH + dp(4);
                setCtlButton(canvas, 1, bx0, top, bw, mainH, busy, now);
                setCtlButton(canvas, 2, bx0, sy, sw, smallH, busy, now);
                setCtlButton(canvas, 3, bx0 + sw + dp(4), sy, sw, smallH, busy, now);
                setCtlButton(canvas, 4, bx0 + (sw + dp(4)) * 2, sy, sw, smallH, busy, now);
            } else {
                // LAMPK / KPOWERLED / GARLAND: big button(s) + status line under them
                int bot = y + h - dp(24);
                if (t == 2) { // KPOWERLED: ON | OFF
                    int hw = (bw - dp(6)) / 2;
                    setCtlButton(canvas, 5, bx0, top, hw, bot - top, busy, now);
                    setCtlButton(canvas, 6, bx0 + hw + dp(6), top, hw, bot - top, busy, now);
                } else {
                    setCtlButton(canvas, t == 0 ? 0 : 7, bx0, top, bw, bot - top, busy, now);
                }
                drawTileStatus(canvas, tx + dp(12), y + h - dp(8), tw - dp(24), status, busy);
            }
        }
    }

    /** Store the hit rect and draw one tile button. */
    private void setCtlButton(Canvas canvas, int i, int x, int y, int w, int h, boolean busy, long now) {
        ctlX[i] = x;
        ctlY[i] = y;
        ctlW[i] = w;
        ctlH[i] = h;
        if (w <= 0 || h <= 0) {
            ctlW[i] = 0;
            return;
        }
        RectF r = new RectF(x, y, x + w, y + h);
        Paint fill = new Paint();
        fill.setColor(Color.parseColor(busy ? "#151D2A" : "#1F2937"));
        canvas.drawRoundRect(r, dp(8), dp(8), fill);
        Paint b = new Paint(panelBorder);
        if (now - ctlFlashMs[i] < 700) {
            b.setColor(Color.parseColor("#3DDC84"));
            b.setStrokeWidth(dp(3));
        } else if (pressedBtn == i) {
            b.setColor(Color.parseColor("#FF6A00"));
        }
        canvas.drawRoundRect(r, dp(8), dp(8), b);
        Paint lp = new Paint(small);
        float ls = Math.min(sp(16), h * 0.5f);
        lp.setTextSize(ls);
        String s = ctlLabels[i];
        if (lp.measureText(s) > w - dp(8)) {
            lp.setTextSize(Math.max(sp(10), (w - dp(8)) * ls / lp.measureText(s)));
        }
        lp.setColor(busy ? Color.parseColor("#4C5566") : Color.parseColor("#FF6A00"));
        canvas.drawText(s, x + (w - lp.measureText(s)) / 2f, y + h / 2f + ls * 0.35f, lp);
    }

    /** Status text under a tile button: "..." while busy, result after. */
    private void drawTileStatus(Canvas canvas, int x, int y, int availW, String status, boolean busy) {
        Paint st = statusPaint(status, busy);
        if (st.measureText(status) > availW) {
            st.setTextSize(Math.max(sp(9), sp(13) * availW / st.measureText(status)));
        }
        canvas.drawText(status, x, y, st);
    }

    private Paint statusPaint(String status, boolean busy) {
        Paint st = new Paint(small);
        st.setTextSize(sp(13));
        int col;
        if (busy) col = Color.parseColor("#FFA733");
        else if ("no reply".equals(status) || "err".equals(status)) col = Color.parseColor("#FF4A4A");
        else if (status.startsWith("OK")) col = Color.parseColor("#3DDC84");
        else if (status.contains("ON")) col = Color.parseColor("#3DDC84");
        else if (status.contains("OFF")) col = Color.parseColor("#7C8899");
        else if ("hold: status".equals(status) || "tap: toggle".equals(status)) col = Color.parseColor("#4C5566");
        else col = Color.parseColor("#55B8EF");
        st.setColor(col);
        return st;
    }

    private String fmtMB2(long bytes) {
        if (bytes < 0) return "n/a";
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576f);
    }

    private int climateTempColor(float t) {
        if (t >= 17 && t <= 27) return Color.parseColor("#3DDC84");
        if (t >= 10 && t <= 31) return Color.parseColor("#FFA733");
        return Color.parseColor("#FF4A4A");
    }

    private float tempProgress(float t) {
        return Math.max(0f, Math.min(100f, (t + 10f) * 100f / 45f));
    }

    private String climateSourceLabel() {
        if (climSource == 2) {
            return climSourceMac.length() >= 4
                    ? "ZONE " + climSourceMac.substring(climSourceMac.length() - 4)
                    : "ZONE";
        }
        if (climSource == 1) return "INT AHT30";
        return "--";
    }

    private String ageLabel(int seconds) {
        if (seconds < 0) return "age ?";
        if (seconds >= 65535) return "age -";
        if (seconds < 60) return seconds + "s ago";
        if (seconds < 3600) return (seconds / 60) + "m ago";
        return (seconds / 3600) + "h ago";
    }

    private boolean weatherLive() {
        return wOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - wOkRealtime < 1200000; // 20 min
    }

    /** Weather strip: OUTSIDE | TODAY H/L | WIND | RAIN today. */
    private void drawWeatherStrip(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        boolean live = weatherLive();
        canvas.drawText("WEATHER", x + dp(16), y + dp(30), label);
        Paint stale = new Paint(small);
        stale.setTextSize(sp(14));
        String tag = live ? "open-meteo" : "offline";
        canvas.drawText(tag, x + w - dp(16) - stale.measureText(tag), y + dp(30), stale);

        int cols = 5;
        int colW = (w - dp(24)) / cols;
        String[] labels = {"Outside", "Today H/L", "Wind", "Rain", "Air AQI"};
        boolean aqLive = aqOkRealtime > 0
                && android.os.SystemClock.elapsedRealtime() - aqOkRealtime < 1800000;
        String[] values = {
                wOutT > -100 ? String.format(java.util.Locale.US, "%.1f C", wOutT) : "n/a",
                (wHMax > -100 && wHMin > -100) ? String.format(java.util.Locale.US, "%.0f / %.0f", wHMax, wHMin) : "n/a",
                wWind >= 0 ? String.format(java.util.Locale.US, "%.1f km/h", wWind) : "n/a",
                wPrProb >= 0 ? Math.round(wPrProb) + " %" : "n/a",
                aqLive && aqIdx >= 0
                        ? Math.round(aqIdx) + (aqPm25 >= 0 ? String.format(java.util.Locale.US, " / %.1f", aqPm25) : "")
                        : "n/a"
        };
        int aqColor = Color.parseColor("#4C5566");
        if (aqLive && aqIdx >= 0) {
            aqColor = aqIdx <= 20 ? Color.parseColor("#3DDC84")
                    : aqIdx <= 40 ? Color.parseColor("#FFA733")
                    : Color.parseColor("#FF4A4A");
        }
        int outColor = wOutT > -100 ? climateTempColor(wOutT) : Color.parseColor("#4C5566");
        Paint val = new Paint(bigValue);
        val.setTypeface(lightBold);
        for (int i = 0; i < cols; i++) {
            int cx = x + dp(12) + colW * i;
            Paint l = new Paint(small);
            canvas.drawText(labels[i], cx + dp(6), y + dp(56), l);
            val.setTextSize(sp(30));
            val.setColor(i == 0 ? outColor : (i == 4 ? aqColor : Color.parseColor("#55B8EF")));
            float vs = sp(30);
            float need = val.measureText(values[i]);
            if (need > colW - dp(8)) vs = Math.max(sp(14), vs * (colW - dp(8)) / need);
            val.setTextSize(vs);
            canvas.drawText(values[i], cx + dp(6), y + dp(88), val);
        }
    }

    /** SYSTEM strip: one-line mesh health snapshot from the /nodes fleet table
     *  (no extra pollers; renders only data already merged in onNodes). */
    private void drawSystemStrip(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean live = nodesOkRealtime > 0 && (now - nodesOkRealtime) < 120000;
        int gray = Color.parseColor("#4C5566");
        int green = Color.parseColor("#3DDC84");
        int amber = Color.parseColor("#FFA733");
        int red = Color.parseColor("#FF4A4A");
        int base = y + h / 2 + dp(7);

        Paint title = new Paint(label);
        canvas.drawText("СИСТЕМА", x + dp(16), base, title);

        // status at the right edge: green dot + last /nodes poll time, or red "no link"
        Paint st = new Paint(small);
        st.setTextSize(sp(15));
        long sinceRebootS = rootRebootWallMs > 0
                ? (System.currentTimeMillis() - rootRebootWallMs) / 1000 : -1;
        boolean rebootRecent = sinceRebootS >= 0 && sinceRebootS < 360;
        String state;
        if (rebootRecent) {
            state = "ROOT ребут " + sinceRebootS + "с · діти ~4-5 хв";
        } else {
            state = live
                    ? "nodes ok " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                            .format(new java.util.Date(nodesOkWallMs))
                    : "Немає зв'язку з node0";
        }
        float stateW = st.measureText(state);
        Paint dot = new Paint(okDot);
        dot.setColor(rebootRecent ? amber : (live ? okDot.getColor() : errDot.getColor()));
        canvas.drawCircle(x + w - dp(16) - stateW - dp(13), base - dp(5), dp(5), dot);
        st.setColor(rebootRecent ? amber : (live ? gray : red));
        canvas.drawText(state, x + w - dp(16) - stateW, base, st);

        // node0 uptime (mac b43a45a7868c, uptime_s/uptime_valid from /nodes)
        String upVal;
        if (sysN0UpValid && sysN0UpS >= 0) {
            long d = sysN0UpS / 86400, hh = (sysN0UpS % 86400) / 3600, mm = (sysN0UpS % 3600) / 60;
            upVal = d > 0 ? (d + "d " + hh + "h") : (hh > 0 ? (hh + "h " + mm + "m") : (mm + "m"));
        } else {
            upVal = "n/a";
        }
        // children online/total (v2_age_ms < 120 s counts as online)
        String kidsVal = sysChildren > 0 ? (sysChildrenOnline + "/" + sysChildren) : "--";
        int kidsColor = !live || sysChildren == 0 ? gray
                : (sysChildrenOnline == sysChildren ? green
                : (sysChildrenOnline > 0 ? amber : red));
        // route table size and worst rtt among online children
        String routeVal = sysRouteCount >= 0 ? String.valueOf(sysRouteCount) : "n/a";
        int routeColor = live && sysRouteCount >= 0 ? Color.parseColor("#55B8EF") : gray;
        String rttVal = sysWorstRttMs > 0 ? (sysWorstRttMs + " ms") : "n/a";
        int rttColor = !live || sysWorstRttMs <= 0 ? gray
                : (sysWorstRttMs < 50 ? green : (sysWorstRttMs < 200 ? amber : red));
        // stale children (v2_age_ms >= 120 s), tags capped at 2 + "+N"
        String staleVal = sysStaleTags.length() == 0 ? "немає" : sysStaleTags;
        int staleColor = !live ? gray : (sysStaleTags.length() == 0 ? green
                : (sysChildrenOnline == 0 ? red : amber));

        String[] labels = {"node0", "діти", "маршрути", "найгірший rtt", "stale"};
        String[] values = {upVal, kidsVal, routeVal, rttVal, staleVal};
        int[] colors = {live ? Color.parseColor("#9A6BFF") : gray, kidsColor, routeColor, rttColor, staleColor};

        Paint lab = new Paint(small);
        Paint val = new Paint(bigValue);
        val.setTypeface(lightBold);
        float labS = sp(15), valS = sp(18);
        lab.setTextSize(labS);
        val.setTextSize(valS);
        int x0 = x + dp(16) + Math.round(title.measureText("СИСТЕМА")) + dp(14);
        int xEnd = x + w - dp(16) - Math.round(stateW) - dp(28);
        // shrink both fonts if the chunks would not fit between title and status
        float totalW = 0;
        for (int i = 0; i < labels.length; i++) {
            totalW += lab.measureText(labels[i]) + dp(5) + val.measureText(values[i]) + dp(16);
        }
        float scale = 1f;
        if (totalW > xEnd - x0 && totalW > 0) {
            scale = Math.max(0.62f, (xEnd - x0) / totalW);
            lab.setTextSize(labS * scale);
            val.setTextSize(valS * scale);
        }
        int cx = x0;
        for (int i = 0; i < labels.length; i++) {
            canvas.drawText(labels[i], cx, base, lab);
            cx += Math.round(lab.measureText(labels[i])) + dp(5);
            val.setColor(colors[i]);
            canvas.drawText(values[i], cx, base, val);
            cx += Math.round(val.measureText(values[i])) + dp(16);
            if (i < labels.length - 1 && scale > 0.62f) {
                canvas.drawLine(cx - dp(8), y + dp(10), cx - dp(8), y + h - dp(10), panelBorder);
            }
        }
    }

    /** Page 5 (ГРАФ): 24h climate history from the persistent ring buffer. */
    private void drawHistoryPage(Canvas canvas, int w, int h, int topPad) {
        hist24EnsureLoaded();
        int side = dp(12);
        int contentW = w - side * 2 - dp(112); // page buttons on the right edge
        int gap = dp(14);
        int availH = h - topPad - dp(40) - gap;
        int chartH = (availH - gap) / 2;
        drawSparklinePanel(canvas, side, topPad, contentW, chartH, true);
        drawSparklinePanel(canvas, side, topPad + chartH + gap, contentW, chartH, false);
    }

    /** One 24h sparkline panel: temperature or humidity with min/max + time axis. */
    private void drawSparklinePanel(Canvas canvas, int x, int y, int w, int h, boolean isTemp) {
        drawPanel(canvas, x, y, w, h);
        Paint lab = new Paint(label);
        Paint val = new Paint(bigValue);
        val.setTypeface(lightBold);
        int plotX = x + dp(16), plotY = y + dp(44), plotW = w - dp(32), plotH = h - dp(44) - dp(34);
        canvas.drawText(isTemp ? "ТЕМПЕРАТУРА 24 год" : "ВОЛОГІСТЬ 24 год", plotX, y + dp(30), lab);
        if (h24Count < 5) {
            Paint hint = new Paint(small);
            canvas.drawText("Збираю дані… " + h24Count + " хв", plotX, y + h / 2, hint);
            return;
        }
        // stats pass (skips missing samples: temp sentinel <= -100, hum sentinel < 0)
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < h24Count; i++) {
            int idx = (h24Head - h24Count + i + HIST24 * 2) % HIST24;
            float v = isTemp ? h24T[idx] : h24H[idx];
            if (isTemp ? v <= -100 : v < 0) continue;
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (max < min) { // no valid samples of this metric yet
            Paint hint = new Paint(small);
            canvas.drawText(isTemp ? "температура очікується" : "вологість очікується", plotX, y + h / 2, hint);
            return;
        }
        float padV = Math.max(0.4f, (max - min) * 0.08f);
        min -= padV; max += padV;
        int accent = Color.parseColor(isTemp ? "#FFA733" : "#55B8EF");

        // line path + soft fill-under
        android.graphics.Path line = new android.graphics.Path();
        android.graphics.Path area = new android.graphics.Path();
        boolean started = false;
        for (int i = 0; i < h24Count; i++) {
            int idx = (h24Head - h24Count + i + HIST24 * 2) % HIST24;
            float v = isTemp ? h24T[idx] : h24H[idx];
            if (isTemp ? v <= -100 : v < 0) continue;
            float px = plotX + plotW * (i / (float) (h24Count - 1));
            float py = plotY + plotH * (1f - (v - min) / (max - min));
            if (!started) { line.moveTo(px, py); area.moveTo(px, plotY + plotH); area.lineTo(px, py); started = true; }
            else { line.lineTo(px, py); area.lineTo(px, py); }
        }
        if (started) {
            area.lineTo(plotX + plotW, plotY + plotH);
            area.close();
            Paint fill = new Paint();
            fill.setColor(accent);
            fill.setAlpha(28);
            fill.setStyle(Paint.Style.FILL);
            canvas.drawPath(area, fill);
            Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
            ln.setColor(accent);
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(dp(3));
            canvas.drawPath(line, ln);
        }

        // current value (top right) + min/max
        int lastIdx = (h24Head - 1 + HIST24) % HIST24;
        float cur = isTemp ? h24T[lastIdx] : h24H[lastIdx];
        boolean curOk = isTemp ? cur > -100 : cur >= 0;
        String curTxt = curOk ? String.format(java.util.Locale.US, "%.1f%s", cur, isTemp ? "°C" : "%") : "n/a";
        val.setColor(accent);
        canvas.drawText(curTxt, x + w - dp(16) - val.measureText(curTxt), y + dp(34), val);
        Paint mm = new Paint(small);
        String mmTxt = "min " + String.format(java.util.Locale.US, "%.1f", min + padV)
                + " · max " + String.format(java.util.Locale.US, "%.1f", max - padV);
        canvas.drawText(mmTxt, x + w - dp(16) - mm.measureText(mmTxt), y + dp(56), mm);

        // time axis: oldest clock time -> now
        Paint ax = new Paint(small);
        ax.setColor(Color.parseColor("#4C5566"));
        int firstIdx = (h24Head - h24Count + HIST24 * 2) % HIST24;
        String left = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date(h24Wall[firstIdx]));
        canvas.drawText(left, plotX, y + h - dp(12), ax);
        String right = "зараз";
        canvas.drawText(right, plotX + plotW - ax.measureText(right), y + h - dp(12), ax);
        String mid = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date(h24Wall[(h24Head - h24Count / 2 + HIST24 * 2) % HIST24]));
        canvas.drawText(mid, plotX + plotW / 2 - ax.measureText(mid) / 2, y + h - dp(12), ax);
    }

    /** Lazy-load the 24h climate ring from the tablet file (once per process). */
    private void hist24EnsureLoaded() {
        if (h24Loaded) return;
        h24Loaded = true;
        try {
            java.io.File f = new java.io.File(getContext().getFilesDir(), "hist24.bin");
            if (!f.exists()) return;
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
            try {
                int n = in.readInt();
                if (n < 0 || n > HIST24) return;
                for (int i = 0; i < n; i++) {
                    h24Wall[i] = in.readLong();
                    h24T[i] = in.readFloat();
                    h24H[i] = in.readFloat();
                }
                h24Count = n;
                h24Head = n % HIST24;
            } finally {
                in.close();
            }
        } catch (Exception e) {
            android.util.Log.w("MASH", "hist24 load failed: " + e);
        }
    }

    /** Persist the 24h ring (atomic tmp+rename), called ~every 15 min of samples. */
    private void hist24Save() {
        try {
            java.io.File dir = getContext().getFilesDir();
            java.io.File tmp = new java.io.File(dir, "hist24.tmp");
            java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.FileOutputStream(tmp));
            try {
                out.writeInt(h24Count);
                for (int i = 0; i < h24Count; i++) {
                    int idx = (h24Head - h24Count + i + HIST24 * 2) % HIST24;
                    out.writeLong(h24Wall[idx]);
                    out.writeFloat(h24T[idx]);
                    out.writeFloat(h24H[idx]);
                }
            } finally {
                out.close();
            }
            java.io.File dst = new java.io.File(dir, "hist24.bin");
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) {
                android.util.Log.w("MASH", "hist24 rename failed");
            }
        } catch (Exception e) {
            android.util.Log.w("MASH", "hist24 save failed: " + e);
        }
    }

    /** node0 mesh health, compact 2x4 grid. */
    private void drawNode0Panel(Canvas canvas, int x, int y, int w, int h, boolean live) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("NODE0", x + dp(20), y + dp(28), label);
        Paint st = new Paint(small);
        st.setTextSize(sp(14));
        String state = live ? "online" : "offline";
        canvas.drawText(state, x + w - dp(18) - st.measureText(state), y + dp(28), st);

        int psramPct = -1;
        if (psramFree >= 0 && psramTotal > 0) psramPct = Math.round(100f * (psramTotal - psramFree) / psramTotal);
        int flashPct = -1;
        if (appUsed >= 0 && appPartition > 0) flashPct = Math.round(100f * appUsed / appPartition);
        String up;
        if (meshUptimeS >= 0) {
            long days = meshUptimeS / 86400;
            long hours = (meshUptimeS % 86400) / 3600;
            up = days > 0 ? days + "d " + hours + "h" : hours + "h " + ((meshUptimeS % 3600) / 60) + "m";
        } else up = "n/a";

        String[] labels = {"Uptime", "Route", "NVS", "RAM min", "PSRAM", "Flash", "Mesh CPU", "Tasks"};
        String[] values = {
                up,
                meshRoute ? "OK" : "down",
                (nvsUsed >= 0 && nvsTotal > 0) ? nvsUsed + "/" + nvsTotal : "n/a",
                ramMinFree >= 0 ? fmtMB2(ramMinFree) : "n/a",
                psramPct >= 0 ? psramPct + " %" : "n/a",
                flashPct >= 0 ? flashPct + " %" : "n/a",
                meshCpuLoad >= 0 ? meshCpuLoad + " %" : "n/a",
                meshTaskTotal >= 0 ? String.valueOf(meshTaskTotal) : "n/a"
        };
        int[] colors = {
                Color.parseColor("#55B8EF"),
                meshRoute ? Color.parseColor("#3DDC84") : Color.parseColor("#FF4A4A"),
                Color.parseColor("#55B8EF"),
                Color.parseColor("#55B8EF"),
                psramPct >= 0 ? loadColor(psramPct) : Color.parseColor("#4C5566"),
                flashPct >= 0 ? loadColor(flashPct) : Color.parseColor("#4C5566"),
                Color.parseColor("#55B8EF"),
                Color.parseColor("#55B8EF")
        };
        int cols = 4;
        int colW = (w - dp(40)) / cols;
        int rowH = (h - dp(66)) / 2;
        Paint l = new Paint(small);
        Paint v = new Paint(bigValue);
        v.setTypeface(lightBold);
        for (int i = 0; i < labels.length; i++) {
            int row = i / cols;
            int col = i % cols;
            int cx = x + dp(20) + col * colW + (col == 0 ? 0 : dp(6));
            int vy = y + dp(54) + row * rowH;
            l.setTextSize(sp(15));
            canvas.drawText(labels[i], cx, vy - dp(6), l);
            v.setTextSize(sp(26));
            v.setColor(colors[i]);
            float need = v.measureText(values[i]);
            if (need > colW - dp(16)) v.setTextSize(Math.max(sp(12), sp(26) * (colW - dp(16)) / need));
            canvas.drawText(values[i], cx, vy + dp(18), v);
        }
    }

    /** Heater zone / saved-config panel (desktop HeaterClimatePanel status section). */
    private void drawZonePanel(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("HEATER ZONE", x + dp(20), y + dp(28), label);

        String enabled = climZoneEnabled ? "zone heating ON" : "zone heating off";
        String rel = relayIntervalS > 0
                ? ("relay cycle " + relayIntervalS + "s / hyst " + String.format(java.util.Locale.US, "%.1f C", relayHystC))
                : "relay: waiting for HP1";
        String saveLine = zoneHave
                ? ("saved " + (zoneSaved ? "ok" : "no") + " / applied " + (zoneApplied ? "ok" : "wait")
                   + (zoneRev >= 0 ? " / rev " + zoneRev : ""))
                : "zone config: HZ1 not seen yet";
        String[] lines = {
                "Active source: " + (climHave ? climateSourceLabel() : "--"),
                enabled,
                rel,
                saveLine
        };
        int rowY = y + dp(56);
        int rowStep = Math.max(dp(22), (h - dp(66)) / 4);
        for (String line : lines) {
            Paint p = new Paint(small);
            p.setTextSize(sp(17));
            Color.parseColor("#B8C2CC");
            p.setColor(Color.parseColor("#B8C2CC"));
            if (line.equals(enabled)) {
                p.setColor(climZoneEnabled ? Color.parseColor("#3DDC84") : Color.parseColor("#7C8899"));
            }
            if (p.measureText(line) > w - dp(36)) {
                p.setTextSize(Math.max(sp(12), sp(17) * (w - dp(36)) / p.measureText(line)));
            }
            canvas.drawText(line, x + dp(20), rowY, p);
            rowY += rowStep;
        }
    }

    private int tempColor(int t) {
        if (t < 55) return Color.parseColor("#3DDC84");
        if (t < 70) return Color.parseColor("#FFA733");
        return Color.parseColor("#FF4A4A");
    }

    private int loadColor(int p) {
        if (p < 50) return Color.parseColor("#3DDC84");
        if (p < 80) return Color.parseColor("#FFA733");
        return Color.parseColor("#FF4A4A");
    }

    private String fmtBytes(float bytes) {
        // LibreHardwareMonitor Memory Used sensor reports GiB as its unit
        // (e.g. 18.8 for ~18.8 GiB used). We pass it through with the right unit.
        return String.format(java.util.Locale.US, "%.1f GB", bytes);
    }

    private String fmtW(float watts) {
        return watts >= 0 ? String.format(java.util.Locale.US, "%.1f W", watts) : "n/a";
    }

    private String fmtMb(float mb) {
        return mb >= 0 ? Math.round(mb) + " MB/s" : "n/a";
    }

    /** Page 6: MASH3 - distributed compute status from PC /api/mash3. */
    private void drawMash3Page(Canvas canvas, int w, int h, int topPad) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112); // page buttons on the right edge
        int gap = dp(14);

        label.setColor(Color.parseColor("#8A93A6"));
        canvas.drawText("MASH3 \u00b7 \u0420\u041e\u0417\u041f\u041e\u0414\u0406\u041b\u0415\u041d\u0406 \u041e\u0411\u0427\u0418\u0421\u041b\u0415\u041d\u041d\u042f", side, topPad - dp(12), label);

        boolean fresh = mash3Stamp > 0
                && (android.os.SystemClock.elapsedRealtime() - mash3Stamp) < 120000;
        if (!fresh) {
            label.setColor(Color.parseColor("#F07178"));
            canvas.drawText("\u041d\u0435\u043c\u0430\u0454 \u0434\u0430\u043d\u0438\u0445 MASH3 \u0437 \u043d\u043e\u0443\u0442\u0431\u0443\u043a\u0430 (\u0447\u0435\u043a\u0430\u044e /api/mash3)", side, topPad + dp(14), label);
            return;
        }

        int y = topPad + dp(6);

        if (mash3CoordOk) {
            int cardH = dp(88);
            int cardW = (contentW - gap * 3) / 4;
            drawCard(canvas, side, y, cardW, cardH, "\u0423\u0421\u041f\u0406\u0425",
                    mash3Succeeded >= 0 ? String.valueOf(mash3Succeeded) : "-",
                    Color.parseColor("#45D483"));
            drawCard(canvas, side + cardW + gap, y, cardW, cardH, "\u041f\u041e\u041c\u0418\u041b\u041a\u0418",
                    mash3Failed >= 0 ? String.valueOf(mash3Failed) : "-",
                    Color.parseColor("#F07178"));
            drawCard(canvas, side + (cardW + gap) * 2, y, cardW, cardH, "\u0411\u0406\u0416\u0418\u0422\u042c",
                    mash3Running >= 0 ? String.valueOf(mash3Running) : "-",
                    Color.parseColor("#F4BD52"));
            drawCard(canvas, side + (cardW + gap) * 3, y, cardW, cardH, "\u0421\u041a\u0410\u0421\u041e\u0412\u0410\u041d\u041e",
                    mash3Cancelled >= 0 ? String.valueOf(mash3Cancelled) : "-",
                    Color.parseColor("#4C5566"));
            y += cardH + dp(16);
            if (mash3Paused) {
                small.setColor(Color.parseColor("#F4BD52"));
                canvas.drawText("\u041a\u041e\u041e\u0420\u0414\u0418\u041d\u0410\u0422\u041e\u0420 \u041d\u0410 \u041f\u0410\u0423\u0417\u0406", side, y, small);
                y += dp(24);
            }
        } else {
            int cardH = dp(88);
            drawPanel(canvas, side, y, contentW, cardH);
            label.setColor(Color.parseColor("#F07178"));
            canvas.drawText("\u041a\u041e\u041e\u0420\u0414\u0418\u041d\u0410\u0422\u041e\u0420 \u041d\u0415\u0414\u041e\u0421\u0422\u0423\u041f\u041d\u0418\u0419", side + dp(18), y + dp(34), label);
            small.setColor(Color.parseColor("#8A93A6"));
            String err = mash3CoordError == null ? "" : mash3CoordError;
            if (err.isEmpty()) err = "\u043d\u0435\u043c\u0430\u0454 \u0432\u0456\u0434\u043f\u043e\u0432\u0456\u0434\u0456 \u0432\u0456\u0434 Pi (\u0442\u0443\u043d\u0435\u043b\u044c 17088)";
            canvas.drawText(err, side + dp(18), y + dp(60), small);
            y += cardH + dp(14);
        }

        if (mash3InboxRows != null && mash3InboxRows.length > 0) {
            int rows = mash3InboxRows.length;
            int blockH = dp(60) + rows * dp(26);
            drawPanel(canvas, side, y, contentW, blockH);
            label.setColor(Color.parseColor("#E8ECF4"));
            canvas.drawText("\u0412\u0425\u0406\u0414\u041d\u0406 \u0426\u0406\u041b\u0406", side + dp(18), y + dp(30), label);
            int ry = y + dp(58);
            for (String row : mash3InboxRows) {
                small.setColor(Color.parseColor("#C7CEDC"));
                canvas.drawText(row, side + dp(18), ry, small);
                ry += dp(26);
            }
            y += blockH + gap;
        }

        int provH = dp(74);
        drawPanel(canvas, side, y, contentW, provH);
        label.setColor(Color.parseColor("#E8ECF4"));
        canvas.drawText("\u041f\u0420\u041e\u0412\u0410\u0419\u0414\u0415\u0420\u0418", side + dp(18), y + dp(28), label);
        String[] names = {"openrouter", "groq", "mistral", "cloudflare"};
        boolean[] states = {mash3ProvOpenrouter, mash3ProvGroq, mash3ProvMistral, mash3ProvCloudflare};
        int colW = contentW / 4;
        for (int i = 0; i < 4; i++) {
            int cx = side + colW * i + dp(18);
            Paint d = new Paint(okDot);
            d.setColor(states[i] ? Color.parseColor("#45D483") : Color.parseColor("#F07178"));
            canvas.drawCircle(cx + dp(7), y + dp(54), dp(7), d);
            small.setColor(Color.parseColor("#C7CEDC"));
            canvas.drawText(names[i], cx + dp(22), y + dp(59), small);
        }
        y += provH + gap;

        int credH = dp(104);
        drawPanel(canvas, side, y, contentW, credH);
        label.setColor(Color.parseColor("#E8ECF4"));
        canvas.drawText("MISTRAL API \u00b7 \u041a\u0420\u0415\u0414\u0418\u0422", side + dp(18), y + dp(28), label);
        small.setColor(Color.parseColor("#C7CEDC"));
        String mode = mash3MistralMode == null || mash3MistralMode.isEmpty() ? "-" : mash3MistralMode;
        canvas.drawText("\u0440\u0435\u0436\u0438\u043c: " + mode, side + dp(18), y + dp(48), small);
        float spent = mash3SpentEur >= 0 ? mash3SpentEur : 0f;
        String line1 = mash3CreditEur >= 0
                ? ("\u043a\u0440\u0435\u0434\u0438\u0442 " + fmtEur(mash3CreditEur) + " \u20ac   \u00b7   \u0432\u0438\u0442\u0440\u0430\u0447\u0435\u043d\u043e " + fmtEur(spent) + " \u20ac")
                : "\u043a\u0440\u0435\u0434\u0438\u0442: -";
        canvas.drawText(line1, side + dp(18), y + dp(72), small);
        float remain = mash3RemainingEur;
        if (remain >= 0) {
            small.setColor(Color.parseColor("#45D483"));
            canvas.drawText("\u0437\u0430\u043b\u0438\u0448\u0438\u043b\u043e\u0441\u044c ~" + fmtEur(remain) + " \u20ac", side + dp(18), y + dp(94), small);
        }
        y += credH;

        // Agents strip: auto-continue gate + codex account quota.
        int agH = dp(56);
        if (y + dp(10) + agH < h - dp(24)) {
            int agY = y + dp(10);
            drawPanel(canvas, side, agY, contentW, agH);
            label.setColor(Color.parseColor("#E8ECF4"));
            canvas.drawText("\u0410\u0413\u0415\u041d\u0422\u0418 \u00b7 \u0410\u0412\u0422\u041e-\u041f\u0420\u041e\u0414\u041e\u0412\u0416\u0415\u041d\u041d\u042f", side + dp(18), agY + dp(26), label);
            if (mash3CodexWeekly >= 0) {
                String pct = "\u043b\u0456\u043c\u0456\u0442 codex: \u0442\u0438\u0436\u043d\u0435\u0432\u0438\u043a " + mash3CodexWeekly + "%";
                float pw = small.measureText(pct);
                small.setColor(mash3CodexWeekly >= 100 ? Color.parseColor("#F07178") : Color.parseColor("#C7CEDC"));
                canvas.drawText(pct, side + contentW - dp(18) - pw, agY + dp(26), small);
            }
            long nowSec = System.currentTimeMillis() / 1000L;
            if (mash3GateKnown && mash3GateAllowed) {
                small.setColor(Color.parseColor("#45D483"));
                canvas.drawText("\u0410\u041a\u0422\u0418\u0412\u041d\u0406", side + dp(18), agY + dp(50), small);
            } else if (mash3GateKnown) {
                small.setColor(Color.parseColor("#F07178"));
                String until = "";
                if (mash3CodexReset > nowSec) {
                    long hrs = (mash3CodexReset - nowSec + 3599) / 3600;
                    until = " \u00b7 \u0441\u043a\u0438\u0434\u0430\u043d\u043d\u044f ~" + hrs + " \u0433\u043e\u0434";
                }
                canvas.drawText("\u041f\u0410\u0423\u0417\u0410 (" + mash3GateReason + ")" + until, side + dp(18), agY + dp(50), small);
            } else {
                small.setColor(Color.parseColor("#8A93A6"));
                canvas.drawText("\u043d\u0435\u043c\u0430\u0454 \u0434\u0430\u043d\u0438\u0445 \u0433\u0435\u0439\u0442\u0443", side + dp(18), agY + dp(50), small);
            }
        }

        small.setColor(Color.parseColor("#5A6377"));
        long age = (android.os.SystemClock.elapsedRealtime() - mash3Stamp) / 1000;
        canvas.drawText("\u0434\u0430\u043d\u0456 /api/mash3 \u00b7 " + age + " \u0441 \u0442\u043e\u043c\u0443", side, h - dp(14), small);
    }

    private static String fmtEur(float v) {
        return String.format(java.util.Locale.US, "%.2f", v);
    }

    /** Page 7: live system map - every entry point in one glance. */
    private void drawMapPage(Canvas canvas, int w, int h, int topPad) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112);
        long now = android.os.SystemClock.elapsedRealtime();
        boolean pcFresh = lastPcOkRealtime > 0 && (now - lastPcOkRealtime) < 7000;
        boolean m3Fresh = mash3Stamp > 0 && (now - mash3Stamp) < 120000;
        boolean meshOk = sysChildren > 0 && sysChildrenOnline >= sysChildren;

        label.setColor(Color.parseColor("#8A93A6"));
        canvas.drawText("КАРТА СИСТЕМИ · живий стан усіх точок входу", side, topPad - dp(12), label);

        int y = topPad + dp(4);
        int rowH = dp(68);
        y = drawMapRow(canvas, side, y, contentW, rowH, "НОУТ · агент KeeMASH",
                pcFresh ? "MashAgent :8088 відповідає · тунель до Pi живий" : "агент недоступний",
                pcFresh);
        y = drawMapRow(canvas, side, y, contentW, rowH, "Pi5 · координатор MASH3",
                m3Fresh ? (mash3CoordOk ? "ok · успішних робіт " + Math.max(mash3Succeeded, 0) : "НЕДОСТУПНИЙ (тунель/черга)") : "нема даних — чекаю /api/mash3",
                m3Fresh && mash3CoordOk);
        y = drawMapRow(canvas, side, y, contentW, rowH, "MESH · node0 + " + Math.max(sysChildren, 0) + " дітей",
                sysN0UpValid ? ("аптайм " + fmtUp(sysN0UpS) + " · онлайн " + sysChildrenOnline + "/" + sysChildren
                        + (sysWorstRttMs >= 0 ? " · rtt " + sysWorstRttMs + " мс" : "")) : "нема даних /nodes",
                meshOk);
        String gateText;
        if (!m3Fresh) gateText = "стан невідомий";
        else if (mash3GateAllowed) gateText = "АКТИВНІ · тижневик codex " + Math.max(mash3CodexWeekly, 0) + "%";
        else {
            long nowSec = System.currentTimeMillis() / 1000L;
            String until = mash3CodexReset > nowSec ? (" · скидання ~" + ((mash3CodexReset - nowSec + 3599) / 3600) + " год") : "";
            gateText = "ПАУЗА (" + mash3GateReason + ")" + until;
        }
        y = drawMapRow(canvas, side, y, contentW, rowH, "CODEX · агентний цикл", gateText,
                m3Fresh && mash3GateAllowed);
        y = drawMapRow(canvas, side, y, contentW, rowH, "MISTRAL · кредит API",
                (m3Fresh && mash3RemainingEur >= 0) ? ("залишилось ~" + fmtEur(mash3RemainingEur) + " € · витрачено " + fmtEur(Math.max(mash3SpentEur, 0f)) + " €") : "нема даних бюджету",
                m3Fresh && mash3RemainingEur > 1f);
        y = drawMapRow(canvas, side, y, contentW, rowH, "ВОРКЕР · RTX 3060",
                "⏸ пауза — твоє правило, не буджу", false);
        if (y + dp(30) < h - dp(20)) {
            small.setColor(Color.parseColor("#5A6377"));
            canvas.drawText("дзеркало статичної карти: Vibe-KeeMASH/system-map.md", side, h - dp(16), small);
        }
    }

    /** One map row: dot + title + live value. ok=true -> green, else red. */
        // ---- Page 8: L2 chat ------------------------------------------------

        /** Compact live house snapshot for the L2 system prompt. */
        String buildL2Live() {
            StringBuilder sb = new StringBuilder();
            boolean nodesFresh = nodesOkRealtime > 0
                    && (android.os.SystemClock.elapsedRealtime() - nodesOkRealtime) < 120000;
            sb.append("node0 uptime: ").append(nodesFresh && sysN0UpValid ? sysN0UpS + "с" : "невідомо");
            sb.append("; дітей онлайн: ").append(sysChildrenOnline).append("/").append(sysChildren);
            if (sysWorstRttMs >= 0) {
                sb.append("; найгірший RTT: ").append(sysWorstRttMs).append("мс");
            }
            if (sysRouteCount >= 0) {
                sb.append("; маршрутів: ").append(sysRouteCount);
            }
            if (sysStaleTags.length() > 0) {
                sb.append("; stale: ").append(sysStaleTags);
            }
            boolean pcFresh = mash3Stamp > 0
                    && (android.os.SystemClock.elapsedRealtime() - mash3Stamp) < 120000;
            sb.append("; агент ноута: ").append(pcFresh ? "свіжий" : "невідомо");
            return sb.toString();
        }


    /** L2 agent answer (delivered by MainActivity's uiHandler). */
    public void onL2Reply(int kind, String body) {
        l2.onReply(kind, body);
    }

    private void requestKbProbe() {
        if (callback != null) {
            callback.onKb(0, null);
        }
    }

    /** Rect indices: 0 take, 1 live type (primary), 2 replace, 3 enter, 4 backspace, 5 clip. */
    private void kbTap(int i) {
        if (callback == null) {
            return;
        }
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        if (i == 1) {
            showKbTypeDialog();
            return;
        }
        if (i == 3) {
            callback.onKb(3, kbKeyJson("enter", 1));
            postInvalidate();
            return;
        }
        if (i == 4) {
            callback.onKb(3, kbKeyJson("backspace", 1));
            postInvalidate();
            return;
        }
        if (kbBusy) {
            return;
        }
        kbBusy = true;
        if (i == 0) {
            kbResult = "";
            callback.onKb(1, null);                       // take the laptop field text
        } else if (i == 2) {
            if (kbText == null || kbText.length() == 0) {
                kbBusy = false;
                kbResult = "чернетка порожня — спершу візьми з ноута або набери";
                kbResultAt = android.os.SystemClock.elapsedRealtime();
                postInvalidate();
                return;
            }
            callback.onKb(4, kbJson("text", kbText));      // wholesale draft replace
        } else if (i == 5) {
            if (kbText == null || kbText.length() == 0) {
                kbBusy = false;
                kbResult = "чернетка порожня";
                kbResultAt = android.os.SystemClock.elapsedRealtime();
                postInvalidate();
                return;
            }
            callback.onKb(5, kbJson("text", kbText));     // into the laptop clipboard
        }
        postInvalidate();
    }

    private static String kbJson(String key, String value) {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            j.put(key, value);
            return j.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String kbKeyJson(String key, int count) {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            j.put("key", key);
            j.put("count", count);
            return j.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Live typing: every keystroke diff streams to the laptop's focused field. */
    private void showKbTypeDialog() {
        final Context context = callback != null ? callback.getContext() : null;
        if (context == null) {
            return;
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) dip(20), (int) dip(12), (int) dip(20), (int) dip(6));
        final EditText input = new EditText(context);
        input.setHint("Друкуєш тут — летить у поле ноута…");
        input.setSingleLine(false);
        input.setMaxLines(6);
        input.setText(kbText == null ? "" : kbText);
        input.setSelection(input.getText().length());
        kbSentText = input.getText().toString();
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                kbStreamSend(s.toString());
            }
        });
        box.addView(input);
        new AlertDialog.Builder(context)
                .setTitle("КЛАВ · живий набір → НОУТ")
                .setView(box)
                .setPositiveButton("Готово", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        kbText = input.getText().toString();
                        postInvalidate();
                    }
                })
                .setNegativeButton("Скасувати", null)
                .setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(android.content.DialogInterface dialog) {
                        kbText = input.getText().toString();
                        postInvalidate();
                    }
                })
                .show();
    }

    /** Diff the draft against what the laptop already has; stream only the delta. */
    private void kbStreamSend(String cur) {
        if (callback == null || cur == null) {
            return;
        }
        String prev = kbSentText;
        if (cur.equals(prev)) {
            return;
        }
        try {
            if (cur.length() > prev.length() && cur.startsWith(prev)) {
                callback.onKb(2, kbJson("text", cur.substring(prev.length())));
            } else if (cur.length() < prev.length() && prev.startsWith(cur)) {
                callback.onKb(3, kbKeyJson("backspace", prev.length() - cur.length()));
            } else {
                callback.onKb(4, kbJson("text", cur));
            }
        } catch (Exception ignored) {
        }
        kbSentText = cur;
    }

    /** Agent answer for one /api/kb op (delivered on the UI thread). */
    public void onKbResult(int kind, String body) {
        boolean ok = false;
        String result = null;
        try {
            org.json.JSONObject j = body == null ? null : new org.json.JSONObject(body);
            ok = j != null && j.optBoolean("ok", false);
            if (kind == 0) {
                if (!ok || j.optInt("kb", 0) != 1) {
                    result = "агент ноута недосяжний або старий (без /api/kb)";
                }
            } else if (kind == 1) {
                if (ok) {
                    String text = j.optString("text", "");
                    kbText = text;
                    kbSentText = text;
                    result = "взято з ноута: " + text.length() + " симв.";
                } else {
                    result = "поле ноута порожнє (" + (j == null ? "нема відповіді" : j.optString("error", "?")) + ")";
                }
            } else if (kind == 2) {
                if (!ok) {
                    result = "надсилання не вдалося";
                }
            } else if (kind == 3) {
                if (!ok) {
                    result = "клавіша не пройшла";
                }
            } else if (kind == 4) {
                result = ok ? "текст замінено на ноуті" : "заміна не вдалася";
            } else if (kind == 5) {
                result = ok ? "у буфері ноута: " + (kbText == null ? 0 : kbText.length()) + " симв." : "буфер не встановлено";
            }
        } catch (Exception e) {
            if (kind == 1 || kind == 4 || kind == 5) {
                result = "агент відповів не-JSON";
            }
        }
        if (ok) {
            kbStamp = android.os.SystemClock.elapsedRealtime();
        }
        if (kind == 0) {
            kbAvailable = ok;
        } else {
            kbAvailable = kbAvailable || ok;
        }
        kbBusy = false;
        if (result != null) {
            kbResult = result;
            kbResultAt = android.os.SystemClock.elapsedRealtime();
        }
        postInvalidate();
    }

    private android.graphics.RectF kbRect(int i) {
        if (kbRects[i] == null) {
            kbRects[i] = new android.graphics.RectF();
        }
        return kbRects[i];
    }

    private void drawKbPage(Canvas canvas, int w, int h, int topPad) {
        int side = dp(12);
        int contentW = w - side * 2 - dp(112); // page buttons on the right edge

        label.setColor(Color.parseColor("#8A93A6"));
        canvas.drawText("КЛАВІАТУРА · НОУТ ⇄ ПЛАНШЕТ", side, topPad - dp(12), label);

        long now = android.os.SystemClock.elapsedRealtime();
        boolean fresh = kbStamp > 0 && (now - kbStamp) < 120000;
        String status;
        int statusColor;
        if (fresh) {
            status = "агент ноута на зв'язку · набране тут летить у фокусне поле ноута";
            statusColor = Color.parseColor("#45D483");
        } else {
            status = kbBusy ? "агент ноута відповідає…" : "агент ноута недосяжний — клікни у поле вводу на ноуті та спробуй ще";
            statusColor = kbBusy ? Color.parseColor("#F4BD52") : Color.parseColor("#F07178");
        }
        small.setColor(statusColor);
        canvas.drawText(status, side, topPad + dp(12), small);

        if (kbResult != null && kbResult.length() > 0) {
            small.setColor((now - kbResultAt) < 8000 ? Color.parseColor("#F4BD52") : Color.parseColor("#4C5566"));
            String r = kbResult;
            float maxW = contentW - dp(16);
            if (small.measureText(r) > maxW) {
                while (r.length() > 1 && small.measureText("…" + r) > maxW) {
                    r = r.substring(1);
                }
                r = "…" + r;
            }
            canvas.drawText(r, side, topPad + dp(34), small);
        }

        // Primary input pinned to the bottom (same place as the L2 input).
        int inputH = dp(52);
        int inputY = h - dp(16) - inputH;
        kbRect(1).set(side, inputY, side + contentW, inputY + inputH);
        canvas.drawRoundRect(kbRects[1], dp(14), dp(14), l2.l2InputFill);
        canvas.drawRoundRect(kbRects[1], dp(14), dp(14), l2.l2InputBorder);
        small.setColor(Color.parseColor("#E6EAF2"));
        canvas.drawText("⌨ ЖИВИЙ НАБІР — друкуєш тут, текст іде на ноут", side + dp(18), inputY + inputH / 2 + dp(6), small);

        // Key row above the input: ENTER and BACKSPACE.
        int rowH = dp(44);
        int rowGap = dp(10);
        int halfW = (contentW - rowGap) / 2;
        int row2Y = inputY - rowGap - rowH;
        kbRect(3).set(side, row2Y, side + halfW, row2Y + rowH);
        kbRect(4).set(side + halfW + rowGap, row2Y, side + contentW, row2Y + rowH);
        drawKbBtn(canvas, kbRects[3], "⏎ ENTER", false);
        drawKbBtn(canvas, kbRects[4], "⌫ BACKSPACE", false);

        // Take-from-laptop and clipboard rows.
        int row1Y = row2Y - rowGap - rowH;
        kbRect(0).set(side, row1Y, side + halfW, row1Y + rowH);
        kbRect(5).set(side + halfW + rowGap, row1Y, side + contentW, row1Y + rowH);
        drawKbBtn(canvas, kbRects[0], "⇦ ВЗЯТИ З ПОЛЯ НОУТА", kbBusy);
        drawKbBtn(canvas, kbRects[5], "📋 В БУФЕР НОУТА", kbBusy);

        // Replace-all row.
        int row0Y = row1Y - rowGap - rowH;
        kbRect(2).set(side, row0Y, side + contentW, row0Y + rowH);
        drawKbBtn(canvas, kbRects[2], "⇨ ЗАМІНИТИ ВСЕ В ПОЛІ НОУТА ЧЕРНЕТКОЮ", kbBusy);

        // Draft preview fills the rest.
        int prevY = topPad + dp(46);
        int prevH = row0Y - rowGap - prevY;
        drawPanel(canvas, side, prevY, contentW, prevH);
        label.setColor(Color.parseColor("#E8ECF4"));
        canvas.drawText("ЧЕРНЕТКА (те, що піде на ноут)", side + dp(16), prevY + dp(28), label);
        String draft = kbText == null ? "" : kbText;
        if (draft.length() == 0) {
            small.setColor(Color.parseColor("#4C5566"));
            canvas.drawText("порожньо — візьми текст з поля ноута кнопкою ⇦ або набери", side + dp(16), prevY + dp(56), small);
            return;
        }
        float lineH = small.getTextSize() * 1.38f;
        java.util.ArrayList<String> lines = l2.l2Wrap(draft, small, contentW - dp(36));
        int maxLines = (int) ((prevH - dp(44)) / lineH);
        if (maxLines < 1) {
            maxLines = 1;
        }
        int from = Math.max(0, lines.size() - maxLines);
        small.setColor(Color.parseColor("#C7CEDC"));
        float y = prevY + dp(44) + lineH - dp(6);
        for (int i = from; i < lines.size(); i++) {
            canvas.drawText(lines.get(i), side + dp(16), y, small);
            y += lineH;
        }
    }

    private void drawKbBtn(Canvas canvas, android.graphics.RectF rect, String text, boolean busy) {
        canvas.drawRoundRect(rect, dp(12), dp(12), l2.l2ChipFill);
        canvas.drawRoundRect(rect, dp(12), dp(12), busy ? l2.l2ChipBorderDim : l2.l2ChipBorder);
        small.setColor(Color.parseColor(busy ? "#4C5566" : "#C9D2E0"));
        float tw = small.measureText(text);
        canvas.drawText(text, rect.left + (rect.width() - tw) / 2, rect.top + rect.height() / 2 + dp(6), small);
    }

    private int drawMapRow(Canvas canvas, int x, int y, int w, int h, String title, String value, boolean ok) {
        drawPanel(canvas, x, y, w, h);
        int dotColor = ok ? Color.parseColor("#45D483") : Color.parseColor("#F07178");
        Paint dot = new Paint(okDot);
        dot.setColor(dotColor);
        canvas.drawCircle(x + dp(24), y + h / 2, dp(9), dot);
        label.setColor(Color.parseColor("#E8ECF4"));
        canvas.drawText(title, x + dp(46), y + dp(28), label);
        small.setColor(Color.parseColor("#C7CEDC"));
        String v = value == null ? "" : value;
        if (v.length() > 80) v = v.substring(0, 80);
        canvas.drawText(v, x + dp(46), y + dp(52), small);
        return y + h + dp(10);
    }

    private static String fmtUp(long s) {
        if (s < 0) return "-";
        if (s < 3600) return (s / 60) + " хв";
        if (s < 86400) return String.format(java.util.Locale.US, "%.1f год", s / 3600.0);
        return String.format(java.util.Locale.US, "%.1f дн", s / 86400.0);
    }

    private void drawCard(Canvas canvas, int x, int y, int w, int h, String title, String value, int valueColor) {
        drawCard(canvas, x, y, w, h, title, value, valueColor, false);
    }

    /** Summary meter: title, big value, progress track, detail line (desktop ResourceMonitor look). */
    private void drawMeter(Canvas canvas, int x, int y, int w, int h, String title,
                           String value, int valueColor, float progressPct, String detail) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText(title, x + dp(20), y + dp(30), label);

        Paint v = new Paint(bigValue);
        v.setColor(valueColor);
        float desired = sp(56);
        float avail = w - dp(36);
        float need = v.measureText(value);
        if (need > avail) desired = Math.max(sp(26), desired * (avail / need));
        v.setTextSize(desired);
        canvas.drawText(value, x + dp(18), y + dp(84), v);

        if (progressPct >= 0) {
            float trackW = w - dp(36);
            float trackY = y + h - dp(34);
            RectF track = new RectF(x + dp(18), trackY, x + dp(18) + trackW, trackY + dp(9));
            canvas.drawRoundRect(track, dp(4), dp(4), arcBg);
            float fillW = trackW * Math.max(0f, Math.min(100f, progressPct)) / 100f;
            if (fillW >= dp(1)) {
                RectF fill = new RectF(x + dp(18), trackY, x + dp(18) + fillW, trackY + dp(9));
                Paint f = new Paint();
                f.setColor(valueColor);
                canvas.drawRoundRect(fill, dp(4), dp(4), f);
            }
        }

        Paint d = new Paint(small);
        float dSize = sp(15);
        if (d.measureText(detail) > w - dp(28)) dSize = Math.max(sp(11), dSize * (w - dp(28)) / d.measureText(detail));
        d.setTextSize(dSize);
        canvas.drawText(detail, x + dp(14), y + h - dp(12), d);
    }

    /** Thermals & clocks strip: six readouts in one panel row. */
    private void drawThermalStrip(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("THERMALS & CLOCKS", x + dp(20), y + dp(26), label);
        int cols = 6;
        int colW = (w - dp(24)) / cols;
        String[] labels = {"CPU package", "CPU hotspot", "GPU core", "GPU hotspot", "GPU power", "PCIe TX"};
        String[] values = {
                cpuTemp > 0 ? cpuTemp + "C" : "n/a",
                cpuHot > 0 ? cpuHot + "C" : "n/a",
                gpuTemp > 0 ? gpuTemp + "C" : "n/a",
                gpuHot > 0 ? Math.round(gpuHot) + "C" : "n/a",
                gpuPowerW >= 0 ? fmtW(gpuPowerW) : "n/a",
                pcieTxMb >= 0 ? fmtMb(pcieTxMb) : "n/a"
        };
        int[] colors = {
                cpuTemp > 0 ? tempColor(cpuTemp) : Color.parseColor("#4C5566"),
                cpuHot > 0 ? tempColor(cpuHot) : Color.parseColor("#4C5566"),
                gpuTemp > 0 ? tempColor(gpuTemp) : Color.parseColor("#4C5566"),
                gpuHot > 0 ? tempColor((int) Math.round(gpuHot)) : Color.parseColor("#4C5566"),
                Color.parseColor("#55B8EF"),
                Color.parseColor("#3DDC84")
        };
        Paint val = new Paint(bigValue);
        val.setTypeface(lightBold);
        for (int i = 0; i < cols; i++) {
            int cx = x + dp(12) + colW * i;
            Paint l = new Paint(small);
            l.setTextSize(sp(14));
            canvas.drawText(labels[i], cx + dp(10), y + dp(52), l);
            val.setColor(colors[i]);
            float vs = sp(36);
            float need = val.measureText(values[i]);
            if (need > colW - dp(12)) vs = Math.max(sp(16), vs * (colW - dp(12)) / need);
            val.setTextSize(vs);
            canvas.drawText(values[i], cx + dp(10), y + dp(92), val);
        }
    }

    /** Rolling compute-load chart (CPU green, GPU amber), desktop parity. */
    private void drawChart(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("COMPUTE LOAD", x + dp(20), y + dp(26), label);

        int top = y + dp(44);
        int bottom = y + h - dp(30);
        float chartH = bottom - top;
        Paint grid = new Paint();
        grid.setColor(Color.parseColor("#1A2130"));
        grid.setStrokeWidth(1f);
        for (int i = 1; i <= 3; i++) {
            float gy = top + chartH * i / 4f;
            canvas.drawLine(x + dp(16), gy, x + w - dp(16), gy, grid);
        }

        if (histLen >= 2) {
            float stepX = (w - dp(32)) / (float) (HIST - 1);
            drawSeries(canvas, histCpu, histLen, x + dp(16), top, chartH, stepX, Color.parseColor("#3DDC84"));
            drawSeries(canvas, histGpu, histLen, x + dp(16), top, chartH, stepX, Color.parseColor("#FFA733"));
        }

        Paint legend = new Paint(small);
        legend.setTextSize(sp(14));
        String lCpu = "CPU " + (cpuTotalLoad >= 0 ? cpuTotalLoad + "%" : "n/a");
        String lGpu = "GPU " + (gpuLoad >= 0 ? gpuLoad + "%" : "n/a");
        legend.setColor(Color.parseColor("#3DDC84"));
        float wCpu = legend.measureText(lCpu);
        float wGpu = legend.measureText(lGpu);
        float lx = x + w - dp(18) - wGpu - dp(20) - wCpu;
        canvas.drawText(lCpu, lx, y + dp(24), legend);
        legend.setColor(Color.parseColor("#FFA733"));
        canvas.drawText(lGpu, x + w - dp(18) - wGpu, y + dp(24), legend);
    }

    private void drawSeries(Canvas canvas, float[] data, int len, int x, int top, float chartH, float stepX, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStrokeWidth(dp(2) + 1f);
        p.setStyle(Paint.Style.STROKE);
        android.graphics.Path path = new android.graphics.Path();
        for (int i = 0; i < len; i++) {
            float px = x + i * stepX;
            float py = top + chartH * (1f - Math.min(100f, Math.max(0f, data[i])) / 100f);
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        canvas.drawPath(path, p);
    }

    /** System details card: clocks, controller/bus loads, PCIe throughput, GPU name. */
    private void drawSystem(Canvas canvas, int x, int y, int w, int h) {
        drawPanel(canvas, x, y, w, h);
        canvas.drawText("SYSTEM", x + dp(20), y + dp(26), label);
        Paint l = new Paint(small);
        Paint v = new Paint(small);
        v.setColor(Color.parseColor("#B8C2CC"));
        String[] lines;
        if (pcieTxMb >= 0) {
            lines = new String[]{
                    trimToWidth(v, w - dp(40), gpuName),
                    "GPU core clock: " + (gpuClockCore >= 0 ? Math.round(gpuClockCore) + " MHz" : "n/a"),
                    "GPU mem clock: " + (gpuClockMem >= 0 ? Math.round(gpuClockMem) + " MHz" : "n/a"),
                    "Memory controller: " + (memCtrlLoad >= 0 ? Math.round(memCtrlLoad) + " %" : "n/a"),
                    "PCIe TX " + fmtMb(pcieTxMb) + " / RX " + fmtMb(pcieRxMb),
                    "GPU package power: " + fmtW(gpuPowerW)
            };
        } else {
            lines = new String[]{
                    trimToWidth(v, w - dp(40), gpuName),
                    "CPU cores: 6 / threads: 12",
                    "Agent: mash kiosk-v2",
                    "Poll: 2s compact HTTP",
                    "Fallback: node0 mesh",
                    "Updated: " + (lastSuccessful > 0
                            ? new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date(lastSuccessful))
                            : "n/a")
            };
        }
        int rowY = y + dp(52);
        int rowStep = dp(24);
        for (String line : lines) {
            canvas.drawText(line, x + dp(20), rowY, v);
            rowY += rowStep;
        }
    }

    private String trimToWidth(Paint p, int maxW, String text) {
        if (p.measureText(text) <= maxW) return text;
        String cut = text;
        while (cut.length() > 1 && p.measureText(cut + "...") > maxW) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut + "...";
    }

    private void drawPanel(Canvas canvas, int x, int y, int w, int h) {
        RectF rect = new RectF(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, dp(14), dp(14), panel);
        canvas.drawRoundRect(rect, dp(14), dp(14), panelBorder);
    }

    private void drawCard(Canvas canvas, int x, int y, int w, int h, String title, String value, int valueColor, boolean degC) {
        RectF rect = new RectF(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, dp(14), dp(14), panel);
        canvas.drawRoundRect(rect, dp(14), dp(14), panelBorder);

        canvas.drawText(title, x + dp(22), y + dp(32), label);

        // Choose font size so value fits horizontally; also auto-shrink for long strings
        Paint vPaint = new Paint(bigValue);
        vPaint.setColor(valueColor);
        float avail = w - dp(44);
        float desired = sp(84);
        float willNeed = bigValue.measureText(degC ? value + " C" : value);
        if (willNeed > avail) {
            desired = desired * (avail / willNeed);
        }
        // Cap max
        if (desired > sp(84)) desired = sp(84);
        vPaint.setTextSize(desired);
        float baseline = y + h / 2f + (desired / 2f) - dp(4);
        canvas.drawText(value, x + dp(22), baseline, vPaint);

        if (degC) {
            // Degree symbol drawn manually: this device font (Android 5.1) lacks a proper U+00B0 glyph.
            float numW = vPaint.measureText(value);
            float ringR = desired * 0.09f;
            float ringCx = x + dp(22) + numW + ringR + dp(3);
            float ringCy = baseline - desired * 0.72f;
            float strokeW = Math.max(2f, desired * 0.05f);
            Paint degree = new Paint(Paint.ANTI_ALIAS_FLAG);
            degree.setColor(valueColor);
            degree.setStyle(Paint.Style.STROKE);
            degree.setStrokeWidth(strokeW);
            canvas.drawCircle(ringCx, ringCy, ringR, degree);
            canvas.drawText("C", ringCx + ringR + desired * 0.10f, baseline, vPaint);
        }

        // Draw line
        canvas.drawLine(x + dp(20), y + dp(44), x + w - dp(20), y + dp(44), panelBorder);

        // Draw source tag (small bottom-right)
        String tag = meshCpuLoad >= 0 && cpuTemp <= 0 ? "MESH" : "PC";
        float tagWidth = small.measureText(tag);
        Paint tagPaint = new Paint(small);
        tagPaint.setColor(valueColor);
        canvas.drawText(tag, x + w - dp(24) - tagWidth, y + h - dp(14), tagPaint);
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    float dip(int v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private float sp(int v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }
}
