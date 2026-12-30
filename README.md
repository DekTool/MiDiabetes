<p align="center">
  <img src="docs/images/icon.svg" alt="Mi Diabetes" width="140">
</p>

<h1 align="center">Mi Diabetes</h1>

<p align="center">
  <strong>Tu glucosa de un vistazo: widget, bloqueo, coche y ordenador.</strong><br>
  App complementaria para personas con diabetes tipo 1 y sensor Libre,
  vía la cuenta seguidora de LibreLinkUp.
</p>

<p align="center">
  ✍️ Creada por <strong>Mario Berlanga (DekTool)</strong>
</p>

<p align="center">
  <a href="https://github.com/DekTool/MiDiabetes/releases/download/v2.5/mi-diabetes-v2.5.apk"><img alt="Descargar APK Android" src="https://img.shields.io/badge/Android-APK-3DDC84?logo=android&logoColor=white"></a>
  <a href="https://github.com/DekTool/MiDiabetes/releases/download/v2.5/MiDiabetes.exe"><img alt="Descargar EXE Windows" src="https://img.shields.io/badge/Windows-EXE-0078D6?logo=windows&logoColor=white"></a>
  <img alt="macOS" src="https://img.shields.io/badge/macOS-menu%20bar-000000?logo=apple&logoColor=white">
  <img alt="Versión" src="https://img.shields.io/badge/versi%C3%B3n-2.8-0e7490">
  <img alt="Uso personal" src="https://img.shields.io/badge/uso-personal-6b7280">
</p>

<p align="center">
  <a href="#qué-es">Qué es</a> ·
  <a href="#funciones">Funciones</a> ·
  <a href="#instalación">Instalación</a> ·
  <a href="#clave-gratuita-de-gemini-opcional">Clave Gemini</a> ·
  <a href="#avisos-importantes">Avisos</a> ·
  <a href="#estructura-del-repositorio">Estructura</a> ·
  <a href="#autor">Autor</a>
</p>

---

## Qué es

**Mi Diabetes** lee tu glucosa desde **LibreLinkUp** (la vía de seguidores de
LibreLink) y te la pone donde la miras sin abrir nada: el widget del móvil, la
pantalla de bloqueo, la barra de estado, un banner en **Android Auto** y el
ordenador (barra de tareas de Windows o barra de menús del Mac).

Está pensada para **consumir muy poca batería**, con colores que significan lo
que deben: 🟢 en rango, 🟡 fuera de rango, 🔴 muy baja o muy alta o en caída
rápida hacia el límite.

> [!IMPORTANT]
> Es una app **no oficial** y **complementaria**. **Tu app oficial (LibreLink o la app Libre) sigue siendo tu
> app principal**, con sus alarmas y el envío de datos a tu equipo médico.
> Mi Diabetes no la sustituye: nunca la desinstales por usar esta.

Cada persona entra con **su propia cuenta seguidora de LibreLinkUp**. Las
credenciales se guardan cifradas solo en tu dispositivo; este repositorio no
contiene ninguna credencial, clave ni dato de glucosa real.

## Novedades en la v2.8

- Widget principal con gráfica de 3 horas y acceso directo al chat de comidas.
- Bolos rápidos compactos con cantidades reales de comida y ajuste −/+.
- Alerta predictiva una sola vez por episodio, con margen en el límite.
- Sincronización opcional de bolos a LibreView como segundo dispositivo,
  apagada por defecto y con prueba guiada.
- Diseño profesional corporativo con tema claro/oscuro conmutable.
- Actividad de Health Connect corregida (pasos, distancia y ejercicio) y
  botones sin letra recortada con fuentes grandes.

## Funciones

### 📱 Android

<img width="576" height="1280" alt="telegram-cloud-photo-size-4-5847979659117662304-y" src="https://github.com/user-attachments/assets/28fa1460-75c6-4ccc-bbd7-adf3a9905bee" />

- **Widget principal con gráfica de 3 horas**, banda 70–180, % en rango,
  media, insulina rápida activa y botón directo al **chat de comidas**;
  **pantalla de bloqueo** y **barra de estado** con colores por rango.
- **Diseño profesional claro/oscuro** con botón para cambiar de tema en
  app y widgets: el color solo significa rango.
- **Predicción** a corto plazo que se automejora con tus datos y **alarmas
  predictivas** como segunda red: **una vez por episodio**, con margen en
  el límite para no repetir por oscilaciones.
- **Sincronizar bolos a LibreView** (opcional, apagado por defecto): lo
  que registres a mano puede subir como segundo dispositivo para que tu
  equipo médico lo vea junto a la glucosa de tu app oficial, con prueba
  guiada (nota primero, un bolo después) y sin duplicar dosis de la pluma.
