package com.mash.kiosk;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import javax.security.cert.CertificateException;

import java.security.cert.X509Certificate;

public final class Node0Poller {
    private Node0Poller() { }

    public static final int PORT = 443;

    /** Trivial trust-all X509TrustManager intended for pinned LAN node0 use. */
    public static final class RelaxedTrustManager implements X509TrustManager {
        public void checkClientTrusted(X509Certificate[] chain, String authType) { }
        public void checkServerTrusted(X509Certificate[] chain, String authType) { }
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }

    public static final HostnameVerifier NO_VERIFY = new HostnameVerifier() {
        public boolean verify(String hostname, javax.net.ssl.SSLSession session) { return true; }
    };

    private static volatile SSLSocketFactory cachedFactory = null;

    public static void relax() {
        try {
            TrustManager[] tms = new TrustManager[] { new RelaxedTrustManager() };
            SSLContext ctx = SSLContext.getInstance("TLSv1.2");
            ctx.init(null, tms, new java.security.SecureRandom());
            cachedFactory = ctx.getSocketFactory();
        } catch (Exception e) {
            android.util.Log.w("Node0Poller", "relax init failed: " + e);
        }
    }

    /** Relaxed TLSv1.2 factory shared with WeatherFetcher (null when relax failed). */
    public static javax.net.ssl.SSLSocketFactory sslFactory() {
        return cachedFactory;
    }

    public static String fetch(String address, int timeoutMs) {
        return fetchPath(address, "/tasks", timeoutMs);
    }

    /** node0 heater climate cache: GET /climate (small JSON). */
    public static String fetchClimate(String address, int timeoutMs) {
        return fetchPath(address, "/climate", timeoutMs);
    }

    /** node0 mesh sensors cache: GET /sensors (per-node readings + link). */
    public static String fetchSensors(String address, int timeoutMs) {
        return fetchPath(address, "/sensors", timeoutMs);
    }

    /** node0 full route/V2 table: GET /nodes (~17 KB, all fleet incl. Kheater/garland). */
    public static String fetchNodes(String address, int timeoutMs) {
        return fetchPath(address, "/nodes", timeoutMs);
    }

    /** node0 RAM log ring: GET /log (plain text). */
    public static String fetchLog(String address, int timeoutMs) {
        return fetchPath(address, "/log", timeoutMs);
    }

    /** PIN-protected one-shot mesh command: GET /cmd?tag=..&cmd=.. with X-OTA-PIN. */
    public static String sendCommand(String address, String pin, String tag, String cmd, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            if (cachedFactory == null) relax();
            if (cachedFactory == null) return null;
            String urlSpec = "https://" + address + "/cmd?tag="
                    + java.net.URLEncoder.encode(tag, "UTF-8")
                    + "&cmd=" + java.net.URLEncoder.encode(cmd, "UTF-8");
            URL url = new URL(urlSpec);
            connection = (HttpURLConnection) url.openConnection();
            if (connection instanceof HttpsURLConnection) {
                ((HttpsURLConnection) connection).setSSLSocketFactory(cachedFactory);
                ((HttpsURLConnection) connection).setHostnameVerifier(NO_VERIFY);
            }
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            if (pin != null && pin.length() > 0) {
                connection.setRequestProperty("X-OTA-PIN", pin);
            }
            int code = connection.getResponseCode();
            if (code != 200) return null;
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(256);
            char[] buf = new char[512];
            int n;
            while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                try { connection.disconnect(); } catch (Exception ignored) { }
            }
        }
    }

    private static String fetchPath(String address, String path, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            if (cachedFactory == null) {
                relax();
                if (cachedFactory == null) {
                    return null;
                }
            }
            URL url = new URL("https://" + address + path);
            connection = (HttpURLConnection) url.openConnection();
            if (connection instanceof HttpsURLConnection) {
                ((HttpsURLConnection) connection).setSSLSocketFactory(cachedFactory);
                ((HttpsURLConnection) connection).setHostnameVerifier(NO_VERIFY);
            }
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            // Fresh connection per fetch: the pooled keep-alive connection once
            // hung mid-response (node0 slow under load) and every later poll
            // then timed out on the same poisoned socket forever (2026-11-27).
            connection.setRequestProperty("Connection", "close");
            int code = connection.getResponseCode();
            if (code != 200) return null;
            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(16384);
            char[] buf = new char[8192];
            int read;
            while ((read = reader.read(buf)) > 0) {
                sb.append(buf, 0, read);
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            android.util.Log.w("Node0Poller", "fetch error: " + e);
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
