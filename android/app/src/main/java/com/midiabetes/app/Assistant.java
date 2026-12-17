package com.midiabetes.app;
import android.content.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Asistente personal de diabetes (v2.4).
 *
 * Sección de mensajes personalizados que aprende de lo que ya hay en el
 * móvil: tus correcciones de platos, comidas e insulina registradas,
 * pasos/actividad y tus patrones de glucosa. Anima y aconseja SOLO de
 * diabetes, sin cambiar dosis ni ratio y sin sustituir a tu equipo médico.
 *
 * Modo local (sin clave): mensajes y respuestas por reglas, todo en el
 * móvil. Con tu clave Gemini: respuestas conversacionales usando un
 * resumen de tu contexto (solo cuando preguntas). No hay conexión
 * directa con Muse: el botón de compartir prepara un texto que tú
 * envías/pega donde quieras (por ejemplo, en tu chat con Muse).
 */
public class Assistant {

    private static SharedPreferences state(Context c){
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }
    public static int glucose(Context c){ return state(c).getInt("lastValue", 0); }
    public static int trend(Context c){ return state(c).getInt("lastTrend", 3); }
    public static long glucoseTime(Context c){ return state(c).getLong("lastTime", 0); }
    public static boolean glucoseFresh(Context c){
        return glucose(c) > 0
            && System.currentTimeMillis() - glucoseTime(c) < 30 * 60000L;
    }

