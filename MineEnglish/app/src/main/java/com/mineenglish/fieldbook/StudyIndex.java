package com.mineenglish.fieldbook;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

final class StudyIndex {
    final List<Word> all;
    final Map<String, List<Word>> topics = new LinkedHashMap<>();
    private final List<Word> fresh = new ArrayList<>();
    private final Map<String, Word> words;
    private final Map<String, Fsrs.Memory> memory;
    private int cursor;

    StudyIndex(Map<String, Word> words, Map<String, Fsrs.Memory> memory) {
        this.words = words;
        this.memory = memory;
        all = new ArrayList<>(words.values());
        for (Word word : all) {
            topics.computeIfAbsent(word.topic, ignored -> new ArrayList<>()).add(word);
            if (!memory.containsKey(word.id)) fresh.add(word);
        }
        fresh.sort(Comparator.comparingInt(word -> word.priority));
    }

    Word nextNew() {
        while (cursor < fresh.size() && memory.containsKey(fresh.get(cursor).id)) cursor++;
        return cursor < fresh.size() ? fresh.get(cursor) : null;
    }

    static final class Plan {
        Word first;
        int due;
        long nextDue = Long.MAX_VALUE;
    }

    Plan plan(long now, ZoneId zone) {
        Plan plan = new Plan();
        Fsrs.Memory best = null;
        for (Map.Entry<String, Fsrs.Memory> entry : memory.entrySet()) {
            Word word = words.get(entry.getKey());
            if (word == null) continue;
            Fsrs.Memory record = entry.getValue();
            long time = Fsrs.queueTime(record, zone);
            if (time > now) {
                plan.nextDue = Math.min(plan.nextDue, time);
                continue;
            }
            plan.due++;
            int order = best == null ? -1 : Fsrs.compareReviewPriority(record, best, now);
            if (order < 0 || (order == 0 && word.id.compareTo(plan.first.id) < 0)) {
                plan.first = word;
                best = record;
            }
        }
        return plan;
    }

    // Partial shuffle without replacement. The private pools may stay shuffled between questions.
    void addChoices(Word word, int mode, Set<String> choices) {
        sample(topics.get(word.topic), mode, choices);
        if (choices.size() < 4) sample(all, mode, choices);
    }

    private static void sample(List<Word> pool, int mode, Set<String> choices) {
        for (int i = 0; i < pool.size() && choices.size() < 4; i++) {
            int j = ThreadLocalRandom.current().nextInt(i, pool.size());
            Word chosen = pool.get(j);
            pool.set(j, pool.get(i));
            pool.set(i, chosen);
            choices.add(mode == 0 ? chosen.meaning : chosen.english);
        }
    }
}
