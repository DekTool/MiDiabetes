package com.midiabetes.app;
import android.content.*;
import org.json.*;
import java.util.*;

/**
 * Predicción de rango y aprendizaje local (v1.6).
 *
 * Todo ocurre en el móvil, sin red extra: cada lectura que ya descargamos
 * se guarda en un histórico local (7 días), se estima la velocidad reciente
 * (mg/dL por minuto, regresión sobre los últimos ~20 min) y se predice la
 * glucosa a 15 y 30 min. Cada predicción se guarda y, cuando llega la
 * lectura real, se compara: con ese error la app ajusta un factor de
 * calibración personal (si la persona usuaria suele subir menos de lo previsto, las
 * siguientes predicciones se suavizan solas) y calcula su precisión.
 *
 * Es una ayuda visual, no una recomendación médica ni de dosis.
 */
public class Predictor {
    private static final long MIN = 60_000L;
    private static final long KEEP_MS = 30L * 24 * 3600_000L;

    private static SharedPreferences state(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }
    private static SharedPreferences hist(Context c) {
        return c.getSharedPreferences("history", Context.MODE_PRIVATE);
    }

    /** Puntos [millis, mgdl] del gráfico cacheado (12 h) + lectura actual. */
    public static List<long[]> graphPoints(Context c) {
        List<long[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(state(c).getString("lastGraph", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray pt = a.getJSONArray(i);
                out.add(new long[]{pt.getLong(0), pt.getLong(1)});
            }
        } catch (Exception ignored) {}
        int v = state(c).getInt("lastValue", 0);
        long t = state(c).getLong("lastTime", 0);
        if (v > 0 && t > 0 && (out.isEmpty() || out.get(out.size() - 1)[0] < t))
            out.add(new long[]{t, v});
        Collections.sort(out, (a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    /** Histórico local aprendido (hasta 7 días), ordenado. */
    public static List<long[]> historyPoints(Context c) {
        List<long[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(hist(c).getString("points", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray pt = a.getJSONArray(i);
                out.add(new long[]{pt.getLong(0), pt.getLong(1)});
            }
        } catch (Exception ignored) {}
        if (out.size() < 4) { // aún aprendiendo: usa el gráfico de 12 h
            List<long[]> g = graphPoints(c);
            if (g.size() > out.size()) return g;
        }
        Collections.sort(out, (a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    /** Cambio en los últimos ~15 min (contra la lectura de hace 15 min). */
    public static int delta15(List<long[]> pts, int value, long time) {
        long bestDt = Long.MAX_VALUE; long bestV = -1;
        for (long[] pt : pts) {
            long ago = time - pt[0];
            if (ago < 8 * MIN || ago > 25 * MIN) continue;
            long dt = Math.abs(ago - 15 * MIN);
            if (dt < bestDt) { bestDt = dt; bestV = pt[1]; }
        }
        return bestV >= 0 ? value - (int) bestV : 0;
    }

    /** Velocidad reciente mg/dL/min: regresión lineal últimos 20 min,
     *  con más peso a lo reciente. Limitada a ±3 mg/dL/min. */
    public static double slopePerMin(List<long[]> pts, long time) {
        double sw = 0, sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (long[] pt : pts) {
            long ago = time - pt[0];
            if (ago < 0 || ago > 20 * MIN) continue;
            double x = -ago / (double) MIN;          // minutos, 0 = ahora
            double w = 1.0 + (20.0 + x) / 20.0;      // reciente pesa el doble
            sw += w; sx += w * x; sy += w * pt[1];
            sxx += w * x * x; sxy += w * x * pt[1];
        }
        double den = sw * sxx - sx * sx;
        if (sw == 0 || Math.abs(den) < 1e-9) return 0;
        double slope = (sw * sxy - sx * sy) / den;
        return Math.max(-3.0, Math.min(3.0, slope));
    }

    /** Factor de calibración personal aprendido (1 = sin ajuste). */
    public static double calibration(Context c) {
        return hist(c).getFloat("calib", 1.0f);
    }

    /** Predicción a X minutos con velocidad calibrada y frenado suave. */
    public static int predict(Context c, int value, double slope, int minutes) {
        return predict(c,value,slope,minutes,true);
    }
    /** Con IOB/COB/contexto (v1.7) o solo velocidad, para autoevaluarse. */
    public static int predict(Context c, int value, double slope, int minutes, boolean withIobCob) {
        double damp = minutes <= 15 ? 1.0 : 0.85;
        double p = value + slope * calibration(c) * minutes * damp;
        if (withIobCob) p += HealthLog.futureEffect(c, minutes);
        return (int) Math.round(Math.max(30, Math.min(400, p)));
    }
    /** Recalcula la predicción guardada (tras registrar insulina/hidratos). */
    public static void recompute(Context c) {
        SharedPreferences p = state(c);
        int v = p.getInt("lastValue", 0); if (v <= 0) return;
        double slope = p.getFloat("lastSlope", 0f);
        p.edit().putInt("lastPred15", predict(c, v, slope, 15))
                .putInt("lastPred30", predict(c, v, slope, 30)).apply();
    }
    public static int predict15(Context c) {
        SharedPreferences p = state(c);
        int v = p.getInt("lastValue", 0);
        if (v <= 0) return 0;
        int stored = p.getInt("lastPred15", 0);
        if (stored > 0) return stored;
        return predict(c, v, slopePerMin(graphPoints(c), p.getLong("lastTime", 0)), 15);
    }
    public static int predict30(Context c) {
        SharedPreferences p = state(c);
        int v = p.getInt("lastValue", 0);
        if (v <= 0) return 0;
        int stored = p.getInt("lastPred30", 0);
        if (stored > 0) return stored;
        return predict(c, v, slopePerMin(graphPoints(c), p.getLong("lastTime", 0)), 30);
    }

    /** Aviso amable si la predicción sale del rango. "" si no. Sin dosis. */
    public static String warning(Context c, int value) {
        if (value <= 0) return "";
        int p15 = predict15(c), p30 = predict30(c);
        int lo = RangeColors.low(c), hi = RangeColors.high(c);
        if (value >= lo && value <= hi) {
            if (p15 < lo) return "camino de salir por abajo";
            if (p15 > hi) return "camino de salir por arriba";
            if (p30 < lo) return "en 30 min podría bajar de " + lo;
            if (p30 > hi) return "en 30 min podría pasar de " + hi;
        }
        return "";
    }

    /**
     * Al llegar una lectura nueva: guarda histórico, evalúa predicciones
     * maduras (ajusta calibración y precisión) y deja la predicción nueva
     * en "state" para widgets/notificación/coche.
     * Devuelve [delta15, pred15, pred30].
     */
    public static int[] onFetch(Context c, int value, long time, List<long[]> graph) {
        List<long[]> pts = new ArrayList<>(graph);
        if (pts.isEmpty() || pts.get(pts.size() - 1)[0] < time)
            pts.add(new long[]{time, value});
        Collections.sort(pts, (a, b) -> Long.compare(a[0], b[0]));

        int d15 = delta15(pts, value, time);
        double slope = slopePerMin(pts, time);
        int p15 = predict(c, value, slope, 15);
        int p15raw = predict(c, value, slope, 15, false);
        int p30 = predict(c, value, slope, 30);

        // --- Histórico local: fusiona gráfico + lectura, poda a 7 días ---
        TreeMap<Long, Long> merged = new TreeMap<>();
        for (long[] pt : historyPointsRaw(c)) merged.put(pt[0] / MIN, pt[1]);
        for (long[] pt : pts) merged.put(pt[0] / MIN, pt[1]);
        long cutoff = time - KEEP_MS;
        JSONArray arr = new JSONArray();
        for (Map.Entry<Long, Long> e : merged.entrySet()) {
            long t = e.getKey() * MIN;
            if (t < cutoff) continue;
            JSONArray a = new JSONArray();
            try { a.put(t); a.put(e.getValue()); } catch (Exception ignored) {}
            arr.put(a);
        }
        // Cap de seguridad (~7 días a 1 punto/5 min = 2016)
        while (arr.length() > 9000) arr.remove(0);

        // --- Evaluar predicciones maduras y aprender ---
        SharedPreferences h = hist(c);
        double calib = h.getFloat("calib", 1.0f);
        int evalCount = h.getInt("evalCount", 0);
        double mae = h.getFloat("mae", 0f);
        JSONArray pending = new JSONArray();
        try {
            JSONArray old = new JSONArray(h.getString("preds", "[]"));
            List<long[]> all = new ArrayList<>();
            for (Map.Entry<Long, Long> e : merged.entrySet())
                all.add(new long[]{e.getKey() * MIN, e.getValue()});
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                long target = o.getLong("t") + 15 * MIN;
                if (time < target + 2 * MIN) { pending.put(o); continue; }
                // Lectura real más cercana al objetivo (±7 min)
                long bestDt = Long.MAX_VALUE; long real = -1;
                for (long[] pt : all) {
                    long dt = Math.abs(pt[0] - target);
                    if (dt < bestDt) { bestDt = dt; real = pt[1]; }
                }
                if (real < 0 || bestDt > 7 * MIN) continue; // sin dato: se descarta
                int pred = o.getInt("p15"), base = o.getInt("base");
                double err = Math.abs(pred - real);
                mae = evalCount == 0 ? err : mae * 0.9 + err * 0.1;
                if (o.has("p15raw")) {
                    double errRaw = Math.abs(o.getInt("p15raw") - real);
                    double maeRaw = h.getFloat("maeRaw", 0f);
                    int rawCount = h.getInt("rawCount", 0);
                    maeRaw = rawCount == 0 ? errRaw : maeRaw * 0.9 + errRaw * 0.1;
                    h.edit().putFloat("maeRaw", (float) maeRaw).putInt("rawCount", rawCount + 1).apply();
                }
                evalCount++;
                // Calibración: cuánto cambió de verdad vs lo predicho
                double predChange = pred - base, realChange = real - base;
                if (Math.abs(predChange) >= 10) {
                    double ratio = Math.max(0.3, Math.min(1.6, realChange / predChange));
                    calib = calib * 0.85 + ratio * 0.15;
                    calib = Math.max(0.5, Math.min(1.3, calib));
                }
            }
        } catch (Exception ignored) {}
        // Guardar la predicción nueva (máx. 1 cada ~5 min para no inflar)
        try {
            long lastPredT = h.getLong("lastPredT", 0);
            if (time - lastPredT >= 4 * MIN) {
                JSONObject o = new JSONObject();
                o.put("t", time); o.put("base", value); o.put("p15", p15); o.put("p30", p30); o.put("p15raw", p15raw);
                pending.put(o);
                h.edit().putLong("lastPredT", time).apply();
            }
        } catch (Exception ignored) {}
        while (pending.length() > 200) pending.remove(0);

        h.edit().putString("points", arr.toString())
                .putString("preds", pending.toString())
                .putFloat("calib", (float) calib)
                .putInt("evalCount", evalCount)
                .putFloat("mae", (float) mae)
                .apply();
        state(c).edit().putInt("lastDelta", d15)
                .putInt("lastPred15", p15).putInt("lastPred30", p30)
                .putFloat("lastSlope", (float) slope).apply();
        return new int[]{d15, p15, p30};
    }

    private static List<long[]> historyPointsRaw(Context c) {
        List<long[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(hist(c).getString("points", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONArray pt = a.getJSONArray(i);
                out.add(new long[]{pt.getLong(0), pt.getLong(1)});
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ---------- Estadísticas aprendidas («Mi patrón») ----------
    public static class Stats {
        public int tir24 = -1, tir7 = -1, mean24 = -1, points = 0;
        public String lowBlock = "", highBlock = "";
    }
    public static Stats stats(Context c) {
        Stats s = new Stats();
        List<long[]> pts = historyPoints(c);
        s.points = pts.size();
        if (pts.isEmpty()) return s;
        long now = pts.get(pts.size() - 1)[0];
        int lo = RangeColors.low(c), hi = RangeColors.high(c);
        int n24 = 0, in24 = 0, sum24 = 0, n7 = 0, in7 = 0;
        int[] lowByBlock = new int[8], highByBlock = new int[8], totByBlock = new int[8];
        Calendar cal = Calendar.getInstance();
        for (long[] pt : pts) {
            long age = now - pt[0];
            boolean in = pt[1] >= lo && pt[1] <= hi;
            if (age <= 24 * 3600_000L) { n24++; sum24 += pt[1]; if (in) in24++; }
            if (age <= KEEP_MS) {
                n7++; if (in) in7++;
                cal.setTimeInMillis(pt[0]);
                int block = cal.get(Calendar.HOUR_OF_DAY) / 3;
                totByBlock[block]++;
                if (pt[1] < lo) lowByBlock[block]++;
                if (pt[1] > hi) highByBlock[block]++;
            }
        }
        if (n24 > 0) { s.tir24 = Math.round(100f * in24 / n24); s.mean24 = sum24 / n24; }
        if (n7 > 0) s.tir7 = Math.round(100f * in7 / n7);
        int bl = -1, bh = -1;
        for (int i = 0; i < 8; i++) {
            if (totByBlock[i] >= 8 && lowByBlock[i] > 0
                    && (bl < 0 || lowByBlock[i] * 1f / totByBlock[i] > lowByBlock[bl] * 1f / totByBlock[bl])) bl = i;
            if (totByBlock[i] >= 8 && highByBlock[i] > 0
                    && (bh < 0 || highByBlock[i] * 1f / totByBlock[i] > highByBlock[bh] * 1f / totByBlock[bh])) bh = i;
        }
        if (bl >= 0) s.lowBlock = String.format(Locale.getDefault(), "%02d:00–%02d:00 (%d%% bajo)",
                bl * 3, bl * 3 + 3, Math.round(100f * lowByBlock[bl] / totByBlock[bl]));
        if (bh >= 0) s.highBlock = String.format(Locale.getDefault(), "%02d:00–%02d:00 (%d%% alto)",
                bh * 3, bh * 3 + 3, Math.round(100f * highByBlock[bh] / totByBlock[bh]));
        return s;
    }

    /**
     * Perspectiva tipo captura (v1.8): próximas 2 horas según velocidad
     * reciente + insulina/hidratos activos, y noche según su histórico
     * nocturno aprendido. Devuelve [texto2h, textoNoche].
     */
    public static String[] outlook(Context c) {
        SharedPreferences p = state(c);
        int v = p.getInt("lastValue", 0);
        String twoH = "Sin lectura todavía";
        if (v > 0) {
            double slope = p.getFloat("lastSlope", 0f);
            int p120 = predict(c, v, slope, 120);
            int diff = p120 - v;
            String dir = diff >= 20 ? "↗ Probable subida"
                       : diff <= -20 ? "↘ Probable bajada" : "→ Probablemente estable";
            twoH = dir + " (en 2 h ≈ " + p120 + " mg/dL)";
            int lo = RangeColors.low(c), hi = RangeColors.high(c);
            if (v >= lo && v <= hi && p120 > hi) twoH += " · camino de salir por arriba";
            if (v >= lo && v <= hi && p120 < lo) twoH += " · camino de salir por abajo";
        }
        // Noche: media y % bajo entre 00:00-06:00 de su histórico local
        List<long[]> pts = historyPoints(c);
        Calendar cal = Calendar.getInstance();
        long sum = 0; int n = 0, low = 0, high = 0;
        long cutoff = System.currentTimeMillis() - 14L * 24 * 3600_000L;
        for (long[] pt : pts) {
            if (pt[0] < cutoff) continue;
            cal.setTimeInMillis(pt[0]);
            int h = cal.get(Calendar.HOUR_OF_DAY);
            if (h < 6) { sum += pt[1]; n++; if (pt[1] < RangeColors.low(c)) low++;
                         if (pt[1] > RangeColors.high(c)) high++; }
        }
        String night;
        if (n < 20) night = "? Datos insuficientes (aprendiendo de tus noches)";
        else {
            int mean = (int) (sum / n);
            int lowPct = Math.round(100f * low / n), highPct = Math.round(100f * high / n);
            night = "Tus noches: media " + mean + " mg/dL";
            if (lowPct >= 8) night += " · ojo, " + lowPct + "% bajo de madrugada";
            else if (highPct >= 35) night += " · " + highPct + "% alto de madrugada";
            else night += " · en general tranquilas";
        }
        return new String[]{twoH, night};
    }

    /** Texto del desplegable «Mi patrón». */
    public static String patternText(Context c) {
        Stats s = stats(c);
        SharedPreferences h = hist(c);
        int evals = h.getInt("evalCount", 0);
        StringBuilder b = new StringBuilder();
        if (s.tir24 >= 0) b.append("En rango 24 h: ").append(s.tir24).append("%");
        if (s.mean24 >= 0) b.append(" · media ").append(s.mean24).append(" mg/dL");
        if (s.tir7 >= 0) b.append("\nEn rango 7 días: ").append(s.tir7).append("%");
        if (!s.lowBlock.isEmpty()) b.append("\nMás bajos: ").append(s.lowBlock);
        if (!s.highBlock.isEmpty()) b.append("\nMás altos: ").append(s.highBlock);
        if (evals >= 5) {
            b.append("\nPredicción a 15 min: error medio ±")
             .append(Math.round(h.getFloat("mae", 0f))).append(" mg/dL (")
             .append(evals).append(" comprobadas, ajuste personal ×")
             .append(String.format(Locale.getDefault(), "%.2f", calibration(c))).append(")");
        } else {
            b.append("\nPredicción: aprendiendo de tus lecturas (")
             .append(evals).append(" comprobadas). Cuanto más la uses, mejor afina.");
        }
        int rawCount = h.getInt("rawCount", 0);
        if (rawCount >= 5) b.append("\nCon insulina/hidratos activos la predicción acierta ±")
            .append(Math.round(h.getFloat("mae", 0f))).append(" mg/dL; sin ellos ±")
            .append(Math.round(h.getFloat("maeRaw", 0f))).append(" mg/dL.");
        String iobCob = HealthLog.iobCobText(c);
        if (!iobCob.isEmpty()) b.append("\nAhora: ").append(iobCob).append(".");
        b.append("\n").append(HealthLog.effectsText(c));
        return b.toString();
    }
}
