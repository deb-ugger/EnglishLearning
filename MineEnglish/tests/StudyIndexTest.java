package com.mineenglish.fieldbook;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.*;

final class StudyIndexTest {
    static final long NOW = 1797408000000L;
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    static String reference(Map<String, Word> words, Map<String, Fsrs.Memory> memory) {
        List<Word> due = new ArrayList<>(), fresh = new ArrayList<>();
        long next = Long.MAX_VALUE;
        for (Word word : words.values()) {
            Fsrs.Memory record = memory.get(word.id);
            if (record == null) fresh.add(word);
            else {
                long time = Fsrs.queueTime(record, ZONE);
                if (time <= NOW) due.add(word);
                else next = Math.min(next, time);
            }
        }
        due.sort(((Comparator<Word>) (a, b) -> Fsrs.compareReviewPriority(memory.get(a.id), memory.get(b.id), NOW))
            .thenComparing(word -> word.id));
        fresh.sort(Comparator.comparingInt(word -> word.priority));
        return summary(due.isEmpty() ? null : due.get(0), fresh.isEmpty() ? null : fresh.get(0), due.size(), next);
    }

    static String summary(Word first, Word fresh, int count, long next) {
        return (first == null ? "-" : first.id) + "/" + (fresh == null ? "-" : fresh.id) + "/" + count + "/" + next;
    }

    static String indexed(StudyIndex index) {
        StudyIndex.Plan plan = index.plan(NOW, ZONE);
        return summary(plan.first, index.nextNew(), plan.due, plan.nextDue);
    }

    public static void main(String[] args) throws Exception {
        Map<String, Word> words = Word.parse(Files.readString(Path.of(args[0])));
        for (int learned : new int[]{0, 3000, words.size()}) {
            Map<String, Fsrs.Memory> memory = new HashMap<>();
            Random random = new Random(42);
            for (Word word : words.values()) {
                if (memory.size() == learned) break;
                memory.put(word.id, Fsrs.rate(null, random.nextInt(4) + 1, NOW - random.nextInt(12) * Fsrs.DAY));
            }
            StudyIndex index = new StudyIndex(words, memory);
            long full = 0, fast = 0;
            for (int i = 0; i < 60; i++) {
                long start = System.nanoTime();
                String expected = reference(words, memory);
                long middle = System.nanoTime();
                String actual = indexed(index);
                long end = System.nanoTime();
                if (!expected.equals(actual)) throw new AssertionError(expected + " vs " + actual);
                if (i >= 10) {
                    full += middle - start;
                    fast += end - middle;
                }
                Word next = index.nextNew();
                if (next != null) memory.put(next.id, Fsrs.rate(null, 3, NOW));
                Word card = index.all.get(i);
                Set<String> choices = new HashSet<>();
                choices.add(card.english);
                index.addChoices(card, 1, choices);
                if (choices.size() != 4) throw new AssertionError("Missing distractors");
            }
            System.out.printf("Starting with %d learned, 50 plans: %.2f ms sorted, %.2f ms indexed%n",
                learned, full / 1e6, fast / 1e6);
        }
    }
}
