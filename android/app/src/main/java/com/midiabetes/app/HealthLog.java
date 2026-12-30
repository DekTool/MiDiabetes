package com.midiabetes.app;
import android.content.*;
import org.json.*;
import java.util.*;

/**
 * Registro unificado + insulina/hidratos activos (v1.7).
 * Todo local. IOB/COB son estimaciones informativas con el perfil que
 * configura el paciente (nombre, duración y pico de cada insulina);
 * nunca son una recomendación de dosis.
 */
public class HealthLog {
    public static SharedPreferences profile(Context c){
        return c.getSharedPreferences("profile", Context.MODE_PRIVATE);
    }
    private static SharedPreferences logs(Context c){
        return c.getSharedPreferences("logs", Context.MODE_PRIVATE);
    }
    // ---------- Perfil de insulinas / factores (configurable) ----------
    public static String rapidName(Context c){ migrateV19(c); return profile(c).getString("rapidName","Insulina rápida"); }
    public static String basalName(Context c){ return profile(c).getString("basalName","Insulina lenta"); }
    public static float rapidDurationH(Context c){ migrateV19(c); return profile(c).getFloat("rapidDur",4f); }
    public static int rapidPeakMin(Context c){ migrateV19(c); return profile(c).getInt("rapidPeak",75); }
    public static float basalDurationH(Context c){ return profile(c).getFloat("basalDur",24f); }
    public static String basalTime(Context c){ return profile(c).getString("basalTime","22:00"); }
    /** Dosis habitual de basal configurada por cada persona (0 = sin configurar). */
    public static float basalDose(Context c){ return profile(c).getFloat("basalDose",0f); }
    public static String rapidPen(Context c){ return profile(c).getString("rapidPen",""); }
    /** Migración v1.8: marca de versión; sin valores personales precargados. */
    public static void migrateV18(Context c){
        profile(c).edit().putBoolean("v18",true).apply();
    }
    /** Migración v1.9: marca de versión; cada persona configura su perfil. */
    public static void migrateV19(Context c){
        migrateV18(c);
        profile(c).edit().putBoolean("v19",true).apply();
    }
    public static void saveBasalDose(Context c,float dose,String time){
        profile(c).edit().putFloat("basalDose",dose).putString("basalTime",time).apply();
    }
    public static float sensitivity(Context c){ return profile(c).getFloat("sensitivity",40f); } // mg/dL por unidad
    public static float ratio(Context c){ return profile(c).getFloat("ratio",10f); }             // g por unidad
    public static float carbDurationH(Context c){ return profile(c).getFloat("carbDur",3f); }
    public static float fatDurationH(Context c){ return profile(c).getFloat("fatDur",5f); }
    public static void saveProfile(Context c,String rn,float rd,int rp,String bn,float bd,String bt,
                                   float sens,float ratio,float cd,float fd){
        profile(c).edit().putString("rapidName",rn).putFloat("rapidDur",rd).putInt("rapidPeak",rp)
            .putString("basalName",bn).putFloat("basalDur",bd).putString("basalTime",bt)
            .putFloat("sensitivity",sens).putFloat("ratio",ratio).putBoolean("doseConfigured",true) // v2.5: guardar ratio/sensibilidad en Mis insulinas también confirma para el chat
            .putFloat("carbDur",cd).putFloat("fatDur",fd).apply();
    }