- **Insulina e hidratos activos** según el perfil que tú configures (nombre,
  duración y pico de tus insulinas).
- **Asistente personal en Inicio** que aprende de tus datos (correcciones,
  comidas, pasos y patrones) y te avisa con mensajes útiles, sin repetir.
  Solo diabetes: no cambia dosis ni ratio y no sustituye a tu equipo médico.
- **Actividad vía Health Connect** (solo lectura, permiso por tipo: pasos,
  distancia, ejercicio, calorías y velocidad; p. ej. desde Google Fit):
  dashboard de actividad en «Mi patrón», contexto para la predicción y
  líneas de actividad en el informe. Sin conceder permisos, todo lo demás
  sigue funcionando igual.
- **Burbuja flotante de glucosa** opcional sobre otras apps (permiso
  «Mostrar sobre otras apps»), para verla sin abrir nada.
- **Bolos rápidos compactos** (rápida 2·4·6·8·12·16 e hidratos
  15·30·45·60·75·90, con −/+ y cantidades editables) en app y widget,
  y **registro en segundos** en una única pestaña **Registro** (chat de
  comidas, registro manual e historial juntos).
- **Chat de comidas**: estima los hidratos por foto o texto con un margen que
  tú confirmas o corriges, y muestra el cálculo de unidades paso a paso
  (comida + corrección − insulina rápida activa) con el ratio y la
  sensibilidad que guardes en «Mis insulinas». Al hacer la foto te quedas en
  Registro para seguir. **Nunca registra nada solo.**
  Con tu clave gratuita de Gemini, la foto se clasifica primero con
  **Gemini Decision 2** (Decisions API, probabilidades a preguntas cerradas:
  ¿es comida?, nivel de hidratos, tamaño de ración) y la estimación de
  gramos la hace después una **cascada de modelos Flash** que prueba el
  siguiente si uno falla o agota cuota. Si Decision 2 no está disponible
  para tu clave, el chat sigue igual sin él.
- **Dashboard «Mi patrón» e informe** con gráficos (tiempo en rango,
  franjas, perfil horario, pasos) e imagen compartible, legibles para ti y
  para tu equipo médico.
- Mínimo consumo: sin reproductor multimedia en el móvil y sin pantalla CGM
  a pantalla completa.

### 🚗 Android Auto

<img width="925" height="1042" alt="shot-CAFB4A20-ED00-4849-A58C-84023EE6AC08" src="https://github.com/user-attachments/assets/bc7fe0bf-7d9f-4a0a-af77-2e4acebab33f" />


La glucosa llega como **banner emergente sobre el mapa y la música**, que
desaparece solo: sin tapar la navegación, sin parar tu música y sin acumular
conversación ni repetir el mismo valor.

### 💻 Ordenador (Windows y Mac, solo informativo)

<img width="373" height="361" alt="image" src="https://github.com/user-attachments/assets/823bcde2-2977-4efa-8e10-5142f34d7aa0" />


- **Windows:** texto grande «● valor →» sobre la barra de tareas, con punto y
  flecha en verde/amarillo/rojo según el rango, arrastrable por la barra.
- **Mac:** glucosa en la barra de menús y ventanita flotante en el escritorio.
- Aviso si sube o baja rápido o sale de rango. **Solo informativo**: en el
  ordenador no se registra nada ni se cambia ningún ajuste médico.

## Instalación

### Requisito previo: cuenta seguidora de LibreLinkUp

1. En **LibreLink** (tu app principal), invita a una segunda cuenta de correo
   como seguidora.
2. Acepta la invitación y crea la cuenta en **LibreLinkUp** con ese correo.
3. Esa cuenta seguidora es la que usarás para entrar en Mi Diabetes en el
   móvil y en el ordenador. No uses la cuenta principal de LibreLink.

### Android (APK)

