package com.example.npjava;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** View factories shared by the Database Manager screens (everything is built in code, no XML). */
final class DbUi {

    private DbUi() {}

    static final int BTN_ACCENT = 0, BTN_OUTLINE = 1, BTN_TEXT = 2, BTN_DANGER = 3, BTN_MUTED = 4;

    // ------------------------------------------------------------------ basics

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static int col(Context c, int res) {
        return c.getColor(res);
    }

    static GradientDrawable rect(Context c, int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(dp(c, 1), stroke);
        return g;
    }

    static Drawable ripple(Context c, Drawable bg) {
        return new RippleDrawable(ColorStateList.valueOf(col(c, R.color.np_accent_soft)), bg, null);
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lpMargin(Context c, int w, int h, float l, float t, float r, float b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    static TextView label(Context c, CharSequence text, float sp, int colorRes, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(col(c, colorRes));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView mono(Context c, CharSequence text, float sp, int colorRes) {
        TextView t = label(c, text, sp, colorRes, false);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    static TextView button(Context c, String text, int style, View.OnClickListener l) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        t.setMinHeight(dp(c, 40));
        int fill = 0, stroke = 0, text0;
        switch (style) {
            case BTN_ACCENT:
                fill = col(c, R.color.np_accent);
                text0 = R.color.np_on_accent;
                break;
            case BTN_OUTLINE:
                stroke = col(c, R.color.np_border);
                text0 = R.color.np_text_strong;
                break;
            case BTN_DANGER:
                text0 = R.color.np_danger;
                break;
            case BTN_MUTED:
                text0 = R.color.np_muted;
                break;
            default:
                text0 = R.color.np_accent;
        }
        t.setTextColor(col(c, text0));
        t.setBackground(ripple(c, rect(c, fill, stroke, 20)));
        t.setClickable(true);
        t.setFocusable(true);
        if (l != null) t.setOnClickListener(l);
        return t;
    }

    static ImageView iconView(Context c, int drawable, int colorRes, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(drawable);
        v.setColorFilter(col(c, colorRes));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setLayoutParams(new ViewGroup.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** Round 44dp icon button with ripple. */
    static ImageView iconButton(Context c, int drawable, int colorRes, String description, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageResource(drawable);
        v.setColorFilter(col(c, colorRes));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(c, 10);
        v.setPadding(pad, pad, pad, pad);
        v.setBackground(ripple(c, new ColorDrawable(Color.TRANSPARENT)));
        v.setContentDescription(description);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        v.setClickable(true);
        v.setFocusable(true);
        if (l != null) v.setOnClickListener(l);
        return v;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        l.setBackground(rect(c, col(c, R.color.np_surface), col(c, R.color.np_border), 16));
        return l;
    }

    static TextView chip(Context c, String text, int colorRes) {
        TextView t = label(c, text, 11, colorRes, true);
        t.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        t.setBackground(rect(c, 0, col(c, colorRes), 10));
        return t;
    }

    static EditText input(Context c, String hint, String text) {
        EditText e = new EditText(c);
        e.setHint(hint);
        if (text != null) e.setText(text);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setTextColor(col(c, R.color.np_text_strong));
        e.setHintTextColor(col(c, R.color.np_muted));
        e.setSingleLine(true);
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        e.setBackground(rect(c, col(c, R.color.np_bg), col(c, R.color.np_border), 12));
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    static FrameLayout.LayoutParams fabParams(Context c) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(c, 56), dp(c, 56), Gravity.BOTTOM | Gravity.END);
        p.setMargins(0, 0, dp(c, 18), dp(c, 18));
        return p;
    }

    static View fab(Context c, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageResource(R.drawable.ic_add);
        v.setColorFilter(col(c, R.color.np_on_accent));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(c, 16);
        v.setPadding(pad, pad, pad, pad);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(col(c, R.color.np_accent));
        v.setBackground(ripple(c, g));
        v.setElevation(dp(c, 6));
        v.setContentDescription("Add");
        v.setOnClickListener(l);
        v.setLayoutParams(fabParams(c));
        return v;
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    // ------------------------------------------------------------------ scroll view with a height cap

    static final class MaxHeightScroll extends ScrollView {
        private final int maxHeight;

        MaxHeightScroll(Context c, int maxHeight) {
            super(c);
            this.maxHeight = maxHeight;
            setOverScrollMode(OVER_SCROLL_NEVER);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
        }
    }

    // ------------------------------------------------------------------ dialog

    /** Card style dialog: title, optional message, custom body, inline error line and buttons. */
    static final class Dlg {
        interface Action {
            void run(Dlg d);
        }

        private final Context ctx;
        private final Dialog dialog;
        private final LinearLayout box;
        private final LinearLayout body;
        private final TextView errorView;
        private final LinearLayout buttonRow;

        Dlg(Context c, String title) {
            ctx = c;
            dialog = new Dialog(c, R.style.Theme_NPJAVA_DbDialog);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 12));
            box.setBackground(rect(c, col(c, R.color.np_surface), col(c, R.color.np_border), 28));

            TextView t = label(c, title, 19, R.color.np_text_strong, true);
            box.addView(t, lpMargin(c, -1, -2, 0, 0, 0, 12));

            int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.55f);
            MaxHeightScroll scroll = new MaxHeightScroll(c, maxH);
            body = new LinearLayout(c);
            body.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
            box.addView(scroll, lp(-1, -2));

            errorView = label(c, "", 13, R.color.np_danger, false);
            errorView.setVisibility(View.GONE);
            box.addView(errorView, lpMargin(c, -1, -2, 0, 8, 0, 0));

            buttonRow = new LinearLayout(c);
            buttonRow.setOrientation(LinearLayout.HORIZONTAL);
            buttonRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            box.addView(buttonRow, lpMargin(c, -1, -2, 0, 12, 0, 0));

            dialog.setContentView(box);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
        }

        Dlg message(CharSequence text) {
            TextView t = label(ctx, text, 14, R.color.np_text, false);
            t.setLineSpacing(0, 1.15f);
            body.addView(t, lp(-1, -2));
            return this;
        }

        Dlg add(View v) {
            body.addView(v, lp(-1, -2));
            return this;
        }

        Dlg add(View v, LinearLayout.LayoutParams p) {
            body.addView(v, p);
            return this;
        }

        /** Adds a button on the right; a null action just closes the dialog. */
        Dlg button(String text, int style, Action a) {
            TextView b = DbUi.button(ctx, text, style, v -> {
                if (a == null) dismiss();
                else a.run(this);
            });
            buttonRow.addView(b, lpMargin(ctx, -2, -2, 4, 0, 0, 0));
            return this;
        }

        /** Adds a button at the left edge (e.g. Delete). */
        Dlg leftButton(String text, int style, Action a) {
            TextView b = DbUi.button(ctx, text, style, v -> a.run(this));
            View spacer = new View(ctx);
            buttonRow.addView(b, 0, lp(-2, -2));
            buttonRow.addView(spacer, 1, new LinearLayout.LayoutParams(0, 1, 1f));
            return this;
        }

        Dlg focus(EditText e) {
            e.requestFocus();
            Window w = dialog.getWindow();
            if (w != null) {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            return this;
        }

        void error(String msg) {
            errorView.setText(msg);
            errorView.setVisibility(msg == null || msg.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void busy(boolean busy) {
            for (int i = 0; i < buttonRow.getChildCount(); i++) buttonRow.getChildAt(i).setEnabled(!busy);
            if (busy) error(null);
        }

        void dismiss() {
            try {
                dialog.dismiss();
            } catch (RuntimeException ignored) {
            }
        }

        Dlg show() {
            dialog.show();
            Window w = dialog.getWindow();
            if (w != null) {
                int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                w.setLayout(Math.min(dp(ctx, 440), (int) (screenW * 0.92f)), WindowManager.LayoutParams.WRAP_CONTENT);
            }
            return this;
        }
    }


    // ------------------------------------------------------------------ popup menu (three dots)

    /** Rounded card menu, same look as the file tree menu of the main screen. */
    static final class Pop {
        private static final class Item {
            String title;
            int icon;
            boolean danger;
            Runnable action;
        }

        private final Context ctx;
        private final java.util.List<Item> items = new java.util.ArrayList<>();

        Pop(Context c) {
            ctx = c;
        }

        Pop add(String title, int icon, boolean danger, Runnable action) {
            Item i = new Item();
            i.title = title;
            i.icon = icon;
            i.danger = danger;
            i.action = action;
            items.add(i);
            return this;
        }

        Pop add(String title, Runnable action) {
            return add(title, 0, false, action);
        }

        void show(View anchor) {
            show(anchor, Gravity.END);
        }

        void show(View anchor, int gravity) {
            final int radius = dp(ctx, 20);
            final android.widget.PopupWindow[] holder = new android.widget.PopupWindow[1];

            LinearLayout list = new LinearLayout(ctx);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setMinimumWidth(dp(ctx, 180));
            for (final Item it : items) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(ctx, it.icon != 0 ? 20 : 18), dp(ctx, 13), dp(ctx, 18), dp(ctx, 13));
                row.setBackground(ripple(ctx, new ColorDrawable(Color.TRANSPARENT)));
                row.setClickable(true);
                row.setFocusable(true);
                if (it.icon != 0) {
                    ImageView icon = new ImageView(ctx);
                    icon.setImageResource(it.icon);
                    icon.setColorFilter(col(ctx, it.danger ? R.color.np_danger : R.color.np_icon));
                    row.addView(icon, lpMargin(ctx, dp(ctx, 20), dp(ctx, 20), 0, 0, 12, 0));
                }
                row.addView(label(ctx, it.title, 14, it.danger ? R.color.np_danger : R.color.np_text, false));
                row.setOnClickListener(v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    if (it.action != null) it.action.run();
                });
                list.addView(row, lp(-1, -2));
            }

            int maxH = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.6f);
            MaxHeightScroll scroll = new MaxHeightScroll(ctx, maxH);
            scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));

            FrameLayout card = new FrameLayout(ctx);
            card.setBackground(rect(ctx, col(ctx, R.color.np_surface), col(ctx, R.color.np_border), 20));
            card.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
            card.setClipToOutline(true);
            card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View v, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
                }
            });

            android.widget.PopupWindow pw = new android.widget.PopupWindow(card, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, true);
            pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            pw.setOutsideTouchable(true);
            holder[0] = pw;
            pw.showAsDropDown(anchor, 0, 0, gravity);
        }
    }

    // ------------------------------------------------------------------ data grid

    interface RowClick {
        void onClick(int index);
    }

    interface HeaderClick {
        void onClick(int colIndex);
    }

    static boolean isNullCell(Object v) {
        return v == null;
    }

    static String fmt(Object v) {
        if (v == null) return "NULL";
        if (v instanceof byte[]) return "[BLOB " + ((byte[]) v).length + " B]";
        String s = String.valueOf(v).replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }

    /**
     * Scrollable table. With sticky=true the header stays put while rows scroll vertically and the view
     * must be given a bounded height; with sticky=false it wraps its content (used for SQL results).
     */
    static View grid(Context c, List<String> cols, List<Object[]> rows, int rowOffset, boolean numbers,
                     RowClick onRow, HeaderClick onHeader, int sortCol, boolean asc, boolean sticky) {
        Paint paint = new Paint();
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13, c.getResources().getDisplayMetrics()));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        int pad = dp(c, 10);
        int[] widths = new int[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            float m = paint.measureText(cols.get(i)) + (i == sortCol ? dp(c, 16) : 0);
            for (Object[] r : rows) m = Math.max(m, paint.measureText(fmt(r[i])));
            widths[i] = Math.max(dp(c, 64), Math.min(dp(c, 240), (int) m + 2 * pad));
        }
        int numW = dp(c, 46);

        LinearLayout table = new LinearLayout(c);
        table.setOrientation(LinearLayout.VERTICAL);

        // header
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setBackgroundColor(col(c, R.color.np_panel));
        if (numbers) header.addView(cell(c, "#", numW, R.color.np_muted, true, false, Gravity.CENTER));
        for (int i = 0; i < cols.size(); i++) {
            String title = cols.get(i) + (i == sortCol ? (asc ? " ▲" : " ▼") : "");
            TextView h = cell(c, title, widths[i], R.color.np_text_strong, true, false, Gravity.START | Gravity.CENTER_VERTICAL);
            if (onHeader != null) {
                final int idx = i;
                h.setOnClickListener(v -> onHeader.onClick(idx));
                h.setBackground(ripple(c, new ColorDrawable(Color.TRANSPARENT)));
            }
            header.addView(h);
        }
        table.addView(header, lp(-2, -2));

        // rows
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < rows.size(); r++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            int bg = col(c, (r % 2 == 0) ? R.color.np_surface : R.color.np_bg);
            row.setBackground(ripple(c, new ColorDrawable(bg)));
            if (numbers) row.addView(cell(c, String.valueOf(rowOffset + r + 1), numW, R.color.np_muted, false, false, Gravity.CENTER));
            Object[] data = rows.get(r);
            for (int i = 0; i < cols.size(); i++) {
                Object v = data[i];
                boolean special = v == null || v instanceof byte[];
                row.addView(cell(c, fmt(v), widths[i], special ? R.color.np_muted : R.color.np_text, false, special,
                        Gravity.START | Gravity.CENTER_VERTICAL));
            }
            if (onRow != null) {
                final int idx = r;
                row.setOnClickListener(v -> onRow.onClick(idx));
            }
            box.addView(row, lp(-2, -2));
        }

        if (sticky) {
            ScrollView sv = new ScrollView(c);
            sv.addView(box, new FrameLayout.LayoutParams(-2, -2));
            table.addView(sv, new LinearLayout.LayoutParams(-2, 0, 1f));
        } else {
            table.addView(box, lp(-2, -2));
        }

        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(true);
        hs.addView(table, new FrameLayout.LayoutParams(-2, sticky ? -1 : -2));
        return hs;
    }

    private static TextView cell(Context c, String text, int width, int colorRes, boolean bold, boolean italic, int gravity) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(col(c, colorRes));
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : (italic ? Typeface.defaultFromStyle(Typeface.ITALIC) : Typeface.DEFAULT));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setGravity(gravity);
        t.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        t.setLayoutParams(new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }
}
