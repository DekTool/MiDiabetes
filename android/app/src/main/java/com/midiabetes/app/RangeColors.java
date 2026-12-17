package com.midiabetes.app;
import android.content.*;

/**
 * Colores por zona (v1.6, lógica sensata tras las capturas de la persona usuaria:
 * 167 en rango salía en rojo por un delta grande; eso ya no pasa).
 *  verde    = dentro de su rango (70-180 por defecto), aunque suba o baje
 *  amarillo = fuera de rango
 *  rojo     = solo muy al límite (<54 o >250 por defecto), o flecha doble
 *             estando ya fuera/cerca del límite, o predicción de cruzar el
 *             límite rojo en ~15 min.
 * Un cambio grande dentro de rango NO es rojo: es información, no alarma.
 */
public class RangeColors {
    public static final int GREEN = 0xFF2ECC71;
    public static final int YELLOW = 0xFFF5C518;
    public static final int RED = 0xFFE5484D;
    public static final int NEUTRAL = 0xFF94A3B8;
    /** Fondo oscuro verdoso tipo Dulce para widgets/notificación. */
    public static final int DARK_BG = 0xFF0B1512;

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }
    public static int low(Context c)     { return p(c).getInt("limLow", 70); }
    public static int high(Context c)    { return p(c).getInt("limHigh", 180); }
    public static int redLow(Context c)  { return p(c).getInt("limRedLow", 54); }
    public static int redHigh(Context c) { return p(c).getInt("limRedHigh", 250); }
    public static void save(Context c, int low, int high, int redLow, int redHigh) {
        p(c).edit().putInt("limLow", low).putInt("limHigh", high)
                  .putInt("limRedLow", redLow).putInt("limRedHigh", redHigh).apply();
    }

    /** 0 verde, 1 amarillo, 2 rojo. v<=0 = sin lectura. delta = cambio 15 min. */
    public static int level(Context c, int v, int trend, int delta) {
        return level(c, v, trend, delta, true);
    }
    public static int level(Context c, int v, int trend, int delta, boolean usePrediction) {
        if (v <= 0) return -1;
        if (v < redLow(c) || v > redHigh(c)) return 2;
        if (trend == 1 && v <= low(c) + 15) return 2;
        if (trend == 5 && v >= high(c) - 15) return 2;
        if (usePrediction) {
            int p15 = Predictor.predict15(c);
            if (p15 > 0 && (p15 < redLow(c) || p15 > redHigh(c))) return 2;
        }
        if (v < low(c) || v > high(c)) return 1;
        return 0;
    }
    /** Nivel puro por valor, para colorear tramo a tramo la gráfica. */
    public static int segmentLevel(Context c, int v) {
        if (v <= 0) return -1;
        if (v < redLow(c) || v > redHigh(c)) return 2;
        if (v < low(c) || v > high(c)) return 1;
        return 0;
    }
    public static int segmentColor(Context c, int v) {
        return colorForLevel(segmentLevel(c, v));
    }
    public static int color(Context c, int v, int trend, int delta) {
        return colorForLevel(level(c, v, trend, delta));
    }
    public static int colorForLevel(int level) {
        switch (level) {
            case 0: return GREEN;
            case 1: return YELLOW;
            case 2: return RED;
            default: return NEUTRAL;
        }
    }
    public static int onColor(int level) {
        return level == 1 ? 0xFF1A1A1A : 0xFFFFFFFF;
    }
    public static String label(Context c, int v, int trend, int delta) {
        if (v <= 0) return "sin lectura";
        if (v < redLow(c)) return "MUY BAJA";
        if (v > redHigh(c)) return "MUY ALTA";
        if (level(c, v, trend, delta) == 2)
            return trend == 1 ? "bajando en picado" : "subiendo en picado";
        if (v < low(c)) return "BAJA";
        if (v > high(c)) return "ALTA";
        return "en rango";
    }
    public static String dot(Context c, int v, int trend, int delta) {
        switch (level(c, v, trend, delta)) {
            case 0: return "🟢";
            case 1: return "🟡";
            case 2: return "🔴";
            default: return "⚪";
        }
    }
}
