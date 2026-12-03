package com.mineenglish.fieldbook;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

final class UpdateHistoryTest {
    public static void main(String[] args) throws Exception {
        String bundled = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        JSONArray saved = new JSONArray(bundled);
        List<UpdateHistory.Entry> entries = UpdateHistory.parse(saved);
        boolean hasFirstHistoryRelease = entries.stream().anyMatch(entry -> entry.code == 5
            && entry.date.equals(LocalDate.of(2026, 12, 3)) && entry.changes.size() == 3);
        if (entries.size() < 5 || entries.get(entries.size() - 1).code != 1 || !hasFirstHistoryRelease) {
            throw new AssertionError("The displayed history is incomplete");
        }

        JSONArray duplicate = new JSONArray(bundled);
        duplicate.put(new JSONObject(saved.getJSONObject(4).toString()));
        expectInvalid(duplicate);
        JSONArray badDate = new JSONArray(bundled);
        badDate.getJSONObject(0).put("date", "2026-02-30");
        expectInvalid(badDate);
        JSONArray badTime = new JSONArray(bundled);
        badTime.getJSONObject(0).put("time", "25:00");
        expectInvalid(badTime);
        if (entries.stream().noneMatch(entry -> entry.code == 4 && LocalTime.of(1, 18).equals(entry.time))) {
            throw new AssertionError("The historical release time was not parsed");
        }
        JSONArray emptyNotes = new JSONArray(bundled);
        emptyNotes.getJSONObject(0).put("changes", new JSONArray().put(" "));
        expectInvalid(emptyNotes);
        System.out.println("PASS: chronological history, release dates, and invalid-data rejection.");
    }

    private static void expectInvalid(JSONArray entries) throws Exception {
        try {
            UpdateHistory.parse(entries);
            throw new AssertionError("Invalid history was accepted");
        } catch (JSONException expected) {
            // Invalid history byte arrays must never replace the known release history.
        }
    }
}
