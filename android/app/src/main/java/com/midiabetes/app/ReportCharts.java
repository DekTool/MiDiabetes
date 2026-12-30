package com.midiabetes.app;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.*;

/** Gráficos del informe para la endocrina (v2.3), dibujados en el móvil. */
public class ReportCharts {
    // Colores del tema claro/oscuro (Theme), leídos en cada onDraw.
    private static int green(Context c){ return Theme.of(c).green; }
    private static int yellow(Context c){ return Theme.of(c).yellow; }
    private static int red(Context c){ return Theme.of(c).red; }
    private static int muted(Context c){ return Theme.of(c).muted; }
    private static int txt(Context c){ return Theme.of(c).ink; }
    private static int track(Context c){ return Theme.of(c).surface2; }

    /** Barra segmentada de tiempo en rango: muy bajo/bajo/en rango/alto/muy alto. */
    public static class TirBar extends View {
        private int veryLow, low, inRange, high, veryHigh;
        public TirBar(Context c){ super(c); }
        public void set(int veryLow, int below, int inRange, int above, int veryHigh){
            this.veryLow = veryLow;
            this.low = Math.max(0, below - veryLow);
            this.inRange = inRange;
            this.high = Math.max(0, above - veryHigh);
            this.veryHigh = veryHigh;
            invalidate();
        }
        @Override protected void onDraw(Canvas cv){
            float w = getWidth(), h = getHeight();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int[] vals = {veryLow, low, inRange, high, veryHigh};
            Context c = getContext();
            int[] cols = {red(c), yellow(c), green(c), yellow(c), red(c)};
            String[] labs = {"muy bajo", "bajo", "en rango", "alto", "muy alto"};
            float x = 0;
            for (int i = 0; i < vals.length; i++) {
                if (vals[i] <= 0) continue;
                float segW = w * vals[i] / 100f;
                p.setColor(cols[i]);
                cv.drawRect(x, 0, Math.min(w, x + segW), h * 0.55f, p);
                if (segW > 70) {
                    p.setColor(Theme.of(c).surface); p.setTextSize(30f); p.setFakeBoldText(true);
                    p.setTextAlign(Paint.Align.CENTER);
                    cv.drawText(vals[i] + "%", x + segW / 2, h * 0.40f, p);
                    p.setFakeBoldText(false);
                }
                x += segW;
            }
            // Leyenda
            p.setTextSize(25f); p.setTextAlign(Paint.Align.LEFT);
            float lx = 0;
            for (int i = 0; i < vals.length; i++) {
                String t = labs[i] + " " + vals[i] + "%";
                float tw = p.measureText(t) + 34;
                if (lx + tw > w) break;
                p.setColor(cols[i]); cv.drawCircle(lx + 8, h * 0.82f - 8, 8, p);
                p.setColor(muted(c)); cv.drawText(t, lx + 24, h * 0.82f, p);
                lx += tw + 10;
            }
        }
    }

    /** Barras horizontales etiqueta + % (franjas horarias). */
    public static class HBars extends View {
        private String[] labels = new String[0];
        private int[] values = new int[0]; // % o -1 sin dato
        private int max = 100;
        public HBars(Context c){ super(c); }
        public void set(String[] labels, int[] values, int max){
            this.labels = labels; this.values = values; this.max = Math.max(1, max);
            requestLayout(); invalidate();
        }
        @Override protected void onMeasure(int wSpec, int hSpec){
            int w = MeasureSpec.getSize(wSpec);
            float density = getResources().getDisplayMetrics().density;
            setMeasuredDimension(w, (int) (labels.length * 34 * density));
        }
        @Override protected void onDraw(Canvas cv){
            float w = getWidth(), density = getResources().getDisplayMetrics().density;
            Context c = getContext();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            float rowH = 34 * density, labelW = 150 * density, valW = 64 * density;
            for (int i = 0; i < labels.length; i++) {
                float y = i * rowH;
                p.setColor(txt(c)); p.setTextSize(13 * density); p.setTextAlign(Paint.Align.LEFT);
                cv.drawText(labels[i], 0, y + rowH * 0.68f, p);
                float barX = labelW, barW = w - labelW - valW;
                p.setColor(track(c));
                cv.drawRoundRect(barX, y + rowH * 0.22f, barX + barW, y + rowH * 0.72f,
                        8 * density, 8 * density, p);
                int v = i < values.length ? values[i] : -1;
                if (v >= 0) {
                    p.setColor(v >= 70 ? green(c) : v >= 50 ? yellow(c) : red(c));
                    float fw = barW * Math.min(1f, v / (float) max);
                    if (fw > 0) cv.drawRoundRect(barX, y + rowH * 0.22f, barX + fw,
                            y + rowH * 0.72f, 8 * density, 8 * density, p);
                    p.setColor(txt(c)); p.setFakeBoldText(true);
                    cv.drawText(v + "%", barX + barW + 8 * density, y + rowH * 0.68f, p);
                    p.setFakeBoldText(false);
                } else {
                    p.setColor(muted(c));
                    cv.drawText("—", barX + barW + 8 * density, y + rowH * 0.68f, p);
                }
            }
        }
    }

