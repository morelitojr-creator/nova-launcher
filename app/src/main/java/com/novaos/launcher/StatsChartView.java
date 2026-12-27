package com.novaos.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Statistics charts: pie (donut), bars, line, transition flows and a
 * calendar heat map. Grey/black base with per-item accent colours.
 * Every mode animates in with the shared spring curve (progress 0..1,
 * overshoot-friendly) driven by {@link #animateIn()}.
 */
final class StatsChartView extends View {
    static final int MODE_PIE = 0;
    static final int MODE_BAR = 1;
    static final int MODE_LINE = 2;
    static final int MODE_FLOW = 3;
    static final int MODE_MAP = 4;

    static final int[] COLORS = {
            0xFFFFB224, 0xFF7AA2FF, 0xFFFF8F9E, 0xFF7BD88F, 0xFFB98CFF,
            0xFF4DD0E1, 0xFFFF9E7A, 0xFFC9CED6, 0xFF8A8F98, 0xFF5B6068,
    };

    static final class Flow {
        final String from, to;
        final long count;
        Flow(String from, String to, long count) {
            this.from = from;
            this.to = to;
            this.count = count;
        }
    }

    private int mode = MODE_PIE;
    private float progress;
    private ValueAnimator animator;

    // pie / bar data
    private final List<String> labels = new ArrayList<>();
    private final List<Long> values = new ArrayList<>();
    private String centerText = "";
    // line data (per-day minutes)
    private float[] lineVals = new float[0];
    // flow data
    private final List<Flow> flows = new ArrayList<>();
    // heatmap data
    private long heatFirstDayMs;
    private long[] heatSecs = new long[0];

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    StatsChartView(Context c) {
        super(c);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f,
                c.getResources().getDisplayMetrics()));
        textPaint.setColor(NovaTheme.DIM);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f);
        gridPaint.setColor(0x14FFFFFF);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    void setMode(int mode) {
        this.mode = mode;
        invalidate();
    }

    void setPie(List<String> sliceLabels, List<Long> sliceValues, String center) {
        labels.clear();
        values.clear();
        if (sliceLabels != null) labels.addAll(sliceLabels);
        if (sliceValues != null) values.addAll(sliceValues);
        centerText = center == null ? "" : center;
        animateIn();
        invalidate();
    }

    void setBars(List<String> barLabels, List<Long> barValues) {
        labels.clear();
        values.clear();
        if (barLabels != null) labels.addAll(barLabels);
        if (barValues != null) values.addAll(barValues);
        animateIn();
        invalidate();
    }

    void setLine(float[] minutes) {
        lineVals = minutes == null ? new float[0] : minutes;
        animateIn();
        invalidate();
    }

    void setFlows(List<Flow> flowList) {
        flows.clear();
        if (flowList != null) flows.addAll(flowList);
        animateIn();
        invalidate();
    }

    void setHeatmap(long firstDayMs, long[] secs) {
        heatFirstDayMs = firstDayMs;
        heatSecs = secs == null ? new long[0] : secs;
        animateIn();
        invalidate();
    }

    private void animateIn() {
        if (animator != null) animator.cancel();
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            progress = 1f;
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(700L);
        animator.setInterpolator(new SpringInterpolator(0.72f, 700L));
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private static int colorFor(int i) {
        return COLORS[Math.floorMod(i, COLORS.length)];
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        switch (mode) {
            case MODE_PIE: drawPie(canvas, w, h); break;
            case MODE_BAR: drawBars(canvas, w, h); break;
            case MODE_LINE: drawLine(canvas, w, h); break;
            case MODE_FLOW: drawFlows(canvas, w, h); break;
            case MODE_MAP: drawHeatmap(canvas, w, h); break;
            default: break;
        }
    }

    // ------------------------------------------------------------------ pie

    private void drawPie(Canvas canvas, int w, int h) {
        long total = 0;
        for (Long v : values) total += v == null ? 0 : v;
        float radius = Math.min(w, h) / 2f - dp(14);
        if (radius <= 0 || total <= 0) {
            drawEmpty(canvas, w, h);
            return;
        }
        float cx = w / 2f, cy = h / 2f;
        float sweepTotal = 360f * Math.min(1f, progress);
        float start = -90f;
        rect.set(cx - radius, cy - radius, cx + radius, cy + radius);
        for (int i = 0; i < values.size(); i++) {
            long v = values.get(i) == null ? 0 : values.get(i);
            if (v <= 0) continue;
            float sweep = 360f * v / total;
            if (start + sweep > -90f + sweepTotal) {
                sweep = Math.max(0, -90f + sweepTotal - start);
            }
            if (sweep <= 0) break;
            fill.setColor(colorFor(i));
            canvas.drawArc(rect, start, sweep, true, fill);
            start += 360f * (v / (float) total);
        }
        fill.setColor(0xFF14161C);
        canvas.drawCircle(cx, cy, radius * 0.55f, fill);
        if (!centerText.isEmpty()) {
            textPaint.setColor(NovaTheme.TEXT);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 17f,
                    getResources().getDisplayMetrics()));
            textPaint.setTypeface(NovaType.strong());
            canvas.drawText(centerText, cx, cy + textPaint.getTextSize() * 0.35f, textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ bars

    private void drawBars(Canvas canvas, int w, int h) {
        if (labels.isEmpty() || values.isEmpty()) {
            drawEmpty(canvas, w, h);
            return;
        }
        long max = 1;
        for (Long v : values) if (v != null) max = Math.max(max, v);
        float labelW = w * 0.34f;
        float x0 = dp(8);
        float avail = w - x0 - labelW - dp(46);
        float rowH = (float) h / Math.min(labels.size(), 8);
        float barH = Math.min(dp(18), rowH * 0.45f);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f,
                getResources().getDisplayMetrics()));
        int n = Math.min(labels.size(), 8);
        for (int i = 0; i < n; i++) {
            long v = i < values.size() && values.get(i) != null ? values.get(i) : 0;
            float y = i * rowH + (rowH - barH) / 2f;
            textPaint.setColor(NovaTheme.DIM);
            canvas.drawText(labels.get(i), x0, y + barH * 0.78f, textPaint);
            float frac = max > 0 ? (float) v / max : 0f;
            float bw = avail * frac * Math.min(1.05f, progress);
            fill.setColor(colorFor(i));
            rect.set(x0 + labelW, y, x0 + labelW + bw, y + barH);
            canvas.drawRoundRect(rect, barH / 2f, barH / 2f, fill);
            fill.setColor(0xFF23262D);
            rect.set(x0 + labelW + bw, y, x0 + labelW + avail, y + barH);
            if (rect.right > rect.left) {
                canvas.drawRoundRect(rect, barH / 2f, barH / 2f, fill);
            }
        }
    }

    // ------------------------------------------------------------------ line

    private void drawLine(Canvas canvas, int w, int h) {
        if (lineVals.length == 0) {
            drawEmpty(canvas, w, h);
            return;
        }
        float max = 1f;
        for (float v : lineVals) max = Math.max(max, v);
        float padL = dp(10), padR = dp(10), padT = dp(16), padB = dp(22);
        float iw = w - padL - padR, ih = h - padT - padB;
        for (int gRow = 0; gRow <= 3; gRow++) {
            float gy = padT + ih * gRow / 3f;
            canvas.drawLine(padL, gy, w - padR, gy, gridPaint);
        }
        float prog = Math.max(0f, Math.min(1f, progress));
        int upto = Math.max(2, (int) Math.ceil(lineVals.length * prog));
        upto = Math.min(upto, lineVals.length);
        path.reset();
        for (int i = 0; i < upto; i++) {
            float x = padL + (lineVals.length <= 1 ? iw / 2f : iw * i / (float) (lineVals.length - 1));
            float y = padT + ih * (1f - lineVals[i] / max);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        stroke.setColor(NovaTheme.ACCENT);
        stroke.setStrokeWidth(dp(2.5f));
        canvas.drawPath(path, stroke);
        path.lineTo(padL + iw * (upto - 1) / (float) Math.max(1, lineVals.length - 1), padT + ih);
        path.lineTo(padL, padT + ih);
        path.close();
        fill.setColor(0x33FFB224);
        canvas.drawPath(path, fill);
        float ex = padL + iw * (upto - 1) / (float) Math.max(1, lineVals.length - 1);
        float ey = padT + ih * (1f - lineVals[upto - 1] / max);
        fill.setColor(NovaTheme.ACCENT);
        canvas.drawCircle(ex, ey, dp(4), fill);
        textPaint.setColor(NovaTheme.DIM);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f,
                getResources().getDisplayMetrics()));
        canvas.drawText("peak " + Math.round(max) + "m", padL, padT - dp(4), textPaint);
    }

    // ------------------------------------------------------------------ flows

    private void drawFlows(Canvas canvas, int w, int h) {
        if (flows.isEmpty()) {
            drawEmpty(canvas, w, h);
            return;
        }
        Map<String, Long> fromTotals = new LinkedHashMap<>();
        Map<String, Long> toTotals = new LinkedHashMap<>();
        long maxCount = 1;
        for (Flow f : flows) {
            fromTotals.put(f.from, fromTotals.getOrDefault(f.from, 0L) + f.count);
            toTotals.put(f.to, toTotals.getOrDefault(toIndexOf(toTotals, f.to), 0L) + f.count);
            maxCount = Math.max(maxCount, f.count);
        }
        List<String> froms = topKeys(fromTotals, 5);
        List<String> tos = topKeys(toTotals, 5);
        float nodeW = dp(86), nodeH = dp(30);
        float leftX = dp(6), rightX = w - nodeW - dp(6);
        float prog = Math.max(0f, Math.min(1f, progress));
        Map<String, Float> fromY = new HashMapCompat<>();
        Map<String, Float> toY = new HashMapCompat<>();
        layoutNodes(froms, h, nodeH, fromY);
        layoutNodes(tos, h, nodeH, toY);
        // bands first (under pills)
        for (Flow f : flows) {
            if (!fromY.containsKey(f.from) || !toY.containsKey(f.to)) continue;
            float y1 = fromY.get(f.from) + nodeH / 2f;
            float y2 = toY.get(f.to) + nodeH / 2f;
            float x1 = leftX + nodeW, x2 = rightX;
            float width = dp(2) + (dp(12) * f.count / maxCount) * prog;
            stroke.setColor(withAlpha(colorFor(froms.indexOf(f.from)), 150));
            stroke.setStrokeWidth(Math.max(1.5f, width));
            path.reset();
            path.moveTo(x1, y1);
            path.cubicTo(x1 + (x2 - x1) * 0.45f, y1, x2 - (x2 - x1) * 0.45f, y2, x2, y2);
            canvas.drawPath(path, stroke);
        }
        drawNodes(canvas, froms, leftX, nodeH, fromY, true);
        drawNodes(canvas, tos, rightX, nodeH, toY, false);
    }

    private static String toIndexOf(Map<String, Long> m, String key) {
        return m.containsKey(key) ? key : key;
    }

    private static List<String> topKeys(Map<String, Long> totals, int limit) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>(totals.entrySet());
        entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < entries.size() && i < limit; i++) out.add(entries.get(i).getKey());
        return out;
    }

    private void layoutNodes(List<String> keys, int h, float nodeH, Map<String, Float> out) {
        if (keys.isEmpty()) return;
        float total = keys.size() * nodeH + (keys.size() - 1) * dp(10);
        float y = Math.max(dp(4), (h - total) / 2f);
        for (String k : keys) {
            out.put(k, y);
            y += nodeH + dp(10);
        }
    }

    private void drawNodes(Canvas canvas, List<String> keys, float x, float nodeH,
                           Map<String, Float> ys, boolean leftSide) {
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f,
                getResources().getDisplayMetrics()));
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            float y = ys.get(k);
            fill.setColor(leftSide ? colorFor(i) : 0xFF23262D);
            rect.set(x, y, x + dp(86), y + nodeH);
            canvas.drawRoundRect(rect, dp(9), dp(9), fill);
            textPaint.setColor(leftSide ? 0xFF0A0B0D : NovaTheme.TEXT);
            textPaint.setTextAlign(Paint.Align.CENTER);
            String label = k.length() > 12 ? k.substring(0, 12) : k;
            canvas.drawText(label, x + dp(43), y + nodeH * 0.62f, textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ heatmap

    private void drawHeatmap(Canvas canvas, int w, int h) {
        if (heatSecs.length == 0) {
            drawEmpty(canvas, w, h);
            return;
        }
        long maxSec = 1;
        for (long s : heatSecs) maxSec = Math.max(maxSec, s);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(heatFirstDayMs);
        int firstDow = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7; // Mon=0
        int days = heatSecs.length;
        int cols = (firstDow + days + 6) / 7;
        float pad = dp(6), gap = dp(3);
        float cell = Math.min((w - pad * 2 - gap * (cols - 1)) / cols,
                (h - pad * 2 - gap * 6) / 7f);
        if (cell <= 1) return;
        float prog = Math.max(0f, Math.min(1f, progress));
        int shown = (int) Math.ceil(days * prog);
        for (int i = 0; i < days && i < shown; i++) {
            int pos = i + firstDow;
            int col = pos / 7, row = pos % 7;
            float x = pad + col * (cell + gap);
            float y = pad + row * (cell + gap);
            float frac = heatSecs[i] <= 0 ? 0f : Math.min(1f, heatSecs[i] / (float) maxSec);
            fill.setColor(frac <= 0 ? 0xFF1B1E24 : lerpColor(0xFF2A2E36, NovaTheme.ACCENT, frac));
            rect.set(x, y, x + cell, y + cell);
            canvas.drawRoundRect(rect, cell * 0.3f, cell * 0.3f, fill);
        }
        textPaint.setColor(NovaTheme.DIM);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f,
                getResources().getDisplayMetrics()));
        canvas.drawText("less", pad, h - dp(2), textPaint);
        float gw = textPaint.measureText("less");
        for (int i = 0; i < 5; i++) {
            fill.setColor(lerpColor(0xFF2A2E36, NovaTheme.ACCENT, i / 4f));
            rect.set(pad + gw + dp(8) + i * (dp(12) + dp(3)), h - dp(13),
                    pad + gw + dp(8) + i * (dp(12) + dp(3)) + dp(12), h - dp(3));
            canvas.drawRoundRect(rect, dp(3), dp(3), fill);
        }
        canvas.drawText("more", pad + gw + dp(8) + 5 * (dp(12) + dp(3)), h - dp(2), textPaint);
    }

    private void drawEmpty(Canvas canvas, int w, int h) {
        textPaint.setColor(NovaTheme.DIM);
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("No data yet", w / 2f, h / 2f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static int lerpColor(int a, int b, float f) {
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb(
                Math.round(ar + (br - ar) * f),
                Math.round(ag + (bg - ag) * f),
                Math.round(ab + (bb - ab) * f));
    }

    private float dp(float v) {
        return NovaTheme.dp(getContext(), v);
    }

    // Small alias so drawFlows can use a plain Map without extra imports churn.
    private static final class HashMapCompat<K, V> extends java.util.HashMap<K, V> { }
}
