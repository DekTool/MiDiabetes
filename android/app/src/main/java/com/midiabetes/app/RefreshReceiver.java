package com.midiabetes.app;
import android.content.*;
public class RefreshReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i){
        final PendingResult pr=goAsync();
        new Thread(()->{
            try{ if(new SecureStore(c).hasCredentials()) new LibreApi(c).fetch(); }
            catch(Exception ignored){}
            QuickLogWidget.updateAll(c);
            GlucoseWidget.updateAll(c);
            GlucoseGraphWidget.updateAll(c);
            GlucoseTileService.requestUpdate(c);
            GlucoseNotification.update(c);
            GlucoseMediaService.update(c);
            Alarms.check(c);
            CarMessaging.check(c);
            BubbleService.refresh(); // sin polling: solo con la lectura ya descargada
            pr.finish();
        }).start();
    }
}
