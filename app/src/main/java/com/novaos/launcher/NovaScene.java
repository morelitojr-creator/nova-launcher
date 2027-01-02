package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.text.format.DateFormat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * NOVA scene: one tiny declarative JSON format drawn by one Canvas engine, used for home widgets,
 * live (idle) wallpapers and interactive wallpapers. No bitmaps, no WebView, no scripts: a scene
 * is a handful of layers so it costs almost no RAM and only draws at a low frame rate while visible.
 * The full format is documented in assets/scenes/FORMAT.md.
 */
final class NovaScene {
    static final int MAX_BYTES = 64 * 1024;
    static final int MAX_LAYERS = 24;
    static final int MAX_COUNT = 160;

    final String id;
    final String name;
    final String type; // widget | wallpaper
    final boolean interactive;
    final int wDp;
    final int hDp;
    final int fps;
    final int bg;
    final List<Layer> layers = new ArrayList<>();

    private NovaScene(String id, JSONObject o) throws JSONException {
        this.id = id;
        if (o.optInt("nova", 0) != 1) throw new JSONException("not a NOVA scene");
        name = clean(o.optString("name", id), 40);
        String t = o.optString("type", "widget");
        type = t.equals("wallpaper") ? "wallpaper" : "widget";
        interactive = o.optBoolean("interactive", false);
        wDp = clamp(o.optInt("w", 160), 60, 360);
        hDp = clamp(o.optInt("h", 84), 40, 240);
        fps = clamp(o.optInt("fps", type.equals("wallpaper") ? 24 : 15), 1, 30);
        bg = color(o.optString("bg", "#00000000"), 0);
        JSONArray arr = o.optJSONArray("layers");
        if (arr == null) throw new JSONException("no layers");
        for (int i = 0; i < arr.length() && i < MAX_LAYERS; i++) {
            JSONObject l = arr.optJSONObject(i);
            if (l == null) continue;
            Layer layer = makeLayer(l);
            if (layer != null) layers.add(layer);
        }
        if (layers.isEmpty()) throw new JSONException("no usable layers");
    }

    static NovaScene parse(String id, String json) throws JSONException {
        if (json == null || json.length() > MAX_BYTES) throw new JSONException("too large");
        return new NovaScene(id, new JSONObject(json));
    }

    // ---------------------------------------------------------------- helpers