    /** Perfil por hora del día: media de glucosa 0–23 h con banda de rango. */
    public static class HourlyProfile extends View {
        private int[] mean = new int[24]; // 0 = sin dato
        public HourlyProfile(Context c){ super(c); }
        public void set(int[] mean){ this.mean = mean; invalidate(); }
        @Override protected void onDraw(Canvas cv){
            float w = getWidth(), h = getHeight(), density = getResources().getDisplayMetrics().density;
            float padL = 44 * density, padR = 10 * density, padT = 12 * density, padB = 26 * density;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            Context c = getContext();
            int lo = RangeColors.low(c), hi = RangeColors.high(c);
            // banda en rango
            p.setColor(Theme.withAlpha(green(c), 0x2E));
            cv.drawRect(padL, mapY(hi, h, padT, padB), w - padR, mapY(lo, h, padT, padB), p);
            p.setColor(muted(c)); p.setTextSize(11 * density); p.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(String.valueOf(hi), padL - 6, mapY(hi, h, padT, padB) + 12, p);
            cv.drawText(String.valueOf(lo), padL - 6, mapY(lo, h, padT, padB) + 12, p);
            p.setTextAlign(Paint.Align.CENTER);
            for (int hh = 0; hh <= 24; hh += 6) {
                float x = padL + (w - padL - padR) * hh / 24f;
                cv.drawText(hh + "h", x, h - 6, p);
            }
            boolean any = false;
            for (int v : mean) if (v > 0) any = true;
            if (!any) {
                p.setColor(muted(c)); p.setTextSize(13 * density);
                cv.drawText("Sin datos todavía", w / 2, h / 2, p); return;
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3.5f * density);
            p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
            Float prevX = null, prevY = null;
            for (int hh = 0; hh < 24; hh++) {
                if (mean[hh] <= 0) { prevX = null; continue; }
                float x = padL + (w - padL - padR) * (hh + 0.5f) / 24f;
                float y = mapY(mean[hh], h, padT, padB);
                p.setColor(RangeColors.segmentColor(c, mean[hh]));
                if (prevX != null) cv.drawLine(prevX, prevY, x, y, p);
                prevX = x; prevY = y;
            }
            p.setStyle(Paint.Style.FILL);
            for (int hh = 0; hh < 24; hh++) {
                if (mean[hh] <= 0) continue;
                float x = padL + (w - padL - padR) * (hh + 0.5f) / 24f;
                p.setColor(RangeColors.segmentColor(c, mean[hh]));
                cv.drawCircle(x, mapY(mean[hh], h, padT, padB), 3.5f * density, p);
            }
        }
        private float mapY(long v, float h, float padT, float padB){
            float min = 40, max = 300;
            float vv = Math.max(min, Math.min(max, v));
            return padT + (h - padT - padB) * (1 - (vv - min) / (max - min));
        }
    }

    /** Barras verticales diarias (pasos 14 días). -1 = sin dato. */
    public static class DailyBars extends View {
        private long[] values = new long[0];
        private String[] labels = new String[0];
        private float scale = 1f; private String suffix = "";
        public DailyBars(Context c){ super(c); }
        public void set(long[] values, String[] labels){
            this.values = values; this.labels = labels; invalidate();
        }
        /** v2.4: valores guardados ×scale (p. ej. km×10) se muestran divididos. */
        public void setScale(float scale, String suffix){
            this.scale = scale <= 0 ? 1f : scale;
            this.suffix = suffix == null ? "" : suffix;
            invalidate();
        }
        @Override protected void onDraw(Canvas cv){
            float w = getWidth(), h = getHeight(), density = getResources().getDisplayMetrics().density;
            Context c = getContext();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            long max = 1;
            for (long v : values) max = Math.max(max, v);
            float padB = 22 * density, padT = 20 * density;
            int n = Math.max(1, values.length);
            float slot = w / n, barW = slot * 0.62f;
            for (int i = 0; i < values.length; i++) {
                float x = i * slot + (slot - barW) / 2;
                long v = values[i];
                if (v >= 0) {
                    float bh = (h - padT - padB) * v / (float) max;
                    p.setColor(i == values.length - 1 ? Theme.of(c).accent
                            : Theme.withAlpha(Theme.of(c).accent, 0x99));
                    cv.drawRoundRect(x, h - padB - bh, x + barW, h - padB,
                            4 * density, 4 * density, p);
                    if (v == max && v > 0) {
                        p.setColor(txt(c)); p.setTextSize(10 * density);
                        p.setTextAlign(Paint.Align.CENTER);
                        String txt = scale == 1f ? Steps.fmt(v)
                                : String.format(java.util.Locale.getDefault(),
                                        "%.1f%s", v / scale, suffix);
                        cv.drawText(txt, x + barW / 2, h - padB - bh - 4 * density, p);
                    }
                }
                if (i < labels.length && (i % 2 == 0 || i == values.length - 1)) {
                    p.setColor(muted(c)); p.setTextSize(10 * density);
                    p.setTextAlign(Paint.Align.CENTER);
                    cv.drawText(labels[i], x + barW / 2, h - 6 * density, p);
                }
            }
        }
    }
}