    /** Mensajes personalizados para la tarjeta del asistente (máx. 5). */
    public static List<String> messages(Context c){
        List<String> out = new ArrayList<>();
        int v = glucose(c), lo = RangeColors.low(c), hi = RangeColors.high(c);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        Predictor.Stats st = Predictor.stats(c);
        double iob = HealthLog.iob(c), cob = HealthLog.cob(c);

        // 1) Ahora mismo
        if (glucoseFresh(c)) {
            String arrow = LibreApi.arrow(trend(c));
            if (v < lo) out.add("🔴 Estás en " + v + " " + arrow + ", por debajo de tu rango. "
                    + "Trata la hipo como te enseñaron y vuelve a mirar en unos minutos; yo te acompaño.");
            else if (v > hi) out.add("🟡 Estás en " + v + " " + arrow + ", por encima de tu rango. "
                    + "Sin prisa y sin corregir dos veces: mira tu " + HealthLog.rapidName(c)
                    + " activa (" + fmt(iob) + " u) antes de decidir nada.");
            else {
                int p30 = Predictor.predict30(c);
                out.add("🟢 " + v + " " + arrow + ", en rango. "
                        + (p30 > 0 ? "En 30 min apunto a ≈" + p30 + ". " : "")
                        + "Así se hace.");
            }
            String warn = Predictor.warning(c, v);
            if (!warn.isEmpty() && v >= lo && v <= hi)
                out.add("👀 Ojo: " + warn + ". Si vas a moverte o a comer, tenlo en cuenta.");
        } else {
            out.add("📡 Sin lectura reciente de LibreLinkUp. Revisa que LibreLink tenga señal; "
                    + "tus alarmas de verdad siguen siendo las suyas.");
        }

        // 2) Basal de hoy (solo recordar registrarla, nunca cambiarla)
        if (!basalLoggedToday(c) && hour >= basalHour(c) + 1 && hour < 22) {
            float bd = HealthLog.basalDose(c);
            out.add("🌙 No veo tu " + HealthLog.basalName(c) + " registrada hoy (habitual "
                    + HealthLog.basalTime(c) + (bd > 0 ? ", " + fmt(bd) + " u" : "") + "). "
                    + "Si ya te la pusiste, regístrala con un toque y el informe queda completo.");
        }

        // 3) Actividad de hoy frente a tu media
        long steps = Steps.todayCached(c), avg = Steps.avgDaily(c, 14);
        if (steps >= 0 && avg > 0) {
            if (steps >= avg) out.add("👣 " + Steps.fmt(steps) + " pasos hoy, ya por encima de tu media ("
                    + Steps.fmt(avg) + "). Ese movimiento ayuda a tu glucosa; vigila la bajada tardía si ha sido intenso.");
            else if (hour >= 17) out.add("👣 Llevas " + Steps.fmt(steps) + " pasos; tu media es "
                    + Steps.fmt(avg) + ". Un paseo corto después de cenar suele suavizar la subida.");
            else out.add("👣 " + Steps.fmt(steps) + " pasos hoy (tu media: " + Steps.fmt(avg)
                    + "). Vas por buen camino.");
        }
        String act = Steps.activityShortLine(c);
        if (!act.isEmpty()) out.add("🏃 " + act);

        // 4) Patrón aprendido
        if (st.tir24 >= 0)
            out.add("📈 Últimas 24 h: " + st.tir24 + "% en rango"
                    + (st.mean24 >= 0 ? ", media " + st.mean24 + " mg/dL" : "") + ". "
                    + (st.tir24 >= 70 ? "Por encima del objetivo general del 70%: enhorabuena."
                       : "Cada día cuenta; mira tu franja más floja en Patrones."));
        if (!st.lowBlock.isEmpty())
            out.add("⬇ Tu franja con más bajos es " + st.lowBlock
                    + ". Ten hidratos rápidos a mano a esa hora y coméntalo en consulta si se repite.");
        else if (!st.highBlock.isEmpty())
            out.add("⬆ Tu franja con más altos es " + st.highBlock
                    + ". Registrar la comida de esa hora ayuda a ver el porqué.");

        // 5) Lo aprendido de tus correcciones/comidas
        int learned = 0;
        try {
            for (String k : c.getSharedPreferences("foodchat", Context.MODE_PRIVATE)
                    .getAll().keySet()) if (k.startsWith("learned:")) learned++;
        } catch (Exception ignored) {}
        if (learned > 0)
            out.add("🧠 Ya reconozco " + learned + " plato(s) con tus gramos corregidos: "
                    + "la próxima vez te respondo al instante desde tu caché.");
        double[] today = HealthLog.todayTotals(c);
        if (cob >= 5)
            out.add("🍞 Tienes ≈" + Math.round(cob) + " g de hidratos activos"
                    + (iob >= 0.1 ? " y " + fmt(iob) + " u de " + HealthLog.rapidName(c)
                        + " activa: están trabajando, dales tiempo." : "."));
        else if (today[2] > 0 && hour >= 20)
            out.add("🍽 Hoy has registrado " + Math.round(today[2]) + " g de hidratos. "
                    + "Registrar así hace que la predicción y tu informe sean de verdad tuyos.");

        // 6) Noche
        if (hour >= 22 || hour < 6) {
            String night = Predictor.outlook(c)[1];
            if (night != null && !night.startsWith("?"))
                out.add("🌙 " + night + ". Que descanses; LibreLink vigila contigo.");
        }
        if (out.size() > 5) out = new ArrayList<>(out.subList(0, 5));
        return out;
    }

