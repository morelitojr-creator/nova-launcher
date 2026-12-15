package com.novaos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A real calculator: precedence, decimals, percent, sign, backspace and divide-by-zero. */
final class NovaCalculatorPane extends NovaToolPane {
    private final TextView display;
    private final TextView history;
    private final StringBuilder expression = new StringBuilder();
    private boolean evaluated;

    NovaCalculatorPane(Context context) {
        super(context);
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(10), dp(8), dp(10), dp(10));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout displayCard = card(14);
        displayCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams displayCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        displayCardLp.bottomMargin = dp(8);
        page.addView(displayCard, displayCardLp);

        history = text("", 11.5f, NovaTheme.DIM);
        history.setGravity(Gravity.END);
        history.setSingleLine(true);
        history.setEllipsize(android.text.TextUtils.TruncateAt.START);
        history.setMinHeight(dp(18));
        displayCard.addView(history, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        display = text("0", 34f, NovaTheme.TEXT);
        display.setTypeface(NovaType.mono());
        display.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        display.setSingleLine(true);
        display.setIncludeFontPadding(false);
        display.setPadding(dp(4), dp(4), dp(4), dp(6));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            display.setAutoSizeTextTypeUniformWithConfiguration(
                    17, 34, 1, TypedValue.COMPLEX_UNIT_SP);
        }
        displayCard.addView(display, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        String[][] rows = {
                {"C", "±", "%", "÷"},
                {"7", "8", "9", "×"},
                {"4", "5", "6", "−"},
                {"1", "2", "3", "+"},
                {"⌫", "0", ".", "="}
        };
        for (String[] keys : rows) {
            LinearLayout row = row();
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            page.addView(row, rowLp);
            for (String key : keys) {
                TextView button = key(key);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                row.addView(button, lp);
                button.setOnClickListener(v -> press(key));
            }
        }
    }

    private TextView key(String label) {
        boolean operator = "÷×−+=".contains(label);
        boolean clear = "C".equals(label);
        boolean equals = "=".equals(label);
        TextView view = text(label, operator || clear ? 21f : 19f,
                equals ? NovaTheme.BG : operator ? NovaTheme.ACCENT
                        : clear ? 0xFFFFA8B3 : NovaTheme.TEXT);
        view.setTypeface(NovaType.strong());
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(44));
        view.setBackground(equals ? accent(10) : operator ? accentWash(10)
                : clear ? NovaTheme.pill(context, 10, 0x22FF8F9E, 0) : cell(10));
        Motion.applyPressSoft(view);
        return view;
    }

    private void press(String key) {
        if ("C".equals(key)) {
            expression.setLength(0);
            evaluated = false;
            setDisplay("0");
            history.setText("");
            return;
        }
        if ("⌫".equals(key)) {
            if (evaluated) {
                expression.setLength(0);
                evaluated = false;
            } else if (expression.length() > 0) {
                expression.setLength(expression.length() - 1);
            }
            setDisplay(pretty(expression.toString()));
            return;
        }
        if ("±".equals(key)) {
            if (evaluated) evaluated = false;
            toggleSign();
            setDisplay(pretty(expression.toString()));
            return;
        }
        if ("%".equals(key)) {
            if (evaluated) evaluated = false;
            if (expression.length() > 0 && isNumberEnd(expression.charAt(expression.length() - 1))) {
                expression.append('%');
                setDisplay(pretty(expression.toString()));
            }
            return;
        }
        if ("=".equals(key)) {
            evaluate();
            return;
        }
        if (isOperator(key)) {
            if (evaluated) evaluated = false;
            char op = toOperator(key);
            if (expression.length() == 0) {
                if (op == '-') {
                    expression.append('-');
                    setDisplay(pretty(expression.toString()));
                }
                return;
            }
            char last = expression.charAt(expression.length() - 1);
            if (last == '+' || last == '-' || last == '*' || last == '/') {
                expression.setCharAt(expression.length() - 1, op);
            } else {
                expression.append(op);
            }
            setDisplay(pretty(expression.toString()));
            return;
        }
        // A digit or decimal point after "=" starts a new calculation.
        if (evaluated) {
            expression.setLength(0);
            evaluated = false;
            history.setText("");
        }
        if (".".equals(key)) {
            if (!canAppendDecimal()) return;
            if (expression.length() == 0
                    || isOperator(expression.charAt(expression.length() - 1))) {
                expression.append("0.");
            } else {
                expression.append('.');
            }
        } else {
            expression.append(key);
        }
        setDisplay(pretty(expression.toString()));
    }

    private void evaluate() {
        String raw = expression.toString();
        if (raw.isEmpty()) return;
        CalculatorEngine.Result result = CalculatorEngine.evaluate(raw);
        history.setText(pretty(raw) + (result.ok ? " =" : ""));
        if (result.ok) {
            setDisplay(result.text);
            expression.setLength(0);
            expression.append(result.text);
            evaluated = true;
        } else {
            setDisplay(result.text);
            expression.setLength(0);
            evaluated = true;
        }
    }

    private void toggleSign() {
        int end = expression.length();
        int start = end;
        while (start > 0) {
            char c = expression.charAt(start - 1);
            if ((c >= '0' && c <= '9') || c == '.') start--;
            else break;
        }
        if (start > 0 && expression.charAt(start - 1) == '-'
                && (start < 2 || isOperator(expression.charAt(start - 2)))) {
            expression.deleteCharAt(start - 1);
        } else {
            expression.insert(start, '-');
        }
    }

    private boolean canAppendDecimal() {
        for (int i = expression.length() - 1; i >= 0; i--) {
            char c = expression.charAt(i);
            if (c == '.') return false;
            if (!(c >= '0' && c <= '9')) return true;
        }
        return true;
    }

    private void setDisplay(String text) {
        if (text == null || text.isEmpty()) text = "0";
        display.setText(text);
        display.animate().cancel();
        display.animate().alpha(0.45f).setDuration(70L)
                .withEndAction(() -> display.animate().alpha(1f).setDuration(130L).start())
                .start();
    }

    private static boolean isOperator(String key) {
        return "÷×−+".contains(key);
    }

    private static boolean isOperator(char c) {
        return c == '+' || c == '-' || c == '*' || c == '/';
    }

    private static boolean isNumberEnd(char c) {
        return (c >= '0' && c <= '9') || c == '.' || c == '%';
    }

    private static char toOperator(String key) {
        if ("÷".equals(key)) return '/';
        if ("×".equals(key)) return '*';
        if ("−".equals(key)) return '-';
        return '+';
    }

    private static String pretty(String raw) {
        if (raw == null) return "";
        return raw.replace('*', '×').replace('/', '÷').replace('-', '−');
    }
}
