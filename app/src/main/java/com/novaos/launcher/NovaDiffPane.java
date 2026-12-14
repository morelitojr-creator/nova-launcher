package com.novaos.launcher;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spannable;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Our own Meld-style diff: two texts in, line-by-line comparison out with
 * added/removed highlighting, plus one-tap merge to either side.
 */
final class NovaDiffPane extends NovaToolPane {
    private final EditText inputA;
    private final EditText inputB;
    private final TextView output;
    private final TextView summary;

    private static final int ADDED_BG = 0x3322CC88;
    private static final int REMOVED_BG = 0x33FF6B6B;

    NovaDiffPane(Context context) {
        super(context);

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(10), dp(12), dp(12));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        TextView labelA = text("ORIGINAL", 10.5f, NovaTheme.DIM);
        labelA.setTypeface(NovaType.strong());
        labelA.setLetterSpacing(0.08f);
        page.addView(labelA);
        inputA = editor("Paste the original text\u2026");
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        inputLp.topMargin = dp(4);
        page.addView(inputA, inputLp);

        TextView labelB = text("MODIFIED", 10.5f, NovaTheme.DIM);
        labelB.setTypeface(NovaType.strong());
        labelB.setLetterSpacing(0.08f);
        labelB.setPadding(0, dp(8), 0, 0);
        page.addView(labelB);
        inputB = editor("Paste the modified text\u2026");
        LinearLayout.LayoutParams inputBLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        inputBLp.topMargin = dp(4);
        page.addView(inputB, inputBLp);

        LinearLayout actions = row();
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        actionsLp.topMargin = dp(8);
        page.addView(actions, actionsLp);
        TextView compare = deskButton("Compare", true);
        LinearLayout.LayoutParams compareLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1);
        actions.addView(compare, compareLp);
        compare.setOnClickListener(v -> compare());
        TextView useLeft = deskButton("Use left", false);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1);
        leftLp.leftMargin = dp(6);
        actions.addView(useLeft, leftLp);
        useLeft.setOnClickListener(v -> mergeTo(inputA.getText().toString()));
        TextView useRight = deskButton("Use right", false);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1);
        rightLp.leftMargin = dp(6);
        actions.addView(useRight, rightLp);
        useRight.setOnClickListener(v -> mergeTo(inputB.getText().toString()));

        summary = text("Paste two texts and tap Compare.", 11f, NovaTheme.DIM);
        summary.setPadding(dp(2), dp(8), dp(2), dp(4));
        page.addView(summary);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        output = text("", 12.5f, NovaTheme.TEXT);
        output.setTypeface(NovaType.mono());
        output.setTextIsSelectable(true);
        output.setPadding(dp(10), dp(8), dp(10), dp(8));
        output.setBackground(cell(12));
        scroll.addView(output, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.2f));
    }

    private EditText editor(String hint) {
        EditText edit = new EditText(context);
        edit.setHint(hint);
        edit.setHintTextColor(NovaTheme.DIM);
        edit.setTextColor(NovaTheme.TEXT);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setPadding(dp(10), dp(8), dp(10), dp(8));
        edit.setBackground(cell(12));
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setTypeface(NovaType.mono());
        return edit;
    }

    private void mergeTo(String text) {
        output.setText(text == null ? "" : text);
        summary.setText("Merged result copied below. Long-press to copy it.");
    }

    private static final class Op {
        final int kind; // 0 same, 1 removed, 2 added
        final String line;
        Op(int kind, String line) {
            this.kind = kind;
            this.line = line;
        }
    }

    private void compare() {
        String a = inputA.getText().toString();
        String b = inputB.getText().toString();
        List<String> linesA = splitLines(a);
        List<String> linesB = splitLines(b);
        List<Op> ops;
        boolean capped = false;
        long cells = (long) (linesA.size() + 1) * (linesB.size() + 1);
        if (cells > 250_000L) {
            capped = true;
            ops = new ArrayList<>();
            for (String line : linesA) ops.add(new Op(1, line));
            for (String line : linesB) ops.add(new Op(2, line));
        } else {
            ops = diff(linesA, linesB);
        }
        int added = 0;
        int removed = 0;
        int same = 0;
        SpannableStringBuilder builder = new SpannableStringBuilder();
        for (Op op : ops) {
            if (op.kind == 0) same++;
            else if (op.kind == 1) removed++;
            else added++;
            int start = builder.length();
            String prefix = op.kind == 0 ? "  " : op.kind == 1 ? "\u2212 " : "+ ";
            builder.append(prefix).append(op.line).append('\n');
            int end = builder.length();
            if (op.kind == 1) {
                builder.setSpan(new BackgroundColorSpan(REMOVED_BG), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new ForegroundColorSpan(0xFFFFA8B3), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (op.kind == 2) {
                builder.setSpan(new BackgroundColorSpan(ADDED_BG), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new ForegroundColorSpan(0xFF7DE8B0), start, end,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        output.setText(builder);
        String text = added + " added · " + removed + " removed · " + same + " unchanged";
        if (capped) text += " (large text: shown as full replace)";
        if (added == 0 && removed == 0) text = "Texts are identical.";
        summary.setText(text);
        output.setTextColor(NovaTheme.TEXT);
        if (builder.length() == 0) {
            output.setText("Both texts are empty.");
            summary.setText("Nothing to compare.");
        }
    }

    private static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) return lines;
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        int start = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == '\n') {
                if (i > start || i < normalized.length()) {
                    lines.add(normalized.substring(start, i));
                }
                start = i + 1;
            }
        }
        return lines;
    }

    private static List<Op> diff(List<String> a, List<String> b) {
        int n = a.size();
        int m = b.size();
        int[][] dp = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                if (a.get(i).equals(b.get(j))) {
                    dp[i][j] = dp[i + 1][j + 1] + 1;
                } else {
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }
        List<Op> ops = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (a.get(i).equals(b.get(j))) {
                ops.add(new Op(0, a.get(i)));
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                ops.add(new Op(1, a.get(i)));
                i++;
            } else {
                ops.add(new Op(2, b.get(j)));
                j++;
            }
        }
        while (i < n) {
            ops.add(new Op(1, a.get(i)));
            i++;
        }
        while (j < m) {
            ops.add(new Op(2, b.get(j)));
            j++;
        }
        return ops;
    }
}
