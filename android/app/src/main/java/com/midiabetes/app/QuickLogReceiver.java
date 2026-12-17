package com.midiabetes.app;
import android.content.*;
import android.widget.Toast;
import java.util.Locale;

/** Registro en segundos desde notificación/widget + posponer alarma. */
public class QuickLogReceiver extends BroadcastReceiver {
    public static android.app.PendingIntent pi(Context c,int code,String type,double amount,String note){
        Intent i=new Intent(c,QuickLogReceiver.class);
        i.putExtra("action","log"); i.putExtra("type",type);
        i.putExtra("amount",amount); i.putExtra("note",note==null?"":note);
        return android.app.PendingIntent.getBroadcast(c,code,i,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT|android.app.PendingIntent.FLAG_MUTABLE);
    }
    @Override public void onReceive(Context c,Intent i){
        String action=i.getStringExtra("action");
        if("snooze".equals(action)){
            Alarms.snooze(c,30);
            Toast.makeText(c,"Aviso pospuesto 30 min",Toast.LENGTH_SHORT).show();
            return;
        }
        String type=i.getStringExtra("type");
        double amount=i.getDoubleExtra("amount",0);
        String note=i.getStringExtra("note");
        if(type==null) return;
        HealthLog.add(c,type,amount,note==null?"":note);
        Predictor.recompute(c);
        String msg;
        switch(type){
            case "carbs": msg=String.format(Locale.getDefault(),"🍞 %.0f g guardados",amount); break;
            case "rapid": msg=String.format(Locale.getDefault(),"💉 %.1f u guardadas",amount); break;
            case "basal": msg=String.format(Locale.getDefault(),"🌙 %.1f u basal guardadas",amount); break;
            case "exercise": msg="🏃 Ejercicio guardado"; break;
            default: msg="📌 "+(note==null?"Guardado":note);
        }
        Toast.makeText(c,msg,Toast.LENGTH_SHORT).show();
        String hora=new java.text.SimpleDateFormat("HH:mm",Locale.getDefault())
            .format(new java.util.Date());
        c.getSharedPreferences("state",Context.MODE_PRIVATE).edit()
            .putString("quickSavedMsg","✓ "+msg+" · "+hora)
            .putLong("quickSavedT",System.currentTimeMillis()).apply();
        QuickLogWidget.updateAll(c);
        GlucoseWidget.updateAll(c);
        GlucoseGraphWidget.updateAll(c);
        GlucoseNotification.update(c);
        GlucoseMediaService.update(c);
    }
}
