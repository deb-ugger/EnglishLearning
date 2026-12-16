package com.mineenglish.fieldbook;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

final class StudyStore extends SQLiteOpenHelper {
    private static final String[] REVIEW_COLUMNS = {"id", "stability", "difficulty", "last", "due", "rating"};
    private static final String[] MARK_COLUMNS = {"id", "starred", "wrong"};
    private static final String[] EVENT_COLUMNS = {"id", "at", "day", "grade", "introduced"};
    private static final String[] PREF_COLUMNS = {"name", "value"};

    StudyStore(Context context) {
        super(context, "mine_english.db", null, 1);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE memory(id TEXT PRIMARY KEY, stability REAL NOT NULL, difficulty REAL NOT NULL,"
            + " last INTEGER NOT NULL, due INTEGER NOT NULL, rating INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE marks(id TEXT PRIMARY KEY, starred INTEGER NOT NULL, wrong INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE events(id TEXT NOT NULL, at INTEGER NOT NULL, day TEXT NOT NULL,"
            + " grade INTEGER NOT NULL, introduced INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX events_day_idx ON events(day)");
        db.execSQL("CREATE TABLE custom_words(id TEXT PRIMARY KEY, body TEXT NOT NULL)");
        db.execSQL("CREATE TABLE prefs(name TEXT PRIMARY KEY, value TEXT NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("No migration from " + oldVersion + " to " + newVersion);
    }

    Map<String, Word> words(Map<String, Word> builtin) throws JSONException {
        Map<String, Word> result = new LinkedHashMap<>(builtin);
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT body FROM custom_words ORDER BY rowid", null)) {
            while (rows.moveToNext()) {
                Word word = new Word(new JSONObject(rows.getString(0)));
                result.put(word.id, word);
            }
        }
        return result;
    }

    void importWords(Map<String, Word> words) throws JSONException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            writeWords(db, words);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void writeWords(SQLiteDatabase db, Map<String, Word> words) throws JSONException {
        for (Word word : words.values()) {
            ContentValues row = new ContentValues();
            row.put("id", word.id);
            row.put("body", word.json().toString());
            db.replaceOrThrow("custom_words", null, row);
        }
    }

    Map<String, Fsrs.Memory> memory() {
        Map<String, Fsrs.Memory> result = new HashMap<>();
        try (Cursor rows = getReadableDatabase().query("memory", REVIEW_COLUMNS, null, null, null, null, null)) {
            while (rows.moveToNext()) {
                result.put(rows.getString(0), new Fsrs.Memory(rows.getDouble(1), rows.getDouble(2),
                    rows.getLong(3), rows.getLong(4), rows.getInt(5)));
            }
        }
        return result;
    }

    static final class Marks {
        final Set<String> starred = new HashSet<>();
        final Set<String> wrong = new HashSet<>();
    }

    Marks marks() {
        Marks result = new Marks();
        try (Cursor rows = getReadableDatabase().query("marks", MARK_COLUMNS, null, null, null, null, null)) {
            while (rows.moveToNext()) {
                if (rows.getInt(1) == 1) result.starred.add(rows.getString(0));
                if (rows.getInt(2) == 1) result.wrong.add(rows.getString(0));
            }
        }
        return result;
    }

    void star(String id, boolean value) {
        setFlag(getWritableDatabase(), id, "starred", value);
    }

    void quizAnswer(String id, boolean correct) {
        setFlag(getWritableDatabase(), id, "wrong", !correct);
    }

    private static void setFlag(SQLiteDatabase db, String id, String column, boolean value) {
        db.execSQL("INSERT OR IGNORE INTO marks(id, starred, wrong) VALUES (?, 0, 0)", new Object[] {id});
        db.execSQL("UPDATE marks SET " + column + " = ? WHERE id = ?", new Object[] {value ? 1 : 0, id});
    }