1. Descarga [`mi-diabetes-v2.5.apk`](https://github.com/DekTool/MiDiabetes/releases/download/v2.5/mi-diabetes-v2.5.apk) desde la **release** de este repositorio.
2. Ábrela en el móvil y permite instalar apps de esa fuente si Android lo pide.
   Si el archivo llega como `.zip`, renómbralo a `.apk` sin descomprimirlo.
3. Entra con tu cuenta **seguidora** de LibreLinkUp.
4. Añade los widgets, concede notificaciones y excluye la app de la
   optimización de batería para que el widget no se quede antiguo.
5. Opcional: en Ajustes, concede los permisos de **Health Connect** que
   quieras (actividad) y/o activa la **burbuja flotante** (permiso
   «Mostrar sobre otras apps»). Sin ellos, la app funciona igual sin
   actividad ni burbuja.

### Windows (EXE)

1. Descarga [`MiDiabetes.exe`](https://github.com/DekTool/MiDiabetes/releases/download/v2.5/MiDiabetes.exe) desde la **release** y haz doble clic (no
   necesita Python ni instalación).
2. Al no estar firmado, Windows puede avisar: **Más información → Ejecutar de
   todas formas**.
3. Entra con tu cuenta seguidora de LibreLinkUp. El texto aparece sobre la
   barra de tareas y puedes arrastrarlo.

### Mac

Desde el código fuente de [`desktop/`](desktop/): ejecuta
`Abrir en Mac.command` (requiere Python 3). La glucosa aparece en la barra de
menús y como ventanita flotante. Un widget WidgetKit oficial exigiría una app
firmada con Xcode y cuenta de desarrollador de Apple; por eso en Mac es barra
de menús + ventana flotante.

### Compilar desde el código

- **Android:** proyecto en [`android/`](android/) (Gradle, o `build.sh` manual
  con JDK 17 + Android SDK 34 —build-tools 36 recomendado por Health
  Connect— y las dependencias de Android Auto y Health Connect en `libs/`).
- **Ordenador:** [`desktop/mi_diabetes.py`](desktop/mi_diabetes.py) (Python 3,
  solo biblioteca estándar); en Windows, `Compilar EXE (Windows).bat` genera
  el ejecutable con PyInstaller.

## Clave gratuita de Gemini (opcional)

El chat de comidas estima por texto sin clave. Para que **reconozca la foto**
del plato de verdad (clasificación con Gemini Decision 2 + estimación con
la cascada Flash) necesitas tu propia clave gratuita de Google:

1. Entra en [aistudio.google.com/apikey](https://aistudio.google.com/apikey)
   con tu cuenta de Google.
2. Pulsa **«Create API key»** y copia la clave.
3. Pégala en **Ajustes** de Mi Diabetes. Se guarda cifrada **solo en tu
   móvil**; la foto solo se envía a Google cuando pulsas «Analizar comida».

Nunca compartas tu clave ni la subas a un repositorio.

## Avisos importantes

- **No oficial:** no está afiliada a Abbott. Usa la API no oficial de
  LibreLinkUp, que puede cambiar o dejar de funcionar sin aviso. Libre, LibreLink
  y LibreLinkUp son marcas de sus propietarios.
- **LibreLink manda:** es tu app principal, con sus alarmas y el envío de
  datos a tu equipo médico. Si Mi Diabetes y LibreLink no coinciden, cree a
  LibreLink y a tu sensor.
- **La estimación de comida no sustituye el criterio médico.** El chat estima
  hidratos con margen y calcula unidades paso a paso solo con el ratio y el
  factor de corrección que **tú confirmes** (si no los sabes, pregúntaselos a
  tu equipo médico; los valores de ejemplo de la app no son los tuyos). Tú
  decides siempre la dosis.
- **Privacidad:** tus credenciales y tu clave de Gemini viven cifradas en tu
  dispositivo. Este código no incluye datos personales de nadie: insulinas,
  dosis, ratio y sensibilidad vienen sin precargar como personales y los
  configuras tú. La actividad de Health Connect se lee solo en tu móvil,
  con los permisos que concedas, y no sale de él salvo en el informe que
  tú compartas.
- **Sin firmar:** la APK y el EXE no llevan firma comercial; tu sistema puede
  pedir confirmación la primera vez.

## Estructura del repositorio

```text
android/    App Android (Java): widgets, bloqueo, Android Auto, asistente,
            actividad Health Connect, burbuja flotante, chat de comidas
desktop/    Widget de ordenador Windows/Mac (Python, solo informativo)
docs/       Imágenes del README (mockups con datos de ejemplo)
```

## Autor

**Mi Diabetes** es un proyecto personal creado por **Mario Berlanga (DekTool)**.

Nació para tener la glucosa siempre a la vista —widget, bloqueo, coche y
ordenador— sin depender de apps que consumen mucha batería, y manteniendo
siempre **LibreLink como app principal** (alarmas y datos para el equipo
médico). No es una app oficial de Abbott ni sustituye a LibreLink.

## Licencia y uso

Copyright © 2026 Mario Berlanga (DekTool). Publicado bajo licencia
[MIT](LICENSE), sin garantía de ningún tipo. Úsalo bajo tu responsabilidad
y mantén siempre LibreLink como app principal.
