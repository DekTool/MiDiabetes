package com.midiabetes.app;
import android.app.*; import android.content.*;
import android.os.SystemClock;
/** Actualización periódica eficiente: alarma inexacta agrupable.
 *  Por defecto cada 5 min (batería mínima). Opción cada minuto en ajustes
 *  (desactivada por defecto): Android puede agruparla igualmente. */
public class Scheduler {
    public static boolean everyMinute(Context c){
        return c.getSharedPreferences("state",Context.MODE_PRIVATE).getBoolean("everyMinute",false);
    }
    public static void setEveryMinute(Context c, boolean on){
        c.getSharedPreferences("state",Context.MODE_PRIVATE).edit().putBoolean("everyMinute",on).apply();
        schedule(c);
    }
    public static void schedule(Context c){
        AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
        Intent i=new Intent(c,RefreshReceiver.class);
        PendingIntent pi=PendingIntent.getBroadcast(c,7,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        long interval = everyMinute(c) ? 60_000L : 5*60_000L;
        am.cancel(pi);
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime()+interval, interval, pi);
    }
}
