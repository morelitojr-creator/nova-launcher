package com.novaos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

/** A NOVA-styled in-launcher workspace for NOVA mini apps (not Android app surfaces). */
final class NovaWorkspace extends FrameLayout {
    private static final int BG = 0xFF0B0D12;
    private static final int SURFACE = 0xFF141821;
    private static final int SURFACE2 = 0xFF1A1F2B;
    private static final int TEXT = 0xFFE8EBF2;
    private static final int DIM = 0xFF98A2B6;
    private static final int ACCENT = 0xFF7AA2FF;
    private final Context context;
    private final Dp dp;
    private final FrameLayout desktop;
    private final Map<String, Window> windows = new HashMap<>();
    private int z = 10;
    private LinearLayout picker;

    interface Dp { int px(int value); }

    private static final class Window {
        final String id;
        final FrameLayout frame;
        int x, y, w, h, oldX, oldY, oldW, oldH;
        boolean maximized;
        Window(String id, FrameLayout frame, int x, int y, int w, int h) {
            this.id=id; this.frame=frame; this.x=x; this.y=y; this.w=w; this.h=h;
        }
    }

    NovaWorkspace(Context context, Dp dp) {
        super(context);
        this.context = context;
        this.dp = dp;
        setVisibility(GONE);
        setBackgroundColor(BG);
        setFocusableInTouchMode(true);

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(BG);
        addView(shell, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(16), px(6), px(12), px(6));
        top.setBackgroundColor(SURFACE);
        TextView brand = text("✦  NOVA OS", 13, ACCENT);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.08f);
        top.addView(brand, new LinearLayout.LayoutParams(0, px(42), 1f));
        TextClock clock = new TextClock(context);
        clock.setFormat12Hour("h:mm");
        clock.setFormat24Hour("HH:mm");
        clock.setTextColor(TEXT);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        top.addView(clock);
        TextView close = text("×", 28, TEXT);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Return to home screen");
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(px(44), px(42));
        closeLp.leftMargin = px(8);
        top.addView(close, closeLp);
        close.setOnClickListener(v -> hideWorkspace());
        shell.addView(top);

        desktop = new FrameLayout(context);
        desktop.setBackgroundColor(BG);
        shell.addView(desktop, new LinearLayout.LayoutParams(-1, 0, 1f));

        HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(false);
        LinearLayout dock = new LinearLayout(context);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(px(8), px(5), px(8), px(5));
        dock.setBackgroundColor(SURFACE);
        addDock(dock, "Apps", "apps", this::togglePicker);
        addDock(dock, "Notes", "notes", () -> openTool("notes"));
        addDock(dock, "Calc", "calculator", () -> openTool("calculator"));
        addDock(dock, "Files", "files", () -> openTool("files"));
        addDock(dock, "Help", "help", () -> openTool("help"));
        scroller.addView(dock);
        shell.addView(scroller, new LinearLayout.LayoutParams(-1, px(56)));

        TextView hint = text("Drag window titles to move · − hides · × closes", 11, DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(px(4), 0, px(4), px(4));
        shell.addView(hint);

        TextView welcome = text("Open a NOVA mini app from the dock", 15, DIM);
        welcome.setGravity(Gravity.CENTER);
        desktop.addView(welcome, new FrameLayout.LayoutParams(-1, -1));
    }

