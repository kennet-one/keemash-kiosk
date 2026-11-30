package com.mash.kiosk;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public final class PCPoller {
    private PCPoller() { }

    /** Compact fetch succeeded; body is ready. */
    public static final int FETCH_OK = 0;
    /** Agent answered but the endpoint is missing (old agent): caller may retry the full list. */
    public static final int FETCH_HTTP_MISS = 1;
    /** Nothing is listening (PC off / wrong IP): caller must not chain more fetches into this host. */
    public static final int FETCH_UNREACHABLE = 2;

    /** Status + body of one fetch; body is null unless status == FETCH_OK. */
    public static final class Result {
        public final int status;
        public final String body;
        Result(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** Compact endpoint (~70 bytes), reachability-aware for the standalone (PC off) mode. */
    public static Result fetchKioskResult(String pcIp, int pcPort) {
        return fetchUrlResult("http://" + pcIp + ":" + pcPort + "/api/kiosk", 3000);
    }

    /** Compact endpoint (~70 bytes). Falls back to nothing - caller tries full sensors. */
    public static String fetchKiosk(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/kiosk", 3000);
    }

    /** Full sensor list (~26 KB, desktop parity). Kept as fallback for old agents. */
    public static String fetch(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/sensors", 3000);
    }

    /** Weather proxy on the PC agent (~150 B): open-meteo relayed for old TLS stacks. */
    public static String fetchWeather(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/weather", 4000);
    }

    /** MASH3 aggregate on the PC agent (~1.5 KB): Pi coordinator + hosted gates + budget.
     *  The agent fetches the heavy coordinator status itself, so the timeout must cover it. */
    public static String fetchMash3(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/mash3", 9000);
    }

    private static Result fetchUrlResult(String urlSpec, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlSpec);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            if (code != 200) {
                return new Result(FETCH_HTTP_MISS, null);
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(8192);
            char[] buf = new char[4096];
            int read;
            while ((read = reader.read(buf)) > 0) {
                sb.append(buf, 0, read);
            }
            reader.close();
            return new Result(FETCH_OK, sb.toString());
        } catch (java.io.IOException e) {
            return new Result(FETCH_UNREACHABLE, null);
        } catch (Exception e) {
            return new Result(FETCH_UNREACHABLE, null);
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** node0 reboot through the PC agent (agent holds the DPAPI-protected PIN). */
    public static String postNode0Reboot(String pcIp, int pcPort) {
        return postUrl("http://" + pcIp + ":" + pcPort + "/api/node0reboot", 9000);
    }

    /** L2 chat status from the PC agent (model + shared spend ledger). */
    public static String getL2Status(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/l2", 5000);
    }

    /** Live provider/model catalog from the PC agent (cold cache: up to 25 s). */
    public static String getL2Models(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/l2/models", 25000);
    }

    /** L2 chat round-trip through the PC agent to the Mistral API (slow, up to 45 s). */
    public static String postL2Chat(String pcIp, int pcPort, String jsonBody) {
        return postJsonBody("http://" + pcIp + ":" + pcPort + "/api/l2", jsonBody, 45000);
    }

    /** Keyboard bridge: feature probe GET /api/kb ({"ok":true,"kb":1}). */
    public static String kbProbe(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/kb", 2500);
    }

    /** Keyboard bridge: select-all + copy in the laptop's foreground field, returns the text. */
    public static String kbSel(String pcIp, int pcPort) {
        return fetchUrl("http://" + pcIp + ":" + pcPort + "/api/kb/sel", 5000);
    }

    /** Keyboard bridge POST (type/key/replace/clip); low-latency cap, LAN round-trip is a few ms. */
    public static String kbPost(String pcIp, int pcPort, String endpoint, String jsonBody) {
        return postJsonBody("http://" + pcIp + ":" + pcPort + endpoint, jsonBody, 4000);
    }

    private static String postJsonBody(String urlSpec, String body, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlSpec);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] data = body.getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(data.length);
            java.io.OutputStream out = connection.getOutputStream();
            try {
                out.write(data);
            } finally {
                out.close();
            }
            int code = connection.getResponseCode();
            if (code != 200) {
                return "{\"ok\":false,\"error\":\"http_" + code + "\"}";
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(2048);
            char[] buf = new char[2048];
            int read;
            while ((read = reader.read(buf)) > 0) {
                sb.append(buf, 0, read);
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"network\"}";
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String postUrl(String urlSpec, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlSpec);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(0);
            int code = connection.getResponseCode();
            if (code != 200) {
                return "{\"ok\":false,\"error\":\"http_" + code + "\"}";
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(256);
            char[] buf = new char[512];
            int read;
            while ((read = reader.read(buf)) > 0) {
                sb.append(buf, 0, read);
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String fetchUrl(String urlSpec, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlSpec);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            if (code != 200) {
                return null;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(8192);
            char[] buf = new char[4096];
            int read;
            while ((read = reader.read(buf)) > 0) {
                sb.append(buf, 0, read);
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