    // ---------- Registro ----------
    /** type: carbs | rapid | basal | exercise | context | note */
    public static void add(Context c,String type,double amount,String note){
        try{
            JSONArray a=new JSONArray(logs(c).getString("entries","[]"));
            JSONObject o=new JSONObject();
            long now=System.currentTimeMillis();
            o.put("id",java.util.UUID.randomUUID().toString());
            o.put("t",now); o.put("type",type);
            o.put("amount",amount); o.put("note",note==null?"":note);
            o.put("source","manual"); o.put("u",now);
            o.put("lv",LibreViewSync.isTreatment(type)?0:-1);
            JSONArray n=new JSONArray(); n.put(o);
            for(int i=0;i<a.length() && i<800;i++) n.put(a.get(i));
            logs(c).edit().putString("entries",n.toString()).apply();
            if(LibreViewSync.isTreatment(type)) LibreViewSync.maybeSyncAsync(c);
        }catch(Exception ignored){}
    }
    /** Registro con hora y origen (manual, widget, nfc-logbook...). */
    public static void addAt(Context c,String type,double amount,String note,long when,String source){
        try{
            JSONArray a=new JSONArray(logs(c).getString("entries","[]"));
            JSONObject o=new JSONObject();
            o.put("id",java.util.UUID.randomUUID().toString());
            o.put("t",when); o.put("type",type); o.put("amount",amount);
            o.put("note",note==null?"":note); o.put("source",source==null?"manual":source);
            o.put("u",System.currentTimeMillis());
            // Lo que viene de LibreLink/NFC ya está en LibreView: nunca re-subir.
            boolean fromLibre = source!=null && (source.contains("nfc")||source.contains("libre"));
            o.put("lv",(LibreViewSync.isTreatment(type)&&!fromLibre)?0:-1);
            JSONArray n=new JSONArray(); boolean inserted=false;
            for(int i=0;i<a.length() && i<800;i++){
                JSONObject x=a.getJSONObject(i);
                if(!inserted && x.optLong("t")<when){ n.put(o); inserted=true; }
                n.put(x);
            }
            if(!inserted) n.put(o);
            logs(c).edit().putString("entries",n.toString()).apply();
        }catch(Exception ignored){}
    }
    /** ¿Ya existe un registro igual (±10 min, misma cantidad)? Anti-duplicados NFC. */
    public static boolean existsSimilar(Context c,String type,double amount,long when){
        JSONArray a=entries(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            if(!typeOf(o).equals(type)) continue;
            if(Math.abs(o.optLong("t")-when)<=10*60000L
               && Math.abs(amountOf(o,"insulin")-amount)<=0.11) return true;
            if(type.equals("carbs") && Math.abs(o.optLong("t")-when)<=10*60000L
               && Math.abs(amountOf(o,"carbs")-amount)<=1.1) return true;
        }
        return false;
    }
    /** Hora estimada en que la insulina rápida activa se agota (0 si no hay). */
    public static long iobClearsAt(Context c){
        JSONArray a=entries(c); long clear=0;
        double dur=rapidDurationH(c)*3600_000L;
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o);
            if((t.equals("rapid")||t.equals("legacy")) && amountOf(o,"insulin")>0)
                clear=Math.max(clear,o.optLong("t")+(long)dur);
        }
        return clear>System.currentTimeMillis()?clear:0;
    }
    public static long cobClearsAt(Context c){
        JSONArray a=entries(c); long clear=0;
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o);
            if((t.equals("carbs")||t.equals("legacy")) && amountOf(o,"carbs")>0){
                boolean fat=o.optString("note","").toLowerCase(Locale.getDefault()).contains("grasa");
                clear=Math.max(clear,o.optLong("t")+(long)((fat?fatDurationH(c):carbDurationH(c))*3600_000L));
            }
        }
        return clear>System.currentTimeMillis()?clear:0;
    }
    /** Resumen de hoy: [rápida u, basal u, hidratos g, nº contextos]. */
    public static double[] todayTotals(Context c){
        Calendar cal=Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY,0); cal.set(Calendar.MINUTE,0);
        cal.set(Calendar.SECOND,0); cal.set(Calendar.MILLISECOND,0);
        long start=cal.getTimeInMillis();
        double rapid=0,basal=0,carbs=0,ctx=0;
        JSONArray a=entries(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null||o.optLong("t")<start) continue;
            String t=typeOf(o);
            if(t.equals("rapid")||t.equals("legacy")) rapid+=amountOf(o,"insulin");
            if(t.equals("basal")) basal+=amountOf(o,"insulin");
            if(t.equals("carbs")||t.equals("legacy")) carbs+=amountOf(o,"carbs");
            if(t.equals("context")||t.equals("exercise")) ctx++;
        }
        return new double[]{rapid,basal,carbs,ctx};
    }
    public static JSONArray entries(Context c){
        try{ return new JSONArray(logs(c).getString("entries","[]")); }
        catch(Exception e){ return new JSONArray(); }
    }
    public static void deleteAt(Context c,int index){
        try{
            JSONArray a=entries(c); JSONArray n=new JSONArray();
            for(int i=0;i<a.length();i++){
                if(i!=index){ n.put(a.get(i)); continue; }
                JSONObject o=a.getJSONObject(i);
                // Si ya subió a LibreView, queda tombstone para enviar el
                // borrado (action:deleted) sin perder la versión subida.
                if(o.optLong("lv",-1)>0){
                    ensureId(o); o.put("del",true);
                    o.put("u",System.currentTimeMillis()); n.put(o);
                }
            }
            logs(c).edit().putString("entries",n.toString()).apply();
            LibreViewSync.maybeSyncAsync(c);
        }catch(Exception ignored){}
    }
    static void ensureId(JSONObject o){
        try{
            if(o.optString("id","").isEmpty())
                o.put("id",java.util.UUID.randomUUID().toString());
            if(o.optLong("u",0)<=0) o.put("u",o.optLong("t",System.currentTimeMillis()));
            if(!o.has("lv")) o.put("lv",-1); // histórico: no backfill
        }catch(Exception ignored){}
    }
    public static void saveEntries(Context c,JSONArray a){
        logs(c).edit().putString("entries",a.toString()).apply();
    }
    public static void editAt(Context c,int index,double amount,String note){
        try{
            JSONArray a=entries(c); if(index<0||index>=a.length()) return;
            JSONObject o=a.getJSONObject(index);
            ensureId(o);
            // entradas antiguas combinadas: se editan como nota
            if(o.has("type")){ o.put("amount",amount); }
            o.put("note",note==null?"":note);
            o.put("u",System.currentTimeMillis()); // nueva versión p/ LibreView
            logs(c).edit().putString("entries",a.toString()).apply();
            LibreViewSync.maybeSyncAsync(c);
        }catch(Exception ignored){}
    }
    static String typeOf(JSONObject o){
        if(o.optBoolean("del",false)) return "deleted"; // tombstone LibreView: no cuenta
        String t=o.optString("type","");
        return t.isEmpty()?"legacy":t;
    }
    static double amountOf(JSONObject o,String legacyKey){
        if(o.has("amount")) return o.optDouble("amount",0);
        try{ return Double.parseDouble(o.optString(legacyKey,"0").replace(",",".")); }
        catch(Exception e){ return 0; }
    }

    // ---------- Curvas de actividad ----------
    /** Fracción restante de una dosis: actividad triangular con pico en p. */
    static double remainingFraction(double elapsedMin,double durationMin,double peakMin){
        if(elapsedMin<=0) return 1;
        if(elapsedMin>=durationMin) return 0;
        double x=elapsedMin/durationMin;
        double p=Math.max(0.05,Math.min(0.9,peakMin/durationMin));
        if(x<p) return 1 - x*x/p;
        double r=1-x; return r*r/(1-p);
    }
    /** Insulina rápida activa (U) en un instante dado. */
    public static double iobAt(Context c,long when){
        double sum=0; JSONArray a=entries(c);
        double dur=rapidDurationH(c)*60, peak=rapidPeakMin(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o); double amt=0;
            if(t.equals("rapid")) amt=amountOf(o,"insulin");
            else if(t.equals("legacy")) amt=amountOf(o,"insulin");
            else continue;
            double el=(when-o.optLong("t"))/60000.0;
            if(el>=0 && el<dur) sum+=amt*remainingFraction(el,dur,peak);
        }
        return sum;
    }
    public static double iob(Context c){ return iobAt(c,System.currentTimeMillis()); }
    /** Basal aún activa (U) según su duración configurada. */
    public static double basalActive(Context c){
        double sum=0; JSONArray a=entries(c); long now=System.currentTimeMillis();
        double dur=basalDurationH(c)*60;
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null||!typeOf(o).equals("basal")) continue;
            double el=(now-o.optLong("t"))/60000.0;
            if(el>=0&&el<dur) sum+=amountOf(o,"insulin")*remainingFraction(el,dur,dur*0.25);
        }
        return sum;
    }
    /** Hidratos activos (g). Comida grasa = absorción más lenta. */
    public static double cobAt(Context c,long when){
        double sum=0; JSONArray a=entries(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o); double amt=0;
            if(t.equals("carbs")) amt=amountOf(o,"carbs");
            else if(t.equals("legacy")) amt=amountOf(o,"carbs");
            else continue;
            boolean fat=o.optString("note","").toLowerCase(Locale.getDefault()).contains("grasa");
            double dur=(fat?fatDurationH(c):carbDurationH(c))*60;
            double el=(when-o.optLong("t"))/60000.0;
            if(el>=0&&el<dur){ double x=el/dur; sum+=amt*Math.pow(1-x,1.5); }
        }
        return sum;
    }
    public static double cob(Context c){ return cobAt(c,System.currentTimeMillis()); }

    /**
     * Efecto estimado (mg/dL) de IOB/COB en los próximos minutos, para
     * afinar la predicción. Amortiguado (×0,5) porque la velocidad reciente
     * ya refleja parte de ese efecto; la calibración personal lo corrige.
     * Contexto reciente (ejercicio/alcohol/enfermedad) ajusta con prudencia.
     */
    public static double futureEffect(Context c,int minutes){
        long now=System.currentTimeMillis(); long then=now+minutes*60000L;
        double iobUsed=Math.max(0,iobAt(c,now)-iobAt(c,then));
        double cobUsed=Math.max(0,cobAt(c,now)-cobAt(c,then));
        double sens=sensitivity(c), ratio=Math.max(1,ratio(c));
        double eff=-iobUsed*sens + (cobUsed/ratio)*sens;
        // Contexto de las últimas 3 h: empujón pequeño y prudente
        JSONArray a=entries(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            long age=now-o.optLong("t"); if(age<0||age>3*3600_000L) continue;
            String t=typeOf(o), note=o.optString("note","").toLowerCase(Locale.getDefault());
            if(t.equals("exercise")) eff-=6.0*minutes/15.0;
            else if(t.equals("context")&&note.contains("alcohol")) eff-=4.0*minutes/15.0;
            else if(t.equals("context")&&(note.contains("enferm")||note.contains("estrés")||note.contains("estres")))
                eff+=5.0*minutes/15.0;
        }
        // Actividad reciente (Health Connect, v2.4): pasos, sesión de
        // ejercicio o calorías activas empujan a la baja con prudencia.
        // Se toma el empuje mayor, nunca la suma, y si ya registraste
        // ejercicio a mano no se duplica.
        try {
            boolean exerciseLogged = false;
            for(int i=0;i<a.length();i++){
                JSONObject o=a.optJSONObject(i); if(o==null) continue;
                long age=now-o.optLong("t");
                if(age>=0 && age<=3*3600_000L && typeOf(o).equals("exercise")) exerciseLogged=true;
            }
            if(!exerciseLogged){
                double push = 0;
                long steps2h = Steps.last2hCached(c);
                if(steps2h>=2000) push = Math.max(push, Math.min(6.0, steps2h/800.0));
                long sessionMin = Steps.recentExerciseMin(c);
                if(sessionMin>=20) push = Math.max(push, Math.min(8.0, sessionMin/6.0));
                float kcal2h = Steps.activeKcal2hCached(c);
                if(kcal2h>=150) push = Math.max(push, Math.min(6.0, kcal2h/60.0));
                eff -= push * minutes/15.0;
            }
        } catch (Exception ignored) {}
        return eff*0.5;
    }
    public static String iobCobText(Context c){
        double i=iob(c), g=cob(c);
        if(i<0.05 && g<1) return "";
        StringBuilder s=new StringBuilder();
        if(i>=0.05) s.append(String.format(Locale.getDefault(),"💉 %s %.1f u activas",rapidName(c),i));
        if(g>=1){ if(s.length()>0)s.append(" · "); s.append(String.format(Locale.getDefault(),"🍞 %.0f g activos",g)); }
        return s.toString();
    }

    // ---------- Totales y efectos aprendidos (descriptivo) ----------
    public static double[] dailyAverages(Context c,int days){
        // [insulina rápida/día, basal/día, hidratos/día, días con registro]
        long cutoff=System.currentTimeMillis()-days*24L*3600_000L;
        double rapid=0,basal=0,carbs=0; Set<Long> daysSet=new HashSet<>();
        JSONArray a=entries(c);
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null||o.optLong("t")<cutoff) continue;
            String t=typeOf(o);
            if(t.equals("rapid")||t.equals("legacy")) rapid+=amountOf(o,"insulin");
            if(t.equals("basal")) basal+=amountOf(o,"insulin");
            if(t.equals("carbs")||t.equals("legacy")) carbs+=amountOf(o,"carbs");
            daysSet.add(o.optLong("t")/(24L*3600_000L));
        }
        int d=Math.max(1,Math.min(days,daysSet.size()));
        return new double[]{rapid/d,basal/d,carbs/d,daysSet.size()};
    }
    private static Long glucoseNear(List<long[]> pts,long when,long tolMin){
        long best=Long.MAX_VALUE; Long v=null;
        for(long[] pt:pts){ long dt=Math.abs(pt[0]-when); if(dt<best){best=dt;v=pt[1];} }
        return (v!=null&&best<=tolMin*60000L)?v:null;
    }
    /** Cómo le afecta cada insulina/contexto según sus registros. Descriptivo. */
    public static String effectsText(Context c){
        List<long[]> pts=Predictor.historyPoints(c);
        JSONArray a=entries(c);
        StringBuilder b=new StringBuilder();
        // Rápida: cambio 2 h tras dosis (sin otra dosis en medio aprox.)
        double sum=0; int n=0;
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o);
            if(!t.equals("rapid")&&!t.equals("legacy")) continue;
            if(amountOf(o,"insulin")<=0) continue;
            Long g0=glucoseNear(pts,o.optLong("t"),20);
            Long g2=glucoseNear(pts,o.optLong("t")+2*3600_000L,25);
            if(g0!=null&&g2!=null){ sum+=(g2-g0); n++; }
        }
        if(n>=3) b.append(rapidName(c)).append(": cambio medio 2 h tras la dosis ")
            .append(String.format(Locale.getDefault(),"%+.0f mg/dL",sum/n))
            .append(" (").append(n).append(" dosis registradas).\n");
        else b.append(rapidName(c)).append(": registra dosis para ver cómo te afecta (")
            .append(n).append("/3).\n");
        // Basal: media nocturna 0-6 h los días con basal registrada
        int bn=0; for(int i=0;i<a.length();i++){ JSONObject o=a.optJSONObject(i);
            if(o!=null&&typeOf(o).equals("basal")) bn++; }
        Predictor.Stats s=Predictor.stats(c);
        b.append(basalName(c)).append(" (").append(String.format(Locale.getDefault(),"%.0f h",basalDurationH(c)))
         .append(", habitual ").append(basalTime(c)).append("): ").append(bn).append(" dosis registradas");
        if(!s.lowBlock.isEmpty()) b.append("; franja con más bajos ").append(s.lowBlock);
        if(!s.highBlock.isEmpty()) b.append("; más altos ").append(s.highBlock);
        b.append(".\n");
        // Contexto
        Map<String,double[]> ctx=new HashMap<>();
        for(int i=0;i<a.length();i++){
            JSONObject o=a.optJSONObject(i); if(o==null) continue;
            String t=typeOf(o); String key=null;
            if(t.equals("exercise")) key="Ejercicio";
            else if(t.equals("context")) key=o.optString("note","Contexto");
            if(key==null||key.isEmpty()) continue;
            Long g0=glucoseNear(pts,o.optLong("t"),20);
            Long g2=glucoseNear(pts,o.optLong("t")+2*3600_000L,25);
            if(g0==null||g2==null) continue;
            double[] v=ctx.getOrDefault(key,new double[2]); v[0]+=(g2-g0); v[1]++; ctx.put(key,v);
        }
        for(Map.Entry<String,double[]> e:ctx.entrySet())
            if(e.getValue()[1]>=2) b.append(e.getKey()).append(": ")
                .append(String.format(Locale.getDefault(),"%+.0f mg/dL",e.getValue()[0]/e.getValue()[1]))
                .append(" de media en 2 h (").append((int)e.getValue()[1]).append(" veces).\n");
        b.append("Observaciones de tus datos, no cambios de dosis: coméntalos con tu endocrina.");
        return b.toString();
    }
    public static String describe(Context c,JSONObject o){
        String t=typeOf(o); String note=o.optString("note","");
        StringBuilder s=new StringBuilder();
        switch(t){
            case "carbs": s.append(String.format(Locale.getDefault(),"🍞 %.0f g",amountOf(o,"carbs"))); break;
            case "rapid": s.append(String.format(Locale.getDefault(),"💉 %.1f u %s",amountOf(o,"insulin"),rapidName(c))); break;
            case "basal": s.append(String.format(Locale.getDefault(),"🌙 %.1f u %s",amountOf(o,"insulin"),basalName(c))); break;
            case "exercise": s.append("🏃 Ejercicio"); if(amountOf(o,"")>0)s.append(String.format(Locale.getDefault()," %.0f min",amountOf(o,""))); break;
            case "context": s.append("📌 ").append(note); note=""; break;
            case "legacy":
                if(amountOf(o,"carbs")>0)s.append(String.format(Locale.getDefault(),"🍞 %.0f g",amountOf(o,"carbs")));
                if(amountOf(o,"insulin")>0){ if(s.length()>0)s.append(" · ");
                    s.append(String.format(Locale.getDefault(),"💉 %.1f u",amountOf(o,"insulin"))); }
                break;
            case "deleted": s.append("🗑 Borrado"); break;
            default: s.append("📝 Nota");
        }
        if(!note.isEmpty()){ if(s.length()>0)s.append(" · "); s.append(note); }
        if(o.optBoolean("del",false)) s.append(" · borrado (pendiente en LibreView)");
        else if(o.optLong("lv",-1)>0 && o.optLong("lv",0)>=o.optLong("u",0))
            s.append(" · ☁ en LibreView");
        else if(o.optLong("lv",-1)>=0) s.append(" · ☁ pendiente");
        return s.toString();
    }
}
