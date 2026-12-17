package com.midiabetes.app;
import android.content.*;
import java.util.*;

/**
 * Configuración del widget «Registro rápido» (v2.0): qué botones se ven
 * y con qué cantidades. Se edita en Ajustes con deslizadores e
 * interruptores; el widget refleja los cambios al momento.
 */
public class QuickConfig {
    private static SharedPreferences p(Context c){
        return c.getSharedPreferences("quickwidget", Context.MODE_PRIVATE);
    }
    public static boolean showBasal(Context c){ return p(c).getBoolean("showBasal", true); }
    public static boolean showRapid(Context c){ return p(c).getBoolean("showRapid", true); }
    public static boolean showCarbs(Context c){ return p(c).getBoolean("showCarbs", true); }
    public static boolean showExercise(Context c){ return p(c).getBoolean("showExercise", true); }
    public static boolean showContext(Context c){ return p(c).getBoolean("showContext", true); }
    public static void setShow(Context c, String key, boolean on){
        p(c).edit().putBoolean(key, on).apply();
        QuickLogWidget.updateAll(c);
    }
    public static float[] rapidAmounts(Context c){
        return new float[]{ p(c).getFloat("rapid1", 1f),
                            p(c).getFloat("rapid2", 2f),
                            p(c).getFloat("rapid3", 4f) };
    }
    public static float[] carbAmounts(Context c){
        return new float[]{ p(c).getFloat("carbs1", 15f),
                            p(c).getFloat("carbs2", 30f),
                            p(c).getFloat("carbs3", 45f) };
    }
    public static void saveAmounts(Context c, float[] rapid, float[] carbs){
        p(c).edit()
            .putFloat("rapid1", rapid[0]).putFloat("rapid2", rapid[1])
            .putFloat("rapid3", rapid[2])
            .putFloat("carbs1", carbs[0]).putFloat("carbs2", carbs[1])
            .putFloat("carbs3", carbs[2]).apply();
        QuickLogWidget.updateAll(c);
    }
    /** Botones visibles en orden: {type, amount, note, label}. */
    public static List<String[]> buttons(Context c){
        List<String[]> out = new ArrayList<>();
        if (showBasal(c)) {
            float dose = HealthLog.basalDose(c);
            out.add(new String[]{"basal", String.valueOf(dose), "",
                    "🌙 " + HealthLog.basalName(c) + " " + fmt(dose) + " u"});
        }
        if (showRapid(c)) for (float u : rapidAmounts(c))
            out.add(new String[]{"rapid", String.valueOf(u), "",
                    "💉 " + HealthLog.rapidName(c) + " " + fmt(u) + " u"});
        if (showCarbs(c)) for (float g : carbAmounts(c))
            out.add(new String[]{"carbs", String.valueOf(g), "rápido",
                    "🍞 " + fmt(g) + " g"});
        if (showExercise(c))
            out.add(new String[]{"exercise", "0", "", "🏃 Ejercicio"});
        if (showContext(c)) {
            out.add(new String[]{"context", "0", "Alcohol", "🍺 Alcohol"});
            out.add(new String[]{"context", "0", "Enfermedad", "🤒 Enfermo"});
            out.add(new String[]{"context", "0", "Mala noche", "😴 Mala noche"});
        }
        return out;
    }
    static String fmt(float v){
        return v == Math.round(v) ? String.valueOf(Math.round(v))
            : String.format(Locale.getDefault(), "%.1f", v);
    }
}
