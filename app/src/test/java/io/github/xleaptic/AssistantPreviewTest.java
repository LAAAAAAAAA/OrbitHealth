package io.github.xleaptic;

import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class AssistantPreviewTest {
    @Test public void presentsChineseLabelsValuesAndUnitsWithoutProtocolKeys() throws Exception {
        JSONObject snapshot = new JSONObject()
                .put("date", "2026-12-04")
                .put("ring", new JSONObject().put("heart_rate_avg_bpm", 76.48)
                        .put("steps", 5828).put("sleep_seconds", 27000))
                .put("body_composition", new JSONObject().put("weight_kg", 82.9)
                        .put("bmi", 28.69).put("source", "xiaomi_scale_2")
                        .put("measured_at", "2026-12-04T12:00:00Z"));
        List<AssistantPreview.Section> sections = AssistantPreview.from(snapshot);
        assertEquals("戒指数据", sections.get(0).title);
        assertRow(sections.get(0), "平均心率", "76.48 bpm");
        assertRow(sections.get(0), "累计步数", "5,828 步");
        assertRow(sections.get(0), "睡眠时长", "7 小时 30 分");
        assertRow(sections.get(1), "体重", "82.9 kg");
        assertRow(sections.get(1), "BMI", "28.69");
        assertTrue(sections.get(1).subtitle.contains("小米体脂秤 2"));
        String text = sections.toString();
        assertFalse(text.contains("heart_rate_avg_bpm"));
        assertFalse(text.contains("weight_kg"));
    }

    @Test public void emptyGroupsAreExplicitRatherThanBlankJsonObjects() throws Exception {
        List<AssistantPreview.Section> sections = AssistantPreview.from(new JSONObject()
                .put("ring", new JSONObject()).put("body_composition", new JSONObject()));
        assertEquals("暂无记录", sections.get(0).rows.get(0).value);
        assertEquals("暂无记录", sections.get(1).rows.get(0).value);
        assertTrue(sections.get(0).rows.get(0).missing);
        assertTrue(sections.get(1).rows.get(0).missing);
    }


    @Test public void presentsRangeSummaryDailyRecordsAndBodyTimesInChinese() throws Exception {
        JSONObject snapshot = new JSONObject()
                .put("range", new JSONObject().put("start_date", "2026-12-01")
                        .put("end_date", "2026-12-07").put("days", 7))
                .put("summary", new JSONObject().put("days_with_ring_data", 1)
                        .put("total_steps", 5828).put("heart_rate_avg_bpm", 76.48)
                        .put("sleep_avg_seconds_per_recorded_night", 27000)
                        .put("body_measurement_count", 1).put("latest_weight_kg", 82.9)
                        .put("weight_change_kg", -0.6))
                .put("data_quality", new JSONObject().put("days_with_data", 1)
                        .put("days_without_data", 6).put("missing_days", new org.json.JSONArray()
                                .put("2026-12-02").put("2026-12-03")))
                .put("ring_days", new org.json.JSONArray()
                        .put(new JSONObject().put("date", "2026-12-01").put("has_data", true)
                                .put("ring", new JSONObject().put("heart_rate_avg_bpm", 76.48)
                                        .put("steps", 5828).put("sleep_seconds", 27000)))
                        .put(new JSONObject().put("date", "2026-12-02").put("has_data", false)
                                .put("ring", new JSONObject())))
                .put("body_measurements", new org.json.JSONArray().put(new JSONObject()
                        .put("measured_at", "2026-12-05T12:00:00Z").put("weight_kg", 82.9)
                        .put("body_fat_percent", 25.4).put("bmi", 28.69)));
        List<AssistantPreview.Section> sections = AssistantPreview.from(snapshot);
        assertEquals(3, sections.size());
        assertEquals("周期概览", sections.get(0).title);
        assertTrue(sections.get(0).subtitle.contains("2026-12-01"));
        assertRow(sections.get(0), "有戒指数据", "1 / 7 天");
        assertRow(sections.get(0), "累计步数", "5,828 步");
        assertRow(sections.get(0), "平均睡眠", "7 小时 30 分");
        assertRow(sections.get(0), "区间体重变化", "-0.6 kg");
        assertEquals("每日戒指记录", sections.get(1).title);
        assertEquals("12月1日", sections.get(1).rows.get(0).label);
        assertTrue(sections.get(1).rows.get(0).value.contains("心率 76.48 bpm"));
        assertTrue(sections.get(1).rows.get(0).value.contains("步数 5,828 步"));
        assertEquals("暂无记录", sections.get(1).rows.get(1).value);
        assertTrue(sections.get(1).rows.get(1).missing);
        assertEquals("体脂测量记录", sections.get(2).title);
        assertTrue(sections.get(2).rows.get(0).label.contains("12月"));
        assertTrue(sections.get(2).rows.get(0).value.contains("体重 82.9 kg"));
        assertTrue(sections.get(2).rows.get(0).value.contains("体脂率 25.4%"));
        String text = allText(sections);
        assertFalse(text.contains("heart_rate_avg_bpm"));
        assertFalse(text.contains("weight_kg"));
        assertFalse(text.contains("missing_days"));
    }

    private static String allText(List<AssistantPreview.Section> sections) {
        StringBuilder text = new StringBuilder();
        for (AssistantPreview.Section section : sections) {
            text.append(section.title).append(section.subtitle);
            for (AssistantPreview.Row row : section.rows) text.append(row.label).append(row.value);
        }
        return text.toString();
    }

    private static void assertRow(AssistantPreview.Section section, String label, String value) {
        for (AssistantPreview.Row row : section.rows) if (row.label.equals(label)) {
            assertEquals(value, row.value); assertFalse(row.missing); return;
        }
        fail("Missing row: " + label);
    }
}
