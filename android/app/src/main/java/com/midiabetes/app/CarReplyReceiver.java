package com.midiabetes.app;
import android.content.*;
import android.os.Bundle;
import androidx.core.app.RemoteInput;

/** Respuesta / marcar leído de los mensajes de glucosa en Android Auto. */
public class CarReplyReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i){
        String action = i.getStringExtra("action");
        if ("read".equals(action)) { CarMessaging.cancel(c); return; }
        if ("reply".equals(action)) {
            Bundle results = RemoteInput.getResultsFromIntent(i);
            CharSequence text = results != null
                    ? results.getCharSequence(CarMessaging.KEY_REPLY) : null;
            // Responder cualquier cosa = «actualízame»: refresca y reenvía
            CarMessaging.cancel(c);
            final PendingResult pr = goAsync();
            new Thread(() -> {
                try {
                    if (new SecureStore(c).hasCredentials())
                        new LibreApi(c).fetch();
                } catch (Exception ignored) {}
                GlucoseWidget.updateAll(c);
                GlucoseGraphWidget.updateAll(c);
                GlucoseNotification.update(c);
                CarMessaging.test(c);
                pr.finish();
            }).start();
        }
    }
}
