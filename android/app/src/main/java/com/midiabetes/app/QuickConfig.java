package com.midiabetes.app;
import android.content.*;
import java.util.*;

/**
 * Configuración de bolos rápidos compactos (v2.0; v2.6 cantidades de
 * comida): Rápida 2·4·6·8·12·16 e hidratos 15·30·45·60·75·90 por
 * defecto — el usuario en comidas se pincha 12 o 16, no solo 1/2/4 — con
 * selector −/+ y cantidades editables en Ajustes. La migración v2.6
 * solo sustituye los valores si seguían los de fábrica 1/2/4 y 15/30/45;
 * si el usuario los había cambiado, conserva los suyos y completa el resto.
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
    private static void migrateV26(Context c){
        SharedPreferences q=p(c);
        if(q.getBoolean("v26",false)) return;
        SharedPreferences.Editor e=q.edit().putBoolean("v26",true);
        float[] rd={2,4,6,8,12,16}, cd={15,30,45,60,75,90};
        boolean rapidFactory = q.getFloat("rapid1",1f)==1f
            && q.getFloat("rapid2",2f)==2f && q.getFloat("rapid3",4f)==4f;
        boolean carbFactory = q.getFloat("carbs1",15f)==15f
            && q.getFloat("carbs2",30f)==30f && q.getFloat("carbs3",45f)==45f;
        for(int i=0;i<6;i++){
            if(rapidFactory||!q.contains("rapid"+(i+1))) e.putFloat("rapid"+(i+1),rd[i]);
            if(carbFactory||!q.contains("carbs"+(i+1))) e.putFloat("carbs"+(i+1),cd[i]);
        }
        e.apply();
    }
    public static float[] rapidAmounts(Context c){
        migrateV26(c);
        float[] d={2,4,6,8,12,16}, out=new float[6];
        for(int i=0;i<6;i++) out[i]=p(c).getFloat("rapid"+(i+1),d[i]);
        return out;
    }
    public static float[] carbAmounts(Context c){
        migrateV26(c);
        float[] d={15,30,45,60,75,90}, out=new float[6];
        for(int i=0;i<6;i++) out[i]=p(c).getFloat("carbs"+(i+1),d[i]);
        return out;
    }
    public static void saveAmounts(Context c, float[] rapid, float[] carbs){
        SharedPreferences.Editor e=p(c).edit().putBoolean("v26",true);
        for(int i=0;i<6;i++){
            e.putFloat("rapid"+(i+1),rapid[i]);
            e.putFloat("carbs"+(i+1),carbs[i]);
        }
        e.apply();
        QuickLogWidget.updateAll(c);
    }
    // Selección actual del selector compacto (widget): 0 = nada elegido
    public static float selRapid(Context c){ return p(c).getFloat("selRapid",0f); }
    public static float selCarbs(Context c){ return p(c).getFloat("selCarbs",0f); }
    public static void setSel(Context c,String type,float amount){
        float v=Math.max(0f,Math.min("rapid".equals(type)?40f:200f,amount));
        p(c).edit().putFloat("rapid".equals(type)?"selRapid":"selCarbs",v).apply();
        QuickLogWidget.updateAll(c);
    }
    public static void clearSel(Context c){
        p(c).edit().putFloat("selRapid",0f).putFloat("selCarbs",0f).apply();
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
