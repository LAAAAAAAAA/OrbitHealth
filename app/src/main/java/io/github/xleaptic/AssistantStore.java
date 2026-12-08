package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class AssistantStore {
    private final Context context;
    private final SharedPreferences prefs;
    private final List<AssistantProfile> profiles = new ArrayList<>();

    AssistantStore(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences("assistant", Context.MODE_PRIVATE);
        load(); migrateLegacy();
    }

    private void load() {
        try {
            JSONArray values = new JSONArray(prefs.getString("profiles", "[]"));
            for (int i = 0; i < values.length(); i++) {
                JSONObject object = values.optJSONObject(i);
                AssistantProfile profile = object == null ? null : AssistantProfile.from(object);
                if (profile != null) profiles.add(profile);
            }
        } catch (Exception ignored) { profiles.clear(); }
        String selected = prefs.getString("selected", "");
        if (find(selected) == null) prefs.edit().putString("selected", profiles.isEmpty() ? "" : profiles.get(0).id).apply();
    }

    private void migrateLegacy() {
        if (!profiles.isEmpty() || !prefs.contains("endpoint") || !prefs.contains("model")) return;
        AssistantProfile legacy = new AssistantProfile("legacy", "默认模型",
                prefs.getString("endpoint", AssistantPanel.DEFAULT_ENDPOINT),
                prefs.getString("model", AssistantPanel.DEFAULT_MODEL));
        try {
            if (SecretVault.exists(context)) {
                String key = SecretVault.read(context);
                if (key != null && !key.isEmpty()) SecretVault.save(context, legacy.id, key);
                SecretVault.clear(context);
            }
            profiles.add(legacy); persist(); select(legacy.id);
            prefs.edit().remove("endpoint").remove("model").apply();
        } catch (Exception ignored) { }
    }

    List<AssistantProfile> list() { return new ArrayList<>(profiles); }
    AssistantProfile find(String id) {
        if (id == null) return null;
        for (AssistantProfile profile : profiles) if (profile.id.equals(id)) return profile;
        return null;
    }
    AssistantProfile selected() {
        AssistantProfile result = find(prefs.getString("selected", ""));
        if (result == null && !profiles.isEmpty()) { result = profiles.get(0); select(result.id); }
        return result;
    }
    void select(String id) { if (find(id) != null) prefs.edit().putString("selected", id).apply(); }

    AssistantProfile save(String id, String name, String endpoint, String model) {
        if (id == null || id.isEmpty()) id = UUID.randomUUID().toString();
        AssistantProfile updated = new AssistantProfile(id, name.trim(), endpoint.trim(), model.trim());
        for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).id.equals(id)) {
            profiles.set(i, updated); persist(); return updated;
        }
        profiles.add(updated); persist(); if (profiles.size() == 1) select(id); return updated;
    }

    void delete(String id) {
        for (int i = 0; i < profiles.size(); i++) if (profiles.get(i).id.equals(id)) {
            profiles.remove(i); SecretVault.clear(context, id); persist();
            if (profiles.isEmpty()) prefs.edit().putString("selected", "").apply();
            else if (find(prefs.getString("selected", "")) == null) select(profiles.get(0).id);
            return;
        }
    }

    int rangeDays() {
        int value = prefs.getInt("analysis_range_days", 1);
        return value == 7 || value == 30 ? value : 1;
    }
    void saveRangeDays(int days) {
        if (days != 1 && days != 7 && days != 30) throw new IllegalArgumentException("无效分析范围");
        prefs.edit().putInt("analysis_range_days", days).apply();
    }
    String question(LocalDate date) { return prefs.getString("question." + date, ""); }
    void saveQuestion(LocalDate date, String question) {
        prefs.edit().putString("question." + date, question).apply();
    }
    String report(String profileId, LocalDate date, int days) { return prefs.getString(reportKey(profileId, date, days), ""); }
    String reportModel(String profileId, LocalDate date, int days) { return prefs.getString(reportKey(profileId, date, days) + ".model", ""); }
    long reportTime(String profileId, LocalDate date, int days) { return prefs.getLong(reportKey(profileId, date, days) + ".time", 0); }
    String reportQuestion(String profileId, LocalDate date, int days) {
        return prefs.getString(reportKey(profileId, date, days) + ".question", "");
    }
    void saveReport(String profileId, LocalDate date, int days, String model, String report, String question) {
        prefs.edit().putString(reportKey(profileId, date, days), report)
                .putString(reportKey(profileId, date, days) + ".model", model)
                .putString(reportKey(profileId, date, days) + ".question", question == null ? "" : question.trim())
                .putLong(reportKey(profileId, date, days) + ".time", System.currentTimeMillis()).apply();
    }

    static final class SavedReport {
        final String profileId, model, report, question;
        final LocalDate date;
        final int days;
        final long time;
        SavedReport(String profileId, LocalDate date, int days, String model, String report, String question, long time) {
            this.profileId = profileId; this.date = date; this.days = days;
            this.model = model; this.report = report; this.question = question; this.time = time;
        }
    }

    List<SavedReport> recentReports(int limit) {
        List<SavedReport> out = new ArrayList<>();
        java.util.Map<String, ?> all = prefs.getAll();
        for (java.util.Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("report.") || key.endsWith(".model") || key.endsWith(".time")
                    || key.endsWith(".question") || !(entry.getValue() instanceof String)) continue;
            String body = (String) entry.getValue();
            if (body.isEmpty()) continue;
            String rest = key.substring("report.".length());
            int dot1 = rest.indexOf('.');
            if (dot1 < 0) continue;
            try {
                LocalDate date = LocalDate.parse(rest.substring(0, dot1));
                String tail = rest.substring(dot1 + 1);
                int days = 1;
                String profileId = tail;
                if (tail.startsWith("7.") || tail.startsWith("30.")) {
                    int dot2 = tail.indexOf('.');
                    days = Integer.parseInt(tail.substring(0, dot2));
                    profileId = tail.substring(dot2 + 1);
                }
                long time = prefs.getLong(key + ".time", 0);
                String model = prefs.getString(key + ".model", "");
                String question = prefs.getString(key + ".question", "");
                out.add(new SavedReport(profileId, date, days, model, body, question, time));
            } catch (Exception ignored) { }
        }
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out.size() > limit ? out.subList(0, limit) : out;
    }

    private static String reportKey(String id, LocalDate date, int days) {
        return "report." + date + (days == 1 ? "" : "." + days) + "." + id;
    }

    private void persist() {
        JSONArray values = new JSONArray();
        try { for (AssistantProfile profile : profiles) values.put(profile.json()); }
        catch (Exception ignored) { }
        prefs.edit().putString("profiles", values.toString()).apply();
    }
}