    private static String clean(String s, int max) {
        if (s == null) return "";
        s = s.replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (s.length() > max) s = s.substring(0, max);
        return s.isEmpty() ? "Scene" : s;
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    static int color(String s, int def) {
        try { return Color.parseColor(s); } catch (RuntimeException e) { return def; }
    }

    /** A number that can breathe: plain number, or {"v":0.5,"sin":[amp,hz,phase]}. */
    static final class Val {
        final float base;
        final float amp;
        final float hz;
        final float phase;

        Val(Object raw, float def) {
            float b = def, a = 0f, h = 0f, p = 0f;
            if (raw instanceof Number) {
                b = ((Number) raw).floatValue();
            } else if (raw instanceof JSONObject) {
                JSONObject o = (JSONObject) raw;
                b = (float) o.optDouble("v", def);
                JSONArray s = o.optJSONArray("sin");
                if (s != null && s.length() >= 2) {
                    a = (float) s.optDouble(0, 0);
                    h = (float) s.optDouble(1, 0);
                    p = (float) s.optDouble(2, 0);
                }
            }
            base = b; amp = a; hz = h; phase = p;
        }

        float at(float t) {
            return amp == 0f ? base : base + amp * (float) Math.sin((t * hz + phase) * 6.2831853f);
        }
    }

    private static Val val(JSONObject o, String k, float def) {
        return new Val(o.opt(k), def);
    }

    // ---------------------------------------------------------------- runtime state

    /** Shared per-frame state handed to every layer. */
    static final class Env {
        float w, h, t, dt, density;
        float tx, ty;
        boolean down;
        float foodX, foodY;
        int foodSeq;
        int breedSeq, eggSeq;
        float eggX, eggY;
        android.content.Context ctx;
        float battery = 1f;
        String time = "", date = "", hour = "", minute = "", batteryText = "";
        final Random rnd = new Random();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final RectF rect = new RectF();
        long lastClockMs = -100000L, lastBatMs = -100000L;

        void refresh(Context c, long now) {
            ctx = c;
            if (now - lastClockMs >= 1000L) {
                lastClockMs = now;
                Date d = new Date(now);
                boolean h24 = DateFormat.is24HourFormat(c);
                time = DateFormat.format(h24 ? "HH:mm" : "h:mm", d).toString();
                date = DateFormat.format("EEE, d MMM", d).toString();
                hour = DateFormat.format(h24 ? "HH" : "h", d).toString();
                minute = DateFormat.format("mm", d).toString();
            }
            if (now - lastBatMs >= 30000L) {
                lastBatMs = now;
                try {
                    Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (i != null) {
                        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                        if (level >= 0 && scale > 0) battery = level / (float) scale;
                    }
                } catch (RuntimeException ignored) { }
                batteryText = Math.round(battery * 100f) + "%";
            }
        }

        String fill(String s) {
            if (s.indexOf('{') < 0) return s;
            return s.replace("{time}", time).replace("{date}", date).replace("{hour}", hour)
                    .replace("{minute}", minute).replace("{battery}", batteryText);
        }
    }

    abstract static class Layer {
        abstract void draw(Canvas c, Env e);
    }

    // ---------------------------------------------------------------- layer factory

    private static Layer makeLayer(JSONObject o) {
        String t = o.optString("t", "");
        switch (t) {
            case "text": return new TextLayer(o);
            case "rect": return new RectLayer(o);
            case "circle": return new CircleLayer(o);
            case "ring": return new RingLayer(o);
            case "wave": return new WaveLayer(o);
            case "rain": return new RainLayer(o);
            case "particles": return new ParticleLayer(o);
            case "fish": return new FishLayer(o);
            case "coral": return new CoralLayer(o);
            case "rays": return new RaysLayer(o);
            default: return null;
        }
    }

    private static Typeface face(String f) {
        if ("thin".equals(f)) return Typeface.create("sans-serif-thin", Typeface.NORMAL);
        if ("light".equals(f)) return Typeface.create("sans-serif-light", Typeface.NORMAL);
        if ("bold".equals(f)) return Typeface.create("sans-serif", Typeface.BOLD);
        if ("mono".equals(f)) return Typeface.MONOSPACE;
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    private static int alpha(int color, float a) {
        int na = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * a)));
        return (color & 0x00FFFFFF) | (na << 24);
    }

    // ---------------------------------------------------------------- layers

    static final class TextLayer extends Layer {
        final String text; final Val x, y, size, op; final int color; final Typeface tf;
        final Paint.Align align; final boolean shadow;
        TextLayer(JSONObject o) {
            text = o.optString("text", "");
            x = val(o, "x", 0.5f); y = val(o, "y", 0.5f); size = val(o, "size", 0.3f);
            op = val(o, "opacity", 1f);
            color = color(o.optString("color", "#FFFFFF"), Color.WHITE);
            tf = face(o.optString("font", "regular"));
            String a = o.optString("align", "center");
            align = a.equals("left") ? Paint.Align.LEFT : a.equals("right") ? Paint.Align.RIGHT : Paint.Align.CENTER;
            shadow = o.optBoolean("shadow", true);
        }
        @Override void draw(Canvas c, Env e) {
            Paint p = e.paint;
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(tf);
            p.setTextAlign(align);
            p.setTextSize(Math.max(4f, size.at(e.t) * e.h));
            p.setColor(alpha(color, op.at(e.t)));
            if (shadow) p.setShadowLayer(3f * e.density, 0, e.density, 0x66000000);
            // vertical centre the baseline on y
            float base = y.at(e.t) * e.h - (p.ascent() + p.descent()) / 2f;
            c.drawText(e.fill(text), x.at(e.t) * e.w, base, p);
            p.clearShadowLayer();
        }
    }

    static final class RectLayer extends Layer {
        final Val x, y, w, h, r, op; final int color;
        RectLayer(JSONObject o) {
            x = val(o, "x", 0.5f); y = val(o, "y", 0.5f); w = val(o, "w", 0.5f); h = val(o, "h", 0.2f);
            r = val(o, "r", 0f); op = val(o, "opacity", 1f);
            color = color(o.optString("color", "#33FFFFFF"), 0x33FFFFFF);
        }
        @Override void draw(Canvas c, Env e) {
            float cx = x.at(e.t) * e.w, cy = y.at(e.t) * e.h;
            float hw = w.at(e.t) * e.w / 2f, hh = h.at(e.t) * e.h / 2f;
            e.rect.set(cx - hw, cy - hh, cx + hw, cy + hh);
            e.paint.setStyle(Paint.Style.FILL);
            e.paint.setColor(alpha(color, op.at(e.t)));
            float rr = r.at(e.t) * Math.min(e.w, e.h);
            c.drawRoundRect(e.rect, rr, rr, e.paint);
        }
    }

    static final class CircleLayer extends Layer {
        final Val x, y, r, op; final int color;
        CircleLayer(JSONObject o) {
            x = val(o, "x", 0.5f); y = val(o, "y", 0.5f); r = val(o, "r", 0.2f);
            op = val(o, "opacity", 1f);
            color = color(o.optString("color", "#33FFFFFF"), 0x33FFFFFF);
        }
        @Override void draw(Canvas c, Env e) {
            e.paint.setStyle(Paint.Style.FILL);
            e.paint.setColor(alpha(color, op.at(e.t)));
            c.drawCircle(x.at(e.t) * e.w, y.at(e.t) * e.h,
                    Math.max(0f, r.at(e.t)) * Math.min(e.w, e.h), e.paint);
        }
    }

    static final class RingLayer extends Layer {
        final Val x, y, r, width; final int color, track; final String bind; final Val fixed;
        RingLayer(JSONObject o) {
            x = val(o, "x", 0.5f); y = val(o, "y", 0.5f); r = val(o, "r", 0.35f);
            width = val(o, "width", 0.06f);
            color = color(o.optString("color", "#FFB224"), 0xFFFFB224);
            track = color(o.optString("track", "#22FFFFFF"), 0x22FFFFFF);
            bind = o.optString("bind", "");
            fixed = val(o, "value", 1f);
        }
        @Override void draw(Canvas c, Env e) {
            float v = bind.equals("battery") ? e.battery : fixed.at(e.t);
            v = Math.max(0f, Math.min(1f, v));
            float m = Math.min(e.w, e.h);
            float rad = r.at(e.t) * m;
            float sw = Math.max(1f, width.at(e.t) * m);
            float cx = x.at(e.t) * e.w, cy = y.at(e.t) * e.h;
            e.rect.set(cx - rad, cy - rad, cx + rad, cy + rad);
            e.paint.setStyle(Paint.Style.STROKE);
            e.paint.setStrokeCap(Paint.Cap.ROUND);
            e.paint.setStrokeWidth(sw);
            e.paint.setColor(track);
            c.drawArc(e.rect, 0, 360, false, e.paint);
            e.paint.setColor(color);
            c.drawArc(e.rect, -90, 360f * v, false, e.paint);
            e.paint.setStyle(Paint.Style.FILL);
        }
    }

    static final class WaveLayer extends Layer {
        final Val y, amp, speed, freq, op; final int color;
        WaveLayer(JSONObject o) {
            y = val(o, "y", 0.7f); amp = val(o, "amp", 0.05f); speed = val(o, "speed", 0.3f);
            freq = val(o, "freq", 1.5f); op = val(o, "opacity", 1f);
            color = color(o.optString("color", "#4437A0FF"), 0x4437A0FF);
        }
        @Override void draw(Canvas c, Env e) {
            Path p = e.path;
            p.reset();
            float base = y.at(e.t) * e.h, a = amp.at(e.t) * e.h;
            float f = freq.at(e.t) * 6.2831853f / Math.max(1f, e.w);
            float ph = e.t * speed.at(e.t) * 6.2831853f;
            float step = Math.max(6f, e.w / 40f);
            p.moveTo(0, e.h);
            for (float px = 0; px <= e.w + step; px += step) {
                p.lineTo(px, base + a * (float) Math.sin(px * f + ph));
            }
            p.lineTo(e.w, e.h);
            p.close();
            e.paint.setStyle(Paint.Style.FILL);
            e.paint.setColor(alpha(color, op.at(e.t)));
            c.drawPath(p, e.paint);
        }
    }

    /** Falling glyph columns (matrix rain). */
    static final class RainLayer extends Layer {
        final char[] chars; final int cols; final float size, speed; final int color; final int trail;
        float[] pos; float[] spd; char[] glyph; boolean ready;
        RainLayer(JSONObject o) {
            String s = o.optString("chars", "01");
            chars = (s.isEmpty() ? "01" : s).toCharArray();
            cols = clamp(o.optInt("count", 24), 1, MAX_COUNT);
            size = (float) o.optDouble("size", 0.05);
            speed = (float) o.optDouble("speed", 0.25);
            trail = clamp(o.optInt("trail", 8), 1, 16);
            color = color(o.optString("color", "#00FF9C"), 0xFF00FF9C);
        }
        @Override void draw(Canvas c, Env e) {
            if (!ready) {
                pos = new float[cols]; spd = new float[cols]; glyph = new char[cols * trail];
                for (int i = 0; i < cols; i++) {
                    pos[i] = e.rnd.nextFloat();
                    spd[i] = 0.5f + e.rnd.nextFloat();
                }
                for (int i = 0; i < glyph.length; i++) glyph[i] = chars[e.rnd.nextInt(chars.length)];
                ready = true;
            }
            float ts = Math.max(6f, size * e.h);
            Paint p = e.paint;
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(ts);
            float colW = e.w / cols;
            for (int i = 0; i < cols; i++) {
                float x = colW * (i + 0.5f);
                float boost = 1f;
                if (e.down && Math.abs(e.tx - x) < colW * 2f) boost = 3f;
                pos[i] += e.dt * speed * spd[i] * boost;
                if (pos[i] > 1f + trail * ts / e.h) {
                    pos[i] = -e.rnd.nextFloat() * 0.3f;
                    spd[i] = 0.5f + e.rnd.nextFloat();
                }
                if (e.rnd.nextInt(6) == 0) {
                    glyph[i * trail + e.rnd.nextInt(trail)] = chars[e.rnd.nextInt(chars.length)];
                }
                float headY = pos[i] * e.h;
                for (int k = 0; k < trail; k++) {
                    float y = headY - k * ts;
                    if (y < -ts || y > e.h + ts) continue;
                    float fade = 1f - k / (float) trail;
                    p.setColor(alpha(color, k == 0 ? 1f : fade * 0.7f));
                    c.drawText(glyph, i * trail + k, 1, x, y, p);
                }
            }
        }
    }

    /** Drifting dots; may react to touch (repel / attract). */
    static final class ParticleLayer extends Layer {
        final int n; final float size, speed; final int color; final String touch;
        final boolean rise;
        float[] x, y, vx, vy; boolean ready;
        ParticleLayer(JSONObject o) {
            n = clamp(o.optInt("count", 30), 1, MAX_COUNT);
            size = (float) o.optDouble("size", 0.012);
            speed = (float) o.optDouble("speed", 0.05);
            color = color(o.optString("color", "#FFFFFF"), Color.WHITE);
            touch = o.optString("touch", "none");
            rise = o.optBoolean("rise", false);
        }
        @Override void draw(Canvas c, Env e) {
            if (!ready) {
                x = new float[n]; y = new float[n]; vx = new float[n]; vy = new float[n];
                for (int i = 0; i < n; i++) {
                    x[i] = e.rnd.nextFloat() * e.w; y[i] = e.rnd.nextFloat() * e.h;
                    double a = e.rnd.nextDouble() * 6.2831853;
                    float s = speed * e.h * (0.4f + e.rnd.nextFloat());
                    if (rise) {
                        vx[i] = (float) (e.rnd.nextFloat() - 0.5f) * s * 0.4f;
                        vy[i] = -s * (0.7f + e.rnd.nextFloat() * 0.7f);
                    } else {
                        vx[i] = (float) Math.cos(a) * s; vy[i] = (float) Math.sin(a) * s;
                    }
                }
                ready = true;
            }
            float r = Math.max(1f, size * Math.min(e.w, e.h));
            float reach = 0.25f * Math.min(e.w, e.h);
            boolean react = e.down && !touch.equals("none");
            e.paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < n; i++) {
                if (react) {
                    float dx = x[i] - e.tx, dy = y[i] - e.ty;
                    float d2 = dx * dx + dy * dy;
                    if (d2 < reach * reach && d2 > 1f) {
                        float d = (float) Math.sqrt(d2);
                        float f = (1f - d / reach) * 900f * e.dt * (touch.equals("attract") ? -1f : 1f);
                        vx[i] += dx / d * f; vy[i] += dy / d * f;
                    }
                }
                vx[i] *= 0.995f; vy[i] *= 0.995f;
                if (rise) vy[i] = Math.max(-e.h * 0.06f, vy[i] - e.h * 0.004f * e.dt);
                x[i] += vx[i] * e.dt; y[i] += vy[i] * e.dt;
                if (x[i] < 0) x[i] += e.w; else if (x[i] > e.w) x[i] -= e.w;
                if (y[i] < 0) y[i] += e.h; else if (y[i] > e.h) y[i] -= e.h;
                e.paint.setColor(alpha(color, 0.35f + 0.65f * ((i % 5) / 4f)));
                c.drawCircle(x[i], y[i], r, e.paint);
            }
        }
    }

    /** A school of fish drawn out of letters and numbers. Touch scatters or attracts them. */
    static final class FishLayer extends Layer {
        final int n, segs; final float size, speed; final int color; final char[] chars; final String touch;
        float[][] sx, sy; float[] ang, spd; char[][] glyph; boolean ready;
        int count;
        float[] stage;
        float[] eggX = new float[16], eggY = new float[16], eggLife = new float[16];
        boolean[] eggAlive = new boolean[16];
        int eggNext, lastBreedSeq = -1, lastEggSeq = -1;
        float[] foodX = new float[32], foodY = new float[32], foodLife = new float[32];
        boolean[] foodAlive = new boolean[32];
        int foodNext, lastFoodSeq = -1, points;
        boolean pointsLoaded, pointsDirty;
        long lastSaveMs;
        FishLayer(JSONObject o) {
            n = clamp(o.optInt("count", 6), 1, 40);
            segs = clamp(o.optInt("length", 7), 2, 14);
            size = (float) o.optDouble("size", 0.05);
            speed = (float) o.optDouble("speed", 0.12);
            String s = o.optString("chars", "0123456789ABCDEF");
            chars = (s.isEmpty() ? "01" : s).toCharArray();
            color = color(o.optString("color", "#7FE8FF"), 0xFF7FE8FF);
            touch = o.optString("touch", "flee");
        }
        @Override void draw(Canvas c, Env e) {
            // Rotation-invariant reference (sqrt of area, calibrated so
            // portrait looks as before): glyph size/speed stay constant
            // when the phone turns landscape, instead of shrinking with h.
            float ref = (float) Math.sqrt(Math.max(1f, e.w * e.h)) * 1.196f;
            float ts = Math.max(6f, size * ref);
            float gap = ts * 0.62f;
            if (!ready) {
                sx = new float[40][segs]; sy = new float[40][segs]; ang = new float[40]; spd = new float[40];
                glyph = new char[40][segs];
                stage = new float[40];
                count = n;
                for (int i = 0; i < 40; i++) stage[i] = 0.15f + e.rnd.nextFloat() * 0.55f;
                for (int i = 0; i < count; i++) {
                    float hx = e.rnd.nextFloat() * e.w, hy = e.rnd.nextFloat() * e.h;
                    ang[i] = e.rnd.nextFloat() * 6.2831853f;
                    spd[i] = 0.7f + e.rnd.nextFloat() * 0.6f;
                    for (int k = 0; k < segs; k++) {
                        sx[i][k] = hx - (float) Math.cos(ang[i]) * gap * k;
                        sy[i][k] = hy - (float) Math.sin(ang[i]) * gap * k;
                        glyph[i][k] = chars[e.rnd.nextInt(chars.length)];
                    }
                }
                ready = true;
            }
            if (!pointsLoaded && e.ctx != null) {
                points = e.ctx.getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE)
                        .getInt("fish_points", 0);
                pointsLoaded = true;
            }
            if (e.foodSeq != lastFoodSeq) {
                lastFoodSeq = e.foodSeq;
                for (int k = 0; k < 10; k++) {
                    int idx = foodNext++ & 31;
                    foodX[idx] = e.foodX + (e.rnd.nextFloat() - 0.5f) * ref * 0.06f;
                    foodY[idx] = e.foodY + (e.rnd.nextFloat() - 0.5f) * ref * 0.03f;
                    foodLife[idx] = 6f;
                    foodAlive[idx] = true;
                }
            }
            Paint p = e.paint;
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextAlign(Paint.Align.CENTER);
            float v = speed * ref;
            if (e.breedSeq != lastBreedSeq) {
                lastBreedSeq = e.breedSeq;
                float bestD = Float.MAX_VALUE;
                int ba = -1, bb = -1;
                for (int a = 0; a < count; a++) {
                    if (stage[a] < 0.95f) continue;
                    for (int b = a + 1; b < count; b++) {
                        if (stage[b] < 0.95f) continue;
                        float dx = sx[a][0] - sx[b][0], dy = sy[a][0] - sy[b][0];
                        float dd = dx * dx + dy * dy;
                        if (dd < bestD) { bestD = dd; ba = a; bb = b; }
                    }
                }
                if (ba >= 0) {
                    spawnEgg((sx[ba][0] + sx[bb][0]) / 2f, (sy[ba][0] + sy[bb][0]) / 2f + ref * 0.02f);
                }
            }
            if (e.eggSeq != lastEggSeq) {
                lastEggSeq = e.eggSeq;
                spawnEgg(e.eggX, e.eggY);
            }
            int dragFish = -1;
            if (e.down && touch.equals("drag")) {
                float best = Float.MAX_VALUE;
                for (int j = 0; j < count; j++) {
                    float ddx = sx[j][0] - e.tx, ddy = sy[j][0] - e.ty;
                    float dd = ddx * ddx + ddy * ddy;
                    if (dd < best) { best = dd; dragFish = j; }
                }
            }
            for (int i = 0; i < count; i++) {
                float hx = sx[i][0], hy = sy[i][0];
                ang[i] += (e.rnd.nextFloat() - 0.5f) * 3f * e.dt
                        + (float) Math.sin(e.t * 1.3f + i) * 0.6f * e.dt;
                float fs = 0.55f + 0.45f * stage[i];
                int foodIdx = -1;
                float foodBest = Float.MAX_VALUE;
                for (int f = 0; f < foodAlive.length; f++) {
                    if (!foodAlive[f]) continue;
                    float fdx = foodX[f] - hx, fdy = foodY[f] - hy;
                    float fd = fdx * fdx + fdy * fdy;
                    if (fd < foodBest) { foodBest = fd; foodIdx = f; }
                }
                boolean chasingFood = foodIdx >= 0 && foodBest < (0.5f * ref) * (0.5f * ref);
                if (chasingFood) {
                    float want = (float) Math.atan2(foodY[foodIdx] - hy, foodX[foodIdx] - hx);
                    ang[i] = turn(ang[i], want, 7f * e.dt);
                } else if (i == dragFish) {
                    float want = (float) Math.atan2(e.ty - hy, e.tx - hx);
                    ang[i] = turn(ang[i], want, 14f * e.dt);
                    float pull = Math.min(1f, 6f * e.dt);
                    hx += (e.tx - hx) * pull;
                    hy += (e.ty - hy) * pull;
                    sx[i][0] = hx; sy[i][0] = hy;
                } else if (e.down && !touch.equals("none") && !touch.equals("drag")) {
                    float dx = hx - e.tx, dy = hy - e.ty;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d < 0.35f * ref && d > 1f) {
                        float away = (float) Math.atan2(dy, dx);
                        float want = touch.equals("attract") ? away + 3.1415927f : away;
                        ang[i] = turn(ang[i], want, 7f * e.dt);
                    }
                }
                float mx = e.w * 0.08f, my = e.h * 0.08f;
                if (hx < mx || hx > e.w - mx || hy < my || hy > e.h - my) {
                    float toC = (float) Math.atan2(e.h / 2f - hy, e.w / 2f - hx);
                    ang[i] = turn(ang[i], toC, 3f * e.dt);
                }
                float s = v * spd[i] * (e.down ? 1.8f : 1f);
                hx += (float) Math.cos(ang[i]) * s * e.dt;
                hy += (float) Math.sin(ang[i]) * s * e.dt;
                sx[i][0] = hx; sy[i][0] = hy;
                if (chasingFood && foodBest < (ts * fs) * (ts * fs)) {
                    foodAlive[foodIdx] = false;
                    if (stage[i] < 1f) {
                        stage[i] = Math.min(1f, stage[i] + 0.22f);
                        points += 2;
                        if (stage[i] >= 1f) points += 25;
                    } else {
                        points += 1;
                    }
                    pointsDirty = true;
                }
                float fgap = gap * fs;
                for (int k = 1; k < segs; k++) {
                    float dx = sx[i][k - 1] - sx[i][k], dy = sy[i][k - 1] - sy[i][k];
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d > fgap) {
                        float f = (d - fgap) / d;
                        sx[i][k] += dx * f; sy[i][k] += dy * f;
                    }
                }
                if (e.rnd.nextInt(40) == 0) glyph[i][e.rnd.nextInt(segs)] = chars[e.rnd.nextInt(chars.length)];
                for (int k = segs - 1; k >= 0; k--) {
                    float body = 1f - Math.abs(k - segs * 0.3f) / segs;
                    p.setTextSize(ts * fs * (k == 0 ? 1.15f : 0.55f + 0.6f * body));
                    p.setColor(alpha(color, k == 0 ? 1f : 0.85f - 0.6f * k / segs));
                    c.drawText(glyph[i], k, 1, sx[i][k], sy[i][k] + ts * 0.3f * fs, p);
                }
            }
            // Eggs wobble, then hatch into a baby fish.
            p.setStyle(Paint.Style.FILL);
            for (int ei2 = 0; ei2 < eggAlive.length; ei2++) {
                if (!eggAlive[ei2]) continue;
                eggLife[ei2] -= e.dt;
                if (eggLife[ei2] <= 0f) {
                    eggAlive[ei2] = false;
                    if (count < 40) {
                        int idx = count++;
                        sx[idx][0] = eggX[ei2]; sy[idx][0] = eggY[ei2];
                        ang[idx] = e.rnd.nextFloat() * 6.2831853f;
                        spd[idx] = 0.7f + e.rnd.nextFloat() * 0.6f;
                        stage[idx] = 0.15f;
                        for (int k = 0; k < segs; k++) {
                            sx[idx][k] = eggX[ei2] - (float) Math.cos(ang[idx]) * gap * k;
                            sy[idx][k] = eggY[ei2] - (float) Math.sin(ang[idx]) * gap * k;
                            glyph[idx][k] = chars[e.rnd.nextInt(chars.length)];
                        }
                        points += 5;
                        pointsDirty = true;
                    }
                    continue;
                }
                float wob = 1f + (float) Math.sin(e.t * 6f + ei2) * 0.08f;
                float er = Math.max(3f, ts * 0.22f * wob);
                p.setColor(alpha(0xFFFFE3B3, 0.9f));
                e.rect.set(eggX[ei2] - er * 0.8f, eggY[ei2] - er, eggX[ei2] + er * 0.8f, eggY[ei2] + er);
                c.drawOval(e.rect, p);
                p.setColor(alpha(color, 0.85f));
                c.drawCircle(eggX[ei2], eggY[ei2], er * 0.38f, p);
            }
            // Food bits sink and fade; gains persist (throttled writes).
            p.setStyle(Paint.Style.FILL);
            for (int f = 0; f < foodAlive.length; f++) {
                if (!foodAlive[f]) continue;
                foodLife[f] -= e.dt;
                foodY[f] += ref * 0.012f * e.dt;
                if (foodLife[f] <= 0f || foodY[f] > e.h * 0.96f) {
                    foodAlive[f] = false;
                    continue;
                }
                p.setColor(alpha(0xFFFFD166, Math.min(1f, foodLife[f] / 2f)));
                c.drawCircle(foodX[f], foodY[f], Math.max(2f, ts * 0.09f), p);
            }
            if (pointsDirty && e.ctx != null) {
                long nowMs = android.os.SystemClock.uptimeMillis();
                if (nowMs - lastSaveMs > 2000L) {
                    lastSaveMs = nowMs;
                    pointsDirty = false;
                    e.ctx.getSharedPreferences("nova_home", android.content.Context.MODE_PRIVATE)
                            .edit().putInt("fish_points", points).apply();
                }
            }
        }
        private void spawnEgg(float x, float y) {
            int idx = eggNext++ & 15;
            eggX[idx] = x;
            eggY[idx] = y;
            eggLife[idx] = 8f;
            eggAlive[idx] = true;
        }

        private static float turn(float a, float target, float maxStep) {
            float d = target - a;
            while (d > 3.1415927f) d -= 6.2831853f;
            while (d < -3.1415927f) d += 6.2831853f;
            return a + Math.max(-maxStep, Math.min(maxStep, d));
        }
    }

    /** Branching corals on rocks along the floor; gentle sway. */
    static final class CoralLayer extends Layer {
        final int n; final float size; final int color, accent;
        float[][] seg; float[] baseX; boolean ready;
        CoralLayer(JSONObject o) {
            n = clamp(o.optInt("count", 4), 1, 8);
            size = (float) o.optDouble("size", 0.16);
            color = color(o.optString("color", "#FF7A59"), 0xFFFF7A59);
            accent = color(o.optString("accent", "#FFB35C"), 0xFFFFB35C);
        }
        @Override void draw(Canvas c, Env e) {
            float coralH = size * e.h;
            if (!ready) {
                java.util.ArrayList<float[]> list = new java.util.ArrayList<>();
                baseX = new float[n];
                for (int i = 0; i < n; i++) {
                    baseX[i] = 0.06f + 0.88f * (n == 1 ? 0.5f : i / (float) (n - 1))
                            + (e.rnd.nextFloat() - 0.5f) * 0.05f;
                    grow(list, 0f, 0f, (e.rnd.nextFloat() - 0.5f) * 0.3f,
                            -(0.35f + e.rnd.nextFloat() * 0.25f), 3, e.rnd);
                }
                seg = list.toArray(new float[0][]);
                ready = true;
            }
            Paint p = e.paint;
            for (int i = 0; i < n; i++) {
                c.save();
                c.translate(baseX[i] * e.w, e.h * 0.97f);
                c.rotate((float) Math.sin(e.t * 0.7f + i * 1.7f) * 0.03f);
                p.setStyle(Paint.Style.FILL);
                p.setColor(alpha(0xFF3A3F46, 0.9f));
                e.rect.set(-coralH * 0.16f, -coralH * 0.05f, coralH * 0.16f, coralH * 0.045f);
                c.drawOval(e.rect, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                for (int k = 0; k < seg.length; k++) {
                    float[] sg = seg[k];
                    p.setColor(alpha(k % 3 == 0 ? accent : color, 0.85f));
                    p.setStrokeWidth(Math.max(1.5f, coralH * 0.035f * sg[4]));
                    c.drawLine(sg[0] * coralH, sg[1] * coralH, sg[2] * coralH, sg[3] * coralH, p);
                }
                c.restore();
            }
            p.setStyle(Paint.Style.FILL);
        }
        private static void grow(java.util.ArrayList<float[]> list, float x, float y,
                                 float dx, float dy, int depth, java.util.Random r) {
            float nx = x + dx, ny = y + dy;
            list.add(new float[]{x, y, nx, ny, depth / 3f});
            if (depth <= 0) return;
            float len = (float) Math.hypot(dx, dy) * 0.72f;
            float ang = (float) Math.atan2(dy, dx);
            grow(list, nx, ny, (float) Math.cos(ang - 0.5f) * len, (float) Math.sin(ang - 0.5f) * len, depth - 1, r);
            grow(list, nx, ny, (float) Math.cos(ang + 0.15f) * len, (float) Math.sin(ang + 0.15f) * len, depth - 1, r);
            if (r.nextFloat() < 0.4f) {
                grow(list, nx, ny, (float) Math.cos(ang + 0.7f) * len, (float) Math.sin(ang + 0.7f) * len, depth - 1, r);
            }
        }
    }

    /** Soft god-ray shafts from the surface, slowly breathing. */
    static final class RaysLayer extends Layer {
        final int n; final float speed; final int color;
        float[] rx; boolean ready;
        RaysLayer(JSONObject o) {
            n = clamp(o.optInt("count", 4), 1, 8);
            speed = (float) o.optDouble("speed", 0.05);
            color = color(o.optString("color", "#33BFE3FF"), 0x33BFE3FF);
        }
        @Override void draw(Canvas c, Env e) {
            if (!ready) {
                rx = new float[n];
                for (int i = 0; i < n; i++) rx[i] = 0.08f + 0.84f * e.rnd.nextFloat();
                ready = true;
            }
            Paint p = e.paint;
            p.setStyle(Paint.Style.FILL);
            Path path = e.path;
            for (int i = 0; i < n; i++) {
                float breathe = 0.5f + 0.5f * (float) Math.sin(e.t * speed * 6.2831853f + i * 1.9f);
                float x0 = rx[i] * e.w;
                float wTop = e.w * 0.022f, slant = e.w * 0.07f;
                path.reset();
                path.moveTo(x0 - wTop, 0);
                path.lineTo(x0 + wTop, 0);
                path.lineTo(x0 + slant + wTop * 2.6f, e.h);
                path.lineTo(x0 + slant - wTop * 2.6f, e.h);
                path.close();
                p.setColor(alpha(color, 0.35f + 0.65f * breathe));
                c.drawPath(path, p);
            }
        }
    }

    static String describe(String id, String json) {
        try { return parse(id, json).name; } catch (JSONException e) { return null; }
    }

    @SuppressWarnings("unused")
    static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
}
