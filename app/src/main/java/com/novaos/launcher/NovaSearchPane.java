package com.novaos.launcher;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Built-in web search: DuckDuckGo lite/HTML results rendered natively. */
final class NovaSearchPane extends NovaToolPane {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final EditText queryInput;
    private final TextView status;
    private final LinearLayout results;
    private int searchGen;

    private static final class Result {
        String title;
        String url;
        String snippet;
    }

    NovaSearchPane(Context context) {
        super(context);

        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(10), dp(12), dp(12));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout toolbar = row();
        queryInput = new EditText(context);
        queryInput.setSingleLine(true);
        queryInput.setHint("Search the web");
        queryInput.setTextColor(NovaTheme.TEXT);
        queryInput.setHintTextColor(NovaTheme.DIM);
        queryInput.setTextSize(14f);
        queryInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        queryInput.setBackground(cell(12));
        queryInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        toolbar.addView(queryInput, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = deskButton("Search", true);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        goLp.leftMargin = dp(8);
        toolbar.addView(go, goLp);
        page.addView(toolbar);
        go.setOnClickListener(v -> search());
        queryInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                search();
                return true;
            }
            return false;
        });

        status = text("Results open in your browser. No tracking by NOVA.", 11f, NovaTheme.DIM);
        status.setPadding(dp(4), dp(8), dp(4), dp(4));
        page.addView(status);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        results = new LinearLayout(context);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(0, dp(4), 0, dp(10));
        scroll.addView(results, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = text("Try a place, a song, how things work\u2026", 12.5f, NovaTheme.DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(16), dp(20), dp(16), dp(20));
        results.addView(hint);
    }

    private void search() {
        String query = queryInput.getText().toString().trim();
        if (query.isEmpty()) return;
        final int gen = ++searchGen;
        status.setText("Searching\u2026");
        results.removeAllViews();
        IO.execute(() -> {
            List<Result> found = fetchLite(query);
            if (found.isEmpty()) found = fetchHtml(query);
            final List<Result> out = found;
            main.post(() -> {
                if (gen != searchGen || !isAttachedToWindow()) return;
                showResults(query, out);
            });
        });
    }

    private void showResults(String query, List<Result> found) {
        results.removeAllViews();
        if (found.isEmpty()) {
            status.setText("No results for \u201c" + query + "\u201d");
            TextView empty = text("DuckDuckGo returned nothing readable. "
                    + "Check the connection and try again.", 12.5f, NovaTheme.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(20), dp(16), dp(20));
            results.addView(empty);
            return;
        }
        status.setText(found.size() + (found.size() == 1 ? " result" : " results")
                + " · DuckDuckGo");
        for (Result result : found) {
            LinearLayout rowItem = new LinearLayout(context);
            rowItem.setOrientation(LinearLayout.VERTICAL);
            rowItem.setPadding(dp(12), dp(9), dp(12), dp(9));
            rowItem.setBackground(cell(12));
            rowItem.setClickable(true);
            rowItem.setFocusable(true);
            TextView title = text(result.title, 13.5f, NovaTheme.TEXT);
            title.setTypeface(NovaType.strong());
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            rowItem.addView(title);
            if (result.snippet != null && !result.snippet.isEmpty()) {
                TextView snippet = text(result.snippet, 11.5f, NovaTheme.DIM);
                snippet.setMaxLines(2);
                snippet.setEllipsize(TextUtils.TruncateAt.END);
                snippet.setPadding(0, dp(3), 0, 0);
                rowItem.addView(snippet);
            }
            TextView url = text(result.url, 10.5f, NovaTheme.ACCENT);
            url.setSingleLine(true);
            url.setEllipsize(TextUtils.TruncateAt.START);
            url.setPadding(0, dp(3), 0, 0);
            rowItem.addView(url);
            Motion.applyPressSoft(rowItem);
            rowItem.setOnClickListener(v -> openUrl(result.url));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            results.addView(rowItem, lp);
        }
    }

    private void openUrl(String url) {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(view);
        } catch (RuntimeException ex) {
            toast("No browser can open that link");
        }
    }

    private List<Result> fetchLite(String query) {
        String html = fetch("https://lite.duckduckgo.com/lite/?q=" + enc(query));
        List<Result> out = new ArrayList<>();
        if (html == null) return out;
        Pattern link = Pattern.compile(
                "href=\"//duckduckgo\\.com/l/\\?uddg=([^&\"]+)[^\"]*\"[^>]*>(.*?)</a>",
                Pattern.DOTALL);
        Matcher m = link.matcher(html);
        while (m.find() && out.size() < 30) {
            Result r = new Result();
            try {
                r.url = URLDecoder.decode(m.group(1), "UTF-8");
            } catch (Exception e) {
                continue;
            }
            r.title = clean(m.group(2));
            if (r.title.isEmpty() || r.url == null) continue;
            int from = m.end();
            int to = html.indexOf("href=\"//duckduckgo.com/l/?uddg=", from);
            String segment = to >= 0 ? html.substring(from, to) : html.substring(from);
            int snip = segment.indexOf("result-snippet");
            if (snip >= 0) {
                int start = segment.indexOf('>', snip);
                int end = segment.indexOf('<', start + 1);
                if (start >= 0 && end > start) {
                    r.snippet = clean(segment.substring(start + 1, end));
                }
            }
            out.add(r);
        }
        return out;
    }

    private List<Result> fetchHtml(String query) {
        String html = fetch("https://html.duckduckgo.com/html/?q=" + enc(query));
        List<Result> out = new ArrayList<>();
        if (html == null) return out;
        Pattern link = Pattern.compile(
                "class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
        Matcher m = link.matcher(html);
        while (m.find() && out.size() < 30) {
            Result r = new Result();
            String href = m.group(1);
            int uddg = href.indexOf("uddg=");
            if (href.startsWith("//")) href = "https:" + href;
            if (uddg >= 0) {
                String encoded = href.substring(uddg + 5);
                int amp = encoded.indexOf('&');
                if (amp >= 0) encoded = encoded.substring(0, amp);
                try {
                    href = URLDecoder.decode(encoded, "UTF-8");
                } catch (Exception ignored) { }
            }
            r.url = href;
            r.title = clean(m.group(2));
            if (r.title.isEmpty()) continue;
            int snipAt = html.indexOf("result__snippet", m.end());
            if (snipAt >= 0 && snipAt - m.end() < 2000) {
                int start = html.indexOf('>', snipAt);
                int end = html.indexOf('<', start + 1);
                if (start >= 0 && end > start) {
                    r.snippet = clean(html.substring(start + 1, end));
                }
            }
            out.add(r);
        }
        return out;
    }

    private String fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 NovaSearch");
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder body = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    body.append(buf, 0, read);
                    if (body.length() > 600_000) break;
                }
                return body.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String enc(String query) {
        try {
            return java.net.URLEncoder.encode(query, "UTF-8");
        } catch (Exception e) {
            return query;
        }
    }

    private static String clean(String html) {
        if (html == null) return "";
        String text = html.replaceAll("<[^>]+>", "");
        text = text.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ");
        return text.trim().replaceAll("\\s+", " ");
    }
}