    private int px(int n) { return dp.px(n); }

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(context);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        return v;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radius));
        if (stroke != 0) d.setStroke(px(1), stroke);
        return d;
    }

    void showWorkspace() {
        setVisibility(VISIBLE);
        bringToFront();
        requestFocus();
    }

    void hideWorkspace() {
        if (picker != null) { removeView(picker); picker = null; }
        setVisibility(GONE);
    }

    private void addDock(LinearLayout dock, String label, String id, Runnable action) {
        TextView button = text(label, 13, TEXT);
        button.setGravity(Gravity.CENTER);
        button.setPadding(px(12), 0, px(12), 0);
        button.setBackground(shape(SURFACE2, 12, 0x33FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, px(42));
        lp.leftMargin = px(3); lp.rightMargin = px(3);
        dock.addView(button, lp);
        button.setOnClickListener(v -> {
            if (!"apps".equals(id)) restore(id);
            action.run();
        });
    }

    private void togglePicker() {
        if (picker != null) { removeView(picker); picker = null; return; }
        picker = new LinearLayout(context);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setPadding(px(16), px(16), px(16), px(16));
        picker.setBackground(shape(SURFACE, 18, 0x33FFFFFF));
        TextView title = text("NOVA apps", 18, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        picker.addView(title);
        String[][] items = {{"Notes","notes"},{"Calculator","calculator"},{"Files","files"},{"NOVA Help","help"}};
        for (String[] item : items) {
            TextView row = text("✦   " + item[0], 15, TEXT);
            row.setPadding(px(12), px(12), px(12), px(12));
            picker.addView(row, new LinearLayout.LayoutParams(-1, -2));
            row.setOnClickListener(v -> { removeView(picker); picker=null; openTool(item[1]); });
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp.leftMargin=px(12); lp.rightMargin=px(12); lp.bottomMargin=px(12);
        addView(picker, lp);
        picker.bringToFront();
    }

    private void restore(String id) {
        Window old = windows.get(id);
        if (old != null) {
            old.frame.setVisibility(VISIBLE);
            old.frame.bringToFront();
            old.frame.setElevation(px(++z));
        }
    }

    private void openTool(String id) {
        restore(id);
        if (windows.containsKey(id)) return;
        String title;
        if ("notes".equals(id)) title="Notes";
        else if ("calculator".equals(id)) title="Calculator";
        else if ("files".equals(id)) title="Files";
        else title="NOVA Help";

        int width = Math.min(px(360), Math.max(px(280), getResources().getDisplayMetrics().widthPixels - px(28)));
        int height = Math.min(px(420), Math.max(px(260), getResources().getDisplayMetrics().heightPixels - px(190)));
        int offset = windows.size() * px(28);
        FrameLayout win = new FrameLayout(context);
        win.setBackground(shape(SURFACE, 14, 0x33FFFFFF));
        win.setElevation(px(++z));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        win.addView(column, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout titlebar = new LinearLayout(context);
        titlebar.setGravity(Gravity.CENTER_VERTICAL);
        titlebar.setPadding(px(12), 0, px(6), 0);
        titlebar.setBackground(shape(SURFACE2, 14, 0));
        TextView titleView = text("✦  " + title, 13, TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titlebar.addView(titleView, new LinearLayout.LayoutParams(0, px(46), 1f));
        TextView minimize = text("−", 22, DIM);
        minimize.setGravity(Gravity.CENTER);
        titlebar.addView(minimize, new LinearLayout.LayoutParams(px(36), px(42)));
        TextView maximize = text("□", 18, DIM);
        maximize.setGravity(Gravity.CENTER);
        titlebar.addView(maximize, new LinearLayout.LayoutParams(px(38), px(42)));
        TextView close = text("×", 24, TEXT);
        close.setGravity(Gravity.CENTER);
        titlebar.addView(close, new LinearLayout.LayoutParams(px(38), px(42)));
        column.addView(titlebar);
        FrameLayout body = new FrameLayout(context);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView grip = text("◢", 15, DIM);
        grip.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams gripLp = new FrameLayout.LayoutParams(px(34), px(30), Gravity.RIGHT|Gravity.BOTTOM);
        win.addView(grip, gripLp);

        int maxWidth = Math.max(px(260), getResources().getDisplayMetrics().widthPixels - px(20));
        width=Math.min(width,maxWidth);
        int x=px(10)+(offset%Math.max(px(1), px(50)));
        int y=px(12)+offset;
        Window record = new Window(id, win, x,y,width,height);
        windows.put(id,record);
        buildToolBody(id, body);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.LEFT);
        lp.leftMargin=x; lp.topMargin=y;
        desktop.addView(win,lp);
        titleView.setOnTouchListener((v,event)->drag(record,event));
        maximize.setOnClickListener(v->maximize(record));
        minimize.setOnClickListener(v->win.setVisibility(GONE));
        close.setOnClickListener(v->{desktop.removeView(win);windows.remove(id);});
        win.setOnClickListener(v->{win.bringToFront();win.setElevation(px(++z));});
        grip.setOnTouchListener((v,event)->resize(record,event));
        win.bringToFront();
    }

    private boolean drag(Window record, MotionEvent e) {
        if (record.maximized) return true;
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: record.oldX=(int)e.getRawX()-record.x; record.oldY=(int)e.getRawY()-record.y; return true;
            case MotionEvent.ACTION_MOVE:
                record.x=(int)e.getRawX()-record.oldX; record.y=(int)e.getRawY()-record.oldY;
                clamp(record); applyBounds(record); return true;
            default: return true;
        }
    }

    private boolean resize(Window record, MotionEvent e) {
        switch(e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: record.oldX=(int)e.getRawX(); record.oldY=(int)e.getRawY(); record.oldW=record.w; record.oldH=record.h; return true;
            case MotionEvent.ACTION_MOVE:
                record.w=Math.max(px(260),record.oldW+(int)e.getRawX()-record.oldX);
                record.h=Math.max(px(200),record.oldH+(int)e.getRawY()-record.oldY);
                clamp(record); applyBounds(record); return true;
            default: return true;
        }
    }

    private void clamp(Window r) {
        int maxW=Math.max(px(260),desktop.getWidth()-px(8));
        int maxH=Math.max(px(200),desktop.getHeight()-px(8));
        r.w=Math.min(r.w,maxW); r.h=Math.min(r.h,maxH);
        r.x=Math.max(0,Math.min(r.x,desktop.getWidth()-r.w));
        r.y=Math.max(0,Math.min(r.y,desktop.getHeight()-px(46)));
    }

    private void applyBounds(Window r) {
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)r.frame.getLayoutParams();
        lp.width=r.w; lp.height=r.h; lp.leftMargin=r.x; lp.topMargin=r.y;
        r.frame.setLayoutParams(lp);
    }

    private void maximize(Window r) {
        if (r.maximized) {
            r.x=r.oldX; r.y=r.oldY; r.w=r.oldW; r.h=r.oldH;
            r.maximized=false; applyBounds(r);
            return;
        }
        r.oldX=r.x; r.oldY=r.y; r.oldW=r.w; r.oldH=r.h;
        r.x=0; r.y=0; r.w=desktop.getWidth(); r.h=desktop.getHeight();
        r.maximized=true; applyBounds(r);
    }

    private void buildToolBody(String id, FrameLayout body) {
        if ("notes".equals(id)) {
            EditText note=new EditText(context);
            note.setGravity(Gravity.TOP|Gravity.LEFT);
            note.setTextColor(TEXT); note.setHintTextColor(DIM);
            note.setHint("Write a note…"); note.setTextSize(TypedValue.COMPLEX_UNIT_SP,15);
            note.setPadding(px(14),px(12),px(14),px(28));
            note.setBackgroundColor(Color.TRANSPARENT);
            SharedPreferences prefs=context.getSharedPreferences("nova-mini-apps",Context.MODE_PRIVATE);
            note.setText(prefs.getString("note",""));
            note.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int a,int c,int f) {}
                public void onTextChanged(CharSequence s,int a,int b,int c) { prefs.edit().putString("note",s.toString()).apply(); }
                public void afterTextChanged(Editable e) {}
            });
            body.addView(note,new FrameLayout.LayoutParams(-1,-1));
        } else if ("calculator".equals(id)) {
            LinearLayout calc=new LinearLayout(context);
            calc.setOrientation(LinearLayout.VERTICAL); calc.setPadding(px(10),px(10),px(10),px(30));
            TextView display=text("0",26,TEXT); display.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
            display.setPadding(px(8),0,px(8),px(8));
            calc.addView(display,new LinearLayout.LayoutParams(-1,px(60)));
            String[] keys={"7","8","9","÷","4","5","6","×","1","2","3","−","C","0","=","+"};
            StringBuilder expression=new StringBuilder();
            for(int r=0;r<4;r++) {
                LinearLayout row=new LinearLayout(context); row.setGravity(Gravity.CENTER);
                for(int c=0;c<4;c++) {
                    String key=keys[r*4+c];
                    TextView b=text(key,18,("÷×−+".contains(key)?ACCENT:TEXT)); b.setGravity(Gravity.CENTER);
                    b.setBackground(shape(SURFACE2,10,0));
                    LinearLayout.LayoutParams bp=new LinearLayout.LayoutParams(0,px(48),1f); bp.setMargins(px(3),px(3),px(3),px(3)); row.addView(b,bp);
                    b.setOnClickListener(v->{
                        if("C".equals(key)){expression.setLength(0);display.setText("0");}
                        else if("=".equals(key)){String result=calculate(expression.toString());display.setText(result);expression.setLength(0);if(!"Error".equals(result))expression.append(result);}
                        else {expression.append(key);display.setText(expression.toString());}
                    });
                }
                calc.addView(row,new LinearLayout.LayoutParams(-1,0,1f));
            }
            body.addView(calc,new FrameLayout.LayoutParams(-1,-1));
        } else {
            LinearLayout page=new LinearLayout(context);
            page.setOrientation(LinearLayout.VERTICAL); page.setPadding(px(16),px(14),px(16),px(18));
            if("files".equals(id)) {
                TextView title=text("Sample files",18,TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); page.addView(title);
                for(String line:new String[]{"▸  Documents","▸  Pictures","▸  Downloads","   README.txt"}) {
                    TextView item=text(line,15,DIM); item.setPadding(px(4),px(12),px(4),px(12)); page.addView(item);
                }
                TextView note=text("Demo list only. It does not read phone storage.",12,DIM); page.addView(note);
            } else {
                TextView title=text("NOVA mini apps",18,TEXT); title.setTypeface(Typeface.DEFAULT_BOLD); page.addView(title);
                TextView note=text("Move windows by dragging the title. Resize from the lower corner. These tools run inside NOVA. Installed Android apps open separately; floating launch depends on Vivo freeform support.",14,DIM);
                note.setPadding(0,px(10),0,0); page.addView(note);
            }
            ScrollView scroll=new ScrollView(context); scroll.addView(page); body.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        }
    }

    private String calculate(String value) {
        String expression=value.replace("−","-").replace("×","*").replace("÷","/");
        int op=-1;
        for(int i=1;i<expression.length();i++) if("+-*/".indexOf(expression.charAt(i))>=0){op=i;break;}
        if(op<1||op>=expression.length()-1)return "Error";
        try {
            double a=Double.parseDouble(expression.substring(0,op));
            double b=Double.parseDouble(expression.substring(op+1));
            char c=expression.charAt(op);
            double n=c=='+'?a+b:c=='-'?a-b:c=='*'?a*b:b==0?Double.NaN:a/b;
            if(Double.isNaN(n)||Double.isInfinite(n))return "Error";
            return String.valueOf(n);
        } catch(NumberFormatException ex){return "Error";}
    }
}
