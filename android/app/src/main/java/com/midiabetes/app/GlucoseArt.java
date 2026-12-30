package com.midiabetes.app;
import android.content.*;
import org.json.JSONArray;
import java.util.*;
import android.graphics.*;

/** Bitmaps con el número de glucosa: icono de barra de estado, icono grande
 *  de la notificación y carátula para Android Auto. */
public class GlucoseArt {

    /**
     * Icono pequeño para la barra de estado. Android pinta los iconos de la
     * barra usando solo el canal alfa (silueta tintada), así que el diseño es
     * una placa opaca redondeada con el número recortado en transparente:
     * se lee como número oscuro sobre placa clara en la barra, y en la
     * cortina de notificaciones la placa se tiñe con el color del rango
     * (verde/amarillo/rojo). El número ocupa todo el ancho posible.
     * Límite físico: la barra de estado reserva ~24dp por icono; no se puede
     * hacer más grande que eso, solo aprovecharlo entero como aquí.
     */
    public static Bitmap statusIcon(int v) {
        // v1.3: dígitos sólidos ocupando todo el icono (antes placa con el
        // número recortado: se veía chiquitito, como dijo el usuario). Android
        // pinta el icono de la barra solo con el canal alfa y lo tiñe: en la
        // barra se ve blanco sobre el fondo del sistema y en la cortina se
        // tiñe con el color del rango (setColor). El tamaño físico lo fija
        // Android (~24dp por icono); esto lo aprovecha entero en alto y ancho.
        int w = 320, h = 256;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        String s = v > 0 ? String.valueOf(v) : "--";
        drawFitted(cv, p, s, w, h, 0.99f, 1.0f);
        return bmp;
    }