    private static int basalHour(Context c){
        try { return Integer.parseInt(HealthLog.basalTime(c).split(":")[0]); }
        catch (Exception e) { return 8; }
    }
    private static boolean basalLoggedToday(Context c){
        JSONArray a = HealthLog.entries(c);
        Calendar now = Calendar.getInstance(), cal = Calendar.getInstance();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i); if (o == null) continue;
            if (!"basal".equals(o.optString("type", ""))) continue;
            cal.setTimeInMillis(o.optLong("t"));
            if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR)
                    && cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR))
                return true;
        }
        return false;
    }
    private static String fmt(double v){
        return v == Math.round(v) ? String.valueOf(Math.round(v))
            : String.format(Locale.getDefault(), "%.1f", v);
    }

    // ---------- Preguntas: local sin clave / Gemini con clave ----------
    /** Respuesta local por reglas (sin red). Solo diabetes. */
    public static String localAnswer(Context c, String q){
        String n = FoodChat.norm(q);
        int v = glucose(c), lo = RangeColors.low(c), hi = RangeColors.high(c);
        if (n.contains("hipo") || n.contains("bajo") || n.contains("bajada"))
            return "Si estás bajo (" + (glucoseFresh(c) ? "ahora " + v + " mg/dL" : "sin lectura reciente")
                + "), sigue tu plan de hipo: hidratos rápidos, espera y vuelve a medir como te enseñaron. "
                + "Tu franja con más bajos: " + orNone(Predictor.stats(c).lowBlock)
                + ". Si se repiten, llévalo apuntado a tu equipo médico; yo no cambio dosis.";
        if (n.contains("alto") || n.contains("hiper") || n.contains("subida") || n.contains("sube"))
            return "Estás en " + (glucoseFresh(c) ? v + " mg/dL" : "—")
                + " con " + fmt(HealthLog.iob(c)) + " u de " + HealthLog.rapidName(c)
                + " activa y ≈" + Math.round(HealthLog.cob(c)) + " g de hidratos activos. "
                + "Evita corregir dos veces seguidas y deja trabajar a la insulina; "
                + "tu franja con más altos: " + orNone(Predictor.stats(c).highBlock) + ".";
        if (n.contains("ejercicio") || n.contains("correr") || n.contains("deporte")
                || n.contains("caminar") || n.contains("pasos") || n.contains("actividad"))
            return "Hoy: " + (Steps.todayCached(c) >= 0
                    ? Steps.fmt(Steps.todayCached(c)) + " pasos" : "sin pasos todavía")
                + (Steps.activityShortLine(c).isEmpty() ? "" : " · " + Steps.activityShortLine(c))
                + ". El ejercicio puede bajar la glucosa durante y horas después: "
                + "lleva hidratos rápidos y registra la sesión para que la predicción lo tenga en cuenta.";
        if (n.contains("noche") || n.contains("dormir") || n.contains("madrugada"))
            return Predictor.outlook(c)[1] + ". LibreLink sigue siendo tu alarma nocturna; "
                + "si las noches se repiten altas o bajas, coméntalo en consulta con el informe.";
        if (n.contains("comer") || n.contains("comida") || n.contains("hidratos") || n.contains("plato"))
            return "Usa el chat de comida de la pestaña Registro: foto o texto, te estimo los hidratos "
                + "con margen y, con tu ratio confirmado, el cálculo paso a paso. "
                + "Tus platos corregidos ya los reconozco al instante.";
        if (n.contains("ratio") || n.contains("dosis") || n.contains("unidades")
                || n.contains("correccion") || n.contains("sensibilidad"))
            return "Eso no lo cambio yo: tu ratio y tu factor de corrección los marca tu equipo médico. "
                + (FoodChat.doseConfigured(c)
                    ? "Los tienes confirmados en Ajustes y el chat de comida los usa tal cual."
                    : "Aún no los has confirmado en Ajustes → Chat de comida; si no los sabes, pregúntaselos a ella.");
        if (n.contains("patron") || n.contains("rango") || n.contains("media") || n.contains("como voy"))
            return "Tu patrón: " + Predictor.patternText(c).replace("\n", " · ");
        return "Te ayudo solo con tu diabetes: pregúntame por tus bajos/altos, la noche, "
            + "el ejercicio y tus pasos, la comida o tu patrón. "
            + (FoodChat.hasAiKey(c) ? "" : "Con tu clave Gemini en Ajustes respondo de forma conversacional; "
                + "sin clave, con lo que he aprendido de ti en el móvil.");
    }
    private static String orNone(String s){ return s == null || s.isEmpty() ? "aún aprendiendo" : s; }

    /** Contexto breve para Gemini / para compartir. Sin credenciales. */
    public static String contextSummary(Context c){
        StringBuilder b = new StringBuilder();
        b.append(new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(new Date()));
        if (glucoseFresh(c)) {
            b.append("\nGlucosa: ").append(glucose(c)).append(" mg/dL ")
             .append(LibreApi.arrow(trend(c)))
             .append(" (rango ").append(RangeColors.low(c)).append("–")
             .append(RangeColors.high(c)).append(")");
            int p15 = Predictor.predict15(c), p30 = Predictor.predict30(c);
            if (p15 > 0) b.append("\nPredicción: 15 min ≈").append(p15)
                          .append(" · 30 min ≈").append(p30);
        } else b.append("\nGlucosa: sin lectura reciente");
        b.append("\n").append(HealthLog.rapidName(c)).append(" activa: ")
         .append(fmt(HealthLog.iob(c))).append(" u · hidratos activos: ≈")
         .append(Math.round(HealthLog.cob(c))).append(" g · ")
         .append(HealthLog.basalName(c)).append(" habitual ")
         .append(fmt(HealthLog.basalDose(c))).append(" u a las ")
         .append(HealthLog.basalTime(c))
         .append(basalLoggedToday(c) ? " (registrada hoy)" : " (sin registrar hoy)");
        double[] today = HealthLog.todayTotals(c);
        b.append("\nHoy registrado: rápida ").append(fmt(today[0])).append(" u · basal ")
         .append(fmt(today[1])).append(" u · hidratos ").append(Math.round(today[2])).append(" g");
        long steps = Steps.todayCached(c);
        if (steps >= 0) b.append("\nPasos hoy: ").append(Steps.fmt(steps));
        String act = Steps.activityShortLine(c);
        if (!act.isEmpty()) b.append("\nActividad: ").append(act);
        Predictor.Stats st = Predictor.stats(c);
        if (st.tir24 >= 0) b.append("\nEn rango 24 h: ").append(st.tir24).append("%")
            .append(st.mean24 >= 0 ? " · media " + st.mean24 + " mg/dL" : "");
        if (!st.lowBlock.isEmpty()) b.append("\nMás bajos: ").append(st.lowBlock);
        if (!st.highBlock.isEmpty()) b.append("\nMás altos: ").append(st.highBlock);
        String learned = FoodChat.learnedText(c);
        if (!learned.startsWith("Todavía")) b.append("\nPlatos aprendidos (g):\n").append(learned);
        return b.toString();
    }

    /** Pregunta conversacional con la clave Gemini de la persona usuaria. */
    public static String askWithAi(Context c, String question, FoodChat.Progress progress)
            throws Exception {
        String prompt = "Eres el asistente personal de diabetes de la persona usuaria (diabetes tipo 1, "
            + "sensor Libre 2, insulina rápida " + HealthLog.rapidName(c) + " y lenta "
            + HealthLog.basalName(c) + "). Responde en español, breve y cercano, SOLO sobre "
            + "diabetes y su contexto. Nunca cambies ni recomiendes dosis, ratio ni factor de "
            + "corrección: eso lo decide su equipo médico; si pregunta por dosis, recuérdale su "
            + "cálculo confirmado en la app y que la decisión es suya. No sustituyes a su "
            + "equipo médico ni a las alarmas de LibreLink.\n\nSu contexto ahora:\n"
            + contextSummary(c) + "\n\nSu pregunta: " + question;
        return FoodChat.askGeminiText(c, prompt, progress);
    }

    // ---------- Compartir con Muse (sin conexión directa) ----------
    public static String shareText(Context c, String mealLine){
        StringBuilder b = new StringBuilder();
        b.append("Hola Muse, te comparto mi resumen de Mi Diabetes para que me ayudes:\n\n");
        b.append(contextSummary(c));
        if (mealLine != null && !mealLine.trim().isEmpty())
            b.append("\n\nComida: ").append(mealLine.trim());
        b.append("\n\n(LibreLink sigue siendo mi app principal; esto es solo contexto.)");
        return b.toString();
    }
    public static void share(Context c, String mealLine){
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Mi resumen de diabetes");
        i.putExtra(Intent.EXTRA_TEXT, shareText(c, mealLine));
        c.startActivity(Intent.createChooser(i, "Compartir resumen (elige Muse u otra app)"));
    }
}
