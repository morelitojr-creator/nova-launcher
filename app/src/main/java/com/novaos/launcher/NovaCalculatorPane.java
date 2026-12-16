package com.novaos.launcher;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Calculator with modes modelled on Google Calculator, Samsung
 *  Calculator and Windows Calculator: Standard, Scientific,
 *  Programmer (bases/bitwise), Converter (incl. live currency),
 *  Date calculation and Graphing. One shared history tape. */
final class NovaCalculatorPane extends NovaToolPane {
    private static final String PREFS = "nova_calc";
    private static final int ROSE = 0xFFFFA8B3;

    // key kinds
    private static final int K_DIGIT = 0;
    private static final int K_OP = 1;
    private static final int K_FUNC = 2;
    private static final int K_EQ = 3;
    private static final int K_CLEAR = 4;

    private final Handler main = new Handler(Looper.getMainLooper());

    // display
    private TextView exprView;
    private TextView resultView;
    private LinearLayout progBasesBox;
    private final TextView[] progBaseVals = new TextView[4];
    private final TextView[] progBaseLabs = new TextView[4];

    // mode pages
    private LinearLayout stdPage;
    private LinearLayout sciPad;
    private LinearLayout progPage;
    private LinearLayout convPage;
    private LinearLayout datePage;
    private LinearLayout graphPage;
    private LinearLayout displayCard;
    private final TextView[] modeBtns = new TextView[6];
    private int modeIndex;

    // standard/scientific state
    private final StringBuilder expr = new StringBuilder();
    private boolean evaluated;
    private boolean degrees = true;
    private boolean sciInv;
    private double lastPreviewValue;
    private boolean hasPreview;
    private double memValue;
    private boolean memHas;
    private TextView sciDegBtn;
    private TextView sciInvBtn;
    private final TextView[] sciTrigBtns = new TextView[3];
    private TextView sciLnBtn;
    private TextView sciLogBtn;
    private TextView sciRootBtn;
    private TextView sciSqBtn;
    private TextView sciCbrtBtn;
    private final TextView[] memBtns = new TextView[5];

    // programmer state
    private int progBase = 10;
    private int progWidth = 32;
    private long progAcc;
    private String progEntry = "";
    private int progOp; // 0 none 1 AND 2 OR 3 XOR 4 ADD 5 SUB 6 MUL 7 DIV 8 MOD 9 SHL 10 SHR 11 ROL 12 ROR
    private boolean progError;
    private LinearLayout progBitsBox;
    private final java.util.Map<Integer, TextView> progBitBtns = new HashMap<>();
    private final java.util.Map<String, TextView> progDigitBtns = new HashMap<>();
    private final TextView[] progWidthBtns = new TextView[4];

    // converter state
    private int convCatIdx;
    private int convFromIdx;
    private int convToIdx;
    private String convInput = "";
    private TextView convFromBtn;
    private TextView convToBtn;
    private TextView convFromVal;
    private TextView convToVal;
    private TextView convStatus;
    private LinearLayout convCatRow;
    private java.util.Map<String, Double> fxRates;
    private long fxTime;
    private boolean fxLoading;
    private FrameLayout unitPicker;
    private LinearLayout unitPickerList;
    private TextView unitPickerTitle;
    private boolean pickerForFrom;

    // date state
    private LocalDate dateA = LocalDate.now();
    private LocalDate dateB = LocalDate.now().plusDays(30);
    private LocalDate dateBase = LocalDate.now();
    private int addDays;
    private boolean dateAddMode;
    private TextView dateABtn;
    private TextView dateBBtn;
    private TextView dateBaseBtn;
    private TextView dateDiffBig;
    private TextView dateDiffSub;
    private TextView dateAddValue;
    private TextView dateAddResult;
    private LinearLayout dateDiffBox;
    private LinearLayout dateAddBox;
    private TextView dateDiffSeg;
    private TextView dateAddSeg;

    // graph state
    private EditText graphInput;
    private GraphView graphView;
    private int graphGen;
    private final Runnable graphTask = this::computeGraph;

    // history sheet
    private FrameLayout historySheet;
    private LinearLayout historyList;

    private static final class UnitDef {
        final String name;
        final String sym;
        final double factor;
        UnitDef(String n, String s, double f) {
            name = n;
            sym = s;
            factor = f;
        }
    }

    private static final class Category {
        final String name;
        final int kind; // 0 linear, 1 temp, 2 fuel, 3 currency
        final UnitDef[] units;
        Category(String n, int k, UnitDef[] u) {
            name = n;
            kind = k;
            units = u;
        }
    }

    private static UnitDef u(String n, String s, double f) {
        return new UnitDef(n, s, f);
    }

    private static final String[][] CURRENCIES = {
            {"USD", "US Dollar", "US"}, {"EUR", "Euro", "EU"},
            {"GBP", "British Pound", "GB"}, {"JPY", "Japanese Yen", "JP"},
            {"AUD", "Australian Dollar", "AU"}, {"CAD", "Canadian Dollar", "CA"},
            {"CHF", "Swiss Franc", "CH"}, {"CNY", "Chinese Yuan", "CN"},
            {"INR", "Indian Rupee", "IN"}, {"PHP", "Philippine Peso", "PH"},
            {"BRL", "Brazilian Real", "BR"}, {"KRW", "South Korean Won", "KR"},
            {"MXN", "Mexican Peso", "MX"}, {"ZAR", "South African Rand", "ZA"},
            {"SEK", "Swedish Krona", "SE"}, {"NOK", "Norwegian Krone", "NO"},
            {"DKK", "Danish Krone", "DK"}, {"NZD", "New Zealand Dollar", "NZ"},
            {"SGD", "Singapore Dollar", "SG"}, {"HKD", "Hong Kong Dollar", "HK"},
            {"PLN", "Polish Zloty", "PL"}, {"TRY", "Turkish Lira", "TR"},
            {"THB", "Thai Baht", "TH"}, {"IDR", "Indonesian Rupiah", "ID"},
            {"AED", "UAE Dirham", "AE"}, {"SAR", "Saudi Riyal", "SA"},
            {"RUB", "Russian Ruble", "RU"}, {"UAH", "Ukrainian Hryvnia", "UA"},
    };

    private static final Category[] CATEGORIES = buildCategories();

    private static Category[] buildCategories() {
        List<Category> out = new ArrayList<>();
        out.add(new Category("Length", 0, new UnitDef[]{
                u("Kilometer", "km", 1000), u("Meter", "m", 1), u("Centimeter", "cm", 0.01),
                u("Millimeter", "mm", 0.001), u("Mile", "mi", 1609.344), u("Yard", "yd", 0.9144),
                u("Foot", "ft", 0.3048), u("Inch", "in", 0.0254),
                u("Nautical mile", "nmi", 1852)}));
        out.add(new Category("Weight", 0, new UnitDef[]{
                u("Kilogram", "kg", 1), u("Gram", "g", 0.001), u("Milligram", "mg", 1e-6),
                u("Tonne", "t", 1000), u("Pound", "lb", 0.45359237),
                u("Ounce", "oz", 0.028349523125)}));
        out.add(new Category("Temperature", 1, new UnitDef[]{
                u("Celsius", "\u00b0C", 0), u("Fahrenheit", "\u00b0F", 0), u("Kelvin", "K", 0)}));
        out.add(new Category("Volume", 0, new UnitDef[]{
                u("Liter", "L", 1), u("Milliliter", "mL", 0.001), u("Cubic meter", "m\u00b3", 1000),
                u("Cubic centimeter", "cm\u00b3", 0.001), u("US gallon", "gal", 3.785411784),
                u("Imperial gallon", "gal", 4.54609), u("Cubic foot", "ft\u00b3", 28.316846592),
                u("Cubic inch", "in\u00b3", 0.016387064), u("Cup", "cup", 0.2365882365),
                u("Tablespoon", "Tbsp", 0.0147867648)}));
        out.add(new Category("Speed", 0, new UnitDef[]{
                u("Kilometer/hour", "km/h", 0.2777778), u("Meter/sec", "m/s", 1),
                u("Mile/hour", "mph", 0.44704), u("Foot/sec", "ft/s", 0.3048),
                u("Knot", "kn", 0.5144444)}));
        out.add(new Category("Time", 0, new UnitDef[]{
                u("Second", "s", 1), u("Millisecond", "ms", 0.001), u("Minute", "min", 60),
                u("Hour", "h", 3600), u("Day", "d", 86400), u("Week", "wk", 604800)}));
        out.add(new Category("Area", 0, new UnitDef[]{
                u("Square meter", "m\u00b2", 1), u("Square kilometer", "km\u00b2", 1e6),
                u("Square centimeter", "cm\u00b2", 1e-4), u("Square millimeter", "mm\u00b2", 1e-6),
                u("Hectare", "ha", 1e4), u("Square mile", "mi\u00b2", 2589988.110336),
                u("Square foot", "ft\u00b2", 0.09290304), u("Square inch", "in\u00b2", 0.00064516)}));
        out.add(new Category("Data", 0, new UnitDef[]{
                u("Byte", "B", 1), u("Kilobyte", "KB", 1000), u("Megabyte", "MB", 1e6),
                u("Gigabyte", "GB", 1e9), u("Terabyte", "TB", 1e12),
                u("Kibibyte", "KiB", 1024), u("Mebibyte", "MiB", 1048576),
                u("Gibibyte", "GiB", 1073741824)}));
        out.add(new Category("Energy", 0, new UnitDef[]{
                u("Joule", "J", 1), u("Kilojoule", "kJ", 1000), u("Calorie", "cal", 4.184),
                u("Kilocalorie", "kcal", 4184), u("Watt-hour", "Wh", 3600),
                u("Kilowatt-hour", "kWh", 3.6e6), u("BTU", "BTU", 1055.05585),
                u("Foot-pound", "ft\u00b7lb", 1.35581795)}));
        out.add(new Category("Power", 0, new UnitDef[]{
                u("Watt", "W", 1), u("Kilowatt", "kW", 1000), u("Horsepower", "hp", 745.699872),
                u("BTU/hour", "BTU/h", 0.29307107)}));
        out.add(new Category("Pressure", 0, new UnitDef[]{
                u("Pascal", "Pa", 1), u("Kilopascal", "kPa", 1000), u("Bar", "bar", 1e5),
                u("Atmosphere", "atm", 101325), u("PSI", "psi", 6894.75729),
                u("mmHg", "mmHg", 133.322387)}));
        out.add(new Category("Angle", 0, new UnitDef[]{
                u("Degree", "\u00b0", 1), u("Radian", "rad", 57.295779513),
                u("Gridian", "grad", 0.9)}));
        out.add(new Category("Force", 0, new UnitDef[]{
                u("Newton", "N", 1), u("Kilonewton", "kN", 1000),
                u("Pound-force", "lbf", 4.448221615), u("Kilogram-force", "kgf", 9.80665),
                u("Dyne", "dyn", 1e-5)}));
        out.add(new Category("Fuel", 2, new UnitDef[]{
                u("Liter/100km", "L/100km", 0), u("Kilometer/Liter", "km/L", 0),
                u("MPG (US)", "mpg", 0), u("MPG (UK)", "mpg", 0)}));
        UnitDef[] cur = new UnitDef[CURRENCIES.length];
        for (int i = 0; i < CURRENCIES.length; i++) {
            cur[i] = u(CURRENCIES[i][1], CURRENCIES[i][0], 0);
        }
        out.add(new Category("Currency", 3, cur));
        return out.toArray(new Category[0]);
    }

