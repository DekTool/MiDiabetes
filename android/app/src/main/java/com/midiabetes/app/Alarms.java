package com.midiabetes.app;
import android.app.*;
import android.content.*;
import android.media.*;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import java.util.*;

/**
 * Alarmas predictivas (v1.7; v2.6 una vez por episodio): segunda red
 * aparte de LibreLink. Avisa ANTES de salir de rango según la predicción
 * y si se pierde la señal, una sola vez por episodio con margen en el
 * límite (AlarmLogic): silencio después salvo salto de nivel o cambio
 * grande, y rearme solo tras volver claramente a rango. No sustituye
 * las alarmas oficiales de LibreLink ni recomienda dosis.
 */
public class Alarms {
    private static final int ID = 77;
    private static SharedPreferences p(Context c){
        return c.getSharedPreferences("alarms", Context.MODE_PRIVATE);
    }
    public static boolean enabled(Context c){ return p(c).getBoolean("enabled",true); }
    public static void setEnabled(Context c,boolean on){ p(c).edit().putBoolean("enabled",on).apply(); if(!on){ cancel(c); saveState(c,new AlarmLogic.State()); } }
    public static boolean sound(Context c){ return p(c).getBoolean("sound",true); }
    public static boolean vibrate(Context c){ return p(c).getBoolean("vibrate",true); }
    public static boolean quiet(Context c){ return p(c).getBoolean("quiet",false); }
    public static int horizon(Context c){ return p(c).getInt("horizon",20); }
    public static int signalMin(Context c){ return p(c).getInt("signalMin",20); }
    public static int quietStart(Context c){ return p(c).getInt("quietStart",22); }
    public static int quietEnd(Context c){ return p(c).getInt("quietEnd",7); }
    public static void save(Context c,boolean sound,boolean vibrate,boolean quiet,
                            int horizon,int signalMin,int qs,int qe){
        p(c).edit().putBoolean("sound",sound).putBoolean("vibrate",vibrate)
            .putBoolean("quiet",quiet).putInt("horizon",horizon)
            .putInt("signalMin",signalMin).putInt("quietStart",qs).putInt("quietEnd",qe).apply();
    }
    public static void snooze(Context c,int minutes){
        p(c).edit().putLong("snoozeUntil",System.currentTimeMillis()+minutes*60000L).apply();
        cancel(c);
        saveState(c,new AlarmLogic.State()); // tras posponer, un aviso nuevo si sigue fuera
    }
    public static void cancel(Context c){
        NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm!=null) nm.cancel(ID);
    }
    private static AlarmLogic.State loadState(Context c){
        AlarmLogic.State st=new AlarmLogic.State();
        st.type=p(c).getString("epType",""); st.level=p(c).getInt("epLevel",0);
        st.extremePred=p(c).getInt("epExtremePred",0);
        st.extremeValue=p(c).getInt("epExtremeValue",0);
        st.alerted=p(c).getBoolean("epAlerted",false);
        st.startT=p(c).getLong("epStartT",0);
        return st;
    }
    private static void saveState(Context c,AlarmLogic.State st){
        p(c).edit().putString("epType",st.type).putInt("epLevel",st.level)
            .putInt("epExtremePred",st.extremePred)
            .putInt("epExtremeValue",st.extremeValue)
            .putBoolean("epAlerted",st.alerted).putLong("epStartT",st.startT)
            .remove("lastType").remove("lastAlarmT").apply();
    }
    private static boolean inQuiet(Context c){
        if(!quiet(c)) return false;
        int h=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        int s=quietStart(c), e=quietEnd(c);
        return s<=e ? (h>=s&&h<e) : (h>=s||h<e);
    }
    private static String channelId(Context c){
        return "alarmas_"+(sound(c)?"s":"n")+(vibrate(c)?"v":"n");
    }
    private static void ensureChannel(Context c,NotificationManager nm){
        if(Build.VERSION.SDK_INT<26) return;
        NotificationChannel ch=new NotificationChannel(channelId(c),
            "Avisos predictivos",NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Aviso antes de salir de rango o si se pierde la señal. Segunda red: las alarmas oficiales son las de LibreLink.");
        if(sound(c)){
            AudioAttributes aa=new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION).build();
            ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),aa);
        } else ch.setSound(null,null);
        ch.enableVibration(vibrate(c));
        if(vibrate(c)) ch.setVibrationPattern(new long[]{0,300,150,300});
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }
    /** Comprueba y avisa si toca. Llamar tras cada refresco (éxito o fallo). */
    public static void check(Context c){
        if(!enabled(c)||!new SecureStore(c).hasCredentials()) return;
        if(!GlucoseNotification.hasPermission(c)) return;
        long now=System.currentTimeMillis();
        if(now<p(c).getLong("snoozeUntil",0)) return;
        SharedPreferences st=c.getSharedPreferences("state",Context.MODE_PRIVATE);
        int v=st.getInt("lastValue",0), trend=st.getInt("lastTrend",3);
        long t=st.getLong("lastTime",0);
        if(v<=0||t<=0) return;
        int lo=RangeColors.low(c), hi=RangeColors.high(c);
        int rlo=RangeColors.redLow(c), rhi=RangeColors.redHigh(c);
        int p15=Predictor.predict15(c), p30=Predictor.predict30(c);
        int horizon=horizon(c);
        int pred = horizon<=15?p15 : p15+(p30-p15)*(horizon-15)/15;
        String type=null,title=null,text=null; boolean urgent=false;
        long ageMin=(now-t)/60000;
        if(ageMin>=signalMin(c)){
            type="signal"; title="⚠ Sin señal del sensor";
            text="Última lectura hace "+ageMin+" min ("+v+" mg/dL). Revisa LibreLink.";
        } else if(v<rlo||pred<rlo){
            type="low"; urgent=true;
            title="🔴 "+v+" "+LibreApi.arrow(trend)+" · camino de hipo";
            text="En "+horizon+" min ≈ "+pred+" mg/dL. Confirma en LibreLink.";
        } else if(v<lo||pred<lo){
            type="low";
            title="🟡 "+v+" "+LibreApi.arrow(trend)+" · bajando";
            text="En "+horizon+" min ≈ "+pred+" mg/dL (límite "+lo+").";
        } else if(v>rhi||pred>rhi){
            type="high"; urgent=true;
            title="🔴 "+v+" "+LibreApi.arrow(trend)+" · muy alta";
            text="En "+horizon+" min ≈ "+pred+" mg/dL. Confirma en LibreLink.";
        } else if(v>hi||pred>hi){
            type="high";
            title="🟡 "+v+" "+LibreApi.arrow(trend)+" · subiendo";
            text="En "+horizon+" min ≈ "+pred+" mg/dL (límite "+hi+").";
        }
        int candLevel = urgent?2:1;
        AlarmLogic.State ep=loadState(c);
        boolean canAlert = !(inQuiet(c)&&!urgent);
        int decision=AlarmLogic.decide(ep,type,candLevel,v,pred,lo,hi,canAlert,now);
        saveState(c,ep);
        if(decision==AlarmLogic.CLEAR){ cancel(c); return; }
        if(decision==AlarmLogic.NONE||type==null) return;
        // SILENT: actualizar la notificación en sitio sin sonar (solo si
        // el episodio ya avisó); ALERT: aviso nuevo con sonido/vibración.
        boolean alert = decision==AlarmLogic.ALERT;
        if(!alert && !ep.alerted) return;
        NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null) return;
        ensureChannel(c,nm);
        String name=GlucoseNotification.patientName(c);
        PendingIntent open=PendingIntent.getActivity(c,41,new Intent(c,MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Intent snoozeI=new Intent(c,QuickLogReceiver.class); snoozeI.putExtra("action","snooze");
        PendingIntent snooze=PendingIntent.getBroadcast(c,42,snoozeI,
            PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE);
        NotificationCompat.Builder b=new NotificationCompat.Builder(c,channelId(c))
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(name.isEmpty()?"Mi Diabetes · aviso predictivo":name+" · aviso predictivo")
            .setStyle(new NotificationCompat.BigTextStyle().bigText(text
                +"\nSegunda red de aviso: las alarmas oficiales son las de LibreLink."))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(!alert)
            .setAutoCancel(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_lock_idle_alarm,"Posponer 30 min",snooze);
        if(alert&&sound(c)) b.setDefaults(NotificationCompat.DEFAULT_SOUND);
        if(alert&&vibrate(c)) b.setVibrate(new long[]{0,300,150,300});
        try{ nm.notify(ID,b.build()); }catch(Exception ignored){}
        if(alert) CarMessaging.onAlarm(c,title,text);
    }
    /** Aviso de prueba para comprobar sonido/vibración. */
    public static void test(Context c){
        p(c).edit().remove("snoozeUntil").apply();
        NotificationManager nm=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm==null||!GlucoseNotification.hasPermission(c)) return;
        ensureChannel(c,nm);
        NotificationCompat.Builder b=new NotificationCompat.Builder(c,channelId(c))
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("🔔 Prueba de aviso predictivo")
            .setContentText("Así sonará/vibrará cuando la predicción salga de rango.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true);
        if(sound(c)) b.setDefaults(NotificationCompat.DEFAULT_SOUND);
        if(vibrate(c)) b.setVibrate(new long[]{0,300,150,300});
        try{ nm.notify(ID+1,b.build()); }catch(Exception ignored){}
    }
}
