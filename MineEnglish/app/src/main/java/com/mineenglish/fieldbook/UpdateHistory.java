package com.mineenglish.fieldbook;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

final class UpdateHistory {
    static final String VERSION_FORMAT = "[0-9][0-9A-Za-z.-]{0,39}";

    static final class Entry {
        final int code;
        final String version;
        final LocalDate date;
        final LocalTime time;
        final List<String> changes;

        Entry(int code, String version, LocalDate date, LocalTime time, List<String> changes) {
            this.code = code;
            this.version = version;
            this.date = date;
            this.time = time;
            this.changes = changes;
        }
    }

    static List<Entry> parse(JSONArray history) throws JSONException {
        List<Entry> result = new ArrayList<>();
        long previousCode = (long) Integer.MAX_VALUE + 1;
        for (int i = 0; i < history.length(); i++) {
            JSONObject item = history.getJSONObject(i);
            long code = item.getLong("versionCode");
            String name = item.getString("versionName");
            JSONArray changes = item.getJSONArray("changes");
            if (code < 1 || code >= previousCode || item.getDouble("versionCode") != code
                    || !name.matches(VERSION_FORMAT) || changes.length() < 1 || changes.length() > 15) {
                throw new JSONException("版本历史记录无效");
            }
            LocalDate date;
            LocalTime time = null;
            try {
                String value = item.getString("date");
                if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new JSONException("发布日期格式无效");
                date = LocalDate.parse(value);
                if (item.has("time")) {
                    String clock = item.getString("time");
                    if (!clock.matches("[0-9]{2}:[0-9]{2}")) throw new JSONException("发布时间格式无效");
                    time = LocalTime.parse(clock);
                }
            } catch (DateTimeParseException error) {
                throw new JSONException("发布日期无效");
            }
            List<String> notes = new ArrayList<>();
            for (int j = 0; j < changes.length(); j++) {
                String note = changes.getString(j).trim();
                if (note.isEmpty() || note.length() > 300) throw new JSONException("版本说明无效");
                notes.add(note);
            }
            result.add(new Entry((int) code, name, date, time, notes));
            previousCode = code;
        }
        return result;
    }
}
