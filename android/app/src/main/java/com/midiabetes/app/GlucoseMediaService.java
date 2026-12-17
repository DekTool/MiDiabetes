package com.midiabetes.app;
import android.content.*;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import androidx.media.MediaBrowserServiceCompat;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Android Auto por la vía multimedia.
 *
 * Android Auto filtra las apps de plantillas (Car App Library) instaladas
 * fuera de Play Store: no salen ni en «Personalizar lanzador» ni en el
 * coche, y «Fuentes desconocidas» no lo cubre en versiones actuales.
 * Las apps multimedia sideloaded sí suelen aparecer con el modo
 * desarrollador + «Fuentes desconocidas», así que esta app se presenta
 * también como app de música: la glucosa es el título, el delta/hora el
 * subtítulo y la carátula es el número enorme con el color del rango.
 * No reproduce audio; «play» solo fuerza una actualización.
 * El CarAppService de plantillas se mantiene por si en alguna versión
 * sí aparece.
 */
public class GlucoseMediaService extends MediaBrowserServiceCompat {
    private static GlucoseMediaService instance;
    private MediaSessionCompat session;

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        // v2.0: solo en modo «Música» se crea la sesión que ocupa el
        // reproductor. En modo Mensajes/Plantilla, sesión inactiva y
        // silenciosa: la música de la persona usuaria no se toca.
        if (CarMessaging.MODE_MUSIC.equals(CarMessaging.mode(this))) {
            session = MediaSessionHolder.ensure(this);
        } else {
            session = new MediaSessionCompat(this, "MiDiabetesInactiva");
            session.setActive(false);
        }
        setSessionToken(session.getSessionToken());
        session.setActive(true);
        updateMetadata();
        refresh();
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        // v1.4: la sesión es solo para Android Auto; al desconectar el coche
        // se desactiva para que el móvil no muestre reproductor multimedia.
        MediaSessionHolder.release();
        super.onDestroy();
    }

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        // Acepta cualquier cliente (Android Auto incluido) y deja rastro para
        // el diagnóstico dentro de la app: quién se conectó y cuándo.
        getSharedPreferences("state", MODE_PRIVATE).edit()
            .putString("aaLastClient", clientPackageName)
            .putLong("aaLastClientTime", System.currentTimeMillis()).apply();
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        return new BrowserRoot("root", extras);
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaBrowserCompat.MediaItem>> result) {
        List<MediaBrowserCompat.MediaItem> items = new ArrayList<>();
        items.add(new MediaBrowserCompat.MediaItem(description(this),
                MediaBrowserCompat.MediaItem.FLAG_PLAYABLE));
        result.sendResult(items);
    }

    private void refresh() {
        if (!new SecureStore(this).hasCredentials()) { updateMetadata(); return; }
        new Thread(() -> {
            try { new LibreApi(this).fetch(); } catch (Exception ignored) {}
            GlucoseWidget.updateAll(this);
            GlucoseNotification.update(this);
            updateMetadata();
        }).start();
    }

    /** Si Android Auto está conectado, refresca título/carátula al momento. */
    public static void update(Context c) {
        // v1.4: NO crear sesión desde el móvil. v2.0: solo en modo Música.
        if (!CarMessaging.MODE_MUSIC.equals(CarMessaging.mode(c))) return;
        GlucoseMediaService s = instance;
        if (s != null) s.updateMetadata();
    }

    private void updateMetadata() {
        MediaSessionHolder.updateMetadata(this);
    }

    private static MediaDescriptionCompat description(Context c) {
        SharedPreferences p = c.getSharedPreferences("state", MODE_PRIVATE);
        int v = p.getInt("lastValue", 0), trend = p.getInt("lastTrend", 3), delta = p.getInt("lastDelta", 0);
        long t = p.getLong("lastTime", 0);
        return new MediaDescriptionCompat.Builder()
                .setMediaId("glucosa")
                .setTitle(title(c, v, trend, delta))
                .setSubtitle(subtitle(c, v, trend, delta, t))
                .setIconBitmap(GlucoseArt.cover(c, v, trend, delta, 512))
                .build();
    }

    static String title(Context c, int v, int trend, int delta) {
        if (v <= 0) return "Mi Diabetes · esperando lectura";
        return RangeColors.dot(c, v, trend, delta) + " " + v + " " + LibreApi.arrow(trend) + " mg/dL";
    }
    static String subtitle(Context c, int v, int trend, int delta, long t) {
        if (v <= 0) return "Conecta tu cuenta LibreLinkUp en la app del móvil";
        String hora = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t));
        long min = (System.currentTimeMillis() - t) / 60000;
        int p15 = Predictor.predict15(c);
        return RangeColors.label(c, v, trend, delta) + " · "
                + (delta > 0 ? "+" + delta : "" + delta) + " en 15 min · " + hora
                + (p15 > 0 ? " · en 15 min ≈ " + p15 : "")
                + (HealthLog.iobCobText(c).isEmpty() ? "" : " · " + HealthLog.iobCobText(c))
                + (min > 15 ? " (hace " + min + " min)" : "");
    }
}
