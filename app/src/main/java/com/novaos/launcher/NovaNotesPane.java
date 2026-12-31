package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Multiple persistent notes with a real list, editor, delete and debounced autosave. */
final class NovaNotesPane extends NovaToolPane {
    private static final String PREFS = "nova-notes";
    private static final String KEY = "items";
    private static final long SAVE_DELAY_MS = 350L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Note> notes = new ArrayList<>();
    private FrameLayout content;
    private TextView addButton;
    private boolean splitMode;
    private LinearLayout splitListPage;
    private FrameLayout splitEditorHost;
    private OnLayoutChangeListener splitDecider;
    private final Runnable saveTask = this::saveCurrent;

    private EditText editor;
    private TextView savedState;
    private String editingId;

    private static final class Note {
        String id = "";
        String body = "";
        long updated;
    }

    NovaNotesPane(Context context) {
        super(context);
        load();
        // Decide split vs single-pane on the first real layout (window width known).
        splitDecider = (v, l, t, r, b, ol, ot, orr, ob) -> {
            if (r - l <= 0) return;
            removeOnLayoutChangeListener(splitDecider);
            splitDecider = null;
            splitMode = (r - l) >= dp(340);
            if (splitMode) buildSplit(); else buildSingle();
            showList();
        };
        addOnLayoutChangeListener(splitDecider);
        post(() -> {
            if (splitDecider != null) {
                removeOnLayoutChangeListener(splitDecider);
                splitDecider = null;
                buildSingle();
                showList();
            }
        });
    }

    private void buildSingle() {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(12), dp(14), dp(12));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = row();
        TextView heading = title("Notes");
        header.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addButton = action("New", true);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        header.addView(addButton, addLp);
        addButton.setOnClickListener(v -> newNote());
        root.addView(header);

