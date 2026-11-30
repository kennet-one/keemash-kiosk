package com.mash.kiosk;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

import org.json.JSONObject;

/**
 * Direct open-meteo fetch for the kiosk tablet (standalone mode: works when the
 * PC agent is down). Same latitude/longitude and fields as the KeeMASH desktop
 * weather.rs and the PC-agent proxy; returns the same compact JSON shape the
 * dashboard already parses:
 * {"ok":true,"outT":..,"outH":..,"wind":..,"hMax":..,"hMin":..,"prProb":..,"prSum":..,"code":..,"isDay":..}
 */
public final class WeatherFetcher {
    private WeatherFetcher() { }

    private static final String LAT = "51.4408";
    private static final String LON = "19.2658";

    public static String fetchDirect(int timeoutMs) {
        HttpsURLConnection connection = null;
        try {
            // Reuse the relaxed TLSv1.2 factory from Node0Poller (Android 5.1
            // cannot validate modern Let's Encrypt chains, trust-all is
            // acceptable for this read-only weather feed).
            final javax.net.ssl.SSLSocketFactory factory = Node0Poller.sslFactory();
            if (factory == null) return null;

            URL url = new URL("https://api.open-meteo.com/v1/forecast"
                    + "?latitude=" + LAT + "&longitude=" + LON + "&timezone=auto"
                    + "&current=temperature_2m,relative_humidity_2m,precipitation_probability,weather_code,is_day,cloud_cover,wind_speed_10m"
                    + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum"
                    + "&forecast_days=1");
            connection = (HttpsURLConnection) url.openConnection();
            connection.setSSLSocketFactory(factory);
            connection.setHostnameVerifier(Node0Poller.NO_VERIFY);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "MASH-Kiosk/1.0");
            int code = connection.getResponseCode();
            if (code != 200) return null;

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(8192);
            char[] buf = new char[4096];
            int read;
            while ((read = reader.read(buf)) > 0) sb.append(buf, 0, read);
            reader.close();
            return compactFromOpenMeteo(sb.toString());
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                try { connection.disconnect(); } catch (Exception ignored) { }
            }
        }
    }

    /** Air quality (open-meteo air-quality API): {"ok":true,"aqi":..,"pm25":..,"pm10":..}. */
    public static String fetchAirQuality(int timeoutMs) {
        HttpsURLConnection connection = null;
        try {
            final javax.net.ssl.SSLSocketFactory factory = Node0Poller.sslFactory();
            if (factory == null) return null;

            URL url = new URL("https://air-quality-api.open-meteo.com/v1/air-quality"
                    + "?latitude=" + LAT + "&longitude=" + LON + "&timezone=auto"
                    + "&current=european_aqi,pm2_5,pm10&forecast_days=1");
            connection = (HttpsURLConnection) url.openConnection();
            connection.setSSLSocketFactory(factory);
            connection.setHostnameVerifier(Node0Poller.NO_VERIFY);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "MASH-Kiosk/1.0");
            int code = connection.getResponseCode();
            if (code != 200) return null;

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder(4096);
            char[] buf = new char[2048];
            int read;
            while ((read = reader.read(buf)) > 0) sb.append(buf, 0, read);
            reader.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONObject current = root.optJSONObject("current");
            if (current == null) return null;
            JSONObject out = new JSONObject();
            out.put("ok", true);
            double aqi = current.optDouble("european_aqi", Double.NaN);
            if (!Double.isNaN(aqi)) out.put("aqi", aqi);
            double pm25 = current.optDouble("pm2_5", Double.NaN);
            if (!Double.isNaN(pm25)) out.put("pm25", pm25);
            double pm10 = current.optDouble("pm10", Double.NaN);
            if (!Double.isNaN(pm10)) out.put("pm10", pm10);
            out.put("ts", System.currentTimeMillis());
            return out.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                try { connection.disconnect(); } catch (Exception ignored) { }
            }
        }
    }

    /** Convert the open-meteo payload into the compact agent/proxy JSON shape. */
    private static String compactFromOpenMeteo(String body) {
        try {
            JSONObject root = new JSONObject(body);
            JSONObject current = root.optJSONObject("current");
            JSONObject daily = root.optJSONObject("daily");
            if (current == null || daily == null) return null;

            JSONObject out = new JSONObject();
            out.put("ok", true);
            double t = current.optDouble("temperature_2m", Double.NaN);
            if (!Double.isNaN(t)) out.put("outT", t);
            double h = current.optDouble("relative_humidity_2m", Double.NaN);
            if (!Double.isNaN(h)) out.put("outH", h);
            double w = current.optDouble("wind_speed_10m", Double.NaN);
            if (!Double.isNaN(w)) out.put("wind", w);
            double pr = current.optDouble("precipitation_probability", Double.NaN);
            if (!Double.isNaN(pr)) out.put("prProb", pr);
            double code = current.optDouble("weather_code", Double.NaN);
            if (!Double.isNaN(code)) out.put("code", code);
            out.put("isDay", current.optInt("is_day", 1) == 1);

            double hMax = firstDouble(daily, "temperature_2m_max");
            if (!Double.isNaN(hMax)) out.put("hMax", hMax);
            double hMin = firstDouble(daily, "temperature_2m_min");
            if (!Double.isNaN(hMin)) out.put("hMin", hMin);
            double prProb = firstDouble(daily, "precipitation_probability_max");
            if (!Double.isNaN(prProb)) out.put("prProb", prProb);
            double prSum = firstDouble(daily, "precipitation_sum");
            if (!Double.isNaN(prSum)) out.put("prSum", prSum);
            out.put("ts", System.currentTimeMillis());
            return out.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static double firstDouble(JSONObject daily, String key) {
        try {
            org.json.JSONArray a = daily.optJSONArray(key);
            if (a == null || a.length() == 0) return Double.NaN;
            return a.optDouble(0, Double.NaN);
        } catch (Exception e) {
            return Double.NaN;
        }
    }
}
