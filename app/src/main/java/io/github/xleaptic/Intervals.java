package io.github.xleaptic;

import android.net.Network;

import io.github.xleaptic.protocol.Sample;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.net.ssl.HttpsURLConnection;

final class Intervals {
    static JSONObject wellness(DayLog day, Double sleepingHeartRate) throws JSONException {
        JSONObject values = new JSONObject();
        if (sleepingHeartRate != null) {
            values.put("avgSleepingHR", Math.round(sleepingHeartRate));
        }
        if (day.mean(Sample.HRV) != null) values.put("hrvSDNN", Math.round(day.mean(Sample.HRV)));
        if (day.steps() != null) values.put("steps", day.steps());
        if (day.sleepingSeconds() != null) values.put("sleepSecs", day.sleepingSeconds());
        if (values.length() > 0) values.put("id", day.date.toString());
        return values;
    }

    static void upload(JSONObject values, String apiKey) throws IOException {
        upload(values, apiKey, (Network) null);
    }

    static void upload(JSONObject values, String apiKey, Network network) throws IOException {
        URL url = new URL("https://intervals.icu/api/v1/athlete/0/wellness-bulk");
        upload(values, apiKey, (HttpsURLConnection) (network == null ? url.openConnection() : network.openConnection(url)));
    }

    static final class HttpStatusException extends IOException {
        final int status;
        HttpStatusException(int status) {
            super("Intervals.icu 返回 HTTP " + status);
            this.status = status;
        }
    }

    static void upload(JSONObject values, String apiKey, HttpsURLConnection conn) throws IOException {
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            String basic = Base64.getEncoder().encodeToString(("API_KEY:" + apiKey).getBytes(StandardCharsets.UTF_8));
            conn.setRequestProperty("Authorization", "Basic " + basic);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] body = new JSONArray().put(values).toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream stream = conn.getOutputStream()) { stream.write(body); }
            int status = conn.getResponseCode();
            if (status < 200 || status > 299) throw new HttpStatusException(status);
        } finally {
            conn.disconnect();
        }
    }
}