        content = new FrameLayout(context);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentLp.topMargin = dp(10);
        root.addView(content, contentLp);
    }

    /** Desktop split: persistent note list on the left, editor on the right. */
    private void buildSplit() {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(dp(10), dp(8), dp(10), dp(10));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout left = new LinearLayout(context);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = row();
        TextView heading = text("Notes", 15f, NovaTheme.TEXT);
        heading.setTypeface(NovaType.strong());
        head.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView newBtn = deskButton("New", true);
        newBtn.setOnClickListener(v -> newNote());
        head.addView(newBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        left.addView(head);

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        splitListPage = new LinearLayout(context);
        splitListPage.setOrientation(LinearLayout.VERTICAL);
        splitListPage.setPadding(0, dp(8), 0, dp(10));
        scroll.addView(splitListPage, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dp(4);
        left.addView(scroll, scrollLp);
        root.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 0.38f));

        View div = new View(context);
        div.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT);
        divLp.setMargins(dp(8), dp(2), dp(8), dp(2));
        root.addView(div, divLp);

        splitEditorHost = new FrameLayout(context);
        root.addView(splitEditorHost, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 0.62f));
    }

    private void refreshSplitList() {
        if (splitListPage == null) return;
        splitListPage.removeAllViews();
        for (Note note : notes) {
            LinearLayout item = new LinearLayout(context);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(9), dp(7), dp(9), dp(7));
            item.setClickable(true);
            item.setFocusable(true);
            boolean sel = note.id.equals(editingId);
            item.setBackground(sel ? accentWash(10) : null);
            TextView t = text(titleOf(note.body), 13f, NovaTheme.TEXT);
            t.setTypeface(NovaType.strong());
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(t);
            TextView prev = text(previewOf(note.body), 11f, NovaTheme.DIM);
            prev.setSingleLine(true);
            prev.setEllipsize(android.text.TextUtils.TruncateAt.END);
            prev.setPadding(0, dp(2), 0, 0);
            item.addView(prev);
            TextView date = text(relativeTime(note.updated), 10f, NovaTheme.ACCENT);
            date.setPadding(0, dp(3), 0, 0);
            item.addView(date);
            Motion.applyPressSoft(item);
            item.setOnClickListener(v -> showEditor(note));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            splitListPage.addView(item, lp);
        }
        if (notes.isEmpty()) {
            TextView empty = text("No notes yet", 12f, NovaTheme.DIM);
            empty.setPadding(dp(10), dp(10), dp(10), dp(10));
            splitListPage.addView(empty);
        }
        stagger(splitListPage);
    }

    private void selectSplitFirst() {
        if (notes.isEmpty()) {
            fillSplitEmpty();
            return;
        }
        showEditor(notes.get(0));
    }

    private void fillSplitEmpty() {
        splitEditorHost.removeAllViews();
        editor = null;
        savedState = null;
        LinearLayout empty = new LinearLayout(context);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(20), dp(16), dp(20), dp(16));
        empty.setBackground(cell(16));
        empty.addView(icon(R.drawable.ic_app_notes, 38, "Notes"));
        TextView title = text("No notes yet", 16f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(10), 0, 0);
        empty.addView(title);
        TextView explanation = text("Capture a thought, a list or a reminder. "
                + "Notes save automatically and stay on this phone.", 12f, NovaTheme.DIM);
        explanation.setGravity(Gravity.CENTER);
        explanation.setPadding(dp(10), dp(6), dp(10), dp(12));
        empty.addView(explanation);
        TextView first = deskButton("New note", true);
        first.setOnClickListener(v -> newNote());
        empty.addView(first, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        splitEditorHost.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void fillSplitEditor(Note note) {
        splitEditorHost.removeAllViews();
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout toolbar = row();
        TextView heading = text(titleOf(note.body), 13f, NovaTheme.TEXT);
        heading.setTypeface(NovaType.strong());
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        savedState = text("Saved", 11f, NovaTheme.DIM);
        savedState.setPadding(dp(4), 0, dp(8), 0);
        toolbar.addView(savedState);
        TextView delete = text("Delete", 12f, 0xFFFFA8B3);
        delete.setTypeface(NovaType.strong());
        delete.setGravity(Gravity.CENTER);
        delete.setPadding(dp(10), dp(6), dp(10), dp(6));
        delete.setBackground(accentWash(12));
        Motion.applyPressSoft(delete);
        toolbar.addView(delete, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        page.addView(toolbar);

        editor = new EditText(context);
        editor.setText(note.body);
        editor.setSelection(editor.getText().length());
        editor.setTextColor(NovaTheme.TEXT);
        editor.setHintTextColor(NovaTheme.DIM);
        editor.setHint("Start writing\u2026");
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setPadding(dp(12), dp(10), dp(12), dp(12));
        editor.setLineSpacing(dp(3), 1.08f);
        editor.setBackground(cell(12));
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                scheduleSave();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout.LayoutParams editorLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        editorLp.topMargin = dp(8);
        page.addView(editor, editorLp);
        splitEditorHost.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        delete.setOnClickListener(v -> deleteCurrent());
        editor.requestFocus();
    }

    private void newNote() {
        flush();
        Note note = new Note();
        note.id = System.currentTimeMillis() + "-" + Math.abs(body().hashCode() % 100000);
        note.updated = System.currentTimeMillis();
        notes.add(0, note);
        persist();
        showEditor(note);
    }

    private String body() {
        return editor == null ? "" : editor.getText().toString();
    }

    private void showList() {
        if (splitMode) {
            refreshSplitList();
            if (editingId == null) selectSplitFirst();
            return;
        }
        flush();
        editingId = null;
        editor = null;
        savedState = null;
        content.removeAllViews();
        addButton.setVisibility(VISIBLE);

        if (notes.isEmpty()) {
            LinearLayout empty = new LinearLayout(context);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24), dp(20), dp(24), dp(20));
            empty.setBackground(cell(22));
            ImageView icon = icon(R.drawable.ic_app_notes, 42, "Notes");
            empty.addView(icon);
            TextView title = text("No notes yet", 17f, NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setGravity(Gravity.CENTER);
            title.setPadding(0, dp(10), 0, 0);
            empty.addView(title);
            TextView explanation = text("Capture a thought, a list or a reminder. "
                    + "Notes save automatically and stay on this phone.", 13f, NovaTheme.DIM);
            explanation.setGravity(Gravity.CENTER);
            explanation.setPadding(dp(12), dp(6), dp(12), dp(14));
            empty.addView(explanation);
            TextView first = action("New note", true);
            first.setOnClickListener(v -> newNote());
            empty.addView(first, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER);
            content.addView(empty, lp);
            Motion.enter(empty, dp(10), 0.97f, 0L, 220L);
            return;
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        for (int i = 0; i < notes.size(); i++) {
            Note note = notes.get(i);
            LinearLayout card = card(18);
            card.setClickable(true);
            card.setFocusable(true);
            TextView cardTitle = text(titleOf(note.body), 15f, NovaTheme.TEXT);
            cardTitle.setTypeface(NovaType.strong());
            cardTitle.setSingleLine(true);
            cardTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(cardTitle);
            TextView preview = text(previewOf(note.body), 13f, NovaTheme.DIM);
            preview.setSingleLine(true);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            preview.setPadding(0, dp(3), 0, 0);
            card.addView(preview);
            TextView date = text(relativeTime(note.updated), 11f, NovaTheme.ACCENT);
            date.setPadding(0, dp(6), 0, 0);
            card.addView(date);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            page.addView(card, lp);
            card.setOnClickListener(v -> showEditor(note));
            Motion.revealRow(card, Math.min(180L, i * 32L));
        }
        TextView hint = text("Tap a note to edit it. Autosave runs while you type.",
                11f, NovaTheme.DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(6), 0, 0);
        page.addView(hint);
    }

    private void showEditor(Note note) {
        if (note == null) return;
        flush();
        editingId = note.id;
        if (splitMode) {
            fillSplitEditor(note);
            refreshSplitList();
            return;
        }
        content.removeAllViews();
        addButton.setVisibility(GONE);

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 0, 0, 0);

        LinearLayout toolbar = row();
        ImageView back = iconButton(R.drawable.ic_nav_back, "Back to notes");
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView heading = text("Edit note", 15f, NovaTheme.TEXT);
        heading.setTypeface(NovaType.strong());
        heading.setPadding(dp(8), 0, 0, 0);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        savedState = text("Saved", 11f, NovaTheme.DIM);
        savedState.setPadding(dp(4), 0, dp(8), 0);
        toolbar.addView(savedState);
        TextView delete = text("Delete", 12f, 0xFFFFA8B3);
        delete.setTypeface(NovaType.strong());
        delete.setGravity(Gravity.CENTER);
        delete.setPadding(dp(10), dp(8), dp(10), dp(8));
        delete.setBackground(accentWash(14));
        Motion.applyPressSoft(delete);
        toolbar.addView(delete, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        page.addView(toolbar);

        editor = new EditText(context);
        editor.setText(note.body);
        editor.setSelection(editor.getText().length());
        editor.setTextColor(NovaTheme.TEXT);
        editor.setHintTextColor(NovaTheme.DIM);
        editor.setHint("Start writing…");
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setPadding(dp(14), dp(12), dp(14), dp(14));
        editor.setLineSpacing(dp(3), 1.08f);
        editor.setBackground(cell(18));
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                scheduleSave();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout.LayoutParams editorLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        editorLp.topMargin = dp(10);
        page.addView(editor, editorLp);
        content.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        back.setOnClickListener(v -> {
            hideKeyboard();
            showList();
        });
        delete.setOnClickListener(v -> deleteCurrent());
        editor.requestFocus();
        Motion.enter(page, dp(8), 0.985f, 0L, 200L);
    }

    private void deleteCurrent() {
        String id = editingId;
        if (id == null) return;
        for (int i = notes.size() - 1; i >= 0; i--) {
            if (id.equals(notes.get(i).id)) notes.remove(i);
        }
        persist();
        hideKeyboard();
        if (splitMode) editingId = null;
        toast("Note deleted");
        showList();
    }

    private void scheduleSave() {
        savedState.setText("Saving…");
        main.removeCallbacks(saveTask);
        main.postDelayed(saveTask, SAVE_DELAY_MS);
    }

    private void saveCurrent() {
        if (editingId == null) return;
        String text = body();
        for (Note note : notes) {
            if (editingId.equals(note.id)) {
                note.body = text;
                note.updated = System.currentTimeMillis();
                break;
            }
        }
        persist();
        if (savedState != null) savedState.setText("Saved");
    }

    private void flush() {
        main.removeCallbacks(saveTask);
        if (editingId != null) saveCurrent();
    }

    private void persist() {
        JSONArray array = new JSONArray();
        for (Note note : notes) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", note.id);
                item.put("body", note.body);
                item.put("updated", note.updated);
                array.put(item);
            } catch (JSONException ignored) { }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, array.toString()).apply();
    }

    private void load() {
        notes.clear();
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                Note note = new Note();
                note.id = item.optString("id", "");
                note.body = item.optString("body", "");
                note.updated = item.optLong("updated", 0L);
                if (note.id.isEmpty()) note.id = String.valueOf(i) + "-" + note.updated;
                notes.add(note);
            }
        } catch (JSONException ignored) { }
        Collections.sort(notes, new Comparator<Note>() {
            @Override public int compare(Note a, Note b) {
                return Long.compare(b.updated, a.updated);
            }
        });
    }

    private static String titleOf(String body) {
        String[] lines = (body == null ? "" : body).split("\\n");
        for (String line : lines) {
            String value = line.trim();
            if (!value.isEmpty()) {
                return value.length() > 42 ? value.substring(0, 42) + "…" : value;
            }
        }
        return "Untitled note";
    }

    private static String previewOf(String body) {
        String[] lines = (body == null ? "" : body).split("\\n");
        StringBuilder rest = new StringBuilder();
        boolean skippedTitle = false;
        for (String line : lines) {
            String value = line.trim();
            if (!skippedTitle) {
                if (!value.isEmpty()) skippedTitle = true;
                continue;
            }
            if (!value.isEmpty()) {
                if (rest.length() > 0) rest.append(' ');
                rest.append(value);
            }
            if (rest.length() > 90) break;
        }
        if (rest.length() == 0) return "No additional text";
        return rest.length() > 88 ? rest.substring(0, 88) + "…" : rest.toString();
    }

    private String relativeTime(long time) {
        if (time <= 0) return "Saved note";
        long now = System.currentTimeMillis();
        if (now - time < 60_000L) return "Just now";
        return DateUtils.getRelativeTimeSpanString(time, now,
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString();
    }

    private void hideKeyboard() {
        if (editor == null) return;
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(editor.getWindowToken(), 0);
    }

    @Override
    protected void onDetachedFromWindow() {
        main.removeCallbacks(saveTask);
        flush();
        super.onDetachedFromWindow();
    }
}
