package com.midiabetes.app;

/**
 * Elección de identidad para subir tratamientos a LibreView (lógica pura,
 * sin Android, para poder testearla en tests/LibreViewIdentityTest.java).
 *
 * LibreView mantiene, POR IDENTIDAD de app, un DeviceId activo y una
 * sesión viva: iniciar sesión con la identidad que usa la app oficial
 * que sube la glucosa le corta la subida en silencio (sigue leyendo el
 * sensor y alarmando, pero deja de subir y no se recupera sola).
 * Por eso los tratamientos se suben SIEMPRE con la identidad contraria
 * a la de la app oficial, como segundo dispositivo, y nunca con la suya.
 * Probado en vivo por Sukrara (investigación 45, «Two uploaders on one
 * LibreView account»): con la app Libre 3 subiendo la glucosa, un
 * tratamiento bajo la identidad LibreLink aterrizó como segundo
 * dispositivo «FreeStyle LibreLink» sin tocar la sesión ni la subida
 * de la app oficial, y al revés también.
 *
 * Qué app oficial sube la glucosa lo dice LibreLinkUp en
 * patientDevice.dtid:
 *   40066 / 40067  LibreLink (Libre 2)      -> subimos como Libre 3
 *   40068          app Libre 3 / app Libre  -> subimos como LibreLink
 *   otro / 0       desconocido              -> NO se sube nada
 *
 * Ojo: 40068 consta probado para la app FreeStyle Libre 3. Que la app
 * «Libre» unificada de Abbott (la que usa el usuario ahora con su Libre 2)
 * se presente con ese mismo dtid no consta en ninguna fuente pública
 * (Sukrara dice que un dtid desconocido, p. ej. el de la app unificada,
 * no envía nada hasta probarlo). Si en el móvil de el usuario aparece otro
 * dtid, la subida queda bloqueada y el mensaje muestra el número para
 * poder decidir con datos, en vez de adivinar una identidad y arriesgar
 * la subida de glucosa y las alarmas de su app principal.
 */
public final class LibreViewIdentity {
    private LibreViewIdentity() {}

    /** Identidad con la que NOS presentamos nosotros. */
    public static final int NONE = 0;       // bloqueado: no subir nada
    public static final int LIBRE3 = 1;     // FSLibreLink3.Android
    public static final int LIBRELINK = 2;  // FSLibreLink.Android

    public static final int DTID_LIBRELINK_A = 40066;
    public static final int DTID_LIBRELINK_B = 40067;
    public static final int DTID_LIBRE3_APP = 40068;

    /** Identidad contraria a la de la app oficial que sube la glucosa. */
    public static int identityForDtid(int dtid) {
        switch (dtid) {
            case DTID_LIBRE3_APP: return LIBRELINK;
            case DTID_LIBRELINK_A:
            case DTID_LIBRELINK_B: return LIBRE3;
            default: return NONE;
        }
    }

    /** Nombre en lenguaje llano de la app oficial que sube la glucosa. */
    public static String officialAppName(int dtid) {
        switch (dtid) {
            case DTID_LIBRE3_APP: return "la app Libre nueva";
            case DTID_LIBRELINK_A:
            case DTID_LIBRELINK_B: return "LibreLink";
            default: return "tu app oficial";
        }
    }

    /** Cómo se llama nuestro segundo dispositivo en LibreView. */
    public static String deviceName(int identity) {
        switch (identity) {
            case LIBRELINK: return "FreeStyle LibreLink";
            case LIBRE3: return "FreeStyle Libre 3";
            default: return "segundo dispositivo";
        }
    }

    public static String gateway(int identity) {
        return identity == LIBRELINK ? "FSLibreLink.Android"
                                     : "FSLibreLink3.Android";
    }

    /**
     * Config pública de Abbott de cada identidad (de ahí salen la URL
     * base y, en Libre 3, la api key). La de LibreLink es la GB que
     * Sukrara/Juggluco usan y que aceptó la cuenta EU de su prueba en
     * vivo; la variante ES no está probada, así que no se inventa.
     */
    public static String configUrl(int identity) {
        return identity == LIBRELINK
            ? "https://fsll.freestyleserver.com/Payloads/Mobile/FSLibreLink"
              + "/Android/Config/FSLibreLink_Android_2.10_GB_config.json"
            : "https://fsll3.freestyleserver.com/Payloads/Mobile/FSLibre3"
              + "/Android/Assets/3.3.0/DE.json";
    }

    /** modelName del payload, a juego con la config de cada identidad. */
    public static String modelName(int identity) {
        return identity == LIBRELINK ? "com.freestylelibre.app.gb"
                                     : "com.freestylelibre3.app.de";
    }

    public static String firmwareVersion(int identity) {
        return identity == LIBRELINK ? "2.12.0" : "3.3.0";
    }

    /** Cabecera Abbott-ADC-App-Platform de cada identidad. */
    public static String platformHeader(int identity, String androidRelease) {
        return identity == LIBRELINK
            ? "Android/" + androidRelease + "/FSLL/2.10.1.10406"
            : "Android/" + androidRelease + "/FSL3/3.3.0.9092";
    }

    /** La identidad Libre 3 lleva x-api-key; la LibreLink, no. */
    public static boolean usesApiKey(int identity) {
        return identity == LIBRE3;
    }
}
