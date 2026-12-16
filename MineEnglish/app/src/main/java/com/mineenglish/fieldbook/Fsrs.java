package com.mineenglish.fieldbook;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** FSRS-6 memory model at 90% retention, with a single ten-minute retry step. */
final class Fsrs {
    static final long MINUTE = 60_000L;
    static final long DAY = 24 * 60 * MINUTE;
    static final double TARGET_RECALL = 0.90;
    private static final double[] W = {
        0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666,
        0.796, 1.4835, 0.0614, 0.2629, 1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, 0.1542
    };
    private static final double FACTOR = Math.pow(TARGET_RECALL, -1.0 / W[20]) - 1;

    static final class Memory {
        final double stability, difficulty;
        final long last, due;
        final int rating;
        private ZoneId scheduledZone;
        private long scheduledTime;

        Memory(double stability, double difficulty, long last, long due, int rating) {
            this.stability = stability;
            this.difficulty = difficulty;
            this.last = last;
            this.due = due;
            this.rating = rating;
        }
    }

    static Memory rate(Memory old, int grade, long now) {
        if (grade < 1 || grade > 4) throw new IllegalArgumentException("Rating must be 1–4");
        double stability = W[grade - 1];
        double difficulty = initialDifficulty(grade);
        if (old != null) {
            double elapsed = elapsedDays(old, now);
            double damped = old.difficulty - W[6] * (grade - 3) * (10 - old.difficulty) / 9;
            difficulty = clamp(W[7] * initialDifficulty(4) + (1 - W[7]) * damped, 1, 10);
            stability = stability(old, grade, elapsed);
        }
        stability = clamp(stability, 0.001, 36500);
        long delay = grade == 1 ? 10 * MINUTE : retentionInterval(stability);
        return new Memory(stability, clamp(difficulty, 1, 10), now, now + delay, grade);
    }

    static double recallAt(Memory memory, long time) {
        return recall(memory.stability, elapsedDays(memory, time));
    }

    static long queueTime(Memory memory, ZoneId zone) {
        if (memory.rating == 1) return memory.due;
        if (zone.equals(memory.scheduledZone)) return memory.scheduledTime;
        LocalDate lastDay = localDay(memory.last, zone);
        LocalDate targetDay = localDay(memory.last + retentionInterval(memory.stability), zone);
        if (!targetDay.isAfter(lastDay)) targetDay = lastDay.plusDays(1);
        memory.scheduledTime = targetDay.atStartOfDay(zone).toInstant().toEpochMilli();
        memory.scheduledZone = zone;
        return memory.scheduledTime;
    }

    static int compareReviewPriority(Memory a, Memory b, long time) {
        int retry = Boolean.compare(b.rating == 1, a.rating == 1);
        return retry != 0 ? retry : Double.compare(recallAt(a, time), recallAt(b, time));
    }

    private static LocalDate localDay(long time, ZoneId zone) {
        return Instant.ofEpochMilli(time).atZone(zone).toLocalDate();
    }

    private static double elapsedDays(Memory memory, long time) {
        return Math.max(0L, time - memory.last) / (double) DAY;
    }

    private static double recall(double stability, double days) {
        return Math.pow(1 + FACTOR * days / stability, -W[20]);
    }

    private static double initialDifficulty(int grade) {
        return W[4] - Math.exp(W[5] * (grade - 1)) + 1;
    }

    private static double stability(Memory old, int grade, double days) {
        double s = old.stability;
        if (days < 1) {
            double growth = Math.exp(W[17] * (grade - 3 + W[18])) * Math.pow(s, -W[19]);
            return s * (grade >= 3 ? Math.max(1, growth) : growth);
        }
        double recall = recall(s, days);
        if (grade == 1) {
            double afterLapse = W[11] * Math.pow(old.difficulty, -W[12])
                * (Math.pow(s + 1, W[13]) - 1) * Math.exp(W[14] * (1 - recall));
            return Math.min(afterLapse, s / Math.exp(W[17] * W[18]));
        }
        double hardPenalty = grade == 2 ? W[15] : 1;
        double easyBonus = grade == 4 ? W[16] : 1;
        return s * (1 + Math.exp(W[8]) * (11 - old.difficulty) * Math.pow(s, -W[9])
            * (Math.exp(W[10] * (1 - recall)) - 1) * hardPenalty * easyBonus);
    }

    private static long retentionInterval(double stability) {
        // At 90% recall, the FSRS-6 curve crosses the target at t = stability.
        return Math.round(stability * DAY);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
