package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure local offline health insights engine.
 * Synthesizes honest daily status headlines and Apple Health-style comparison highlights
 * without fabricating missing data or sending anything off-device.
 */
final class InsightsEngine {
    static final class Highlight {
        final String category;
        final String headline;
        final String detail;
        final int metricIndex; // 0..6 Dashboard index, or -1 for body/weight
        final float primaryBar;   // 0..1 visual ratio
        final float secondaryBar; // 0..1 baseline visual ratio

        Highlight(String category, String headline, String detail, int metricIndex,
                  float primaryBar, float secondaryBar) {
            this.category = category;
            this.headline = headline;
            this.detail = detail;
            this.metricIndex = metricIndex;
            this.primaryBar = primaryBar;
            this.secondaryBar = secondaryBar;
        }
    }

    private InsightsEngine() { }

    static String dailyHeadline(DayLog today, List<DayLog> recent7, int closedRings, boolean ringBound) {
        if (!ringBound) return "连接星环戒指，开启全天体征与活动记录";
        if (closedRings == 3) return "三环已全部闭合 · 今日活动目标圆满达成";
        List<String> parts = new ArrayList<>();
        Long sleepSec = today.sleepingSeconds();
        if (sleepSec != null && sleepSec > 0) {
            long mins = sleepSec / 60;
            parts.add("昨晚睡眠 " + (mins / 60) + "h " + (mins % 60) + "m");
        }
        Double sleepHr = today.sleepingHeartRate(today.get(Sample.HEART_RATE));
        Double meanHr = today.mean(Sample.HEART_RATE);
        if (sleepHr != null) {
            parts.add("睡眠心率 " + Math.round(sleepHr) + " bpm");
        } else if (meanHr != null) {
            parts.add("日均心率 " + Math.round(meanHr) + " bpm");
        }
        Double hrv = today.mean(Sample.HRV);
        if (hrv != null && parts.size() < 2) {
            parts.add("HRV " + Math.round(hrv) + " ms");
        }
        if (!parts.isEmpty()) {
            return String.join(" · ", parts);
        }
        if (today.steps() != null && today.steps() > 0) {
            return "今日已走 " + String.format(Locale.CHINA, "%,d", today.steps()) + " 步 · 继续保持节奏";
        }
        return "当日暂无同步数据 · 点右上角胶囊同步今天记录";
    }

