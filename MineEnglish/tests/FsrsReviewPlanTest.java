package com.mineenglish.fieldbook;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

final class FsrsReviewPlanTest {
    public static void main(String[] args) {
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        long last = at("2026-12-03T07:00:00Z");
        Fsrs.Memory old = new Fsrs.Memory(2, 5, last, last + 7 * Fsrs.DAY, 3);
        long crossing = last + 2 * Fsrs.DAY;
        near(1, Fsrs.recallAt(old, last), "fresh recall");
        near(.90, Fsrs.recallAt(old, crossing), "90% target");
        check(Fsrs.recallAt(old, last + Fsrs.DAY) > Fsrs.recallAt(old, crossing), "monotone curve");
        check(Fsrs.recallAt(old, crossing + Fsrs.DAY) < .90, "late recall threshold");
        long queue = Fsrs.queueTime(old, shanghai);
        check(queue == LocalDate.of(2026, 12, 5).atStartOfDay(shanghai).toInstant().toEpochMilli(),
            "recompute legacy rounded due date and queue on local review day");
        Fsrs.Memory harder = new Fsrs.Memory(1, 5, last, last + Fsrs.DAY, 2);
        check(Fsrs.compareReviewPriority(harder, old, queue) < 0, "weaker recall first");
        Fsrs.Memory lapse = Fsrs.rate(old, 1, crossing);
        check(Fsrs.queueTime(lapse, shanghai) == crossing + Fsrs.MINUTE * 10, "ten-minute retry");
        check(Fsrs.compareReviewPriority(lapse, old, crossing + 10 * Fsrs.MINUTE) < 0, "due retry first");
        Fsrs.Memory retryKnown = Fsrs.rate(lapse, 3, crossing + 10 * Fsrs.MINUTE);
        check(Fsrs.queueTime(retryKnown, shanghai) > crossing + Fsrs.MINUTE * 10, "no same-day normal repeats");
        check(Fsrs.rate(null, 3, last).due == last + Math.round(2.3065 * Fsrs.DAY), "fractional curve interval");
        ZoneId dst = ZoneId.of("America/New_York");
        long beforeDst = at("2026-03-07T22:00:00Z");
        Fsrs.Memory throughDst = new Fsrs.Memory(2, 5, beforeDst, beforeDst + 2 * Fsrs.DAY, 3);
        check(Fsrs.queueTime(throughDst, dst) == LocalDate.of(2026, 3, 9).atStartOfDay(dst).toInstant().toEpochMilli(),
            "local midnight through daylight-saving change");
        System.out.println("PASS: forgetting curve, daily queue, legacy records, priority, retry and DST");
    }

    private static long at(String value) { return Instant.parse(value).toEpochMilli(); }
    private static void near(double value, double actual, String name) {
        check(Math.abs(value - actual) < 0.000001, name);
    }
    private static void check(boolean pass, String name) {
        if (!pass) throw new AssertionError(name);
    }
}
