package com.mineenglish.fieldbook;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

final class ExcelWordsTest {
    public static void main(String[] args) throws Exception {
        byte[] xlsx = Files.readAllBytes(Path.of(args[0]));
        Map<String, Word> existing = Word.parse(Files.readString(Path.of(args[1])));
        Map<String, Word> additions = ExcelWords.parse(xlsx, existing.values());
        existing.putAll(additions);
        if (additions.size() != 5500 || existing.size() != 14310
                || !existing.get("SITE_0001").english.equals("general arrangement")) {
            throw new AssertionError("V3 row count or legacy ID mismatch");
        }
        Map<String, Word> repeated = ExcelWords.parse(xlsx, existing.values());
        if (!repeated.keySet().equals(additions.keySet())) throw new AssertionError("Repeat import changed IDs");
        for (Word word : additions.values()) {
            if (!word.json().similar(repeated.get(word.id).json())) throw new AssertionError(word.id);
        }
        if (args.length == 3) {
            try (var output = Files.newBufferedWriter(Path.of(args[2]))) {
                for (Word word : additions.values()) {
                    output.write(word.json().toString());
                    output.newLine();
                }
            }
        }
        System.out.println("PASS: 5500 V3 cards, stable repeat import, 14310 total");
    }
}
