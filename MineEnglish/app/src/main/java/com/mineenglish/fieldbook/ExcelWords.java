package com.mineenglish.fieldbook;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.SAXParserFactory;

/** Reads inline and shared Excel strings without loading a workbook DOM. */
final class ExcelWords extends DefaultHandler {
    private final List<String> strings = new ArrayList<>();
    private final Map<Integer, String> cells = new HashMap<>();
    private final Map<Integer, String> headers = new HashMap<>();
    private final Map<String, Word> byId = new HashMap<>();
    private final Map<String, Word> byName = new HashMap<>();
    private final Map<String, Word> imported = new LinkedHashMap<>();
    private final Set<String> sourceIds = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final StringBuilder value = new StringBuilder();
    private String sheet, type, heading;
    private int column, row;
    private boolean reading, shared;

    private ExcelWords(Collection<Word> existing) {
        for (Word word : existing) {
            byId.put(word.id, word);
            byName.put(word.english.toLowerCase(Locale.ROOT), word);
            if (!word.sourceId.isEmpty()) byId.put(word.sourceId, word);
        }
    }

    static Map<String, Word> parse(byte[] file, Collection<Word> existing) throws Exception {
        ExcelWords handler = new ExcelWords(existing);
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setContentHandler(handler);
        reader.setEntityResolver((publicId, systemId) -> { throw new SAXException("不支持外部实体"); });
        // Shared strings may be stored after the worksheets in the ZIP.
        for (boolean shared : new boolean[]{true, false}) {
            int remaining = 64 * 1024 * 1024;
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
                ZipEntry entry;
                byte[] buffer = new byte[16384];
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    boolean selected = shared ? name.equals("xl/sharedStrings.xml")
                        : name.matches("xl/worksheets/sheet[0-9]+[.]xml");
                    ByteArrayOutputStream xml = new ByteArrayOutputStream();
                    int count;
                    while ((count = zip.read(buffer)) != -1) {
                        remaining -= count;
                        if (remaining < 0) throw new IOException("工作簿解压后超过 64 MB");
                        if (selected) xml.write(buffer, 0, count);
                    }
                    if (!selected) continue;
                    byte[] bytes = xml.toByteArray();
                    String check = new String(bytes, StandardCharsets.UTF_8);
                    if (check.indexOf(0) >= 0 || check.contains("<!DOCTYPE")) throw new IOException("工作簿 XML 格式不受支持");
                    handler.shared = shared;
                    handler.sheet = name.substring(name.lastIndexOf('/') + 1);
                    handler.heading = null;
                    handler.row = 0;
                    handler.headers.clear();
                    InputSource input = new InputSource(new ByteArrayInputStream(bytes));
                    input.setEncoding("UTF-8");
                    reader.parse(input);
                }
            }
        }
        if (handler.imported.isEmpty()) throw new IOException("未找到包含单词或英文搭配、中文释义和词条 ID 的数据表");
        return handler.imported;
    }

    @Override public void startElement(String uri, String tag, String qName, Attributes a) {
        switch (tag) {
            case "row":
                cells.clear();
                column = 0;
                row = a.getValue("r") == null ? row + 1 : Integer.parseInt(a.getValue("r"));
                break;
            case "c":
                type = a.getValue("t");
                String ref = a.getValue("r");
                if (ref != null) {
                    column = 0;
                    for (int i = 0; i < ref.length() && Character.isLetter(ref.charAt(i)); i++) {
                        column = column * 26 + ref.charAt(i) - 'A' + 1;
                    }
                    column--;
                }
                value.setLength(0);
                break;
            case "si": value.setLength(0); break;
            case "v": case "t": reading = true; break;
        }
    }

    @Override public void characters(char[] data, int start, int length) throws SAXException {
        if (reading) value.append(data, start, length);
        if (value.length() > 32768) throw new SAXException("单元格过长");
    }

    @Override public void endElement(String uri, String tag, String qName) throws SAXException {
        try {
            switch (tag) {
                case "v": case "t": reading = false; break;
                case "si": strings.add(value.toString()); break;
                case "c":
                    String text = value.toString().trim();
                    if ("s".equals(type) && !text.isEmpty()) text = strings.get(Integer.parseInt(text)).trim();
                    if (!text.isEmpty()) cells.put(column, text);
                    column++;
                    break;
                case "row": if (!shared && !cells.isEmpty()) acceptRow(); break;
            }
        } catch (Exception error) {
            throw new SAXException(sheet + " 第 " + row + " 行：" + error.getMessage(), error);
        }
    }

    private void acceptRow() throws Exception {
        if (heading == null) {
            Map<Integer, String> labels = new HashMap<>();
            for (Map.Entry<Integer, String> cell : cells.entrySet()) {
                labels.put(cell.getKey(), cell.getValue().replaceAll("\\s+", ""));
            }
            if (labels.containsValue("单词")) heading = "单词";
            else if (labels.containsValue("英文搭配")) heading = "英文搭配";
            else return;
            if (!labels.containsValue("中文释义") || !labels.containsValue("词条ID")) {
                throw new IOException("缺少中文释义或词条 ID 列");
            }
            headers.putAll(labels);
            return;
        }
        Map<String, String> fields = new HashMap<>();
        for (Map.Entry<Integer, String> label : headers.entrySet()) {
            fields.put(label.getValue(), cells.getOrDefault(label.getKey(), ""));
        }
        String sourceId = fields.get("词条ID");
        String word = fields.get(heading);
        String key = word.toLowerCase(Locale.ROOT);
        if (!sourceId.matches("[A-Za-z0-9_.:-]{1,80}") || word.isEmpty() || fields.get("中文释义").isEmpty()) {
            throw new IOException("请填写有效的词条 ID、英文和中文释义");
        }
        if (!sourceIds.add(sourceId) || !names.add(key)) throw new IOException("重复词条 " + word);
        Word previous = byId.get(sourceId);
        Word match = byName.get(key);
        if (previous == null) previous = match;
        if (match != null && previous != match) throw new IOException("词条 ID 与其他词条冲突");
        String id = previous == null ? sourceId : previous.id;
        JSONObject data = previous == null ? new JSONObject() : previous.json();
        data.put("id", id).put("source_id", sourceId).put("word", word).put("meaning", fields.get("中文释义"));
        String level = fields.getOrDefault("等级", "").toUpperCase(Locale.ROOT);
        if (!level.isEmpty() && !level.matches("L[1-4]")) throw new IOException("等级应为 L1 至 L4");
        String topic = fields.getOrDefault("学习专题", "");
        String category = fields.getOrDefault("分类", "");
        if (heading.equals("英文搭配")) category = "专业搭配";
        if (!category.isEmpty()) data.put("category", category);
        if (!topic.isEmpty()) data.put("subcategory", level.isEmpty() ? topic : level + " · " + topic);
        if (!level.isEmpty()) {
            int rank = level.charAt(1) - '0';
            data.put("priority", Math.min(rank, 3)).put("difficulty", Math.min(rank, 3));
        }
        if (!fields.getOrDefault("音标", "").isEmpty()) data.put("phonetic", fields.get("音标"));
        if (!fields.getOrDefault("词性", "").isEmpty()) data.put("part_of_speech", fields.get("词性"));
        String phrases = fields.getOrDefault("常用搭配及释义", "");
        if (!phrases.isEmpty()) data.put("collocations", new JSONArray(Arrays.asList(phrases.split("[\\r\\n｜|]+"))));
        if (imported.put(id, new Word(data)) != null) throw new IOException("多个词条指向同一 ID");
        if (imported.size() > 24000) throw new IOException("词库超过 24000 条");
    }
}
