package com.midiabetes.app;
import android.content.Context;
import android.content.SharedPreferences;

/**
 * Tema profesional claro/oscuro (v2.7, propuestas A/B de el usuario).
 * Lenguaje corporativo minimalista: fondo neutro, superficie plana con
 * borde fino, tinta, texto secundario y un solo acento teal. Sin
 * degradados. El color solo significa rango (verde/amarillo/rojo, ver
 * RangeColors, que toma de aquí sus tonos según el tema para que se
 * lean igual en claro y en oscuro).
 *
 * Por defecto oscuro (el aspecto de siempre, el que menos rompe);
 * el usuario cambia a claro en Ajustes → Apariencia y compara en su móvil.
 * La elección vive en SharedPreferences "state" / "uiTheme" y la leen
 * la app, los tres widgets y la notificación.
 */
public final class Theme {
    private Theme() {}

    public static final class Palette {
        public final boolean light;
        public final int bg;        // fondo de pantalla / widget
        public final int surface;   // tarjeta
        public final int surface2;  // campo, chip, botón secundario
        public final int ink;       // texto principal
        public final int muted;     // texto secundario
        public final int border;    // borde fino de tarjeta/chip
        public final int accent;    // teal, único acento
        public final int onAccent;  // texto sobre el acento
        public final int accentSoft;// fondo suave teal (gráfica, píldoras)
        public final int navBg;     // barra de navegación inferior
        public final int danger;    // texto de error
        public final int warn;      // texto de aviso
        public final int ok;        // texto de confirmación
        public final int green, yellow, red, neutral; // rango

        Palette(boolean light, int bg, int surface, int surface2, int ink,
                int muted, int border, int accent, int onAccent,
                int accentSoft, int navBg, int danger, int warn, int ok,
                int green, int yellow, int red, int neutral) {
            this.light = light; this.bg = bg; this.surface = surface;
            this.surface2 = surface2; this.ink = ink; this.muted = muted;
            this.border = border; this.accent = accent;
            this.onAccent = onAccent; this.accentSoft = accentSoft;
            this.navBg = navBg; this.danger = danger; this.warn = warn;
            this.ok = ok; this.green = green; this.yellow = yellow;
            this.red = red; this.neutral = neutral;
        }
    }

    /** A: clara — blanco, tinta y acento teal. */
    public static final Palette LIGHT = new Palette(true,
        0xFFF2F5F7, // bg
        0xFFFFFFFF, // surface
        0xFFEDF2F5, // surface2
        0xFF0F1B2D, // ink
        0xFF5B6B7F, // muted
        0xFFD9E2EC, // border
        0xFF0F766E, // accent teal
        0xFFFFFFFF, // onAccent
        0xFFE6F6F3, // accentSoft
        0xFFFFFFFF, // navBg
        0xFFB91C1C, // danger
        0xFF92400E, // warn
        0xFF15803D, // ok
        0xFF15803D, // green en rango
        0xFFB45309, // yellow fuera (ámbar legible sobre blanco)
        0xFFDC2626, // red límite
        0xFF64748B);// neutral

    /** B: oscura — grafito, blanco y acento teal. */
    public static final Palette DARK = new Palette(false,
        0xFF070D17, // bg
        0xFF0F172A, // surface
        0xFF1B2940, // surface2
        0xFFF1F5F9, // ink
        0xFF94A3B8, // muted
        0xFF22314A, // border
        0xFF2DD4BF, // accent teal
        0xFF04211C, // onAccent (tinta sobre teal claro)
        0xFF0B2422, // accentSoft
        0xFF0B1220, // navBg
        0xFFFCA5A5, // danger
        0xFFFBBF24, // warn
        0xFF4ADE80, // ok
        0xFF2ECC71, // green en rango
        0xFFF5C518, // yellow fuera
        0xFFF87171, // red límite
        0xFF94A3B8);// neutral

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("state", Context.MODE_PRIVATE);
    }

    public static boolean isLight(Context c) {
        return "light".equals(prefs(c).getString("uiTheme", "dark"));
    }

    public static Palette of(Context c) {
        return isLight(c) ? LIGHT : DARK;
    }

    /** Guarda la elección y refresca widgets y notificación al momento. */
    public static void setLight(Context c, boolean light) {
        prefs(c).edit().putString("uiTheme", light ? "light" : "dark").apply();
        refreshSurfaces(c);
    }

    /** Fuerza el repintado de los tres widgets y la notificación. */
    public static void refreshSurfaces(Context c) {
        GlucoseWidget.updateAll(c);
        GlucoseGraphWidget.updateAll(c);
        QuickLogWidget.updateAll(c);
        GlucoseNotification.update(c);
        BubbleService.refresh();
    }

    /** Mismo color con otro alfa (bandas y líneas suaves de la gráfica). */
    public static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
