package com.midiabetes.app;
import android.app.PendingIntent; import android.content.*;
import android.graphics.drawable.Icon; import android.os.Build;
import android.service.quicksettings.*;
import java.text.SimpleDateFormat; import java.util.*;
/** Icono de Ajustes rápidos con la glucosa (como Dulce).
 *  Toque: actualiza y abre la app. */
public class GlucoseTileService extends TileService {
    public static void requestUpdate(Context c){
        try { TileService.requestListeningState(c,
            new ComponentName(c, GlucoseTileService.class)); } catch (Exception ignored) {}
    }
    @Override public void onStartListening(){ updateTile(); }
    @Override public void onTileAdded(){ updateTile(); }
    @Override public void onClick(){
        sendBroadcast(new Intent(this, RefreshReceiver.class));
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(this, 31, open,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(open);
        }
    }
    private void updateTile(){
        Tile tile = getQsTile(); if (tile == null) return;
        SharedPreferences p = getSharedPreferences("state", MODE_PRIVATE);
        int v = p.getInt("lastValue",0), trend = p.getInt("lastTrend",3), delta = p.getInt("lastDelta",0);
        long t = p.getLong("lastTime",0);
        long min = t>0 ? (System.currentTimeMillis()-t)/60000 : -1;
        tile.setLabel(v>0 ? v+" "+LibreApi.arrow(trend)+" mg/dL" : "Glucosa");
        if (Build.VERSION.SDK_INT >= 29) {
            String sub = v<=0 ? "sin lectura"
                : RangeColors.label(this,v,trend,delta)
                  + (min>15 ? " · ⚠ hace "+min+" min"
                     : " · "+new SimpleDateFormat("HH:mm",Locale.getDefault()).format(new Date(t)));
            tile.setSubtitle(sub);
        }
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
        tile.setState(v>0 && min<=15 ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
