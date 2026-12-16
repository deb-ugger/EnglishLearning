package com.mineenglish.fieldbook;

import static com.mineenglish.fieldbook.StudyUi.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String[] TABS = {"学习", "词库", "场景", "统计"};
    private static final String[] GRADES = {"忘记", "模糊", "认识", "熟练"};
    private static final String[] MODES = {"英译中", "中译英", "英文拼写"};
    private static final int IMPORT = 11, EXPORT_JSON = 12, EXPORT_CSV = 13, BACKUP = 14, RESTORE = 15;
    private static final int ENABLE_UPDATE_INSTALL = 16, PERMISSION_UPDATE_NOTICE = 17;
    private static final int MAX_FILE_BYTES = 24 * 1024 * 1024;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final Runnable refreshDue = () -> {
        if (tabIsStudy()) render();
    };

    private StudyUi ui;
    private StudyStore store;
    private TextToSpeech speech;
    private boolean speechReady;
    private Map<String, Word> builtin, words;
    private Map<String, Fsrs.Memory> memory;
    private StudyStore.Marks marks;
    private LinearLayout content;
    private int tab, filter, statPeriod = 1;
    private String topic = "", query = "";
    private String activeId;
    private boolean revealed;
    private Quiz quiz;
    private AppUpdates updates;
    private TextView updateBadge, updateStatus, updateNotes, updateInstall, updateNotice;
    private AlertDialog updateDialog;
    private final SharedPreferences.OnSharedPreferenceChangeListener updateListener = (state, key) -> refreshUpdateUi();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new StudyUi(this);
        store = new StudyStore(this);
        try (InputStream asset = getAssets().open("MineEnglish.json")) {
            builtin = Word.parse(read(asset));
            if (builtin.isEmpty()) throw new IOException("内置词库为空");
            reload();
        } catch (Exception error) {
            new AlertDialog.Builder(this).setTitle("词库无法打开").setMessage(message(error))
                .setPositiveButton("关闭", (dialog, which) -> finish()).setCancelable(false).show();
            return;
        }
        if (state != null) {
            tab = state.getInt("tab");
            filter = state.getInt("filter");
            statPeriod = state.getInt("statPeriod", 1);
            topic = state.getString("topic", "");
            query = state.getString("query", "");
            activeId = state.getString("card");
            revealed = state.getBoolean("revealed");
        }
        speech = new TextToSpeech(this, status -> speechReady = status == TextToSpeech.SUCCESS);
        updates = AppUpdates.get(this);
        updates.state.registerOnSharedPreferenceChangeListener(updateListener);
        updates.schedule();
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (tabIsStudy()) render();
        if (updates != null) {
            updates.checkOnOpen();
            refreshUpdateUi();
            handleUpdateIntent();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (updates != null) handleUpdateIntent();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refreshDue);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (updates != null) updates.state.unregisterOnSharedPreferenceChangeListener(updateListener);
        if (speech != null) speech.shutdown();
        files.submit(() -> { if (store != null) store.close(); });
        files.shutdown();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("tab", tab);
        state.putInt("filter", filter);
        state.putInt("statPeriod", statPeriod);
        state.putString("topic", topic);
        state.putString("query", query);
        state.putString("card", activeId);
        state.putBoolean("revealed", revealed);
        super.onSaveInstanceState(state);
    }

    @Override public void onBackPressed() {
        if (quiz != null) {
            closeQuiz();
        } else if (tab == 1 && (filter != 0 || !topic.isEmpty() || !query.isEmpty())) {
            filter = 0;
            topic = "";
            query = "";
            render();
        } else if (tab != 0) {
            tab = 0;
            render();
        } else {
            super.onBackPressed();
        }
    }

    private boolean tabIsStudy() { return words != null && tab == 0 && quiz == null; }

    private void reload() throws Exception {
        words = store.words(builtin);
        memory = store.memory();
        marks = store.marks();
    }

    private void render() {
        handler.removeCallbacks(refreshDue);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(PAPER);
        LinearLayout root = ui.column();
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, ui.dp(560));
        frame.addView(root, new FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL));
        setContentView(frame);

        LinearLayout masthead = ui.row();
        ui.pad(masthead, 22, 4, 14, 4);
        String appName = getApplicationInfo().loadLabel(getPackageManager()).toString();
        TextView brand = ui.strong(appName, 17, PINE);
        masthead.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        updateBadge = ui.button("有更新", false, this::showUpdates);
        masthead.addView(updateBadge, new LinearLayout.LayoutParams(-2, -2));
        refreshUpdateUi();
        FrameLayout menu = new FrameLayout(this);
        menu.setContentDescription("学习设置与数据");
        menu.setBackgroundResource(android.R.drawable.list_selector_background);
        menu.setOnClickListener(v -> settings());
        menu.setFocusable(true);
        menu.addView(ui.icon(4, PINE, false), new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER));
        masthead.addView(menu, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(46)));
        ui.add(root, masthead, 0);
        ui.rule(root, LINE, 0);

        if (quiz == null && tab == 1) {
            vocabulary(root);
        } else {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            scroll.setVerticalScrollBarEnabled(false);
            root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            content = ui.column();
            ui.pad(content, 22, 23, 22, 22);
            scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
            if (quiz != null) practice();
            else if (tab == 0) study();
            else if (tab == 2) scenes();
            else statistics();
        }

        if (quiz != null) return;
        ui.rule(root, LINE, 0);
        LinearLayout navigation = ui.row();
        navigation.setBackgroundColor(WHITE);
        ui.pad(navigation, 10, 5, 10, 5);
        for (int i = 0; i < TABS.length; i++) {
            final int target = i;
            boolean selected = i == tab;
            LinearLayout tile = ui.column();
            tile.setGravity(Gravity.CENTER);
            tile.setSelected(selected);
            tile.setContentDescription(TABS[i]);
            tile.setMinimumHeight(ui.dp(53));
            tile.setFocusable(true);
            tile.setBackground(selected ? ui.box(PALE, 13) : null);
            tile.addView(ui.icon(i, selected ? PINE : MUTED, selected), new LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)));
            TextView label = ui.strong(TABS[i], 12, selected ? PINE : MUTED);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
            labelParams.topMargin = ui.dp(4);
            tile.addView(label, labelParams);
            tile.setOnClickListener(v -> { hideKeyboard(v); tab = target; render(); });
            ui.share(navigation, tile, i == 0 ? 0 : 3);
        }
        ui.add(root, navigation, 0);
    }

    private void pageTitle(LinearLayout parent, String title, String context) {
        if (!context.isEmpty()) ui.add(parent, ui.strong(context, 12, COPPER), 0);
        TextView heading = ui.strong(title, 33, PINE);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        ui.add(parent, heading, context.isEmpty() ? 0 : 9);
    }

    private void study() {
        long now = System.currentTimeMillis();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate date = StudyStore.localDay(now);
        String dateText = date.format(DateTimeFormatter.ofPattern("M月d日  EEEE", Locale.SIMPLIFIED_CHINESE));
        pageTitle(content, "今日学习", dateText);
        int goal = Integer.parseInt(store.preference("goal", "20"));
        StudyStore.Counts today = store.today();
        List<Word> due = new ArrayList<>();
        List<Word> fresh = new ArrayList<>();
        long nextDue = Long.MAX_VALUE;
        for (Word word : words.values()) {
            Fsrs.Memory record = memory.get(word.id);
            if (record == null) {
                fresh.add(word);
            } else {
                long queuedAt = Fsrs.queueTime(record, zone);
                if (queuedAt <= now) due.add(word);
                else nextDue = Math.min(nextDue, queuedAt);
            }
        }
        due.sort(((Comparator<Word>) (a, b) -> Fsrs.compareReviewPriority(memory.get(a.id), memory.get(b.id), now))
            .thenComparing(word -> word.id));
        fresh.sort(Comparator.comparingInt(word -> word.priority));
        boolean canLearn = today.introduced < goal && !fresh.isEmpty();
        LinearLayout metrics = ui.row();
        ui.share(metrics, metric("今日待复习", String.valueOf(due.size())), 0);
        ui.share(metrics, metric("今日新词", today.introduced + " / " + goal), 16);
        ui.add(content, metrics, 20);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(ui.box(LINE, 3));
        View fill = new View(this);
        fill.setBackground(ui.box(COPPER, 3));
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        track.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int length = Math.round(track.getWidth() * Math.min(1f, today.introduced / (float) goal));
            if (fill.getLayoutParams().width != length) {
                fill.getLayoutParams().width = length;
                fill.requestLayout();
            }
        });
        LinearLayout.LayoutParams trackSize = new LinearLayout.LayoutParams(-1, ui.dp(3));
        trackSize.topMargin = ui.dp(13);
        content.addView(track, trackSize);
        ui.add(content, ui.text("按遗忘曲线安排复习，预计最易忘的词优先。", 12, MUTED), 9);

        Word next = !due.isEmpty() ? due.get(0) : (canLearn ? fresh.get(0) : null);
        Word active = words.get(activeId);
        boolean validActive = active != null && (due.contains(active) || (due.isEmpty() && canLearn && fresh.contains(active)));
        Word card = validActive ? active : next;
        if (!validActive) {
            activeId = card == null ? null : card.id;
            revealed = false;
        }
        if (card == null) {
            String summary = today.introduced >= goal ? "今日新词目标已完成"
                : (fresh.isEmpty() ? "词库的新词已学完" : "当前没有到期词");
            String detail = nextDue == Long.MAX_VALUE ? "可以从词库或场景开始练习。"
                : "下次到期  " + Instant.ofEpochMilli(nextDue).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.SIMPLIFIED_CHINESE));
            empty(content, summary, detail, 26);
            long nextDay = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            handler.postDelayed(refreshDue, Math.min(nextDue, nextDay) - now + 300);
        } else {
            showCard(card, now);
        }
        ui.add(content, ui.button("选择题与拼写练习", false, () -> choosePractice(focusedPool())), 13);
    }

    private LinearLayout metric(String label, String value) {
        LinearLayout item = ui.column();
        ui.add(item, ui.text(label, 12, MUTED), 0);
        ui.add(item, ui.display(value, 28, PINE), 6);
        return item;
    }

    private void showCard(Word card, long now) {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackground(ui.box(PINE, 19));
        panel.setClipToOutline(true);
        View surface = ui.contours();
        surface.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(surface, new FrameLayout.LayoutParams(ui.dp(178), ui.dp(188), Gravity.TOP | Gravity.RIGHT));
        LinearLayout body = ui.column();
        ui.pad(body, 21, 19, 21, 21);
        panel.addView(body, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout caption = ui.row();
        TextView topicLabel = ui.strong(card.topic, 13, SAND);
        caption.addView(topicLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Fsrs.Memory current = memory.get(card.id);
        String reviewStatus = current == null ? "新词" : current.rating == 1 ? "短时重练"
            : "预计记得 " + Math.round(100 * Fsrs.recallAt(current, now)) + "%";
        TextView status = ui.text(reviewStatus, 12, PALE);
        caption.addView(status);
        ui.add(body, caption, 0);
        ui.add(body, ui.display(card.english, card.english.length() > 26 ? 32 : 46, WHITE), 34);
        if (!card.ipa.isEmpty()) ui.add(body, ui.text(card.ipa, 15, PALE), 10);
        if (!revealed) {
            ui.add(body, ui.text("先回忆中文含义，再翻开词卡。", 13, PALE), 26);
        } else {
            ui.rule(body, 0x555f7467, 19);
            ui.add(body, ui.strong(card.meaning, 21, WHITE), 15);
            if (!card.example.isEmpty()) ui.add(body, ui.text(card.example, 16, WHITE), 13);
            if (!card.exampleCn.isEmpty()) ui.add(body, ui.text(card.exampleCn, 14, PALE), 7);
        }
        ui.add(content, panel, 22);

        LinearLayout controls = ui.row();
        boolean starred = marks.starred.contains(card.id);
        ui.share(controls, ui.button("朗读单词", false, () -> speak(card.english)), 0);
        if (revealed && !card.example.isEmpty()) {
            ui.share(controls, ui.button("朗读例句", false, () -> speak(card.example)), 8);
        }
        TextView favorite = ui.button(starred ? "已收藏" : "收藏", false, () -> {
            store.star(card.id, !starred);
            marks = store.marks();
            render();
        });
        ui.share(controls, favorite, 8);
        ui.add(content, controls, 11);
        if (!revealed) {
            ui.add(content, ui.button("显示释义与例句", true, () -> { revealed = true; render(); }), 12);
        } else {
            if (!card.notes.isEmpty() || !card.collocations.isEmpty()) {
                ui.add(content, ui.button("查看搭配与用法", false, () -> showWord(card, null)), 9);
            }
            ui.add(content, ui.strong("这次记得怎么样？", 14, PINE), 17);
            for (int start = 1; start <= 4; start += 2) {
                LinearLayout choices = ui.row();
                for (int grade = start; grade < start + 2; grade++) {
                    final int rating = grade;
                    long reviewAt = Fsrs.queueTime(Fsrs.rate(current, grade, now), ZoneId.systemDefault());
                    long days = java.time.temporal.ChronoUnit.DAYS.between(StudyStore.localDay(now), StudyStore.localDay(reviewAt));
                    String time = grade == 1 ? (reviewAt - now) / Fsrs.MINUTE + " 分钟"
                        : (days == 1 ? "明天" : days + " 天后");
                    ui.share(choices, ui.button(GRADES[grade - 1] + "  ·  " + time, grade == 3, () -> {
                        if (!revealed || !card.id.equals(activeId)) return;
                        store.review(card.id, memory.get(card.id), rating, System.currentTimeMillis());
                        memory = store.memory();
                        marks = store.marks();
                        activeId = null;
                        revealed = false;
                        render();
                    }), grade == start ? 0 : 8);
                }
                ui.add(content, choices, 7);
            }
        }
    }

    private void empty(LinearLayout parent, String heading, String note, int margin) {
        LinearLayout view = ui.column();
        view.setBackground(ui.outline(WHITE, 16, LINE));
        ui.pad(view, 18, 22, 18, 22);
        ui.add(view, ui.strong(heading, 19, PINE), 0);
        ui.add(view, ui.text(note, 14, MUTED), 9);
        ui.add(parent, view, margin);
    }

    private void vocabulary(LinearLayout root) {
        LinearLayout head = ui.column();
        ui.pad(head, 22, 23, 22, 8);
        pageTitle(head, "词库", words.size() + " 条词汇与短句");
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextColor(PINE);
        search.setHintTextColor(MUTED);
        search.setTextSize(15);
        search.setHint("搜索英文、释义或词条 ID");
        search.setText(query);
        search.setBackground(ui.outline(WHITE, 12, LINE));
        ui.pad(search, 13, 12, 13, 12);
        ui.add(head, search, 18);
        LinearLayout filters = ui.row();
        String[] labels = {"全部", "收藏", "错词本"};
        for (int i = 0; i < labels.length; i++) {
            final int target = i;
            ui.share(filters, ui.button(labels[i], i == filter, () -> {
                hideKeyboard(search);
                filter = target;
                render();
            }), i == 0 ? 0 : 6);
        }
        ui.add(head, filters, 8);
        LinearLayout range = ui.row();
        ui.share(range, ui.button(topic.isEmpty() ? "全部场景 ▾" : topic + " ▾", false, () -> {
            hideKeyboard(search);
            List<String> topics = new ArrayList<>();
            topics.add("全部场景");
            for (Word word : words.values()) if (!topics.contains(word.topic)) topics.add(word.topic);
            int selected = topic.isEmpty() ? 0 : topics.indexOf(topic);
            new AlertDialog.Builder(this).setTitle("筛选场景")
                .setSingleChoiceItems(topics.toArray(new String[0]), selected, (d, choice) -> {
                    topic = choice == 0 ? "" : topics.get(choice);
                    d.dismiss();
                    render();
                })
                .setNegativeButton("取消", null).show();
        }), 0);
        TextView practice = ui.button("练习筛选结果", false, () -> {
            hideKeyboard(search);
            choosePractice(focusedPool());
        });
        range.addView(practice);
        ((LinearLayout.LayoutParams) practice.getLayoutParams()).leftMargin = ui.dp(6);
        ui.add(head, range, 7);
        ui.add(root, head, 0);

        FrameLayout results = new FrameLayout(this);
        ui.pad(results, 22, 0, 22, 0);
        root.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
        ListView list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(LINE));
        list.setDividerHeight(ui.dp(1));
        list.setVerticalScrollBarEnabled(false);
        results.addView(list, new FrameLayout.LayoutParams(-1, -1));
        TextView blank = ui.text("", 15, MUTED);
        blank.setGravity(Gravity.CENTER);
        results.addView(blank, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(blank);
        WordList adapter = new WordList();
        list.setAdapter(adapter);
        Runnable refresh = () -> {
            adapter.entries = focusedPool();
            blank.setText(!query.trim().isEmpty() ? "没有找到匹配词条"
                : (filter == 1 ? "还没有收藏词条" : (filter == 2 ? "当前没有错词" : "这个场景暂无词条")));
            adapter.notifyDataSetChanged();
        };
        refresh.run();
        list.setOnItemClickListener((parent, view, at, id) -> {
            hideKeyboard(search);
            showWord(adapter.entries.get(at), refresh);
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                refresh.run();
            }
            public void afterTextChanged(Editable s) {}
        });
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    private List<Word> focusedPool() {
        List<Word> pool = new ArrayList<>();
        if (tab != 1) return new ArrayList<>(words.values());
        String needle = query.toLowerCase(Locale.ROOT).trim();
        for (Word word : words.values()) {
            boolean inGroup = (filter != 1 || marks.starred.contains(word.id))
                && (filter != 2 || marks.wrong.contains(word.id));
            boolean matches = needle.isEmpty() || word.english.toLowerCase(Locale.ROOT).contains(needle)
                || word.meaning.contains(needle) || word.id.toLowerCase(Locale.ROOT).contains(needle)
                || word.ipa.contains(needle) || word.topic.contains(needle);
            if (inGroup && matches && (topic.isEmpty() || topic.equals(word.topic))) pool.add(word);
        }
        return pool;
    }

    private final class WordList extends BaseAdapter {
        List<Word> entries = Collections.emptyList();
        @Override public int getCount() { return entries.size(); }
        @Override public Word getItem(int at) { return entries.get(at); }
        @Override public long getItemId(int at) { return at; }
        @Override public View getView(int at, View previous, ViewGroup parent) {
            Word word = getItem(at);
            LinearLayout row = ui.row();
            ui.pad(row, 2, 13, 4, 13);
            LinearLayout description = ui.column();
            ui.add(description, ui.display(word.english, 21, PINE), 0);
            ui.add(description, ui.text(word.meaning, 14, MUTED), 4);
            row.addView(description, new LinearLayout.LayoutParams(0, -2, 1));
            if (marks.starred.contains(word.id)) row.addView(ui.text("★", 18, COPPER));
            return row;
        }
    }

    private void showWord(Word word, Runnable onChange) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout detail = ui.column();
        ui.pad(detail, 22, 20, 22, 18);
        scroll.addView(detail);
        ui.add(detail, ui.text(word.topic, 13, COPPER), 0);
        ui.add(detail, ui.display(word.english, 32, PINE), 9);
        if (!word.ipa.isEmpty() || !word.pos.isEmpty()) ui.add(detail, ui.text((word.ipa + "  " + word.pos).trim(), 14, MUTED), 7);
        ui.add(detail, ui.strong(word.meaning, 19, PINE), 12);
        if (!word.example.isEmpty()) {
            ui.rule(detail, LINE, 16);
            ui.add(detail, ui.text(word.example, 16, PINE), 13);
            if (!word.exampleCn.isEmpty()) ui.add(detail, ui.text(word.exampleCn, 14, MUTED), 7);
        }
        if (!word.collocations.isEmpty()) {
            ui.add(detail, ui.strong("常用搭配", 13, COPPER), 15);
            ui.add(detail, ui.text(String.join("\n", word.collocations), 14, PINE), 6);
        }
        if (!word.notes.isEmpty()) ui.add(detail, ui.text(word.notes, 14, MUTED), 13);
        LinearLayout actions = ui.row();
        ui.share(actions, ui.button("朗读单词", false, () -> speak(word.english)), 0);
        if (!word.example.isEmpty()) ui.share(actions, ui.button("朗读例句", false, () -> speak(word.example)), 8);
        ui.add(detail, actions, 15);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(scroll)
            .setNegativeButton("关闭", null)
            .setNeutralButton(marks.starred.contains(word.id) ? "取消收藏" : "收藏", null)
            .create();
        dialog.setOnShowListener(x -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            boolean starred = !marks.starred.contains(word.id);
            store.star(word.id, starred);
            marks = store.marks();
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(starred ? "取消收藏" : "收藏");
            if (onChange != null) onChange.run();
        }));
        if (onChange == null) dialog.setOnDismissListener(x -> { if (tabIsStudy()) render(); });
        dialog.show();
    }

    private void scenes() {
        Map<String, Map<String, List<Word>>> deck = new LinkedHashMap<>();
        for (Word word : words.values()) {
            deck.computeIfAbsent(word.category, unused -> new LinkedHashMap<>())
                .computeIfAbsent(word.topic, unused -> new ArrayList<>()).add(word);
        }
        pageTitle(content, "场景", "");
        for (Map.Entry<String, Map<String, List<Word>>> category : deck.entrySet()) {
            ui.add(content, ui.strong(category.getKey(), 16, COPPER), 22);
            LinearLayout group = ui.column();
            group.setBackground(ui.outline(WHITE, 14, LINE));
            ui.pad(group, 13, 2, 13, 2);
            int index = 0;
            for (Map.Entry<String, List<Word>> scenario : category.getValue().entrySet()) {
                if (index++ > 0) ui.rule(group, LINE, 0);
                LinearLayout line = ui.row();
                ui.pad(line, 3, 12, 2, 12);
                line.setMinimumHeight(ui.dp(53));
                line.setFocusable(true);
                line.setBackgroundResource(android.R.drawable.list_selector_background);
                line.addView(ui.strong(scenario.getKey(), 15, PINE), new LinearLayout.LayoutParams(0, -2, 1));
                line.addView(ui.text(scenario.getValue().size() + " 词  ›", 13, MUTED));
                line.setOnClickListener(v -> {
                    String[] actions = {"查看词条", MODES[0], MODES[1], MODES[2]};
                    new AlertDialog.Builder(this).setTitle(scenario.getKey()).setItems(actions, (d, choice) -> {
                        if (choice == 0) {
                            tab = 1;
                            filter = 0;
                            query = "";
                            topic = scenario.getKey();
                            render();
                        } else {
                            startQuiz(scenario.getValue(), choice - 1);
                        }
                    }).setNegativeButton("取消", null).show();
                });
                ui.add(group, line, 0);
            }
            ui.add(content, group, 9);
        }
    }

    private void choosePractice(List<Word> pool) {
        if (pool.isEmpty()) { toast("当前没有可练习的词条"); return; }
        new AlertDialog.Builder(this).setTitle("练习方式").setItems(MODES, (dialog, mode) -> startQuiz(pool, mode))
            .setNegativeButton("取消", null).show();
    }

    private void startQuiz(List<Word> pool, int mode) {
        quiz = new Quiz(pool, mode);
        render();
    }

    private void closeQuiz() {
        hideKeyboard(getCurrentFocus());
        quiz = null;
        render();
    }

    private final class Quiz {
        final int mode;
        final List<Word> pool, questions;
        int index, correct;
        String submitted, answer;
        List<String> options;

        Quiz(List<Word> pool, int mode) {
            this.pool = pool;
            this.mode = mode;
            List<Word> shuffled = new ArrayList<>(pool);
            Collections.shuffle(shuffled);
            questions = new ArrayList<>(shuffled.subList(0, Math.min(10, shuffled.size())));
        }

        void makeOptions(Word word) {
            answer = mode == 0 ? word.meaning : word.english;
            if (mode == 2) {
                options = Collections.emptyList();
                return;
            }
            Set<String> choices = new LinkedHashSet<>();
            choices.add(answer);
            List<Word> distractors = new ArrayList<>(words.values());
            Collections.shuffle(distractors);
            distractors.sort(Comparator.comparingInt(candidate -> word.topic.equals(candidate.topic) ? 0 : 1));
            for (Word item : distractors) {
                choices.add(mode == 0 ? item.meaning : item.english);
                if (choices.size() >= 4) break;
            }
            options = new ArrayList<>(choices);
            Collections.shuffle(options);
        }
    }

    private void practice() {
        Quiz session = quiz;
        if (session.index >= session.questions.size()) {
            pageTitle(content, "练习完成", MODES[session.mode]);
            empty(content, session.correct + " / " + session.questions.size() + " 答对",
                session.correct < session.questions.size() ? "答错的词条已记入错词本。" : "本组完成。", 19);
            ui.add(content, ui.button("再练一组", true, () -> startQuiz(session.pool, session.mode)), 14);
            ui.add(content, ui.button("返回", false, this::closeQuiz), 8);
            return;
        }
        Word word = session.questions.get(session.index);
        if (session.options == null) session.makeOptions(word);
        pageTitle(content, MODES[session.mode], (session.index + 1) + " / " + session.questions.size());
        LinearLayout prompt = ui.column();
        prompt.setBackground(ui.box(PINE, 16));
        ui.pad(prompt, 19, 19, 19, 19);
        ui.add(prompt, ui.strong(word.topic, 13, SAND), 0);
        ui.add(prompt, session.mode == 0 ? ui.display(word.english, 35, WHITE) : ui.strong(word.meaning, 26, WHITE), 14);
        ui.add(content, prompt, 20);
        if (session.submitted != null) {
            boolean correct = isCorrect(session, session.submitted);
            String feedback = correct ? "回答正确" : "你的答案  " + session.submitted;
            empty(content, feedback, word.english + "  ·  " + word.meaning, 16);
            if (!word.example.isEmpty()) {
                ui.add(content, ui.text(word.example, 16, PINE), 14);
                if (!word.exampleCn.isEmpty()) ui.add(content, ui.text(word.exampleCn, 14, MUTED), 6);
            }
            LinearLayout actions = ui.row();
            ui.share(actions, ui.button("朗读单词", false, () -> speak(word.english)), 0);
            ui.share(actions, ui.button(session.index + 1 == session.questions.size() ? "查看结果" : "下一题", true, () -> {
                session.index++;
                session.submitted = null;
                session.options = null;
                render();
            }), 8);
            ui.add(content, actions, 17);
        } else if (session.mode == 2) {
            EditText entry = new EditText(this);
            entry.setTextColor(PINE);
            entry.setHintTextColor(MUTED);
            entry.setHint("输入英文单词或短语");
            entry.setSingleLine(true);
            entry.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            entry.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            ui.pad(entry, 13, 12, 13, 12);
            entry.setBackground(ui.outline(WHITE, 10, LINE));
            ui.add(content, entry, 16);
            Runnable submit = () -> {
                String answer = entry.getText().toString().trim();
                if (answer.isEmpty()) { entry.setError("请输入答案"); return; }
                hideKeyboard(entry);
                submitQuiz(session, word, answer);
            };
            entry.setOnEditorActionListener((v, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
                submit.run();
                return true;
            });
            ui.add(content, ui.button("提交", true, submit), 10);
        } else {
            for (String option : session.options) {
                ui.add(content, ui.button(option, false, () -> submitQuiz(session, word, option)), 10);
            }
        }
        ui.add(content, ui.button("结束练习", false, this::closeQuiz), 14);
    }

    private void submitQuiz(Quiz session, Word word, String answer) {
        if (session.submitted != null) return;
        boolean correct = isCorrect(session, answer);
        store.quizAnswer(word.id, correct);
        marks = store.marks();
        session.submitted = answer;
        if (correct) session.correct++;
        render();
    }

    private static boolean isCorrect(Quiz session, String answer) {
        return session.mode != 2 ? session.answer.equals(answer) : normalized(session.answer).equals(normalized(answer));
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private void statistics() {
        pageTitle(content, "统计", "");
        String[] periods = {"今天", "最近 7 天", "最近 30 天"};
        LinearLayout choices = ui.row();
        for (int i = 0; i < periods.length; i++) {
            final int selected = i;
            ui.share(choices, ui.button(periods[i], i == statPeriod, () -> {
                statPeriod = selected;
                render();
            }), i == 0 ? 0 : 7);
        }
        ui.add(content, choices, 17);
        LocalDate today = LocalDate.now();
        LocalDate first = today.minusDays(new int[] {0, 6, 29}[statPeriod]);
        Map<String, StudyStore.Counts> days = store.days(first, today);
        int reviews = 0, introduced = 0, recalled = 0, peak = 0;
        for (StudyStore.Counts day : days.values()) {
            reviews += day.reviews;
            introduced += day.introduced;
            recalled += day.recalled;
            peak = Math.max(peak, day.reviews);
        }
        LinearLayout panel = ui.column();
        panel.setBackground(ui.outline(WHITE, 16, LINE));
        ui.pad(panel, 16, 17, 16, 16);
        LinearLayout metrics = ui.row();
        ui.share(metrics, metric("已评词卡", String.valueOf(reviews)), 0);
        ui.share(metrics, metric("学习新词", String.valueOf(introduced)), 9);
        ui.share(metrics, metric("认识或熟练", reviews == 0 ? "—" : Math.round(100f * recalled / reviews) + "%"), 9);
        ui.add(panel, metrics, 0);
        if (statPeriod > 0) {
            ui.rule(panel, LINE, 16);
            LinearLayout chart = ui.row();
            chart.setGravity(Gravity.BOTTOM);
            StringBuilder counts = new StringBuilder("每日评分次数。");
            for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1)) {
                StudyStore.Counts count = days.get(day.toString());
                int value = count == null ? 0 : count.reviews;
                counts.append(day.getMonthValue()).append("月").append(day.getDayOfMonth()).append("日 ")
                    .append(value).append("次。");
                View bar = new View(this);
                bar.setBackground(ui.box(value == 0 ? LINE : (day.equals(today) ? COPPER : GREEN), 2));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0,
                    ui.dp(value == 0 ? 2 : Math.max(4, Math.round(76f * value / peak))), 1);
                size.leftMargin = ui.dp(statPeriod == 1 ? 3 : 1);
                size.rightMargin = size.leftMargin;
                chart.addView(bar, size);
            }
            chart.setContentDescription(counts);
            chart.setMinimumHeight(ui.dp(81));
            ui.add(panel, chart, 7);
        }
        DateTimeFormatter monthDay = DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE);
        String dateRange = statPeriod == 0 ? today.format(monthDay) : first.format(monthDay) + " 至 " + today.format(monthDay);
        ui.add(panel, ui.text(dateRange, 12, MUTED), 8);
        ui.add(content, panel, 14);
        int learned = 0;
        for (String id : words.keySet()) if (memory.containsKey(id)) learned++;
        empty(content, "词库总进度", "已学 " + learned + " / " + words.size() + " 词    收藏 "
            + marks.starred.size() + "    错词 " + marks.wrong.size(), 15);
    }

    private void settings() {
        hideKeyboard(getCurrentFocus());
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = ui.column();
        ui.pad(panel, 20, 10, 20, 12);
        scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("学习设置与数据")
            .setView(scroll).setNegativeButton("关闭", null).create();
        ui.add(panel, ui.button(updates.hasUpdate() ? "应用更新 · 有新版本" : "应用更新", false, () -> {
            dialog.dismiss();
            showUpdates();
        }), 0);
        String goal = store.preference("goal", "20");
        ui.add(panel, ui.button("每日新词  " + goal + " 条", false, () -> {
            String[] amounts = {"10", "20", "30", "40", "60"};
            String[] titles = {"10 条", "20 条", "30 条", "40 条", "60 条"};
            dialog.dismiss();
            new AlertDialog.Builder(this).setTitle("每日新词目标")
                .setSingleChoiceItems(titles, java.util.Arrays.asList(amounts).indexOf(goal), (select, at) -> {
                    store.setPreference("goal", amounts[at]);
                    select.dismiss();
                    render();
                }).setNegativeButton("取消", null).show();
        }), 8);
        String accent = store.preference("accent", "GB");
        ui.add(panel, ui.button("发音  " + ("US".equals(accent) ? "美式" : "英式"), false, () -> {
            dialog.dismiss();
            new AlertDialog.Builder(this).setTitle("英语发音")
                .setSingleChoiceItems(new String[] {"英式", "美式"}, "US".equals(accent) ? 1 : 0, (select, at) -> {
                    store.setPreference("accent", at == 0 ? "GB" : "US");
                    select.dismiss();
                }).setNegativeButton("取消", null).show();
        }), 8);
        ui.add(panel, ui.text("朗读使用手机已安装的离线英语语音。", 13, MUTED), 9);
        ui.rule(panel, LINE, 16);
        ui.add(panel, ui.strong("词库", 14, COPPER), 12);
        ui.add(panel, ui.button("词库来源与许可", false, () -> {
            dialog.dismiss();
            showLexiconSources();
        }), 7);
        settingsFile(panel, dialog, "导入词库（Excel、JSON、CSV）", IMPORT, null, null);
        ui.add(panel, ui.text("支持 V3 格式 .xlsx。按词条 ID 或英文匹配，更新已有词卡并保留学习进度。", 13, MUTED), 6);
        settingsFile(panel, dialog, "导出词库（JSON）", EXPORT_JSON, "application/json", "矿山工程英语词库.json");
        settingsFile(panel, dialog, "导出词库（CSV）", EXPORT_CSV, "text/csv", "矿山工程英语词库.csv");
        ui.add(panel, ui.strong("学习进度", 14, COPPER), 15);
        settingsFile(panel, dialog, "备份学习进度与词库", BACKUP, "application/json", "矿山工程英语学习备份.json");
        settingsFile(panel, dialog, "从本地备份恢复", RESTORE, null, null);
        dialog.show();
    }

    private void showLexiconSources() {
        try (InputStream asset = getAssets().open("LexiconSources.txt")) {
            ScrollView scroll = new ScrollView(this);
            TextView description = ui.text(read(asset), 14, PINE);
            ui.pad(description, 20, 10, 20, 16);
            scroll.addView(description);
            new AlertDialog.Builder(this).setTitle("词库来源与许可").setView(scroll)
                .setPositiveButton("关闭", null).show();
        } catch (IOException error) {
            toast("无法读取词库来源说明");
        }
    }

    private void handleUpdateIntent() {
        if (!AppUpdates.OPEN.equals(getIntent().getAction())) return;
        getIntent().setAction(null);
        showUpdates();
    }

    private void showUpdates() {
        if (updateDialog != null || updates == null) return;
        hideKeyboard(getCurrentFocus());
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = ui.column();
        ui.pad(panel, 20, 10, 20, 14);
        scroll.addView(panel);
        ui.add(panel, ui.text("当前版本 " + updates.installedName, 14, MUTED), 0);
        updateStatus = ui.strong("", 17, PINE);
        updateNotes = ui.text("", 14, MUTED);
        ui.add(panel, updateStatus, 10);
        ui.add(panel, updateNotes, 6);
        CheckBox automatic = new CheckBox(this);
        automatic.setText("自动下载并安装更新");
        automatic.setChecked(updates.autoInstall());
        automatic.setOnCheckedChangeListener((button, checked) -> updates.setAutoInstall(checked));
        ui.add(panel, automatic, 9);
        if (!updates.canInstall()) {
            ui.add(panel, ui.button("允许此应用安装更新", false, () -> allowUpdateInstall(false)), 4);
        }
        ui.add(panel, ui.text("后台约每小时检查一次。息屏省电时，检查时间由系统安排。", 13, MUTED), 7);
        updateNotice = ui.button("开启更新通知", false, this::enableUpdateNotice);
        ui.add(panel, updateNotice, 10);
        ui.add(panel, ui.button("检查更新", false, () -> updates.checkNow(this::showUpdateResult)), 8);
        updateInstall = ui.button("下载并安装", true, this::beginUpdateInstall);
        ui.add(panel, updateInstall, 8);
        ui.add(panel, ui.button("历史更新", false, this::showUpdateHistory), 8);

        updateDialog = new AlertDialog.Builder(this).setTitle("应用更新")
            .setView(scroll).setNegativeButton("关闭", null).create();
        updateDialog.setOnDismissListener(dialog -> {
            updateDialog = null;
            updateStatus = updateNotes = updateInstall = updateNotice = null;
        });
        refreshUpdateUi();
        updateDialog.show();
    }

    private void showUpdateHistory() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = ui.column();
        ui.pad(list, 20, 12, 20, 18);
        scroll.addView(list);
        List<UpdateHistory.Entry> history = updates.history();
        if (history.isEmpty()) {
            ui.add(list, ui.text("暂无版本记录", 14, MUTED), 4);
        }
        DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE);
        DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE);
        for (UpdateHistory.Entry entry : history) {
            if (list.getChildCount() > 0) ui.rule(list, LINE, 14);
            String version = entry.version + (entry.version.equals(updates.installedName) ? "（当前版本）" : "");
            TextView heading = ui.strong(version, 17, PINE);
            if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            ui.add(list, heading, 12);
            String when = entry.date.format(dateFormat);
            if (entry.time != null) when += "  " + entry.time.format(timeFormat);
            ui.add(list, ui.text(when, 13, MUTED), 4);
            for (String change : entry.changes) ui.add(list, ui.text("•  " + change, 14, INK), 7);
        }
        new AlertDialog.Builder(this).setTitle("历史更新").setView(scroll)
            .setPositiveButton("返回", null).show();
    }

    private void refreshUpdateUi() {
        if (updates == null) return;
        boolean available = updates.hasUpdate();
        if (updateBadge != null) updateBadge.setVisibility(available ? View.VISIBLE : View.GONE);
        if (updateStatus == null) return;
        String status = updates.status();
        updateStatus.setText(status);
        String notes = updates.notes();
        updateNotes.setVisibility(available && !notes.isEmpty() ? View.VISIBLE : View.GONE);
        updateNotes.setText(notes);
        updateInstall.setVisibility(available ? View.VISIBLE : View.GONE);
        updateInstall.setEnabled(!status.startsWith("正在下载") && !status.equals("已提交给系统安装"));
        updateInstall.setText(status.equals("等待系统安装确认") ? "确认安装" : "下载并安装");
        updateNotice.setVisibility(updates.canNotify() ? View.GONE : View.VISIBLE);
    }

    private void beginUpdateInstall() {
        if (updates.openConfirmation()) return;
        if (!updates.canInstall()) {
            allowUpdateInstall(true);
        } else {
            updates.installNow(this::showUpdateResult);
        }
    }

    private void showUpdateResult(String result) {
        if (!isFinishing() && !isDestroyed()) toast(result);
    }

    private void allowUpdateInstall(boolean installAfterSettings) {
        Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()));
        try {
            if (installAfterSettings) startActivityForResult(settings, ENABLE_UPDATE_INSTALL);
            else startActivity(settings);
        } catch (ActivityNotFoundException unavailable) {
            toast("请在系统内允许本应用安装未知应用");
        }
    }

    private void enableUpdateNotice() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
                && (!updates.state.getBoolean("notificationRequested", false)
                    || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))) {
            updates.state.edit().putBoolean("notificationRequested", true).apply();
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, PERMISSION_UPDATE_NOTICE);
        } else {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == PERMISSION_UPDATE_NOTICE && updates != null) {
            refreshUpdateUi();
            if (updates.canNotify()) updates.checkNow(null);
        }
    }

    private void settingsFile(LinearLayout panel, AlertDialog dialog, String label, int operation, String type, String title) {
        ui.add(panel, ui.button(label, false, () -> {
            dialog.dismiss();
            Intent intent = new Intent(type == null ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
            intent.setType(type == null ? "*/*" : type);
            if (title != null) intent.putExtra(Intent.EXTRA_TITLE, title);
            try {
                startActivityForResult(intent, operation);
            } catch (android.content.ActivityNotFoundException error) {
                toast("手机没有可用的文件选择器");
            }
        }), 7);
    }

    @Override protected void onActivityResult(int operation, int result, Intent data) {
        super.onActivityResult(operation, result, data);
        if (operation == ENABLE_UPDATE_INSTALL) {
            if (updates != null && updates.canInstall()) updates.installNow(this::showUpdateResult);
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null || store == null) return;
        Uri uri = data.getData();
        switch (operation) {
            case IMPORT: case EXPORT_JSON: case EXPORT_CSV: case BACKUP:
                runFile(operation, uri);
                break;
            case RESTORE:
                new AlertDialog.Builder(this).setTitle("恢复本地备份")
                    .setMessage("备份会替换当前手机上的学习记录、收藏、错词、自定义词库和设置。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("恢复", (d, which) -> runFile(RESTORE, uri)).show();
                break;
            default: break;
        }
    }

    private void runFile(int operation, Uri uri) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("正在处理文件…");
        progress.setCancelable(false);
        progress.show();
        List<Word> snapshot = new ArrayList<>(words.values());
        files.execute(() -> {
            String result;
            try {
                switch (operation) {
                    case IMPORT:
                        Map<String, Word> incoming;
                        try (InputStream input = getContentResolver().openInputStream(uri)) {
                            if (input == null) throw new IOException("无法打开所选文件");
                            byte[] bytes = readBytes(input);
                            incoming = bytes.length >= 4 && bytes[0] == 'P' && bytes[1] == 'K'
                                ? ExcelWords.parse(bytes, snapshot) : Word.parse(decode(bytes));
                        }
                        if (incoming.isEmpty()) throw new IOException("文件里没有词条");
                        store.importWords(incoming);
                        result = "已导入 " + incoming.size() + " 条词汇";
                        break;
                    case EXPORT_JSON:
                        JSONArray json = new JSONArray();
                        for (Word word : snapshot) json.put(word.json());
                        write(uri, json.toString(2) + "\n");
                        result = "JSON 词库已保存";
                        break;
                    case EXPORT_CSV:
                        write(uri, Word.csv(snapshot));
                        result = "CSV 词库已保存";
                        break;
                    case BACKUP:
                        write(uri, store.backup().toString());
                        result = "本地备份已保存";
                        break;
                    case RESTORE:
                        store.restore(new JSONObject(readUri(uri).replaceFirst("^\uFEFF", "")));
                        result = "学习进度与词库已恢复";
                        break;
                    default: throw new IOException("不支持的文件操作");
                }
            } catch (Exception error) {
                handler.post(() -> {
                    if (isDestroyed()) return;
                    progress.dismiss();
                    new AlertDialog.Builder(this).setTitle("文件操作失败").setMessage(message(error))
                        .setPositiveButton("确定", null).show();
                });
                return;
            }
            final String success = result;
            handler.post(() -> {
                if (isDestroyed()) return;
                progress.dismiss();
                if (operation == RESTORE || operation == IMPORT) {
                    try {
                        reload();
                        activeId = null;
                        revealed = false;
                        quiz = null;
                        if (!topic.isEmpty() && words.values().stream().noneMatch(word -> word.topic.equals(topic))) topic = "";
                        render();
                    } catch (Exception error) {
                        toast(message(error));
                        return;
                    }
                }
                toast(success);
            });
        });
    }

    private String readUri(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法打开所选文件");
            return read(input);
        }
    }

    private static String read(InputStream input) throws IOException {
        return decode(readBytes(input));
    }

    private static String decode(byte[] data) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
    }

    private static byte[] readBytes(InputStream input) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (data.size() + count > MAX_FILE_BYTES) throw new IOException("文件超过 24 MB");
            data.write(buffer, 0, count);
        }
        return data.toByteArray();
    }

    private void write(Uri uri, String text) throws IOException {
        try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) throw new IOException("无法写入所选文件");
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void speak(String text) {
        if (!speechReady || speech == null) { toast("系统朗读引擎暂不可用"); return; }
        Locale locale = "US".equals(store.preference("accent", "GB")) ? Locale.US : Locale.UK;
        Set<Voice> available = speech.getVoices();
        Voice selected = null;
        if (available != null) {
            for (Voice voice : available) {
                if (!voice.isNetworkConnectionRequired() && voice.getLocale().getLanguage().equals(locale.getLanguage())
                    && voice.getLocale().getCountry().equals(locale.getCountry())
                    && (voice.getFeatures() == null || !voice.getFeatures().contains("notInstalled"))
                    && (selected == null || voice.getQuality() > selected.getQuality())) selected = voice;
            }
        }
        if (selected == null || speech.setVoice(selected) != TextToSpeech.SUCCESS) {
            toast("请在系统文字转语音设置中安装" + (Locale.US.equals(locale) ? "美式" : "英式") + "英语离线语音");
            return;
        }
        if (speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mine-english") != TextToSpeech.SUCCESS) {
            toast("朗读失败，请检查系统语音包");
        }
    }

    private void hideKeyboard(View view) {
        if (view == null) return;
        InputMethodManager input = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (input != null) input.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private static String message(Exception error) {
        String detail = error.getLocalizedMessage();
        return detail == null || detail.isEmpty() ? error.getClass().getSimpleName() : detail;
    }

    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