    /** Carátula cuadrada grande: fondo del color del rango y número enorme. */
    public static Bitmap cover(Context c, int v, int trend, int delta, int size) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Theme.of(c).surface);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(RangeColors.color(c, v, trend, delta));
        String s = v > 0 ? v + " " + LibreApi.arrow(trend) : "--";
        drawFitted(cv, p, s, size, (int) (size * 0.78f), 0.94f, 0.9f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(size * 0.11f);
        cv.drawText("mg/dL · " + RangeColors.label(c, v, trend, delta),
                size / 2f, size * 0.93f, p);
        return bmp;
    }

    /** Gráfico 12 h: fondo suave teal del tema, banda de rango,
     *  líneas de límite punteadas, horas en el eje y línea de color de zona. */
    public static Bitmap chartBitmap(Context c, int w, int h) {
        return chartBitmapHours(c, w, h, 12);
    }
    /** Gráfica de N horas (v2.6: 3 h en el widget principal). */
    public static Bitmap chartBitmapHours(Context c, int w, int h, int hours) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Theme.Palette th = Theme.of(c);
        cv.drawColor(th.accentSoft);
        SharedPreferences prefs = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        List<long[]> data = Predictor.graphPoints(c);
        if (hours <= 3) { // histórico local: más puntos en 3 h que el gráfico 12 h
            List<long[]> hist = Predictor.historyPoints(c);
            long cutoff = System.currentTimeMillis() - hours * 3600_000L;
            int inWin = 0;
            for (long[] pt : hist) if (pt[0] >= cutoff) inWin++;
            if (inWin >= 2) data = hist;
        }
        float padL = 18f, padR = 74f, padT = 30f, padB = 46f;
        int lo = RangeColors.low(c), hi = RangeColors.high(c);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Banda objetivo
        p.setColor(Theme.withAlpha(th.green, 0x2E));
        cv.drawRect(padL, mapY(hi, h, padT, padB), w - padR, mapY(lo, h, padT, padB), p);
        // Líneas de límite punteadas + etiquetas a la derecha
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f);
        p.setPathEffect(new DashPathEffect(new float[]{10f, 9f}, 0));
        p.setColor(Theme.withAlpha(th.yellow, 0x66));
        cv.drawLine(padL, mapY(hi, h, padT, padB), w - padR, mapY(hi, h, padT, padB), p);
        cv.drawLine(padL, mapY(lo, h, padT, padB), w - padR, mapY(lo, h, padT, padB), p);
        p.setPathEffect(null); p.setStyle(Paint.Style.FILL);
        p.setColor(th.muted); p.setTextSize(30f); p.setTextAlign(Paint.Align.LEFT);
        cv.drawText(String.valueOf(hi), w - padR + 10, mapY(hi, h, padT, padB) + 10, p);
        cv.drawText(String.valueOf(lo), w - padR + 10, mapY(lo, h, padT, padB) + 10, p);
        if (data.size() < 2) {
            p.setTextAlign(Paint.Align.CENTER); p.setTextSize(36f);
            cv.drawText("Sin datos todavía", w / 2f, h / 2f, p);
            return bmp;
        }
        long t1 = data.get(data.size() - 1)[0], t0 = t1 - hours * 3600_000L;
        // Horas en el eje (4 marcas repartidas en el rango)
        p.setTextSize(28f); p.setTextAlign(Paint.Align.CENTER);
        java.text.SimpleDateFormat hf =
            new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        for (int i = 0; i <= 4; i++) {
            long tt = t0 + i * (t1 - t0) / 4;
            float x = padL + (w - padL - padR) * i / 4f;
            if (i == 0) p.setTextAlign(Paint.Align.LEFT);
            else if (i == 4) p.setTextAlign(Paint.Align.RIGHT);
            else p.setTextAlign(Paint.Align.CENTER);
            cv.drawText(hf.format(new Date(tt)), x, h - 12, p);
        }
        // Segmentos de color tramo a tramo: verde en rango, amarillo
        // fuera, rojo muy al límite.
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6f);
        p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND);
        long[] prev = null;
        for (long[] pt : data) {
            if (pt[0] < t0) { prev = pt; continue; }
            if (prev != null && pt[0] - prev[0] <= 2 * 3600_000L) {
                float x1 = padL + (w - padL - padR) * Math.max(0, prev[0] - t0) / (float) (t1 - t0);
                float x2 = padL + (w - padL - padR) * (pt[0] - t0) / (float) (t1 - t0);
                p.setColor(RangeColors.segmentColor(c, (int) pt[1]));
                cv.drawLine(x1, mapY(prev[1], h, padT, padB), x2, mapY(pt[1], h, padT, padB), p);
            }
            prev = pt;
        }
        int v = prefs.getInt("lastValue", 0), trend = prefs.getInt("lastTrend", 3),
            delta = prefs.getInt("lastDelta", 0);
        long[] last = data.get(data.size() - 1);
        p.setStyle(Paint.Style.FILL);
        p.setColor(RangeColors.segmentColor(c, (int) last[1]));
        cv.drawCircle(w - padR, mapY(last[1], h, padT, padB), 11f, p);
        p.setColor(th.surface);
        cv.drawCircle(w - padR, mapY(last[1], h, padT, padB), 5f, p);
        return bmp;
    }
    private static float mapY(long v, int h, float padT, float padB) {
        float min = 40, max = 300, vv = Math.max(min, Math.min(max, v));
        return padT + (h - padT - padB) * (1 - (vv - min) / (max - min));
    }

    /** Dibuja el texto en negrita ocupando el máximo ancho/alto dados. */
    private static void drawFitted(Canvas cv, Paint p, String s, int w, int h,
                                   float widthFrac, float heightFrac) {
        p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        float size = 100f;
        p.setTextSize(size);
        float tw = p.measureText(s);
        Paint.FontMetrics fm = p.getFontMetrics();
        float th = fm.descent - fm.ascent;
        float scale = Math.min((w * widthFrac) / tw, (h * heightFrac) / th);
        p.setTextSize(size * scale);
        fm = p.getFontMetrics();
        cv.drawText(s, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p);
    }
}