    static List<Highlight> highlights(DayLog today, List<DayLog> recent7, int stepGoal,
                                      List<BodyMetrics> recentBody) {
        List<Highlight> out = new ArrayList<>();
        // 1) Sleep comparison vs 7-day average
        Long todaySleep = today.sleepingSeconds();
        if (todaySleep != null && todaySleep > 0) {
            double avg = averagePriorSleepSeconds(today.date, recent7);
            if (avg > 0) {
                long diffMin = Math.round((todaySleep - avg) / 60.0);
                long tm = todaySleep / 60;
                long am = Math.round(avg / 60.0);
                String headline;
                if (Math.abs(diffMin) < 10) {
                    headline = "昨晚睡眠 " + (tm / 60) + "h " + (tm % 60) + "m，与近 7 日均值基本持平";
                } else if (diffMin > 0) {
                    headline = "昨晚睡眠 " + (tm / 60) + "h " + (tm % 60) + "m，比近 7 日均值多 " + diffMin + " 分钟";
                } else {
                    headline = "昨晚睡眠 " + (tm / 60) + "h " + (tm % 60) + "m，比近 7 日均值少 " + (-diffMin) + " 分钟";
                }
                float maxRef = (float) Math.max(todaySleep, avg);
                out.add(new Highlight("睡眠趋势", headline,
                        "近 7 日均值 " + (am / 60) + "h " + (am % 60) + "m", 2,
                        todaySleep / maxRef, (float) (avg / maxRef)));
            }
        }

        // 2) Resting/mean heart rate comparison vs 7-day average
        Double todayHr = today.sleepingHeartRate(today.get(Sample.HEART_RATE));
        boolean isSleepHr = todayHr != null;
        if (todayHr == null) todayHr = today.mean(Sample.HEART_RATE);
        if (todayHr != null) {
            double avgHr = averagePriorMetric(today.date, recent7, Sample.HEART_RATE, isSleepHr);
            if (avgHr > 0) {
                long diff = Math.round(todayHr - avgHr);
                String tag = isSleepHr ? "睡眠心率" : "日均心率";
                String headline;
                if (Math.abs(diff) <= 1) {
                    headline = "今日" + tag + " " + Math.round(todayHr) + " bpm，保持平稳";
                } else if (diff < 0) {
                    headline = "今日" + tag + " " + Math.round(todayHr) + " bpm，低于近 7 日均值 " + (-diff) + " bpm";
                } else {
                    headline = "今日" + tag + " " + Math.round(todayHr) + " bpm，高于近 7 日均值 " + diff + " bpm";
                }
                float maxRef = (float) Math.max(todayHr, avgHr);
                out.add(new Highlight("心脏趋势", headline,
                        "近 7 日均值 " + Math.round(avgHr) + " bpm", 0,
                        (float) (todayHr / maxRef), (float) (avgHr / maxRef)));
            }
        }

        // 3) Step goal streak
        if (recent7 != null && !recent7.isEmpty() && stepGoal > 0) {
            int streak = 0;
            for (int i = recent7.size() - 1; i >= 0; i--) {
                Long st = recent7.get(i).steps();
                if (st != null && st >= stepGoal) streak++;
                else break;
            }
            if (streak >= 2) {
                out.add(new Highlight("活动连胜", "步数目标已连续达成 " + streak + " 天",
                        "每日目标 " + String.format(Locale.CHINA, "%,d", stepGoal) + " 步", 3,
                        1f, Math.min(1f, streak / 7f)));
            }
        }

        // 4) HRV vs 7-day baseline
        Double todayHrv = today.mean(Sample.HRV);
        if (todayHrv != null) {
            double avgHrv = averagePriorMetric(today.date, recent7, Sample.HRV, false);
            if (avgHrv > 0) {
                long diff = Math.round(todayHrv - avgHrv);
                String headline = diff >= 2
                        ? "今日 HRV " + Math.round(todayHrv) + " ms，高于 7 日基线 +" + diff + " ms"
                        : diff <= -2
                        ? "今日 HRV " + Math.round(todayHrv) + " ms，低于 7 日基线 " + diff + " ms"
                        : "今日 HRV " + Math.round(todayHrv) + " ms，处于个人稳态基线";
                float maxRef = (float) Math.max(todayHrv, avgHrv);
                out.add(new Highlight("恢复基线", headline,
                        "7 日基线均值 " + Math.round(avgHrv) + " ms", 1,
                        (float) (todayHrv / maxRef), (float) (avgHrv / maxRef)));
            }
        }

        // 5) Body weight change vs previous weigh-in
        if (recentBody != null && recentBody.size() >= 2) {
            BodyMetrics latest = recentBody.get(0);
            BodyMetrics prev = recentBody.get(1);
            if (latest.weightKg != null && prev.weightKg != null) {
                double diff = latest.weightKg - prev.weightKg;
                String headline;
                if (Math.abs(diff) < 0.05) {
                    headline = "最新体重 " + Dashboard.number(latest.weightKg) + " kg，与上次持平";
                } else if (diff < 0) {
                    headline = "最新体重 " + Dashboard.number(latest.weightKg) + " kg，较上次下降 "
                            + String.format(Locale.ROOT, "%.1f", -diff) + " kg";
                } else {
                    headline = "最新体重 " + Dashboard.number(latest.weightKg) + " kg，较上次上升 "
                            + String.format(Locale.ROOT, "%.1f", diff) + " kg";
                }
                float maxRef = (float) Math.max(latest.weightKg, prev.weightKg);
                out.add(new Highlight("体重变化", headline,
                        "上次记录 " + Dashboard.number(prev.weightKg) + " kg", -1,
                        (float) (latest.weightKg / maxRef), (float) (prev.weightKg / maxRef)));
            }
        }
        return out;
    }

    static Double baselineMean(LocalDate excludeDate, List<DayLog> recent, String field) {
        double v = averagePriorMetric(excludeDate, recent, field, false);
        return v > 0 ? v : null;
    }

    private static double averagePriorSleepSeconds(LocalDate today, List<DayLog> recent) {
        if (recent == null) return 0;
        double sum = 0; int count = 0;
        for (DayLog log : recent) {
            if (log.date.equals(today)) continue;
            Long sec = log.sleepingSeconds();
            if (sec != null && sec > 0) { sum += sec; count++; }
        }
        return count == 0 ? 0 : sum / count;
    }

    private static double averagePriorMetric(LocalDate today, List<DayLog> recent, String field, boolean sleepHr) {
        if (recent == null) return 0;
        double sum = 0; int count = 0;
        for (DayLog log : recent) {
            if (log.date.equals(today)) continue;
            Double val = sleepHr ? log.sleepingHeartRate(log.get(Sample.HEART_RATE)) : log.mean(field);
            if (val != null) { sum += val; count++; }
        }
        return count == 0 ? 0 : sum / count;
    }
}