    NovaCalculatorPane(Context context) {
        super(context);
        loadCalcPrefs(context);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(12));
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // mode pills (scrollable)
        android.widget.HorizontalScrollView modeScroll =
                new android.widget.HorizontalScrollView(context);
        modeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout modeRow = row();
        String[] modeNames = {"Standard", "Scientific", "Programmer", "Convert", "Date", "Graph"};
        for (int i = 0; i < modeNames.length; i++) {
            final int idx = i;
            TextView b = deskButton(modeNames[i], false);
            b.setBackground(cell(19));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(104), dp(38));
            if (i > 0) lp.leftMargin = dp(6);
            modeRow.addView(b, lp);
            modeBtns[i] = b;
            b.setOnClickListener(v -> showMode(idx));
        }
        modeScroll.addView(modeRow, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(modeScroll, matchWrap());

        displayCard = buildDisplayCard();
        LinearLayout.LayoutParams dcLp = matchWrap();
        dcLp.topMargin = dp(10);
        root.addView(displayCard, dcLp);

        stdPage = buildStdPage();
        root.addView(stdPage, weightLp());
        progPage = buildProgPage();
        root.addView(progPage, weightLp());
        convPage = buildConvPage();
        root.addView(convPage, weightLp());
        datePage = buildDatePage();
        root.addView(datePage, weightLp());
        graphPage = buildGraphPage();
        root.addView(graphPage, weightLp());

        buildHistorySheet();
        buildUnitPicker();

        if (graphInput != null) graphInput.setText(prefs().getString("graph_eq", "sin(x)"));
        showMode(prefs().getInt("last_mode", 0));
        computeGraph();
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams weightLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(10);
        return lp;
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void loadCalcPrefs(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        degrees = p.getBoolean("degrees", true);
        memHas = p.getBoolean("mem_has", false);
        try {
            memValue = Double.parseDouble(p.getString("mem_value", "0"));
        } catch (RuntimeException ignored) {
            memValue = 0;
        }
        String rates = p.getString("fx_rates", "");
        fxTime = p.getLong("fx_time", 0);
        if (!rates.isEmpty()) parseFxRates(rates);
    }

    private LinearLayout buildDisplayCard() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cell(18));
        card.setPadding(dp(14), dp(10), dp(14), dp(12));

        LinearLayout topRow = row();
        TextView histBtn = text("\u25f7", 18f, NovaTheme.DIM);
        histBtn.setGravity(Gravity.CENTER);
        histBtn.setContentDescription("History");
        histBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        histBtn.setOnClickListener(v -> openHistorySheet());
        topRow.addView(histBtn);
        View spacer = new View(context);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView backBtn = text("\u232b", 18f, NovaTheme.DIM);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setContentDescription("Backspace");
        backBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        topRow.addView(backBtn);
        backBtn.setOnClickListener(v -> {
            if (modeIndex == 2) progBackspace();
            else backspace();
        });
        card.addView(topRow, matchWrap());

        exprView = text("", 17f, NovaTheme.DIM);
        exprView.setGravity(Gravity.END);
        exprView.setSingleLine(true);
        exprView.setEllipsize(TextUtils.TruncateAt.START);
        exprView.setMinHeight(dp(24));
        exprView.setPadding(dp(2), dp(4), dp(2), 0);
        card.addView(exprView, matchWrap());

        resultView = text("0", 42f, NovaTheme.TEXT);
        resultView.setTypeface(NovaType.mono());
        resultView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        resultView.setSingleLine(true);
        resultView.setIncludeFontPadding(false);
        resultView.setPadding(dp(2), dp(2), dp(2), dp(4));
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            resultView.setAutoSizeTextTypeUniformWithConfiguration(
                    20, 42, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        }
        LinearLayout.LayoutParams resLp = matchWrap();
        resLp.height = dp(54);
        card.addView(resultView, resLp);

        progBasesBox = new LinearLayout(context);
        progBasesBox.setOrientation(LinearLayout.VERTICAL);
        progBasesBox.setVisibility(GONE);
        card.addView(progBasesBox, matchWrap());
        String[] baseNames = {"HEX", "DEC", "OCT", "BIN"};
        int[] baseVals = {16, 10, 8, 2};
        for (int i = 0; i < 4; i++) {
            final int base = baseVals[i];
            LinearLayout r = row();
            r.setPadding(dp(4), dp(5), dp(4), dp(5));
            r.setClickable(true);
            TextView lab = text(baseNames[i], 11f, NovaTheme.ACCENT);
            lab.setTypeface(NovaType.strong());
            lab.setPadding(0, 0, dp(8), 0);
            r.addView(lab, new LinearLayout.LayoutParams(dp(44), -1));
            progBaseLabs[i] = lab;
            TextView val = text("", 15f, NovaTheme.TEXT);
            val.setTypeface(NovaType.mono());
            val.setSingleLine(true);
            val.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(val, new LinearLayout.LayoutParams(0, -1, 1f));
            progBaseVals[i] = val;
            r.setOnClickListener(v -> setProgBase(base));
            progBasesBox.addView(r);
        }
        return card;
    }

    private void showMode(int idx) {
        modeIndex = idx;
        prefs().edit().putInt("last_mode", idx).apply();
        for (int i = 0; i < modeBtns.length; i++) {
            boolean on = i == idx;
            modeBtns[i].setBackground(on ? accent(19) : cell(19));
            modeBtns[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
            if (on) Motion.pop(modeBtns[i], 0.94f, 0L, 160L);
        }
        displayCard.setVisibility(idx <= 2 ? VISIBLE : GONE);
        stdPage.setVisibility(idx <= 1 ? VISIBLE : GONE);
        sciPad.setVisibility(idx == 1 ? VISIBLE : GONE);
        progPage.setVisibility(idx == 2 ? VISIBLE : GONE);
        convPage.setVisibility(idx == 3 ? VISIBLE : GONE);
        datePage.setVisibility(idx == 4 ? VISIBLE : GONE);
        graphPage.setVisibility(idx == 5 ? VISIBLE : GONE);
        if (progBasesBox != null) {
            progBasesBox.setVisibility(idx == 2 ? VISIBLE : GONE);
        }
        if (idx == 2) updateProgDisplay();
        if (idx == 3) {
            updateConversion();
            if (CATEGORIES[convCatIdx].kind == 3) ensureFxRates();
        }
        if (idx == 5) computeGraph();
    }

    // ---------- keypad helpers ----------

    private TextView keyBtn(String label, int kind) {
        int color = kind == K_EQ ? NovaTheme.BG : kind == K_OP ? NovaTheme.ACCENT
                : kind == K_CLEAR ? ROSE : NovaTheme.TEXT;
        float size = kind == K_EQ ? 22f : kind == K_OP ? 21f : kind == K_FUNC ? 15f : 20f;
        TextView v = text(label, size, color);
        v.setTypeface(NovaType.strong());
        v.setGravity(Gravity.CENTER);
        v.setBackground(kind == K_EQ ? accent(18) : kind == K_OP ? accentWash(18)
                : kind == K_CLEAR ? NovaTheme.pill(context, 18, 0x22FF8F9E, 0) : cell(18));
        v.setContentDescription(label);
        Motion.applyPressSoft(v);
        return v;
    }

    private int kindOf(String label) {
        if ("=".equals(label)) return K_EQ;
        if ("AC".equals(label)) return K_CLEAR;
        if ("\u00f7".equals(label) || "\u00d7".equals(label) || "\u2212".equals(label)
                || "+".equals(label)) return K_OP;
        if (label.length() == 1 && Character.isDigit(label.charAt(0))) return K_DIGIT;
        if (".".equals(label)) return K_DIGIT;
        return K_FUNC;
    }

    private LinearLayout buildStdPage() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);

        sciPad = new LinearLayout(context);
        sciPad.setOrientation(LinearLayout.VERTICAL);
        sciPad.setVisibility(GONE);
        page.addView(sciPad, matchWrap());

        // memory row (Samsung-style)
        LinearLayout memRow = row();
        String[] memLabels = {"MC", "MR", "M+", "M-", "MS"};
        for (int i = 0; i < memLabels.length; i++) {
            final int mi = i;
            TextView b = deskButton(memLabels[i], false);
            b.setTextSize(12f);
            b.setBackground(cell(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            if (i > 0) lp.leftMargin = dp(4);
            memRow.addView(b, lp);
            memBtns[i] = b;
            b.setOnClickListener(v -> pressMemory(mi));
        }
        LinearLayout.LayoutParams memLp = matchWrap();
        memLp.bottomMargin = dp(6);
        sciPad.addView(memRow, memLp);

        // scientific function rows (5 cols)
        String[][] sciRows = {
                {"DEG", "INV", "\u03c0", "e", "!"},
                {"sin", "cos", "tan", "\u221a", "x\u00b2"},
                {"ln", "log", "10^", "e^", "x^y"},
                {"1/x", "|x|", "\u221b", "(", ")"},
        };
        for (int r = 0; r < sciRows.length; r++) {
            LinearLayout rowL = row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
            rlp.bottomMargin = dp(4);
            sciPad.addView(rowL, rlp);
            for (int c = 0; c < sciRows[r].length; c++) {
                String label = sciRows[r][c];
                TextView b = keyBtn(label, K_FUNC);
                b.setTextSize(15f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(2), 0, dp(2), 0);
                rowL.addView(b, lp);
                final int role = r * 5 + c;
                final TextView btnRef = b;
                b.setOnClickListener(v -> pressSciRole(role, btnRef));
                if (r == 0 && c == 0) sciDegBtn = b;
                if (r == 0 && c == 1) sciInvBtn = b;
                if (r == 1 && c == 0) sciTrigBtns[0] = b;
                if (r == 1 && c == 1) sciTrigBtns[1] = b;
                if (r == 1 && c == 2) sciTrigBtns[2] = b;
                if (r == 1 && c == 3) sciRootBtn = b;
                if (r == 1 && c == 4) sciSqBtn = b;
                if (r == 2 && c == 0) sciLnBtn = b;
                if (r == 2 && c == 1) sciLogBtn = b;
                if (r == 3 && c == 2) sciCbrtBtn = b;
            }
        }
        refreshSciLabels();
        refreshMemBtns();

        String[][] rows = {
                {"AC", "()", "%", "\u00f7"},
                {"7", "8", "9", "\u00d7"},
                {"4", "5", "6", "\u2212"},
                {"1", "2", "3", "+"},
                {"\u00b1", "0", ".", "="},
        };
        LinearLayout pad = new LinearLayout(context);
        pad.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        padLp.topMargin = dp(4);
        page.addView(pad, padLp);
        for (String[] keys : rows) {
            LinearLayout rowL = row();
            rowL.setGravity(Gravity.CENTER);
            pad.addView(rowL, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (String key : keys) {
                final String k = key;
                TextView b = keyBtn(k, kindOf(k));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                rowL.addView(b, lp);
                b.setOnClickListener(v -> pressStd(k));
            }
        }
        return page;
    }

    private void refreshSciLabels() {
        if (sciDegBtn != null) sciDegBtn.setText(degrees ? "DEG" : "RAD");
        if (sciInvBtn != null) {
            sciInvBtn.setText("INV");
            sciInvBtn.setBackground(sciInv ? accent(18) : cell(18));
            sciInvBtn.setTextColor(sciInv ? NovaTheme.BG : NovaTheme.TEXT);
        }
        String[] trig = sciInv
                ? new String[]{"sin\u207b\u00b9", "cos\u207b\u00b9", "tan\u207b\u00b9"}
                : new String[]{"sin", "cos", "tan"};
        for (int i = 0; i < 3; i++) {
            if (sciTrigBtns[i] != null) sciTrigBtns[i].setText(trig[i]);
        }
        if (sciLnBtn != null) sciLnBtn.setText(sciInv ? "e^x" : "ln");
        if (sciLogBtn != null) sciLogBtn.setText(sciInv ? "10^x" : "log");
        if (sciRootBtn != null) sciRootBtn.setText(sciInv ? "x\u00b2" : "\u221a");
        if (sciSqBtn != null) sciSqBtn.setText(sciInv ? "\u221a" : "x\u00b2");
        if (sciCbrtBtn != null) sciCbrtBtn.setText(sciInv ? "x\u00b3" : "\u221b");
    }

    private void refreshMemBtns() {
        for (int i = 0; i < memBtns.length; i++) {
            if (memBtns[i] == null) continue;
            boolean enabled = memHas || i == 2 || i == 3 || i == 4;
            memBtns[i].setEnabled(enabled);
            memBtns[i].setAlpha(enabled ? 1f : 0.35f);
        }
    }

    private void pressMemory(int which) {
        // 0 MC, 1 MR, 2 M+, 3 M-, 4 MS
        if (which == 0) {
            memHas = false;
            memValue = 0;
        } else if (which == 1) {
            if (!memHas) return;
            String value = CalculatorEngine.format(memValue);
            if (evaluated) {
                expr.setLength(0);
                evaluated = false;
            }
            expr.append(value);
            afterEdit();
        } else {
            Double v = currentValueOrNull();
            if (v == null) return;
            if (which == 4) {
                memValue = v;
                memHas = true;
            } else if (which == 2) {
                memValue = (memHas ? memValue : 0) + v;
                memHas = true;
            } else if (which == 3) {
                memValue = (memHas ? memValue : 0) - v;
                memHas = true;
            }
        }
        prefs().edit()
                .putBoolean("mem_has", memHas)
                .putString("mem_value", String.valueOf(memValue))
                .apply();
        refreshMemBtns();
    }

    private Double currentValueOrNull() {
        if (expr.length() == 0) return hasPreview ? lastPreviewValue : null;
        CalculatorEngine.Result r = CalculatorEngine.evaluate(expr.toString(), degrees, 0, false);
        if (r.ok) {
            try {
                return Double.parseDouble(r.text);
            } catch (RuntimeException e) {
                return null;
            }
        }
        return hasPreview ? lastPreviewValue : null;
    }

    // ---------- standard/scientific input ----------

    private void pressStd(String key) {
        if ("AC".equals(key)) {
            expr.setLength(0);
            evaluated = false;
            exprView.setText("");
            resultView.setText("0");
            resultView.setTextColor(NovaTheme.TEXT);
            hasPreview = false;
            return;
        }
        if ("\u00b1".equals(key)) {
            if (evaluated) evaluated = false;
            toggleSign();
            afterEdit();
            return;
        }
        if ("=".equals(key)) {
            evaluateFull();
            return;
        }
        if ("()".equals(key)) {
            smartParen();
            return;
        }
        char op = 0;
        if ("\u00f7".equals(key)) op = '/';
        else if ("\u00d7".equals(key)) op = '*';
        else if ("\u2212".equals(key)) op = '-';
        else if ("+".equals(key)) op = '+';
        if (op != 0) {
            pressOperator(op);
            return;
        }
        if ("%".equals(key)) {
            if (evaluated) evaluated = false;
            if (expr.length() > 0 && isValueEnd(expr.charAt(expr.length() - 1))) {
                expr.append('%');
                afterEdit();
            }
            return;
        }
        // digit or dot
        if (evaluated) {
            expr.setLength(0);
            evaluated = false;
        }
        if (".".equals(key)) {
            if (!canAppendDecimal()) return;
            if (expr.length() == 0 || !isValueEnd(expr.charAt(expr.length() - 1))) {
                expr.append("0.");
            } else {
                expr.append('.');
            }
        } else {
            expr.append(key);
        }
        afterEdit();
    }

    private void pressSciRole(int role, TextView btn) {
        switch (role) {
            case 0: // DEG/RAD
                degrees = !degrees;
                prefs().edit().putBoolean("degrees", degrees).apply();
                refreshSciLabels();
                afterEdit();
                return;
            case 1: // INV
                sciInv = !sciInv;
                refreshSciLabels();
                return;
            case 2:
                insertToken("pi");
                return;
            case 3:
                insertToken("e");
                return;
            case 4:
                appendPostfix("!");
                return;
            case 5:
                insertFunc(sciInv ? "asin(" : "sin(");
                return;
            case 6:
                insertFunc(sciInv ? "acos(" : "cos(");
                return;
            case 7:
                insertFunc(sciInv ? "atan(" : "tan(");
                return;
            case 8: // sqrt / x^2 swap
                if (sciInv) appendPostfix("^2");
                else insertFunc("sqrt(");
                return;
            case 9: // x^2 / sqrt swap
                if (sciInv) insertFunc("sqrt(");
                else appendPostfix("^2");
                return;
            case 10: // ln / e^x
                insertFunc(sciInv ? "exp(" : "ln(");
                return;
            case 11: // log / 10^x
                insertFunc(sciInv ? "10^(" : "log(");
                return;
            case 12: // 10^x
                insertFunc("10^(");
                return;
            case 13: // e^x
                insertFunc("exp(");
                return;
            case 14: // x^y
                pressOperator('^');
                return;
            case 15: // 1/x
                if (evaluated) evaluated = false;
                if (expr.length() > 0 && isValueEnd(expr.charAt(expr.length() - 1))) {
                    expr.append("^(_1)");
                    // placeholder replaced below (kept simple: ^2 not used here)
                    expr.setLength(expr.length() - 5);
                    expr.append("^(-1)");
                } else {
                    insertFunc("1/(");
                }
                afterEdit();
                return;
            case 16: // |x|
                insertFunc("abs(");
                return;
            case 17: // cbrt / x^3
                if (sciInv) appendPostfix("^3");
                else insertFunc("cbrt(");
                return;
            case 18: // (
                smartParen();
                return;
            case 19: // )
                if (evaluated) evaluated = false;
                expr.append(')');
                afterEdit();
                return;
            default:
                return;
        }
    }

    private void insertToken(String token) {
        if (evaluated) {
            expr.setLength(0);
            evaluated = false;
        }
        expr.append(token);
        afterEdit();
    }

    private void insertFunc(String token) {
        if (evaluated) {
            String current = expr.toString();
            expr.setLength(0);
            expr.append(token).append(current).append(')');
            evaluated = false;
        } else {
            expr.append(token);
        }
        afterEdit();
    }

    private void appendPostfix(String token) {
        if (evaluated) evaluated = false;
        if (expr.length() > 0 && isValueEnd(expr.charAt(expr.length() - 1))) {
            expr.append(token);
            afterEdit();
        }
    }

    private void smartParen() {
        if (evaluated) evaluated = false;
        int open = 0;
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '(') open++;
            else if (c == ')') open--;
        }
        boolean valueEnd = expr.length() > 0
                && isValueEnd(expr.charAt(expr.length() - 1));
        if (valueEnd && open > 0) expr.append(')');
        else expr.append('(');
        afterEdit();
    }

    private void pressOperator(char op) {
        if (evaluated) evaluated = false;
        if (expr.length() == 0) {
            if (op == '-') expr.append('-');
            afterEdit();
            return;
        }
        int len = expr.length();
        char last = expr.charAt(len - 1);
        if (last == '+' || last == '-' || last == '*' || last == '/' || last == '^') {
            if (op == '-' && last == '^') {
                expr.append('-');
            } else {
                expr.setCharAt(len - 1, op);
            }
        } else {
            expr.append(op);
        }
        afterEdit();
    }

    private void backspace() {
        if (evaluated) {
            expr.setLength(0);
            evaluated = false;
            exprView.setText("");
            resultView.setText("0");
            resultView.setTextColor(NovaTheme.TEXT);
            hasPreview = false;
            return;
        }
        String[] toks = {"asin(", "acos(", "atan(", "sinh(", "cosh(", "tanh(",
                "sqrt(", "cbrt(", "exp(", "sin(", "cos(", "tan(", "ln(", "log(",
                "10^(", "abs(", "pi", "^2", "^3"};
        String cur = expr.toString();
        for (String tk : toks) {
            if (cur.endsWith(tk)) {
                expr.setLength(expr.length() - tk.length());
                afterEdit();
                return;
            }
        }
        if (expr.length() > 0) expr.setLength(expr.length() - 1);
        afterEdit();
    }

    private void toggleSign() {
        int end = expr.length();
        int start = end;
        while (start > 0) {
            char c = expr.charAt(start - 1);
            if ((c >= '0' && c <= '9') || c == '.') start--;
            else break;
        }
        if (start == end) return;
        if (start > 0 && expr.charAt(start - 1) == '-'
                && (start < 2 || isOperatorChar(expr.charAt(start - 2))
                    || expr.charAt(start - 2) == '(' || expr.charAt(start - 2) == '^')) {
            expr.deleteCharAt(start - 1);
        } else {
            expr.insert(start, '-');
        }
    }

    private boolean canAppendDecimal() {
        for (int i = expr.length() - 1; i >= 0; i--) {
            char c = expr.charAt(i);
            if (c == '.') return false;
            if (!(c >= '0' && c <= '9')) return true;
        }
        return true;
    }

    private void afterEdit() {
        exprView.setText(pretty(expr.toString()));
        updatePreview();
    }

    private void updatePreview() {
        if (evaluated) return;
        String raw = expr.toString();
        if (raw.isEmpty()) {
            resultView.setText("0");
            resultView.setTextColor(NovaTheme.DIM);
            hasPreview = false;
            return;
        }
        CalculatorEngine.Result r = CalculatorEngine.evaluate(raw, degrees, 0, false);
        if (r.ok) {
            resultView.setText(CalculatorEngine.group(r.text));
            resultView.setTextColor(NovaTheme.DIM);
            try {
                lastPreviewValue = Double.parseDouble(r.text);
                hasPreview = true;
            } catch (RuntimeException ignored) {
                hasPreview = false;
            }
        } else {
            resultView.setText("");
            hasPreview = false;
        }
    }

    private void evaluateFull() {
        String raw = expr.toString();
        if (raw.isEmpty()) return;
        CalculatorEngine.Result r = CalculatorEngine.evaluate(raw, degrees, 0, false);
        if (r.ok) {
            exprView.setText(pretty(raw) + " =");
            resultView.setText(CalculatorEngine.group(r.text));
            resultView.setTextColor(NovaTheme.TEXT);
            recordHistoryCalc(raw, r.text);
            expr.setLength(0);
            expr.append(r.text);
            evaluated = true;
            hasPreview = true;
            try {
                lastPreviewValue = Double.parseDouble(r.text);
            } catch (RuntimeException ignored) { }
            resultView.animate().cancel();
            resultView.setAlpha(0.4f);
            resultView.animate().alpha(1f).setDuration(180L).start();
        } else {
            resultView.setText(r.text);
            resultView.setTextColor(ROSE);
            evaluated = false;
            hasPreview = false;
        }
    }

    private static boolean isOperatorChar(char c) {
        return c == '+' || c == '-' || c == '*' || c == '/';
    }

    private static boolean isValueEnd(char c) {
        return (c >= '0' && c <= '9') || c == '.' || c == ')' || c == '%' || c == '!'
                || (c >= 'a' && c <= 'z');
    }

    private static String pretty(String raw) {
        if (raw == null) return "";
        String s = raw.replace("asin(", "sin\u207b\u00b9(")
                .replace("acos(", "cos\u207b\u00b9(")
                .replace("atan(", "tan\u207b\u00b9(")
                .replace("sqrt(", "\u221a(")
                .replace("cbrt(", "\u221b(")
                .replace("exp(", "e^(")
                .replace("pi", "\u03c0")
                .replace("^2", "\u00b2")
                .replace("^3", "\u00b3")
                .replace('*', '\u00d7')
                .replace('/', '\u00f7')
                .replace('-', '\u2212');
        return s;
    }

    // ---------- history ----------

    private java.util.List<String[]> loadHistoryCalc() {
        java.util.List<String[]> out = new ArrayList<>();
        String data = prefs().getString("history_data", "");
        if (!data.isEmpty()) {
            for (String line : data.split("\n")) {
                String[] parts = line.split("\t", -1);
                if (parts.length == 2) {
                    out.add(new String[]{dec(parts[0]), dec(parts[1])});
                }
            }
        }
        return out;
    }

    private void saveHistoryCalc(java.util.List<String[]> items) {
        java.util.List<String> lines = new ArrayList<>();
        for (String[] h : items) lines.add(enc(h[0]) + "\t" + enc(h[1]));
        prefs().edit().putString("history_data", String.join("\n", lines)).apply();
    }

    private static String enc(String v) {
        try {
            return java.net.URLEncoder.encode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private static String dec(String v) {
        try {
            return java.net.URLDecoder.decode(v == null ? "" : v, "UTF-8");
        } catch (Exception e) {
            return v == null ? "" : v;
        }
    }

    private void recordHistoryCalc(String engineExpr, String resultText) {
        java.util.List<String[]> items = loadHistoryCalc();
        items.add(0, new String[]{engineExpr, resultText});
        while (items.size() > 50) items.remove(items.size() - 1);
        saveHistoryCalc(items);
    }

    private void buildHistorySheet() {
        historySheet = new FrameLayout(context);
        historySheet.setBackgroundColor(NovaTheme.BG);
        historySheet.setVisibility(GONE);
        addView(historySheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        historySheet.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout head = row();
        TextView back = text("\u25be", 18f, NovaTheme.TEXT);
        back.setGravity(Gravity.CENTER);
        back.setBackground(cell(20));
        back.setContentDescription("Close history");
        back.setOnClickListener(v -> historySheet.setVisibility(GONE));
        head.addView(back, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView title = text("History", 19f, NovaTheme.TEXT);
        title.setTypeface(NovaType.strong());
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView clear = deskButton("Clear", false);
        clear.setBackground(cell(17));
        head.addView(clear, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        clear.setOnClickListener(v -> {
            saveHistoryCalc(new ArrayList<>());
            rebuildHistoryList();
        });
        col.addView(head, matchWrap());
        historyList = new LinearLayout(context);
        historyList.setOrientation(LinearLayout.VERTICAL);
        historyList.setPadding(0, dp(12), 0, dp(12));
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(historyList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private void openHistorySheet() {
        rebuildHistoryList();
        historySheet.setVisibility(VISIBLE);
        slideUp(historySheet);
    }

    private void rebuildHistoryList() {
        historyList.removeAllViews();
        java.util.List<String[]> items = loadHistoryCalc();
        if (items.isEmpty()) {
            TextView empty = text("No history yet", 13f, NovaTheme.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(28), dp(16), dp(28));
            historyList.addView(empty, matchWrap());
            return;
        }
        for (String[] h : items) {
            final String engineExpr = h[0];
            LinearLayout r = new LinearLayout(context);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(cell(16));
            r.setClickable(true);
            TextView ex = text(pretty(engineExpr), 13f, NovaTheme.DIM);
            ex.setSingleLine(true);
            ex.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(ex);
            TextView res = text(CalculatorEngine.group(h[1]), 20f, NovaTheme.TEXT);
            res.setTypeface(NovaType.mono());
            res.setSingleLine(true);
            res.setEllipsize(TextUtils.TruncateAt.END);
            res.setPadding(0, dp(4), 0, 0);
            r.addView(res);
            Motion.applyPressSoft(r);
            r.setOnClickListener(v -> {
                historySheet.setVisibility(GONE);
                expr.setLength(0);
                expr.append(engineExpr);
                evaluated = false;
                if (modeIndex > 1) showMode(0);
                exprView.setText(pretty(engineExpr));
                updatePreview();
            });
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            historyList.addView(r, lp);
        }
    }

    private void slideUp(View v) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        int h = getHeight() > 0 ? getHeight() : dp(600);
        v.setTranslationY(h);
        v.animate().translationY(0f).setDuration(240L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
    }

    // ---------- programmer ----------

    private long progMask() {
        return progWidth >= 64 ? -1L : (1L << progWidth) - 1L;
    }

    private long toSigned(long raw) {
        if (progWidth >= 64) return raw;
        long signBit = 1L << (progWidth - 1);
        if ((raw & signBit) != 0) return raw - (1L << progWidth);
        return raw;
    }

    private long parseEntry() {
        if (progEntry.isEmpty()) return progAcc;
        try {
            return new BigInteger(progEntry, progBase).longValue() & progMask();
        } catch (RuntimeException e) {
            return progAcc;
        }
    }

    private long progCurrentRaw() {
        return progEntry.isEmpty() ? progAcc : parseEntry();
    }

    private LinearLayout buildProgPage() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);

        // bit toggle grid
        progBitsBox = new LinearLayout(context);
        progBitsBox.setOrientation(LinearLayout.VERTICAL);
        page.addView(progBitsBox, matchWrap());

        // word size row
        LinearLayout widthRow = row();
        LinearLayout.LayoutParams widthLp = matchWrap();
        widthLp.topMargin = dp(10);
        widthLp.height = dp(36);
        page.addView(widthRow, widthLp);
        String[] widthNames = {"BYTE", "WORD", "DWORD", "QWORD"};
        int[] widthVals = {8, 16, 32, 64};
        for (int i = 0; i < 4; i++) {
            final int w = widthVals[i];
            TextView b = deskButton(widthNames[i], false);
            b.setTextSize(12f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            widthRow.addView(b, lp);
            progWidthBtns[i] = b;
            b.setOnClickListener(v -> {
                progWidth = w;
                progAcc &= progMask();
                if (!progEntry.isEmpty()) {
                    long parsed = parseEntry();
                    progEntry = formatBasePlain(parsed, progBase);
                }
                rebuildProgBits();
                refreshProgWidths();
                updateProgDisplay();
            });
        }
        refreshProgWidths();

        // ops rows
        String[][] opsRows = {
                {"AND", "OR", "XOR", "NOT", "MOD"},
                {"Lsh", "Rsh", "RoL", "RoR", "\u232b"},
        };
        int[][] opsCodes = {
                {1, 2, 3, -1, 8},
                {9, 10, 11, 12, -2},
        };
        for (int r = 0; r < opsRows.length; r++) {
            LinearLayout rowL = row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
            rlp.topMargin = dp(8);
            page.addView(rowL, rlp);
            for (int c = 0; c < opsRows[r].length; c++) {
                final int code = opsCodes[r][c];
                TextView b = keyBtn(opsRows[r][c], K_FUNC);
                b.setTextSize(13f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), 0, dp(3), 0);
                rowL.addView(b, lp);
                b.setOnClickListener(v -> {
                    if (code == -1) progNot();
                    else if (code == -2) progBackspace();
                    else progOpPress(code);
                });
            }
        }

        // digit grid (6 cols)
        String[][] digitRows = {
                {"7", "8", "9", "A", "B", "C"},
                {"4", "5", "6", "D", "E", "F"},
                {"1", "2", "3", "0", "\u00b1", "="},
        };
        LinearLayout digitsBox = new LinearLayout(context);
        digitsBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams digitsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        digitsLp.topMargin = dp(8);
        page.addView(digitsBox, digitsLp);
        for (String[] keys : digitRows) {
            LinearLayout rowL = row();
            rowL.setGravity(Gravity.CENTER);
            digitsBox.addView(rowL, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (String k : keys) {
                final String key = k;
                int kind = "=".equals(k) ? K_EQ : (k.length() == 1
                        && Character.isDigit(k.charAt(0))) ? K_DIGIT : K_FUNC;
                TextView b = keyBtn(k, kind);
                if (k.length() == 1 && (Character.isDigit(k.charAt(0))
                        || (k.charAt(0) >= 'A' && k.charAt(0) <= 'F'))) {
                    progDigitBtns.put(k, b);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                rowL.addView(b, lp);
                b.setOnClickListener(v -> {
                    if ("=".equals(key)) progEquals();
                    else if ("\u00b1".equals(key)) progNegate();
                    else progDigit(key);
                });
            }
        }
        rebuildProgBits();
        return page;
    }

    private void refreshProgWidths() {
        int[] vals = {8, 16, 32, 64};
        for (int i = 0; i < 4; i++) {
            boolean on = progWidth == vals[i];
            progWidthBtns[i].setBackground(on ? accent(18) : cell(18));
            progWidthBtns[i].setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        }
    }

    private void rebuildProgBits() {
        progBitBtns.clear();
        progBitsBox.removeAllViews();
        int bytes = progWidth / 8;
        for (int b = bytes - 1; b >= 0; b--) {
            LinearLayout rowL = row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
            rlp.bottomMargin = dp(4);
            progBitsBox.addView(rowL, rlp);
            for (int bitInByte = 7; bitInByte >= 0; bitInByte--) {
                final int bit = b * 8 + bitInByte;
                TextView cellView = text("0", 13f, NovaTheme.TEXT);
                cellView.setTypeface(NovaType.mono());
                cellView.setGravity(Gravity.CENTER);
                cellView.setBackground(cell(10));
                cellView.setContentDescription("Bit " + bit);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(1), 0, dp(1), 0);
                rowL.addView(cellView, lp);
                progBitBtns.put(bit, cellView);
                cellView.setOnClickListener(v -> {
                    if (progError) progError = false;
                    if (!progEntry.isEmpty()) {
                        progAcc = parseEntry();
                        progEntry = "";
                    }
                    progAcc = (progAcc ^ (1L << bit)) & progMask();
                    updateProgDisplay();
                });
            }
        }
        updateProgDisplay();
    }

    private int maxEntryChars() {
        if (progBase == 16) return progWidth / 4;
        if (progBase == 2) return progWidth;
        if (progBase == 8) return (progWidth + 2) / 3;
        return 19;
    }

    private boolean validDigit(String d, int base) {
        int v;
        if (d.length() != 1) return false;
        char c = d.charAt(0);
        if (c >= '0' && c <= '9') v = c - '0';
        else if (c >= 'A' && c <= 'F') v = c - 'A' + 10;
        else return false;
        return v < base;
    }

    private String formatBasePlain(long raw, int base) {
        if (base == 16) return Long.toHexString(raw).toUpperCase(Locale.US);
        if (base == 8) return Long.toOctalString(raw);
        if (base == 2) return Long.toBinaryString(raw);
        return Long.toString(toSigned(raw));
    }

    private String formatBaseDisplay(long raw, int base) {
        if (base == 10) return CalculatorEngine.group(Long.toString(toSigned(raw)));
        if (base == 16) return Long.toHexString(raw).toUpperCase(Locale.US);
        if (base == 8) return Long.toOctalString(raw);
        String bin = Long.toBinaryString(raw);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bin.length(); i++) {
            if (i > 0 && (bin.length() - i) % 4 == 0) sb.append(' ');
            sb.append(bin.charAt(i));
        }
        return sb.toString();
    }

    private void setProgBase(int base) {
        if (progBase == base) return;
        if (!progEntry.isEmpty()) {
            long parsed = parseEntry();
            progEntry = base == 10
                    ? Long.toString(toSigned(parsed))
                    : formatBasePlain(parsed, base);
        }
        progBase = base;
        refreshProgDigits();
        updateProgDisplay();
    }

    private void refreshProgDigits() {
        for (java.util.Map.Entry<String, TextView> e : progDigitBtns.entrySet()) {
            boolean valid = validDigit(e.getKey(), progBase);
            e.getValue().setEnabled(valid);
            e.getValue().setAlpha(valid ? 1f : 0.3f);
        }
    }

    private void progDigit(String d) {
        if (progError) {
            progError = false;
            progAcc = 0;
            progEntry = "";
            progOp = 0;
        }
        if (!validDigit(d, progBase)) return;
        if (progEntry.length() >= maxEntryChars()) return;
        progEntry += d;
        updateProgDisplay();
    }

    private void progBackspace() {
        if (progError) progError = false;
        if (!progEntry.isEmpty()) {
            progEntry = progEntry.substring(0, progEntry.length() - 1);
        }
        updateProgDisplay();
    }

    private void progNot() {
        if (progError) progError = false;
        progAcc = (~progCurrentRaw()) & progMask();
        progEntry = "";
        updateProgDisplay();
    }

    private void progNegate() {
        if (progError) progError = false;
        progAcc = (-progCurrentRaw()) & progMask();
        progEntry = "";
        updateProgDisplay();
    }

    private void progOpPress(int op) {
        if (progError) {
            progError = false;
            progAcc = 0;
            progEntry = "";
            progOp = 0;
            updateProgDisplay();
            return;
        }
        if (!progEntry.isEmpty()) {
            long rhs = parseEntry();
            progAcc = progOp != 0 ? applyProgOp(progAcc, rhs, progOp) : rhs;
            progEntry = "";
        }
        progOp = op;
        updateProgDisplay();
    }

    private void progEquals() {
        if (progError) {
            progError = false;
            progAcc = 0;
            progEntry = "";
            progOp = 0;
            updateProgDisplay();
            return;
        }
        if (progOp != 0) {
            progAcc = applyProgOp(progAcc, progCurrentRaw(), progOp);
            progOp = 0;
        } else if (!progEntry.isEmpty()) {
            progAcc = parseEntry();
        }
        progEntry = "";
        updateProgDisplay();
    }

    private long applyProgOp(long acc, long val, int op) {
        long mask = progMask();
        switch (op) {
            case 1:
                return (acc & val) & mask;
            case 2:
                return (acc | val) & mask;
            case 3:
                return (acc ^ val) & mask;
            case 4:
                return (acc + val) & mask;
            case 5:
                return (acc - val) & mask;
            case 6:
                return (acc * val) & mask;
            case 7: {
                long b = toSigned(val);
                if (b == 0) {
                    progError = true;
                    return 0;
                }
                return toSigned(acc) / b & mask;
            }
            case 8: {
                long b = toSigned(val);
                if (b == 0) {
                    progError = true;
                    return 0;
                }
                return toSigned(acc) % b & mask;
            }
            case 9: {
                int c = (int) (val & 63);
                return (acc << c) & mask;
            }
            case 10: {
                int c = (int) (val & 63);
                return (acc & mask) >>> c & mask;
            }
            case 11: {
                int c = progWidth == 64 ? (int) (val & 63) : (int) (val % progWidth);
                if (c == 0) return acc & mask;
                if (progWidth == 64) return Long.rotateLeft(acc, c);
                long r = acc & mask;
                return ((r << c) | (r >>> (progWidth - c))) & mask;
            }
            case 12: {
                int c = progWidth == 64 ? (int) (val & 63) : (int) (val % progWidth);
                if (c == 0) return acc & mask;
                if (progWidth == 64) return Long.rotateRight(acc, c);
                long r = acc & mask;
                return ((r >>> c) | (r << (progWidth - c))) & mask;
            }
            default:
                return acc & mask;
        }
    }

    private String opLabel(int op) {
        switch (op) {
            case 1: return "AND";
            case 2: return "OR";
            case 3: return "XOR";
            case 4: return "+";
            case 5: return "\u2212";
            case 6: return "\u00d7";
            case 7: return "\u00f7";
            case 8: return "MOD";
            case 9: return "Lsh";
            case 10: return "Rsh";
            case 11: return "RoL";
            case 12: return "RoR";
            default: return "";
        }
    }

    private void updateProgDisplay() {
        long raw = progError ? 0 : progCurrentRaw();
        resultView.setText(progError ? "Error"
                : CalculatorEngine.group(Long.toString(toSigned(raw))));
        resultView.setTextColor(progError ? ROSE : NovaTheme.TEXT);
        if (progOp != 0) {
            exprView.setText(CalculatorEngine.group(Long.toString(toSigned(progAcc)))
                    + " " + opLabel(progOp));
        } else {
            exprView.setText(progEntry.isEmpty() ? "" : "…");
        }
        int[] bases = {16, 10, 8, 2};
        for (int i = 0; i < 4; i++) {
            progBaseVals[i].setText(progError ? "\u2014" : formatBaseDisplay(raw, bases[i]));
            boolean sel = bases[i] == progBase;
            progBaseVals[i].setTextColor(sel ? NovaTheme.ACCENT : NovaTheme.TEXT);
            progBaseLabs[i].setTextColor(sel ? NovaTheme.ACCENT : NovaTheme.DIM);
        }
        for (java.util.Map.Entry<Integer, TextView> e : progBitBtns.entrySet()) {
            int bit = e.getKey();
            boolean on = !progError && ((raw >> bit) & 1L) == 1L;
            e.getValue().setText(on ? "1" : "0");
            e.getValue().setBackground(on ? accent(10) : cell(10));
            e.getValue().setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        }
        refreshProgDigits();
    }

    // ---------- converter ----------

    private LinearLayout buildConvPage() {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);

        android.widget.HorizontalScrollView catScroll =
                new android.widget.HorizontalScrollView(context);
        catScroll.setHorizontalScrollBarEnabled(false);
        convCatRow = row();
        catScroll.addView(convCatRow, new android.widget.HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < CATEGORIES.length; i++) {
            final int idx = i;
            TextView chip = deskButton(CATEGORIES[i].name, false);
            chip.setTextSize(12.5f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            if (i > 0) lp.leftMargin = dp(6);
            convCatRow.addView(chip, lp);
            chip.setOnClickListener(v -> {
                convCatIdx = idx;
                convFromIdx = 0;
                convToIdx = Math.min(1, CATEGORIES[idx].units.length - 1);
                restyleConvCats();
                refreshConvUnitLabels();
                updateConversion();
                if (CATEGORIES[idx].kind == 3) ensureFxRates();
            });
            chip.setTag(CATEGORIES[i].name);
        }
        col.addView(catScroll, matchWrap());
        restyleConvCats();

        LinearLayout unitRow = row();
        LinearLayout.LayoutParams unitLp = matchWrap();
        unitLp.topMargin = dp(12);
        unitLp.height = dp(48);
        col.addView(unitRow, unitLp);
        convFromBtn = deskButton("", false);
        convFromBtn.setBackground(cell(24));
        unitRow.addView(convFromBtn, new LinearLayout.LayoutParams(0, -1, 1f));
        convFromBtn.setOnClickListener(v -> openUnitPicker(true));
        TextView swapBtn = deskButton("\u21c4", false);
        swapBtn.setBackground(accentWash(24));
        swapBtn.setContentDescription("Swap");
        LinearLayout.LayoutParams swapLp = new LinearLayout.LayoutParams(dp(48), -1);
        swapLp.leftMargin = dp(8);
        unitRow.addView(swapBtn, swapLp);
        swapBtn.setOnClickListener(v -> {
            int tmp = convFromIdx;
            convFromIdx = convToIdx;
            convToIdx = tmp;
            String cur = convToVal.getText().toString().replace(",", "");
            if (!cur.equals("\u2014") && !cur.isEmpty()) {
                convInput = cur;
            }
            refreshConvUnitLabels();
            updateConversion();
        });
        convToBtn = deskButton("", false);
        convToBtn.setBackground(cell(24));
        LinearLayout.LayoutParams toLp = new LinearLayout.LayoutParams(0, -1, 1f);
        toLp.leftMargin = dp(8);
        unitRow.addView(convToBtn, toLp);
        convToBtn.setOnClickListener(v -> openUnitPicker(false));
        refreshConvUnitLabels();

        convFromVal = text("0", 36f, NovaTheme.TEXT);
        convFromVal.setTypeface(NovaType.mono());
        convFromVal.setGravity(Gravity.END);
        convFromVal.setSingleLine(true);
        convFromVal.setPadding(dp(4), dp(14), dp(4), 0);
        col.addView(convFromVal, matchWrap());

        TextView eqLab = text("=", 16f, NovaTheme.DIM);
        eqLab.setGravity(Gravity.END);
        eqLab.setPadding(dp(4), dp(2), dp(4), 0);
        col.addView(eqLab, matchWrap());

        convToVal = text("0", 36f, NovaTheme.ACCENT);
        convToVal.setTypeface(NovaType.mono());
        convToVal.setGravity(Gravity.END);
        convToVal.setSingleLine(true);
        convToVal.setPadding(dp(4), dp(2), dp(4), 0);
        col.addView(convToVal, matchWrap());

        convStatus = text("", 11.5f, NovaTheme.DIM);
        convStatus.setGravity(Gravity.END);
        convStatus.setPadding(dp(4), dp(6), dp(4), 0);
        convStatus.setVisibility(GONE);
        col.addView(convStatus, matchWrap());

        // mini keypad
        String[][] padRows = {
                {"7", "8", "9", "\u232b"},
                {"4", "5", "6", "AC"},
                {"1", "2", "3", "\u00b1"},
                {"0", ".", "", ""},
        };
        LinearLayout pad = new LinearLayout(context);
        pad.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        padLp.topMargin = dp(10);
        col.addView(pad, padLp);
        for (String[] keys : padRows) {
            LinearLayout rowL = row();
            rowL.setGravity(Gravity.CENTER);
            pad.addView(rowL, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (String k : keys) {
                if (k.isEmpty()) {
                    rowL.addView(new View(context),
                            new LinearLayout.LayoutParams(0, -1, 1f));
                    continue;
                }
                final String key = k;
                int kind = "\u232b".equals(k) || "AC".equals(k) ? K_FUNC : K_DIGIT;
                TextView b = keyBtn(k, kind);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                rowL.addView(b, lp);
                b.setOnClickListener(v -> convKey(key));
            }
        }
        updateConversion();
        return col;
    }

    private void restyleConvCats() {
        for (int i = 0; i < convCatRow.getChildCount(); i++) {
            View ch = convCatRow.getChildAt(i);
            boolean on = i == convCatIdx;
            ((TextView) ch).setBackground(on ? accent(19) : cell(19));
            ((TextView) ch).setTextColor(on ? NovaTheme.BG : NovaTheme.TEXT);
        }
    }

    private void refreshConvUnitLabels() {
        Category cat = CATEGORIES[convCatIdx];
        if (convFromBtn != null && convFromIdx < cat.units.length) {
            convFromBtn.setText(cat.units[convFromIdx].name + " (" + cat.units[convFromIdx].sym + ")");
        }
        if (convToBtn != null && convToIdx < cat.units.length) {
            convToBtn.setText(cat.units[convToIdx].name + " (" + cat.units[convToIdx].sym + ")");
        }
    }

    private void convKey(String k) {
        if ("AC".equals(k)) {
            convInput = "";
        } else if ("\u232b".equals(k)) {
            if (!convInput.isEmpty()) {
                convInput = convInput.substring(0, convInput.length() - 1);
            }
            if (convInput.equals("-")) convInput = "";
        } else if ("\u00b1".equals(k)) {
            if (convInput.startsWith("-")) convInput = convInput.substring(1);
            else if (!convInput.isEmpty()) convInput = "-" + convInput;
        } else if (".".equals(k)) {
            if (!convInput.contains(".")) {
                if (convInput.isEmpty() || convInput.equals("-")) convInput += "0";
                convInput += ".";
            }
        } else {
            String digits = convInput.replace("-", "").replace(".", "");
            if (digits.length() >= 15) return;
            convInput += k;
        }
        updateConversion();
    }

    private double convertValue(double v, Category cat, int fromIdx, int toIdx) {
        if (cat.kind == 1) {
            double c;
            switch (fromIdx) {
                case 1:
                    c = (v - 32) * 5.0 / 9.0;
                    break;
                case 2:
                    c = v - 273.15;
                    break;
                default:
                    c = v;
                    break;
            }
            switch (toIdx) {
                case 1:
                    return c * 9.0 / 5.0 + 32;
                case 2:
                    return c + 273.15;
                default:
                    return c;
            }
        }
        if (cat.kind == 2) {
            double l100;
            switch (fromIdx) {
                case 0:
                    l100 = v;
                    break;
                case 1:
                    l100 = v == 0 ? Double.NaN : 100.0 / v;
                    break;
                case 2:
                    l100 = v == 0 ? Double.NaN : 235.214583 / v;
                    break;
                default:
                    l100 = v == 0 ? Double.NaN : 282.480936 / v;
                    break;
            }
            if (Double.isNaN(l100)) return Double.NaN;
            switch (toIdx) {
                case 0:
                    return l100;
                case 1:
                    return l100 == 0 ? Double.NaN : 100.0 / l100;
                case 2:
                    return l100 == 0 ? Double.NaN : 235.214583 / l100;
                default:
                    return l100 == 0 ? Double.NaN : 282.480936 / l100;
            }
        }
        if (cat.kind == 3) {
            if (fxRates == null) return Double.NaN;
            Double rf = fxRates.get(cat.units[fromIdx].sym);
            Double rt = fxRates.get(cat.units[toIdx].sym);
            if (rf == null || rt == null || rf == 0) return Double.NaN;
            return v / rf * rt;
        }
        return v * cat.units[fromIdx].factor / cat.units[toIdx].factor;
    }

    private void updateConversion() {
        if (convFromVal == null) return;
        Category cat = CATEGORIES[convCatIdx];
        double v = 0;
        boolean parsed = true;
        if (!convInput.isEmpty() && !convInput.equals("-") && !convInput.equals(".")) {
            try {
                v = Double.parseDouble(convInput);
            } catch (RuntimeException e) {
                parsed = false;
            }
        }
        convFromVal.setText(convInput.isEmpty() ? "0" : convInput);
        if (!parsed) {
            convToVal.setText("\u2014");
            return;
        }
        double r = convertValue(v, cat, convFromIdx, convToIdx);
        if (Double.isNaN(r) || Double.isInfinite(r)) {
            convToVal.setText("\u2014");
        } else {
            convToVal.setText(CalculatorEngine.group(CalculatorEngine.format(r)));
        }
        if (cat.kind == 3) {
            convStatus.setVisibility(VISIBLE);
            if (fxRates == null) {
                convStatus.setText(fxLoading ? "Loading rates\u2026" : "Rates unavailable");
            } else {
                String when = new java.text.SimpleDateFormat("HH:mm", Locale.US)
                        .format(new java.util.Date(fxTime));
                Double rf = fxRates.get(cat.units[convFromIdx].sym);
                Double rt = fxRates.get(cat.units[convToIdx].sym);
                if (rf != null && rt != null && rf != 0) {
                    double one = rt / rf;
                    convStatus.setText("1 " + cat.units[convFromIdx].sym + " = "
                            + CalculatorEngine.format(one) + " " + cat.units[convToIdx].sym
                            + " \u00b7 rates " + when);
                } else {
                    convStatus.setText("Rates " + when);
                }
            }
        } else {
            convStatus.setVisibility(GONE);
        }
    }

    private void parseFxRates(String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONObject rates = root.optJSONObject("rates");
            if (rates == null) return;
            java.util.Map<String, Double> map = new HashMap<>();
            java.util.Iterator<String> it = rates.keys();
            while (it.hasNext()) {
                String k = it.next();
                map.put(k, rates.optDouble(k, Double.NaN));
            }
            fxRates = map;
        } catch (Exception ignored) { }
    }

    private void ensureFxRates() {
        if (fxLoading) return;
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs();
        String cached = p.getString("fx_rates", "");
        fxTime = p.getLong("fx_time", 0);
        if (!cached.isEmpty() && fxRates == null) parseFxRates(cached);
        if (!cached.isEmpty() && now - fxTime < 12 * 3600000L) {
            updateConversion();
            return;
        }
        fxLoading = true;
        updateConversion();
        new Thread(() -> {
            String json = fetchText("https://open.er-api.com/v6/latest/USD");
            fxLoading = false;
            if (json != null) {
                parseFxRates(json);
                long at = System.currentTimeMillis();
                fxTime = at;
                prefs().edit().putString("fx_rates", json).putLong("fx_time", at).apply();
            }
            main.post(this::updateConversion);
        }).start();
    }

    private String fetchText(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "NovaCalc/1.0");
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    sb.append(buf, 0, read);
                    if (sb.length() > 600_000) break;
                }
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void buildUnitPicker() {
        unitPicker = new FrameLayout(context);
        unitPicker.setBackgroundColor(NovaTheme.BG);
        unitPicker.setVisibility(GONE);
        addView(unitPicker, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        unitPicker.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout head = row();
        TextView back = text("\u25be", 18f, NovaTheme.TEXT);
        back.setGravity(Gravity.CENTER);
        back.setBackground(cell(20));
        back.setContentDescription("Close");
        back.setOnClickListener(v -> unitPicker.setVisibility(GONE));
        head.addView(back, new LinearLayout.LayoutParams(dp(38), dp(38)));
        unitPickerTitle = text("", 19f, NovaTheme.TEXT);
        unitPickerTitle.setTypeface(NovaType.strong());
        unitPickerTitle.setPadding(dp(10), 0, 0, 0);
        head.addView(unitPickerTitle, new LinearLayout.LayoutParams(0, -1, 1f));
        col.addView(head, matchWrap());
        unitPickerList = new LinearLayout(context);
        unitPickerList.setOrientation(LinearLayout.VERTICAL);
        unitPickerList.setPadding(0, dp(12), 0, dp(12));
        ScrollView sc = new ScrollView(context);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(unitPickerList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.topMargin = dp(4);
        col.addView(sc, scLp);
    }

    private void openUnitPicker(boolean forFrom) {
        pickerForFrom = forFrom;
        if (unitPicker == null) buildUnitPicker();
        Category cat = CATEGORIES[convCatIdx];
        unitPickerTitle.setText(cat.name + (forFrom ? " \u00b7 from" : " \u00b7 to"));
        unitPickerList.removeAllViews();
        int current = forFrom ? convFromIdx : convToIdx;
        for (int i = 0; i < cat.units.length; i++) {
            final int idx = i;
            LinearLayout r = row();
            r.setPadding(dp(12), dp(12), dp(12), dp(12));
            r.setBackground(idx == current ? accentWash(16) : cell(16));
            r.setClickable(true);
            TextView name = text(flagFor(cat, i) + cat.units[i].name, 15f,
                    idx == current ? NovaTheme.ACCENT : NovaTheme.TEXT);
            name.setTypeface(NovaType.strong());
            r.addView(name, new LinearLayout.LayoutParams(0, -1, 1f));
            TextView sym = text(cat.units[i].sym, 13f, NovaTheme.DIM);
            r.addView(sym);
            if (idx == current) {
                TextView check = text("\u2713", 16f, NovaTheme.ACCENT);
                check.setPadding(dp(10), 0, 0, 0);
                r.addView(check);
            }
            Motion.applyPressSoft(r);
            r.setOnClickListener(v -> {
                if (pickerForFrom) convFromIdx = idx;
                else convToIdx = idx;
                unitPicker.setVisibility(GONE);
                refreshConvUnitLabels();
                updateConversion();
            });
            LinearLayout.LayoutParams lp = matchWrap();
            lp.bottomMargin = dp(8);
            unitPickerList.addView(r, lp);
        }
        unitPicker.setVisibility(VISIBLE);
        slideUp(unitPicker);
    }

    private String flagFor(Category cat, int idx) {
        if (cat.kind != 3 || idx < 0 || idx >= CURRENCIES.length) return "";
        String cc = CURRENCIES[idx][2];
        if (cc.equals("EU")) return "\ud83c\uddea\ud83c\uddfa ";
        if (cc.length() != 2) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            sb.appendCodePoint(0x1F1E6 + (cc.charAt(i) - 'A'));
        }
        return sb.toString() + " ";
    }

    // ---------- date ----------

    private LinearLayout buildDatePage() {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout segRow = row();
        LinearLayout.LayoutParams segLp = matchWrap();
        segLp.height = dp(38);
        col.addView(segRow, segLp);
        dateDiffSeg = deskButton("Difference", false);
        segRow.addView(dateDiffSeg, new LinearLayout.LayoutParams(0, -1, 1f));
        dateAddSeg = deskButton("Add days", false);
        LinearLayout.LayoutParams addSegLp = new LinearLayout.LayoutParams(0, -1, 1f);
        addSegLp.leftMargin = dp(6);
        segRow.addView(dateAddSeg, addSegLp);
        dateDiffSeg.setOnClickListener(v -> setDateMode(false));
        dateAddSeg.setOnClickListener(v -> setDateMode(true));

        dateDiffBox = new LinearLayout(context);
        dateDiffBox.setOrientation(LinearLayout.VERTICAL);
        col.addView(dateDiffBox, matchWrap());
        LinearLayout pickRow = row();
        LinearLayout.LayoutParams pickLp = matchWrap();
        pickLp.topMargin = dp(12);
        dateDiffBox.addView(pickRow, pickLp);
        dateABtn = deskButton("", false);
        dateABtn.setBackground(cell(20));
        pickRow.addView(dateABtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        TextView swapBtn = deskButton("\u21c4", false);
        swapBtn.setBackground(accentWash(24));
        LinearLayout.LayoutParams swapLp = new LinearLayout.LayoutParams(dp(48), dp(52));
        swapLp.setMargins(dp(8), 0, dp(8), 0);
        pickRow.addView(swapBtn, swapLp);
        swapBtn.setOnClickListener(v -> {
            LocalDate tmp = dateA;
            dateA = dateB;
            dateB = tmp;
            refreshDateButtons();
            updateDateDiff();
        });
        dateBBtn = deskButton("", false);
        dateBBtn.setBackground(cell(20));
        pickRow.addView(dateBBtn, new LinearLayout.LayoutParams(0, dp(52), 1f));
        dateABtn.setOnClickListener(v -> pickDate(true));
        dateBBtn.setOnClickListener(v -> pickDate(false));

        dateDiffBig = text("", 34f, NovaTheme.ACCENT);
        dateDiffBig.setTypeface(NovaType.mono());
        dateDiffBig.setGravity(Gravity.CENTER);
        dateDiffBig.setPadding(dp(8), dp(16), dp(8), 0);
        dateDiffBox.addView(dateDiffBig, matchWrap());
        dateDiffSub = text("", 13f, NovaTheme.DIM);
        dateDiffSub.setGravity(Gravity.CENTER);
        dateDiffSub.setPadding(dp(8), dp(6), dp(8), 0);
        dateDiffBox.addView(dateDiffSub, matchWrap());

        dateAddBox = new LinearLayout(context);
        dateAddBox.setOrientation(LinearLayout.VERTICAL);
        dateAddBox.setVisibility(GONE);
        col.addView(dateAddBox, matchWrap());
        dateBaseBtn = deskButton("", false);
        dateBaseBtn.setBackground(cell(20));
        LinearLayout.LayoutParams baseLp = matchWrap();
        baseLp.height = dp(52);
        baseLp.topMargin = dp(12);
        dateAddBox.addView(dateBaseBtn, baseLp);
        dateBaseBtn.setOnClickListener(v -> pickDate(true));

        LinearLayout stepRow = row();
        stepRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stepLp = matchWrap();
        stepLp.topMargin = dp(8);
        stepLp.height = dp(52);
        dateAddBox.addView(stepRow, stepLp);
        TextView minus = deskButton("\u2212", false);
        minus.setBackground(cell(26));
        stepRow.addView(minus, new LinearLayout.LayoutParams(dp(64), -1));
        minus.setOnClickListener(v -> {
            addDays--;
            updateDateAdd();
        });
        dateAddValue = text("0", 28f, NovaTheme.TEXT);
        dateAddValue.setTypeface(NovaType.mono());
        dateAddValue.setGravity(Gravity.CENTER);
        stepRow.addView(dateAddValue, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView plus = deskButton("+", false);
        plus.setBackground(cell(26));
        stepRow.addView(plus, new LinearLayout.LayoutParams(dp(64), -1));
        plus.setOnClickListener(v -> {
            addDays++;
            updateDateAdd();
        });

        LinearLayout chipRow = row();
        LinearLayout.LayoutParams chipLp = matchWrap();
        chipLp.topMargin = dp(8);
        dateAddBox.addView(chipRow, chipLp);
        int[] chipVals = {1, 7, 30, -1, -7, -30};
        for (int i = 0; i < chipVals.length; i++) {
            final int val = chipVals[i];
            TextView chip = deskButton(val > 0 ? "+" + val : String.valueOf(val), false);
            chip.setBackground(cell(17));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            chipRow.addView(chip, lp);
            chip.setOnClickListener(v -> {
                addDays += val;
                updateDateAdd();
            });
        }

        dateAddResult = text("", 30f, NovaTheme.ACCENT);
        dateAddResult.setTypeface(NovaType.strong());
        dateAddResult.setGravity(Gravity.CENTER);
        dateAddResult.setPadding(dp(8), dp(18), dp(8), 0);
        dateAddBox.addView(dateAddResult, matchWrap());

        refreshDateButtons();
        setDateMode(false);
        return col;
    }

    private void setDateMode(boolean addMode) {
        dateAddMode = addMode;
        dateDiffSeg.setBackground(addMode ? cell(19) : accent(19));
        dateDiffSeg.setTextColor(addMode ? NovaTheme.TEXT : NovaTheme.BG);
        dateAddSeg.setBackground(addMode ? accent(19) : cell(19));
        dateAddSeg.setTextColor(addMode ? NovaTheme.BG : NovaTheme.TEXT);
        dateDiffBox.setVisibility(addMode ? GONE : VISIBLE);
        dateAddBox.setVisibility(addMode ? VISIBLE : GONE);
        if (addMode) updateDateAdd();
        else updateDateDiff();
    }

    private void refreshDateButtons() {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US);
        if (dateABtn != null) dateABtn.setText(dateA.format(f));
        if (dateBBtn != null) dateBBtn.setText(dateB.format(f));
        if (dateBaseBtn != null) dateBaseBtn.setText(dateBase.format(f));
    }

    private void pickDate(boolean first) {
        if (!(context instanceof Activity)) {
            toast("Open Calculator full screen to pick dates");
            return;
        }
        LocalDate cur = dateAddMode ? dateBase : (first ? dateA : dateB);
        try {
            DatePickerDialog dlg = new DatePickerDialog(context,
                    (view, y, m, d) -> {
                        LocalDate picked = LocalDate.of(y, m + 1, d);
                        if (dateAddMode) {
                            dateBase = picked;
                        } else if (first) {
                            dateA = picked;
                        } else {
                            dateB = picked;
                        }
                        refreshDateButtons();
                        if (dateAddMode) updateDateAdd();
                        else updateDateDiff();
                    }, cur.getYear(), cur.getMonthValue() - 1, cur.getDayOfMonth());
            dlg.show();
        } catch (RuntimeException e) {
            toast("Open Calculator full screen to pick dates");
        }
    }

    private void updateDateDiff() {
        if (dateDiffBig == null) return;
        LocalDate a = dateA.isAfter(dateB) ? dateB : dateA;
        LocalDate b = dateA.isAfter(dateB) ? dateA : dateB;
        long days = ChronoUnit.DAYS.between(a, b);
        Period p = Period.between(a, b);
        dateDiffBig.setText(days + (days == 1 ? " day" : " days"));
        dateDiffSub.setText(p.getYears() + (p.getYears() == 1 ? " year, " : " years, ")
                + p.getMonths() + (p.getMonths() == 1 ? " month, " : " months, ")
                + p.getDays() + (p.getDays() == 1 ? " day" : " days")
                + " \u00b7 " + (days / 7) + " weeks, " + (days % 7) + " days");
    }

    private void updateDateAdd() {
        if (dateAddValue == null) return;
        dateAddValue.setText(String.valueOf(addDays));
        LocalDate result = dateBase.plusDays(addDays);
        DateTimeFormatter f = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US);
        dateAddResult.setText(result.format(f));
    }

    // ---------- graph ----------

    private static final class GraphView extends View {
        double centerX;
        double centerY;
        double scale;
        float[] xs;
        float[] ys;
        boolean[] valid;
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float lastX;
        private float lastY;

        GraphView(Context c) {
            super(c);
            gridPaint.setColor(0x1CFFFFFF);
            gridPaint.setStrokeWidth(1f);
            axisPaint.setColor(0x66FFFFFF);
            axisPaint.setStrokeWidth(1.5f);
            curvePaint.setColor(NovaTheme.ACCENT);
            curvePaint.setStrokeWidth(2.5f * c.getResources().getDisplayMetrics().density);
            curvePaint.setStyle(Paint.Style.STROKE);
            curvePaint.setStrokeJoin(Paint.Join.ROUND);
            textPaint.setColor(NovaTheme.DIM);
            textPaint.setTextSize(11f * c.getResources().getDisplayMetrics().density);
        }

        void resetView() {
            centerX = 0;
            centerY = 0;
            scale = 0;
            invalidate();
        }

        private double scale() {
            if (scale <= 0) {
                scale = Math.min(getWidth(), getHeight()) / 20.0;
                if (scale <= 0) scale = 10;
            }
            return scale;
        }

        void setPoints(float[] xsIn, float[] ysIn, boolean[] validIn) {
            xs = xsIn;
            ys = ysIn;
            valid = validIn;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w == 0 || h == 0) return;
            double s = scale();
            double x0 = centerX - (w / 2.0) / s;
            double x1 = centerX + (w / 2.0) / s;
            double y1 = centerY + (h / 2.0) / s;
            double y0 = centerY - (h / 2.0) / s;
            double range = Math.max(x1 - x0, y1 - y0);
            double step = 10;
            for (double cand : new double[]{0.25, 0.5, 1, 2, 5, 10, 20, 50}) {
                if (cand * s >= 30) {
                    step = cand;
                    break;
                }
            }
            paintGrid(canvas, x0, x1, y0, y1, step, s, w, h);
            // curve
            if (xs != null && ys != null && valid != null) {
                Path path = new Path();
                boolean penDown = false;
                for (int i = 0; i < xs.length; i++) {
                    if (!valid[i]) {
                        penDown = false;
                        continue;
                    }
                    float px = (float) (w / 2.0 + (xs[i] - centerX) * s);
                    float py = (float) (h / 2.0 - (ys[i] - centerY) * s);
                    if (!penDown) {
                        path.moveTo(px, py);
                        penDown = true;
                    } else {
                        path.lineTo(px, py);
                    }
                }
                canvas.drawPath(path, curvePaint);
            }
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(fmtNum(x0), 6, h - 8, textPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(fmtNum(x1), w - 6, h - 8, textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(fmtNum(y1), 6, 18, textPaint);
        }

        private void paintGrid(Canvas canvas, double x0, double x1, double y0, double y1,
                               double step, double s, int w, int h) {
            double gx = Math.floor(x0 / step) * step;
            for (double x = gx; x <= x1; x += step) {
                float px = (float) (w / 2.0 + (x - centerX) * s);
                boolean axis = Math.abs(x) < 1e-9;
                canvas.drawLine(px, 0, px, h, axis ? axisPaint : gridPaint);
            }
            double gy = Math.floor(y0 / step) * step;
            for (double y = gy; y <= y1; y += step) {
                float py = (float) (h / 2.0 - (y - centerY) * s);
                boolean axis = Math.abs(y) < 1e-9;
                canvas.drawLine(0, py, w, py, axis ? axisPaint : gridPaint);
            }
            if (rangeUnused(x1 - x0) > 0) {
                // no-op keep signature simple
            }
        }

        private static double rangeUnused(double v) {
            return v;
        }

        private static String fmtNum(double v) {
            if (v == Math.rint(v)) return String.valueOf((long) v);
            return String.format(Locale.US, "%.1f", v);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = x;
                    lastY = y;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    double s = scale();
                    if (s > 0) {
                        centerX -= (x - lastX) / s;
                        centerY += (y - lastY) / s;
                    }
                    lastX = x;
                    lastY = y;
                    invalidate();
                    return true;
                }
                default:
                    return super.onTouchEvent(event);
            }
        }
    }

    private LinearLayout buildGraphPage() {
        LinearLayout col = new LinearLayout(context);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout eqRow = row();
        LinearLayout.LayoutParams eqLp = matchWrap();
        eqLp.height = dp(46);
        col.addView(eqRow, eqLp);
        TextView eqLab = text("y =", 16f, NovaTheme.DIM);
        eqLab.setPadding(0, 0, dp(8), 0);
        eqRow.addView(eqLab);
        graphInput = new EditText(context);
        graphInput.setSingleLine(true);
        graphInput.setHint("sin(x)");
        graphInput.setTextColor(NovaTheme.TEXT);
        graphInput.setHintTextColor(NovaTheme.DIM);
        graphInput.setTextSize(16f);
        graphInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        graphInput.setBackground(cell(16));
        eqRow.addView(graphInput, new LinearLayout.LayoutParams(0, -1, 1f));
        graphInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                graphGen++;
                prefs().edit().putString("graph_eq", s.toString()).apply();
                main.removeCallbacks(graphTask);
                main.postDelayed(graphTask, 250L);
            }
        });

        FrameLayout plotCard = new FrameLayout(context);
        plotCard.setBackground(cell(14));
        plotCard.setClipToOutline(true);
        plotCard.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        graphView = new GraphView(context);
        plotCard.addView(graphView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams plotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        plotLp.topMargin = dp(10);
        col.addView(plotCard, plotLp);

        LinearLayout bottomRow = row();
        LinearLayout.LayoutParams bottomLp = matchWrap();
        bottomLp.topMargin = dp(10);
        bottomLp.height = dp(40);
        col.addView(bottomRow, bottomLp);
        TextView resetBtn = deskButton("Reset view", false);
        resetBtn.setBackground(cell(20));
        bottomRow.addView(resetBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, -1));
        resetBtn.setOnClickListener(v -> {
            if (graphView != null) graphView.resetView();
            computeGraph();
        });
        return col;
    }

    private void computeGraph() {
        if (graphView == null || graphInput == null) return;
        final int gen = graphGen;
        final String eq = graphInput.getText().toString().trim();
        final double cx = graphView.centerX;
        final boolean deg = degrees;
        new Thread(() -> {
            int n = 240;
            float[] xs = new float[n];
            float[] ys = new float[n];
            boolean[] ok = new boolean[n];
            double rangeX = 20;
            int w = graphView.getWidth();
            double s = graphView.scale;
            if (s > 0 && w > 0) rangeX = w / s;
            for (int i = 0; i < n; i++) {
                double x = cx + ((double) i / (n - 1) - 0.5) * rangeX;
                Double y = CalculatorEngine.evalValue(eq, deg, x, true);
                xs[i] = (float) x;
                if (y != null && !y.isNaN() && !y.isInfinite()) {
                    ys[i] = y.floatValue();
                    ok[i] = true;
                }
            }
            main.post(() -> {
                if (gen != graphGen || graphView == null) return;
                graphView.setPoints(xs, ys, ok);
            });
        }).start();
    }
}
