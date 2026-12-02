package com.mineenglish.fieldbook;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class StudyUi {
    static final int PAPER = Color.rgb(244, 240, 231);
    static final int WHITE = Color.rgb(255, 252, 245);
    static final int INK = Color.rgb(28, 45, 40);
    static final int PINE = Color.rgb(24, 43, 38);
    static final int MUTED = Color.rgb(86, 98, 88);
    static final int COPPER = Color.rgb(155, 68, 45);
    static final int SAND = Color.rgb(239, 187, 148);
    static final int PALE = Color.rgb(222, 229, 215);
    static final int LINE = Color.rgb(215, 214, 201);
    static final int GREEN = Color.rgb(54, 83, 67);
    private final Context context;

    StudyUi(Context context) { this.context = context; }

    int dp(float n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    void pad(View view, int l, int t, int r, int b) { view.setPadding(dp(l), dp(t), dp(r), dp(b)); }

    TextView text(String value, float size, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(3), 1);
        return text;
    }

    TextView strong(String value, float size, int color) {
        TextView text = text(value, size, color);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    TextView display(String value, float size, int color) {
        TextView text = text(value, size, color);
        text.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        return text;
    }

    GradientDrawable box(int fill, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    GradientDrawable outline(int fill, int radius, int edge) {
        GradientDrawable shape = box(fill, radius);
        shape.setStroke(dp(1), edge);
        return shape;
    }

    TextView button(String label, boolean primary, Runnable action) {
        TextView button = new android.widget.Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(primary ? WHITE : PINE);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinimumHeight(dp(48));
        pad(button, 12, 9, 12, 9);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2393957f),
            primary ? box(PINE, 12) : outline(WHITE, 12, LINE), null));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    void add(LinearLayout parent, View child, int gapAbove) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gapAbove);
        parent.addView(child, params);
    }

    void share(LinearLayout row, View child, int gapBefore) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.leftMargin = dp(gapBefore);
        row.addView(child, params);
    }

    void rule(LinearLayout parent, int color, int gapAbove) {
        View rule = new View(context);
        rule.setBackgroundColor(color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.topMargin = dp(gapAbove);
        parent.addView(rule, params);
    }

    View icon(int type, int color, boolean active) {
        return new View(context) {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                canvas.save();
                float size = Math.min(getWidth(), getHeight());
                canvas.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
                canvas.scale(size / 24, size / 24);
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(active ? 1.8f : 1.5f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                Path route = new Path();
                switch (type) {
                    case 0:
                        canvas.drawRoundRect(5, 4, 20, 17, 2, 2, paint);
                        route.moveTo(3, 8); route.lineTo(3, 20); route.lineTo(16, 20);
                        canvas.drawLine(8, 11, 16, 11, paint);
                        break;
                    case 1:
                        route.moveTo(12, 6); route.cubicTo(9, 4, 6, 4, 3, 5);
                        route.lineTo(3, 18); route.cubicTo(6, 17, 9, 17, 12, 19);
                        route.cubicTo(15, 17, 18, 17, 21, 18); route.lineTo(21, 5);
                        route.cubicTo(18, 4, 15, 4, 12, 6); route.lineTo(12, 19);
                        break;
                    case 2:
                        route.moveTo(3, 18); route.lineTo(9, 8); route.lineTo(13, 14);
                        route.lineTo(16, 9); route.lineTo(21, 18); route.close();
                        canvas.drawCircle(17, 5, 1.5f, paint);
                        break;
                    case 3:
                        route.moveTo(4, 4); route.lineTo(4, 20); route.lineTo(21, 20);
                        canvas.drawLine(9, 16, 9, 11, paint);
                        canvas.drawLine(14, 16, 14, 7, paint);
                        canvas.drawLine(19, 16, 19, 4, paint);
                        break;
                    default:
                        for (int x = 5; x <= 19; x += 7) canvas.drawCircle(x, 12, 0.8f, paint);
                }
                canvas.drawPath(route, paint);
                canvas.restore();
            }
        };
    }

    View contours() {
        return new View(context) {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                canvas.save();
                canvas.scale(getWidth() / 150f, getHeight() / 150f);
                paint.setColor(0x46768b73);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(0.74f);
                for (int ring = 0; ring < 8; ring++) {
                    float step = ring * 8;
                    Path path = new Path();
                    path.moveTo(157 - step, -16);
                    path.cubicTo(133 - step, 24, 172 - step, 36, 149 - step, 59);
                    path.cubicTo(129 - step, 78, 106 - step, 62, 99 - step, 91);
                    path.cubicTo(95 - step, 113, 140 - step, 126, 124 - step, 151);
                    canvas.drawPath(path, paint);
                }
                canvas.restore();
            }
        };
    }
}
