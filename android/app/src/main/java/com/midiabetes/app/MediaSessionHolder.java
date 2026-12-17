package com.midiabetes.app;
import android.app.PendingIntent;
import android.content.*;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Sesión multimedia única y compartida entre la notificación y el servicio
 * de Android Auto. Clave del arreglo v1.3: Android solo honra el fondo
 * coloreado (setColorized) en notificaciones multimedia vinculadas a una
 * MediaSession activa; la v1.2 era una notificación normal de canal bajo y
 * por eso no se veía ningún color fuera de la app.
 */
public class MediaSessionHolder {
    private static MediaSessionCompat session;

    public static synchronized MediaSessionCompat ensure(Context c) {
        if (session == null) {
            final Context app = c.getApplicationContext();
            session = new MediaSessionCompat(app, "MiDiabetesGlucosa");
            session.setCallback(new MediaSessionCompat.Callback() {
                @Override public void onPlay() { refresh(app); }
                @Override public void onPause() { refresh(app); }
                @Override public void onSkipToNext() { refresh(app); }
                @Override public void onSkipToPrevious() { refresh(app); }
                @Override public void onPlayFromMediaId(String id, Bundle e) { refresh(app); }
                @Override public void onStop() { refresh(app); }
            });
            Intent open = new Intent(app, MainActivity.class);
            session.setSessionActivity(PendingIntent.getActivity(app, 31, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        session.setActive(true);
        updateMetadata(c);
        return session;
    }

    private static void refresh(final Context app) {
        if (!new SecureStore(app).hasCredentials()) { updateMetadata(app); return; }
        new Thread(() -> {
            try { new LibreApi(app).fetch(); } catch (Exception ignored) {}
            GlucoseWidget.updateAll(app);
            GlucoseNotification.update(app);
            updateMetadata(app);
        }).start();
    }

    public static synchronized void release() {
        if (session != null) { session.setActive(false); session.release(); session = null; }
    }

    public static synchronized void updateMetadata(Context c) {
        if (session == null) return;
        SharedPreferences p = c.getSharedPreferences("state", Context.MODE_PRIVATE);
        int v = p.getInt("lastValue", 0), trend = p.getInt("lastTrend", 3), delta = p.getInt("lastDelta", 0);
        long t = p.getLong("lastTime", 0);
        String title = title(c, v, trend, delta);
        String sub = subtitle(c, v, trend, delta, t);
        Bitmap art = GlucoseArt.cover(c, v, trend, delta, 1024);
        session.setMetadata(new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, sub)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, sub)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Mi Diabetes · complementaria de LibreLink")
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art)
                .build());
        session.setPlaybackState(new PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_PLAYING, 0, 1.0f,
                        android.os.SystemClock.elapsedRealtime())
                .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_STOP)
                .build());
        session.setActive(true);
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
                + (min > 15 ? " (hace " + min + " min)" : "");
    }
}