    Fsrs.Memory review(String id, Fsrs.Memory old, int grade, long now) {
        Fsrs.Memory updated = Fsrs.rate(old, grade, now);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues row = new ContentValues();
            row.put("id", id);
            row.put("stability", updated.stability);
            row.put("difficulty", updated.difficulty);
            row.put("last", updated.last);
            row.put("due", updated.due);
            row.put("rating", grade);
            db.replaceOrThrow("memory", null, row);
            row = new ContentValues();
            row.put("id", id);
            row.put("at", now);
            row.put("day", localDay(now).toString());
            row.put("grade", grade);
            row.put("introduced", old == null ? 1 : 0);
            db.insertOrThrow("events", null, row);
            if (grade != 2) setFlag(db, id, "wrong", grade == 1);
            db.setTransactionSuccessful();
            return updated;
        } finally {
            db.endTransaction();
        }
    }

    static LocalDate localDay(long now) {
        return Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    static final class Counts {
        final int reviews, introduced, recalled;
        Counts(int reviews, int introduced, int recalled) {
            this.reviews = reviews;
            this.introduced = introduced;
            this.recalled = recalled;
        }
    }

    Map<String, Counts> days(LocalDate first, LocalDate last) {
        Map<String, Counts> days = new HashMap<>();
        try (Cursor rows = getReadableDatabase().rawQuery(
            "SELECT day,COUNT(*),SUM(introduced),SUM(CASE WHEN grade >= 3 THEN 1 ELSE 0 END) FROM events"
                + " WHERE day BETWEEN ? AND ? GROUP BY day", new String[] {first.toString(), last.toString()})) {
            while (rows.moveToNext()) days.put(rows.getString(0), new Counts(rows.getInt(1), rows.getInt(2), rows.getInt(3)));
        }
        return days;
    }

    Counts today() {
        LocalDate date = LocalDate.now();
        return days(date, date).getOrDefault(date.toString(), new Counts(0, 0, 0));
    }

    String preference(String name, String fallback) {
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT value FROM prefs WHERE name=?", new String[] {name})) {
            return rows.moveToFirst() ? rows.getString(0) : fallback;
        }
    }

    void setPreference(String name, String value) {
        getWritableDatabase().execSQL("INSERT OR REPLACE INTO prefs(name, value) VALUES (?, ?)", new String[] {name, value});
    }

    JSONObject backup() throws JSONException {
        SQLiteDatabase db = getReadableDatabase();
        db.beginTransactionNonExclusive();
        try {
            JSONArray custom = new JSONArray();
            for (Word word : words(Collections.emptyMap()).values()) custom.put(word.json());
            JSONObject result = new JSONObject().put("format", "mine-english-backup").put("version", 1)
                .put("words", custom).put("memory", dump(db, "memory", REVIEW_COLUMNS))
                .put("marks", dump(db, "marks", MARK_COLUMNS)).put("events", dump(db, "events", EVENT_COLUMNS))
                .put("settings", dump(db, "prefs", PREF_COLUMNS));
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }

    private static JSONArray dump(SQLiteDatabase db, String table, String[] columns) throws JSONException {
        JSONArray result = new JSONArray();
        try (Cursor rows = db.query(table, columns, null, null, null, null, "rowid")) {
            while (rows.moveToNext()) {
                JSONArray row = new JSONArray();
                for (int i = 0; i < columns.length; i++) {
                    switch (rows.getType(i)) {
                        case Cursor.FIELD_TYPE_INTEGER: row.put(rows.getLong(i)); break;
                        case Cursor.FIELD_TYPE_FLOAT: row.put(rows.getDouble(i)); break;
                        default: row.put(rows.getString(i));
                    }
                }
                result.put(row);
            }
        }
        return result;
    }

    void restore(JSONObject backup) throws JSONException {
        if (!"mine-english-backup".equals(backup.optString("format")) || backup.optInt("version") != 1) {
            throw new JSONException("不支持的备份格式");
        }
        Map<String, Word> imported = Word.parseJson(backup.getJSONArray("words"));
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String table : new String[] {"custom_words", "memory", "marks", "events", "prefs"}) {
                db.delete(table, null, null);
            }
            writeWords(db, imported);
            restoreRows(db, "memory", REVIEW_COLUMNS, backup.getJSONArray("memory"));
            restoreRows(db, "marks", MARK_COLUMNS, backup.getJSONArray("marks"));
            restoreRows(db, "events", EVENT_COLUMNS, backup.getJSONArray("events"));
            restoreRows(db, "prefs", PREF_COLUMNS, backup.getJSONArray("settings"));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void restoreRows(SQLiteDatabase db, String table, String[] columns, JSONArray data)
        throws JSONException {
        for (int i = 0; i < data.length(); i++) {
            JSONArray row = data.getJSONArray(i);
            if (row.length() != columns.length) throw new JSONException("备份字段数无效");
            ContentValues values = new ContentValues();
            String id = row.getString(0);
            if (!id.matches("[A-Za-z0-9_.:-]{1,80}")) throw new JSONException("备份 ID 无效");
            values.put(columns[0], id);
            switch (table) {
                case "memory":
                    double stability = row.getDouble(1), difficulty = row.getDouble(2);
                    long last = row.getLong(3), due = row.getLong(4);
                    if (!(stability >= 0.001 && stability <= 36500 && difficulty >= 1 && difficulty <= 10
                            && last > 0 && due > last && due - last <= 36500 * Fsrs.DAY)) {
                        throw new JSONException("复习状态无效");
                    }
                    values.put("stability", stability);
                    values.put("difficulty", difficulty);
                    values.put("last", last);
                    values.put("due", due);
                    values.put("rating", number(row, 5, 1, 4));
                    break;
                case "marks":
                    values.put("starred", number(row, 1, 0, 1));
                    values.put("wrong", number(row, 2, 0, 1));
                    break;
                case "events":
                    long at = row.getLong(1);
                    String day = row.getString(2);
                    if (at <= 0 || !day.matches("\\d{4}-\\d{2}-\\d{2}")) throw new JSONException("复习日期无效");
                    LocalDate.parse(day);
                    values.put("at", at);
                    values.put("day", day);
                    values.put("grade", number(row, 3, 1, 4));
                    values.put("introduced", number(row, 4, 0, 1));
                    break;
                case "prefs":
                    String value = row.getString(1);
                    boolean validGoal = "goal".equals(id) && value.matches("10|20|30|40|60");
                    boolean validAccent = "accent".equals(id) && value.matches("US|GB");
                    if (!validGoal && !validAccent) throw new JSONException("备份设置无效");
                    values.put("value", value);
                    break;
                default: throw new JSONException("备份表无效");
            }
            db.insertOrThrow(table, null, values);
        }
    }

    private static int number(JSONArray row, int index, int min, int max) throws JSONException {
        int value = row.getInt(index);
        if (value < min || value > max || row.getDouble(index) != value) throw new JSONException("备份数值无效");
        return value;
    }
}
