package com.midiabetes.app.car;
import androidx.car.app.CarAppService;
import androidx.car.app.Session;
import androidx.car.app.validation.HostValidator;

/** Servicio de Android Auto: pantalla de glucosa para el coche. */
public class GlucoseCarService extends CarAppService {
    @Override public HostValidator createHostValidator() {
        // App personal instalada por APK (fuera de Play Store): aceptar cualquier
        // host de Android Auto. En el coche hay que activar «Fuentes desconocidas».
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
    }
    @Override public Session onCreateSession() {
        return new GlucoseCarSession();
    }
}
