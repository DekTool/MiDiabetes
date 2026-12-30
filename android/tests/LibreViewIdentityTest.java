import com.midiabetes.app.LibreViewIdentity;

/**
 * Matriz dtid -> identidad para subir tratamientos a LibreView.
 * Regla: siempre la identidad contraria a la de la app oficial que
 * sube la glucosa; dtid desconocido = no subir nada.
 * Ejecutar sin compilar la APK:
 *   javac -d /tmp/lvtest app/src/main/java/com/midiabetes/app/LibreViewIdentity.java tests/LibreViewIdentityTest.java
 *   java -cp /tmp/lvtest LibreViewIdentityTest
 */
public class LibreViewIdentityTest {
    static int fails;
    static void eq(Object got, Object want, String label) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.printf("%-58s -> %s%n", label, got);
        if (!ok) { fails++; System.out.println("  FALLO: esperaba " + want); }
    }

    public static void main(String[] a) {
        // App Libre nueva / Libre 3 sube la glucosa -> nosotros, LibreLink.
        eq(LibreViewIdentity.identityForDtid(40068),
           LibreViewIdentity.LIBRELINK, "dtid 40068 (app Libre) identidad");
        eq(LibreViewIdentity.deviceName(LibreViewIdentity.identityForDtid(40068)),
           "FreeStyle LibreLink", "dtid 40068 segundo dispositivo");
        eq(LibreViewIdentity.officialAppName(40068),
           "la app Libre nueva", "dtid 40068 app oficial");
        eq(LibreViewIdentity.gateway(LibreViewIdentity.LIBRELINK),
           "FSLibreLink.Android", "gateway LibreLink");
        eq(LibreViewIdentity.usesApiKey(LibreViewIdentity.LIBRELINK),
           false, "LibreLink sin x-api-key");
        eq(LibreViewIdentity.platformHeader(LibreViewIdentity.LIBRELINK, "13"),
           "Android/13/FSLL/2.10.1.10406", "cabecera plataforma LibreLink");
        eq(LibreViewIdentity.modelName(LibreViewIdentity.LIBRELINK),
           "com.freestylelibre.app.gb", "modelName LibreLink (config GB)");
        eq(LibreViewIdentity.firmwareVersion(LibreViewIdentity.LIBRELINK),
           "2.12.0", "firmware LibreLink");

        // LibreLink sube la glucosa -> nosotros, Libre 3 (como la v2.6).
        for (int dtid : new int[]{40066, 40067}) {
            eq(LibreViewIdentity.identityForDtid(dtid),
               LibreViewIdentity.LIBRE3, "dtid " + dtid + " (LibreLink) identidad");
            eq(LibreViewIdentity.deviceName(LibreViewIdentity.identityForDtid(dtid)),
               "FreeStyle Libre 3", "dtid " + dtid + " segundo dispositivo");
            eq(LibreViewIdentity.officialAppName(dtid),
               "LibreLink", "dtid " + dtid + " app oficial");
        }
        eq(LibreViewIdentity.gateway(LibreViewIdentity.LIBRE3),
           "FSLibreLink3.Android", "gateway Libre 3");
        eq(LibreViewIdentity.usesApiKey(LibreViewIdentity.LIBRE3),
           true, "Libre 3 con x-api-key");
        eq(LibreViewIdentity.platformHeader(LibreViewIdentity.LIBRE3, "13"),
           "Android/13/FSL3/3.3.0.9092", "cabecera plataforma Libre 3");
        eq(LibreViewIdentity.modelName(LibreViewIdentity.LIBRE3),
           "com.freestylelibre3.app.de", "modelName Libre 3");
        eq(LibreViewIdentity.firmwareVersion(LibreViewIdentity.LIBRE3),
           "3.3.0", "firmware Libre 3");

        // Desconocido / sin datos -> bloqueado, nunca adivinar.
        for (int dtid : new int[]{0, -1, 1, 40065, 40069, 40070, 99999}) {
            eq(LibreViewIdentity.identityForDtid(dtid),
               LibreViewIdentity.NONE, "dtid " + dtid + " bloqueado");
        }
        eq(LibreViewIdentity.deviceName(LibreViewIdentity.NONE),
           "segundo dispositivo", "sin identidad, nombre genérico");

        // Las dos identidades nunca comparten gateway ni config: si se
        // compartieran, iniciaríamos sesión en la identidad oficial.
        if (LibreViewIdentity.gateway(LibreViewIdentity.LIBRELINK)
                .equals(LibreViewIdentity.gateway(LibreViewIdentity.LIBRE3))) {
            fails++; System.out.println("  FALLO: gateways iguales");
        }
        if (LibreViewIdentity.configUrl(LibreViewIdentity.LIBRELINK)
                .equals(LibreViewIdentity.configUrl(LibreViewIdentity.LIBRE3))) {
            fails++; System.out.println("  FALLO: configs iguales");
        }
        eq(LibreViewIdentity.configUrl(LibreViewIdentity.LIBRELINK)
               .contains("FSLibreLink_Android_2.10_GB_config.json"),
           true, "config LibreLink GB (probada por Sukrara)");

        System.out.println(fails == 0 ? "TODOS LOS TESTS OK" : "FALLOS: " + fails);
        if (fails > 0) System.exit(1);
    }
}
