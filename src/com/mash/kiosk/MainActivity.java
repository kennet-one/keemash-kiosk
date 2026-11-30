package com.mash.kiosk;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.app.admin.DevicePolicyManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.View;
import android.view.WindowManager;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private DashboardView dashboard;
    private ScheduledExecutorService executor;
    private ScheduledExecutorService weatherExecutor;
    private Handler uiHandler;
    private AtomicBoolean running = new AtomicBoolean(false);
    private String pcIp = "192.168.1.3";
    private int pcPort = 8088;
    private String node0Ip = "192.168.1.50";
    private String otaPin = "";
    private boolean statusBar = true;
    private int pollTick = 0;
    private int pcMiss = 0;
    // Standalone mode (PC off): after this many consecutive misses the PC is
    // probed only every PC_PROBE_EVERY ticks instead of every cycle, so the
    // 3 s connect timeout cannot starve the shared executor and node0 polling.
    private static final int PC_MISS_BACKOFF = 3;
    private static final int PC_PROBE_EVERY = 15; // ~30 s at the 2 s cycle

    /** Night auto-dim (2026-11-27): the kiosk lives in a bedroom 24/7.
     * 23:00-07:00 -> gentle 0.18 window brightness; day -> follow the system
     * (shade slider fully works). Window-level, no permissions needed. */
    private void applyScheduledBrightness() {
        try {
            int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            float target = (hour >= 23 || hour < 7) ? 0.18f : -1f;
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (Math.abs(lp.screenBrightness - target) > 0.001f) {
                lp.screenBrightness = target;
                getWindow().setAttributes(lp);
                android.util.Log.i("MASH", "brightness -> " + target);
            }
        } catch (Exception e) {
            android.util.Log.w("MASH", "brightness failed: " + e);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        applyImmersive();
        applyScheduledBrightness();
        startAdbTcpKeeper();

        SharedPreferences prefs = getSharedPreferences("kiosk", Context.MODE_PRIVATE);
        pcIp = prefs.getString("pcIp", pcIp);
        pcPort = prefs.getInt("pcPort", pcPort);
        node0Ip = prefs.getString("node0Ip", node0Ip);
        otaPin = prefs.getString("otaPin", otaPin);
        statusBar = prefs.getBoolean("statusBar", true);

        dashboard = new DashboardView(this, new DashboardView.SettingsCallback() {
            @Override
            public void onSettingsRequested(String newIp, int newPort, String newNode0Ip, String newPin) {
                SharedPreferences prefs1 = getSharedPreferences("kiosk", Context.MODE_PRIVATE);
                prefs1.edit().putString("pcIp", newIp).putInt("pcPort", newPort)
                        .putString("node0Ip", newNode0Ip).putString("otaPin", newPin).apply();
                if (newNode0Ip != null && newNode0Ip.length() > 0) node0Ip = newNode0Ip;
                otaPin = newPin == null ? "" : newPin;
                pcIp = newIp;
                pcPort = newPort;
            }

            @Override
            public String getOtaPin() {
                return otaPin;
            }

            @Override
            public boolean isStatusBarEnabled() {
                return statusBar;
            }

            @Override
            public void onStatusBarChanged(boolean enabled) {
                statusBar = enabled;
                getSharedPreferences("kiosk", Context.MODE_PRIVATE).edit()
                        .putBoolean("statusBar", enabled).apply();
                applyImmersive();
                startLockIfOwner();
            }

            @Override
            public void onCommand(final String tag, final String cmd) {
                // run off the UI thread; executor is single-threaded so commands serialize
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        final String r = Node0Poller.sendCommand(node0Ip, otaPin, tag, cmd, 4000);
                        android.util.Log.i("MASH", "cmd " + tag + " " + cmd + " -> " + r);
                        // deliver the raw result string back to the dashboard tiles
                        if (dashboard != null) {
                            dashboard.post(new Runnable() {
                                @Override
                                public void run() {
                                    dashboard.onCommandResult(tag, cmd, r);
                                }
                            });
                        }
                    }
                });
            }

            @Override
            public void onNode0Reboot() {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        final String r = PCPoller.postNode0Reboot(pcIp, pcPort);
                        android.util.Log.w("MASH", "node0 reboot relay -> " + r);
                        if (uiHandler != null) {
                            uiHandler.sendMessage(uiHandler.obtainMessage(11, r));
                        }
                    }
                });
            }

            @Override
            public void onL2(final int kind, final String body) {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        final String r = kind == 0
                                ? PCPoller.getL2Status(pcIp, pcPort)
                                : kind == 3
                                ? PCPoller.getL2Models(pcIp, pcPort)
                                : PCPoller.postL2Chat(pcIp, pcPort, body);
                        android.util.Log.i("MASH", "l2 relay kind=" + kind + " -> " + (r == null ? "null" : r.length() + "b"));
                        if (uiHandler != null) {
                            Message msg = uiHandler.obtainMessage(12, r);
                            msg.arg1 = kind;
                            uiHandler.sendMessage(msg);
                        }
                    }
                });
            }

            @Override
            public String getL2Setting(String key) {
                return getSharedPreferences("kiosk", Context.MODE_PRIVATE).getString(key, null);
            }

            @Override
            public void onL2Setting(String key, String value) {
                getSharedPreferences("kiosk", Context.MODE_PRIVATE).edit().putString(key, value).apply();
            }

            @Override
            public void onKb(final int kind, final String body) {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        final String r;
                        if (kind == 0) {
                            r = PCPoller.kbProbe(pcIp, pcPort);
                        } else if (kind == 1) {
                            r = PCPoller.kbSel(pcIp, pcPort);
                        } else if (kind == 2) {
                            r = PCPoller.kbPost(pcIp, pcPort, "/api/kb/type", body);
                        } else if (kind == 3) {
                            r = PCPoller.kbPost(pcIp, pcPort, "/api/kb/key", body);
                        } else if (kind == 4) {
                            r = PCPoller.kbPost(pcIp, pcPort, "/api/kb/replace", body);
                        } else if (kind == 5) {
                            r = PCPoller.kbPost(pcIp, pcPort, "/api/kb/clip", body);
                        } else {
                            r = null;
                        }
                        android.util.Log.i("MASH", "kb relay kind=" + kind + " body=" + (body == null ? "-" : body.length() + "b")
                                + " -> " + (r == null ? "null" : r));
                        if (uiHandler != null) {
                            Message msg = uiHandler.obtainMessage(13, r);
                            msg.arg1 = kind;
                            uiHandler.sendMessage(msg);
                        }
                    }
                });
            }

            @Override
            public String getIp() {
                return pcIp;
            }

            @Override
            public int getPort() {
                return pcPort;
            }

            @Override
            public String getNode0Ip() {
                return node0Ip;
            }

            @Override
            public Context getContext() {
                return MainActivity.this;
            }
        });
        setContentView(dashboard);

        uiHandler = new Handler(Looper.getMainLooper()) {
            @Override
            public void handleMessage(Message msg) {
                if (msg.what == 1) {
                    dashboard.onData((String) msg.obj);
                } else if (msg.what == 2) {
                    dashboard.onFailure();
                } else if (msg.what == 3) {
                    dashboard.onMeshData((String) msg.obj);
                } else if (msg.what == 4) {
                    dashboard.onClimate((String) msg.obj);
                } else if (msg.what == 5) {
                    dashboard.onWeather((String) msg.obj);
                } else if (msg.what == 6) {
                    dashboard.onSensors((String) msg.obj);
                } else if (msg.what == 7) {
                    dashboard.onLog((String) msg.obj);
                } else if (msg.what == 8) {
                    dashboard.onAirQuality((String) msg.obj);
                } else if (msg.what == 9) {
                    dashboard.onNodes((String) msg.obj);
                } else if (msg.what == 10) {
                    dashboard.onMash3((String) msg.obj);
                } else if (msg.what == 11) {
                    dashboard.onNode0RebootResult((String) msg.obj);
                } else if (msg.what == 12) {
                    dashboard.onL2Reply(msg.arg1, (String) msg.obj);
                } else if (msg.what == 13) {
                    dashboard.onKbResult(msg.arg1, (String) msg.obj);
                }
            }
        };

        executor = Executors.newSingleThreadScheduledExecutor();
        weatherExecutor = Executors.newSingleThreadScheduledExecutor();
        running.set(true);
        Node0Poller.relax();
        // Stagger the first node0 poll: after a root reboot every client
        // reconnects at once and concurrent TLS handshakes (16 KB dynamic
        // buffer each) can exhaust the largest free internal block, which
        // crashes the root's psa fail-path. A random 0-4 tick offset spreads
        // the tablet away from the watcher and the PC agent.
        pollTick = (int) (Math.random() * 5.0);
        executor.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                if (!running.get()) {
                    return;
                }
                // Mode 1: PC Agent - compact endpoint first (~230 B), full list as
                // fallback only for reachable old agents. With the PC physically
                // off every attempt burns a 3 s connect timeout, so after a few
                // misses we probe sparsely (~30 s) and never chain the fallback
                // into a dead host: the tablet stays fully autonomous.
                boolean pcOk = false;
                boolean probeThisCycle = pcMiss < PC_MISS_BACKOFF || pollTick % PC_PROBE_EVERY == 0;
                if (probeThisCycle) {
                    PCPoller.Result kiosk = PCPoller.fetchKioskResult(pcIp, pcPort);
                    if (kiosk.status == PCPoller.FETCH_OK) {
                        Message msg = uiHandler.obtainMessage(1, kiosk.body);
                        uiHandler.sendMessage(msg);
                        pcOk = true;
                    } else if (kiosk.status == PCPoller.FETCH_HTTP_MISS) {
                        final String body = PCPoller.fetch(pcIp, pcPort);
                        if (body != null) {
                            Message msg = uiHandler.obtainMessage(1, body);
                            uiHandler.sendMessage(msg);
                            pcOk = true;
                        }
                    }
                }
                pcMiss = pcOk ? 0 : pcMiss + 1;
                pollTick++;
                if (pollTick % 30 == 0) applyScheduledBrightness();  // re-check ~every minute

                // Mode 2: node0 mesh every 5th cycle (~10 s); instantly only on the
                // first PC miss (fast fallback), not on every miss — saves radio/TLS.
                if ((pollTick % 5 == 0) || pcMiss == 1) {
                    final String meshBody = Node0Poller.fetch(node0Ip, 3500);
                    if (meshBody != null) {
                        Message msg = uiHandler.obtainMessage(3, meshBody);
                        uiHandler.sendMessage(msg);
                    } else {
                        Message msg = uiHandler.obtainMessage(2, null);
                        uiHandler.sendMessage(msg);
                    }
                    // Smart-home climate from node0 cache (same cadence)
                    final String climate = Node0Poller.fetchClimate(node0Ip, 3500);
                    if (climate != null) {
                        Message msg = uiHandler.obtainMessage(4, climate);
                        uiHandler.sendMessage(msg);
                    }
                    // Mesh sensors cache (same cadence) -> page 3
                    final String sensors = Node0Poller.fetchSensors(node0Ip, 3500);
                    if (sensors != null) {
                        Message msg = uiHandler.obtainMessage(6, sensors);
                        uiHandler.sendMessage(msg);
                    }
                    // node0 RAM log ring (same cadence) -> page 4 LOG
                    final String logBody = Node0Poller.fetchLog(node0Ip, 3500);
                    if (logBody != null) {
                        uiHandler.sendMessage(uiHandler.obtainMessage(7, logBody));
                    }
                    // Full fleet table every 30th tick (~60 s): adds Kheater +
                    // garland (relay/climate nodes absent from /sensors) and
                    // keeps the NODES meter honest at 7/7. Kept sparse: the
                    // deep per-node stats on node0 contend with OTA pushes
                    // (02:49 WDT crash), so we poll gently.
                    if (pollTick % 30 == 0) {
                        final String nodesBody = Node0Poller.fetchNodes(node0Ip, 4000);
                        if (nodesBody != null) {
                            uiHandler.sendMessage(uiHandler.obtainMessage(9, nodesBody));
                        }
                        // MASH3 aggregate through the PC agent on the same ~60 s cadence:
                        // the agent compacts the heavy coordinator status server-side.
                        final String mash3Body = PCPoller.fetchMash3(pcIp, pcPort);
                        if (mash3Body != null) {
                            uiHandler.sendMessage(uiHandler.obtainMessage(10, mash3Body));
                        }
                    }
                }
            }
        }, 500, 2000, TimeUnit.MILLISECONDS);

        // Weather every 10 min on a dedicated thread: direct open-meteo first
        // (standalone mode - PC off), PC-agent proxy as fallback.
        weatherExecutor.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                if (!running.get()) {
                    return;
                }
                String weather = WeatherFetcher.fetchDirect(5000);
                if (weather == null) {
                    weather = PCPoller.fetchWeather(pcIp, pcPort);
                }
                if (weather != null) {
                    uiHandler.sendMessage(uiHandler.obtainMessage(5, weather));
                }
                // Air quality on the same cadence (open-meteo air-quality API)
                String aq = WeatherFetcher.fetchAirQuality(5000);
                if (aq != null) {
                    uiHandler.sendMessage(uiHandler.obtainMessage(8, aq));
                }
            }
        }, 15000, 600000, TimeUnit.MILLISECONDS);

        startLockIfOwner();
    }

    private void startLockIfOwner() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(this, KioskAdmin.class);
            if (dpm != null && dpm.isDeviceOwnerApp(getPackageName())) {
                dpm.setLockTaskPackages(admin, new String[]{getPackageName()});
                if (dpm.isLockTaskPermitted(getPackageName())) {
                    if (statusBar) {
                        // Шторка увімкнена -> pinning виключено, інакше status bar схований
                        stopLockTask();
                    } else {
                        startLockTask();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void applyImmersive() {
        // Завжди immersive sticky: обидві панелі сховані, вікно лишається 1280x800
        // (координати тачів не з'їжджають). Свайп від краю тимчасово показує панелі —
        // якщо lock-task вимкнений (statusBar=true), цим свайпом відкривається шторка
        // з повзунком яскравості, і вона сама ховається назад.
        View decorView = getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        decorView.setSystemUiVisibility(flags);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersive();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        running.set(true);
        applyImmersive();
        if (!statusBar) {
            startLockIfOwner();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        running.set(false); // stop polling while not visible
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running.set(false);
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        if (weatherExecutor != null) {
            weatherExecutor.shutdownNow();
            weatherExecutor = null;
        }
    }

    @Override
    public void onBackPressed() {
        // Felan - kiosk: ignore back button
    }

    /**
     * Keep wireless ADB alive across reboots. The kiosk is the home launcher,
     * so it starts on every boot; this asks the su binary (KingRoot) to point
     * adbd at TCP port 5555. First run after install pops a grant dialog on
     * screen (tap Allow once); afterwards KingUser remembers the grant and
     * the port is re-asserted silently after every reboot. Persist-style
     * props are blocked by this ROM's SELinux property_contexts, so a boot
     * script in the launcher is the reliable path.
     */
    private void startAdbTcpKeeper() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 30; i++) {
                    Process p = null;
                    try {
                        p = new ProcessBuilder("/system/xbin/su", "-c",
                                "setprop service.adb.tcp.port 5555")
                                .redirectErrorStream(true).start();
                        java.io.InputStream in = p.getInputStream();
                        byte[] drain = new byte[256];
                        while (in.read(drain) > 0) { /* drain output */ }
                        p.waitFor();
                    } catch (Throwable ignored) {
                        // su missing/denied: retry later, dialog may be pending
                    } finally {
                        if (p != null) p.destroy();
                    }
                    try { Thread.sleep(20000); } catch (InterruptedException e) { return; }
                }
            }
        }, "adb-tcp-keeper");
        t.setDaemon(true);
        t.start();
    }
}
