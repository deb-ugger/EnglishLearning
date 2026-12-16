package com.mineenglish.fieldbook;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Word {
    private static final int MAX_ENTRIES = 24_000;
    static final String[] FIELDS = {
        "id", "word", "phonetic", "part_of_speech", "meaning", "category", "subcategory",
        "difficulty", "priority", "example", "example_cn", "collocations", "notes", "source_id"
    };

    final String id, english, ipa, pos, meaning, category, topic, example, exampleCn, notes;
    final int difficulty, priority;
    final String sourceId;
    final String searchEnglish, searchId;
    final List<String> collocations = new ArrayList<>();

    Word(JSONObject json) throws JSONException {
        id = required(json, "id", 80);
        sourceId = json.optString("source_id", "").trim();
        if (!sourceId.matches("[A-Za-z0-9_.:-]{0,80}")) throw new JSONException("来源 ID 无效");
        if (!id.matches("[A-Za-z0-9_.:-]+")) throw new JSONException("词条 ID 无效");
        english = required(json, "word", 240);
        searchEnglish = english.toLowerCase(java.util.Locale.ROOT);
        searchId = id.toLowerCase(java.util.Locale.ROOT);
        meaning = required(json, "meaning", 500);
        ipa = json.optString("phonetic", "").trim();
        pos = json.optString("part_of_speech", "").trim();
        category = withDefault(json, "category", "自定义词库");
        topic = withDefault(json, "subcategory", category);
        difficulty = score(json, "difficulty");
        priority = score(json, "priority");
        example = json.optString("example", "").trim();
        exampleCn = json.optString("example_cn", "").trim();
        notes = json.optString("notes", "").trim();
        if (json.optJSONArray("collocations") != null) {
            JSONArray phrases = json.getJSONArray("collocations");
            if (phrases.length() > 30) throw new JSONException("搭配过多");
            for (int i = 0; i < phrases.length(); i++) addPhrase(phrases.getString(i));
        } else {
            for (String phrase : json.optString("collocations", "").split("｜")) addPhrase(phrase);
        }
        for (String value : new String[] {ipa, pos, category, topic, example, exampleCn, notes}) {
            if (value.length() > 2000) throw new JSONException("词条字段过长");
        }
    }

    private void addPhrase(String phrase) throws JSONException {
        String trimmed = phrase.trim();
        if (trimmed.length() > 240 || collocations.size() >= 30) throw new JSONException("搭配内容过长");
        if (!trimmed.isEmpty()) collocations.add(trimmed);
    }

    private static String required(JSONObject data, String key, int max) throws JSONException {
        Object value = data.opt(key);
        String text = value instanceof String ? ((String) value).trim() : "";
        if (text.isEmpty() || text.length() > max) throw new JSONException("词条缺少有效的 " + key);
        return text;
    }

    private static String withDefault(JSONObject data, String key, String fallback) {
        String content = data.optString(key, "").trim();
        return content.isEmpty() ? fallback : content;
    }

    private static int score(JSONObject data, String key) throws JSONException {
        if (!data.has(key) || data.optString(key).trim().isEmpty()) return 2;
        int score = data.optInt(key, -1);
        if (score < 1 || score > 3 || data.optDouble(key) != score) {
            throw new JSONException(key + " 必须为 1 至 3 的整数");
        }
        return score;
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("id", id).put("word", english).put("phonetic", ipa)
            .put("part_of_speech", pos).put("meaning", meaning).put("category", category)
            .put("subcategory", topic).put("difficulty", difficulty).put("priority", priority)
            .put("example", example).put("example_cn", exampleCn)
            .put("collocations", new JSONArray(collocations)).put("notes", notes).put("source_id", sourceId);
    }

    static Map<String, Word> parse(String text) throws JSONException {
        String source = (text.startsWith("\uFEFF") ? text.substring(1) : text).trim();
        if (source.startsWith("[")) return parseJson(new JSONArray(source));
        if (source.startsWith("{")) return parseJson(new JSONObject(source).getJSONArray("entries"));
        return parseCsv(source);
    }

    static Map<String, Word> parseJson(JSONArray data) throws JSONException {
        if (data.length() > MAX_ENTRIES) throw new JSONException("单个文件最多包含 " + MAX_ENTRIES + " 条词条");
        Map<String, Word> words = new LinkedHashMap<>();
        for (int i = 0; i < data.length(); i++) accept(words, new Word(data.getJSONObject(i)));
        return words;
    }

    private static void accept(Map<String, Word> words, Word word) throws JSONException {
        if (words.put(word.id, word) != null) throw new JSONException("重复 ID： " + word.id);
    }

    static String csv(Iterable<Word> words) throws JSONException {
        StringBuilder csv = new StringBuilder("\uFEFF").append(String.join(",", FIELDS)).append("\r\n");
        for (Word word : words) {
            JSONObject row = word.json();
            for (int i = 0; i < FIELDS.length; i++) {
                if (i > 0) csv.append(',');
                String value = FIELDS[i].equals("collocations")
                    ? String.join("｜", word.collocations) : String.valueOf(row.get(FIELDS[i]));
                csv.append('"').append(value.replace("\"", "\"\"")).append('"');
            }
            csv.append("\r\n");
        }
        return csv.toString();
    }

    private static Map<String, Word> parseCsv(String source) throws JSONException {
        Map<String, Word> words = new LinkedHashMap<>();
        List<List<String>> rows = csvRows(source);
        List<String> header = rows.get(0);
        header.replaceAll(String::trim);
        if (new java.util.HashSet<>(header).size() != header.size()) throw new JSONException("CSV 列名重复");
        if (!header.contains("id") || !header.contains("word") || !header.contains("meaning")) {
            throw new JSONException("CSV 需要 id、word、meaning 三列");
        }
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.size() == 1 && row.get(0).trim().isEmpty()) continue;
            if (row.size() != header.size()) throw new JSONException("CSV 第 " + (i + 1) + " 行列数不匹配");
            JSONObject item = new JSONObject();
            for (int j = 0; j < header.size(); j++) item.put(header.get(j), row.get(j));
            accept(words, new Word(item));
        }
        return words;
    }

    private static List<List<String>> csvRows(String text) throws JSONException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false, closed = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') {
                    value.append(c);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    value.append(c);
                    i++;
                } else {
                    quoted = false;
                    closed = true;
                }
            } else if (c == ',' || c == '\r' || c == '\n') {
                row.add(value.toString());
                value.setLength(0);
                closed = false;
                if (c != ',') {
                    rows.add(row);
                    if (rows.size() > MAX_ENTRIES + 1) throw new JSONException("CSV 词条过多");
                    row = new ArrayList<>();
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                }
            } else if (c == '"' && value.length() == 0 && !closed) {
                quoted = true;
            } else if (closed || c == '"') {
                throw new JSONException("CSV 引号格式无效");
            } else {
                value.append(c);
            }
        }
        if (quoted) throw new JSONException("CSV 引号未闭合");
        row.add(value.toString());
        rows.add(row);
        if (rows.size() > MAX_ENTRIES + 1) throw new JSONException("CSV 词条过多");
        return rows;
    }
}
