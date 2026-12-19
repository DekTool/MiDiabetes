#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Mi Diabetes — widget de ordenador (Windows y Mac).
Creada por Mario Berlanga (DekTool).

Solo informativo: muestra la glucosa de LibreLinkUp en una ventanita y
avisa con notificaciones del sistema si sube/baja rápido, sale de rango
o se pierde la señal.

IMPORTANTE, con honestidad:
- Usa la API NO oficial de LibreLinkUp (la misma que usa la app oficial
  de seguidores de Abbott). Abbott no la publica: puede cambiar o dejar
  de funcionar sin aviso.
- Esto NO sustituye a LibreLink, que sigue siendo la app principal con
  sus alarmas. Si el ordenador está dormido, apagado o esta ventana está
  cerrada, aquí no llega ningún aviso.
- Las credenciales se quedan en este ordenador (Llavero de Mac / DPAPI
  de Windows; ver SecureStore) y solo se envían a libreview.io.
  Nunca van dentro del zip ni a ningún otro servidor.

En Mac v6 el inicio de sesión usa diálogos nativos de macOS
(osascript: correo, contraseña oculta y confirmar guardar), porque en
la v4/v5 tkinter no dibujaba los campos de credenciales en su Mac.
Además de la barra de menús, hay un widget de escritorio
tipo reloj (ventanita flotante arrastrable con la glucosa grande); no es
un widget WidgetKit oficial de Apple, que exigiría app firmada con Xcode.
En Windows v3 la glucosa va como TEXTO sobre la barra de tareas
(«● 131 →», como el «83 %» de la app de batería Bluetooth), no solo como
icono de bandeja, que se veía como un cuadradito verde ilegible. Es una
ventanita transparente siempre encima anclada a la barra: un truco, porque
Windows no deja poner texto propio en la barra; puede quedar bajo el menú
Inicio o en pantalla completa. El icono de bandeja queda de respaldo.

Solo biblioteca estándar de Python (tkinter incluido con Python) más
pystray/Pillow en Windows y rumps en Mac para bandeja/menús.
Uso:  python3 mi_diabetes.py            -> texto en barra de tareas (Windows)
                                           / barra de menús (Mac)
      python3 mi_diabetes.py --ventana  -> solo la ventanita con gráfico
      python3 mi_diabetes.py --widget   -> solo el widget de escritorio (Mac)
      python3 mi_diabetes.py --autoprueba -> prueba la lógica con datos
                                             simulados, sin credenciales
"""

import argparse
import hashlib
import json
import os
import platform
import queue
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

VERSION = "6.0"
APP_NAME = "Mi Diabetes"
AUTHOR = "Mario Berlanga (DekTool)"
DEFAULT_BASE = "https://api-eu.libreview.io"
PRODUCT = "llu.android"
API_VERSION = "4.16.0"
POLL_SECONDS = 60
ANTI_SPAM_SECONDS = 15 * 60
STALE_SECONDS = 15 * 60
FAILURES_BEFORE_ALERT = 3

ARROWS = {1: "⬇", 2: "↘", 3: "→", 4: "↗", 5: "⬆"}
COLOR_GREEN = "#2ecc71"
COLOR_YELLOW = "#f5c518"
COLOR_RED = "#e5484d"
COLOR_NEUTRAL = "#94a3b8"
DARK_BG = "#0b1512"
CARD_BG = "#14231d"
TEXT = "#f2f7f4"
MUTED = "#9fb3a8"
# Login v5: paleta clara forzada. En Mac, tkinter con tema oscuro dejaba
# los campos de credenciales invisibles (fondo/texto del sistema).
LOGIN_BG = "#ffffff"
LOGIN_FG = "#111111"
LOGIN_MUTED = "#444444"
LOGIN_ENTRY_BG = "#ffffff"
LOGIN_ENTRY_FG = "#000000"
LOGIN_BORDER = "#555555"
LOGIN_WIDTH = 440
LOGIN_HEIGHT = 700
LOGIN_ENTRY_STYLE = dict(bg=LOGIN_ENTRY_BG, fg=LOGIN_ENTRY_FG,
                         insertbackground=LOGIN_ENTRY_FG,
                         relief="solid", bd=1,
                         highlightthickness=2,
                         highlightbackground=LOGIN_BORDER,
                         highlightcolor="#1a7f4b",
                         font=("TkDefaultFont", 14))


# ---------------------------------------------------------------- ajustes
@dataclass
class Settings:
    low: int = 70            # por debajo: fuera de rango (amarillo)
    high: int = 180          # por encima: fuera de rango (amarillo)
    red_low: int = 54        # por debajo: rojo
    red_high: int = 250      # por encima: rojo
    rapid_delta: int = 30    # mg/dL en 15 min para avisar de subida/bajada rápida
    silence: bool = False    # silenciar notificaciones
    always_on_top: bool = False
    overlay_x: int = -1      # posición del texto en la barra (Windows); -1 = auto
    overlay_locked: bool = False  # posición bloqueada (no se arrastra)
    tray_icon: bool = True   # icono de bandeja de respaldo (Windows)
    widget_visible: bool = True   # widget de escritorio (Mac)
    widget_x: int = -1            # posición del widget; -1 = automática
    widget_y: int = -1
    widget_size: str = "mediano"  # pequeno | mediano | grande
    widget_on_top: bool = False   # siempre encima; si no, pegado al escritorio

    def validate(self):
        if not (30 <= self.red_low < self.low < self.high < self.red_high <= 500):
            raise ValueError(
                "Los umbrales deben cumplir: rojo bajo < bajo < alto < rojo alto "
                f"(ahora: {self.red_low} < {self.low} < {self.high} < {self.red_high})."
            )
        if not (5 <= self.rapid_delta <= 150):
            raise ValueError("El aviso de cambio rápido debe estar entre 5 y 150 mg/dL en 15 min.")
        return self

    @classmethod
    def from_dict(cls, data):
        s = cls()
        if isinstance(data, dict):
            for key in ("low", "high", "red_low", "red_high", "rapid_delta",
                        "overlay_x", "widget_x", "widget_y"):
                if isinstance(data.get(key), (int, float)):
                    setattr(s, key, int(data[key]))
            for key in ("silence", "always_on_top", "overlay_locked", "tray_icon",
                        "widget_visible", "widget_on_top"):
                if isinstance(data.get(key), bool):
                    setattr(s, key, data[key])
        if data.get("widget_size") in WIDGET_SIZES:
            s.widget_size = data["widget_size"]
        try:
            return s.validate()
        except ValueError:
            return cls()  # ajustes corruptos: volver a los de serie, sin romper

    def to_dict(self):
        return {
            "low": self.low, "high": self.high,
            "red_low": self.red_low, "red_high": self.red_high,
            "rapid_delta": self.rapid_delta,
            "silence": self.silence, "always_on_top": self.always_on_top,
            "overlay_x": self.overlay_x, "overlay_locked": self.overlay_locked,
            "tray_icon": self.tray_icon,
            "widget_visible": self.widget_visible,
            "widget_x": self.widget_x, "widget_y": self.widget_y,
            "widget_size": self.widget_size if self.widget_size in WIDGET_SIZES else "mediano",
            "widget_on_top": self.widget_on_top,
        }


def config_dir() -> Path:
    """Carpeta local de datos de la app (ajustes y, en su caso, credenciales)."""
    if sys.platform == "darwin":
        base = Path.home() / "Library" / "Application Support"
    elif sys.platform.startswith("win"):
        base = Path(os.environ.get("APPDATA") or (Path.home() / "AppData" / "Roaming"))
    else:
        base = Path(os.environ.get("XDG_CONFIG_HOME") or (Path.home() / ".config"))
    return base / "MiDiabetesOrdenador"


def _atomic_write_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, path)


def load_settings() -> Settings:
    try:
        return Settings.from_dict(
            json.loads((config_dir() / "ajustes.json").read_text(encoding="utf-8")))
    except Exception:
        return Settings()


def save_settings(settings: Settings) -> None:
    _atomic_write_json(config_dir() / "ajustes.json", settings.to_dict())


# ------------------------------------------- widget de escritorio (Mac v4)
# Tamaños del widget tipo reloj: (ancho, alto, fuente valor, fuente detalle)
WIDGET_SIZES = {
    "pequeno": (190, 118, 46, 12),
    "mediano": (250, 156, 62, 13),
    "grande": (330, 206, 86, 15),
}


def estado_path() -> Path:
    return config_dir() / "estado.json"


def peticion_path() -> Path:
    return config_dir() / "peticion.json"


def write_estado(reading, settings, error="", path=None) -> None:
    """El proceso de la barra de menús deja aquí la última lectura y un
    latido; el widget de escritorio (proceso aparte) lo lee. Así no se
    pelean los bucles gráficos de rumps y tkinter."""
    data = {"latido": time.time(), "error": error,
            "low": settings.low, "high": settings.high,
            "red_low": settings.red_low, "red_high": settings.red_high,
            "reading": None}
    if reading is not None:
        data["reading"] = {"value": reading.value, "trend": reading.trend,
                           "timestamp": reading.timestamp,
                           "delta15": reading.delta15,
                           "patient_name": reading.patient_name}
    try:
        _atomic_write_json(path or estado_path(), data)
    except Exception:
        pass


def read_estado(path=None):
    try:
        return json.loads((path or estado_path()).read_text(encoding="utf-8"))
    except Exception:
        return None


def estado_to_reading(data):
    if not data or not data.get("reading"):
        return None
    r = data["reading"]
    return Reading(int(r["value"]), int(r["trend"]), float(r["timestamp"]),
                   [], r.get("delta15"), r.get("patient_name", ""))


def write_peticion(accion) -> None:
    try:
        _atomic_write_json(peticion_path(),
                           {"accion": accion, "ts": time.time()})
    except Exception:
        pass


def spawn_self(*extra):
    if getattr(sys, "frozen", False):
        cmd = [sys.executable, *extra]
    else:
        cmd = [sys.executable, str(Path(__file__).resolve()), *extra]
    kw = {}
    if sys.platform.startswith("win"):
        kw["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    return subprocess.Popen(cmd, **kw)


# ------------------------------------------------- guardado seguro local
class SecureStore:
    """
    Guarda la sesión (email, contraseña, token…) solo en este ordenador:
    - Mac: Llavero (Keychain) vía la herramienta `security`.
    - Windows: DPAPI vía ctypes (cifrado ligado a tu usuario de Windows),
      guardado en %APPDATA%\\MiDiabetesOrdenador\\credenciales.bin
    - Si eso no está disponible: archivo local con permisos restringidos
      (0600) y aviso visible en la app. Es el último recurso.
    """

    SERVICE = "MiDiabetesOrdenador"
    ACCOUNT = "librelinkup"

    def __init__(self):
        self.dir = config_dir()
        self.dpapi_file = self.dir / "credenciales.bin"
        self.fallback_file = self.dir / "credenciales.json"
        self.warning = None
        if sys.platform == "darwin" and shutil.which("security"):
            self.backend = "Llavero de Mac (Keychain)"
        elif sys.platform.startswith("win"):
            self.backend = "DPAPI de Windows (cifrado de tu usuario)"
        else:
            self.backend = "archivo local con permisos restringidos"
            self.warning = (
                "Aviso: en este sistema las credenciales se guardan en un archivo "
                "local protegido solo por permisos de tu usuario. No compartas "
                "ese archivo."
            )

    # -- Mac: Keychain -------------------------------------------------
    def _mac_save(self, blob: str) -> None:
        # Se pasa por stdin a `security -i` para que la contraseña no se vea
        # en la lista de procesos; si eso falla, método clásico con -w.
        esc = blob.replace("\\", "\\\\").replace('"', '\\"')
        cmd = (f'add-generic-password -U -a {self.ACCOUNT} '
               f'-s {self.SERVICE} -w "{esc}"\n')
        r = subprocess.run(["security", "-i"], input=cmd, text=True,
                           capture_output=True, timeout=15)
        if r.returncode != 0:
            r = subprocess.run(
                ["security", "add-generic-password", "-U", "-a", self.ACCOUNT,
                 "-s", self.SERVICE, "-w", blob],
                capture_output=True, text=True, timeout=15)
        if r.returncode != 0:
            raise RuntimeError("El Llavero de Mac rechazó guardar la sesión.")

    def _mac_load(self):
        r = subprocess.run(
            ["security", "find-generic-password", "-a", self.ACCOUNT,
             "-s", self.SERVICE, "-w"],
            capture_output=True, text=True, timeout=15)
        if r.returncode != 0:
            return None
        return r.stdout.strip() or None

    def _mac_clear(self) -> None:
        subprocess.run(
            ["security", "delete-generic-password", "-a", self.ACCOUNT,
             "-s", self.SERVICE],
            capture_output=True, text=True, timeout=15)

    # -- Windows: DPAPI ------------------------------------------------
    def _dpapi(self, data: bytes, protect: bool) -> bytes:
        import ctypes
        from ctypes import wintypes

        class DATA_BLOB(ctypes.Structure):
            _fields_ = [("cbData", wintypes.DWORD),
                        ("pbData", ctypes.POINTER(ctypes.c_byte))]

        crypt32 = ctypes.windll.crypt32
        kernel32 = ctypes.windll.kernel32
        buf = ctypes.create_string_buffer(data, len(data))
        blob_in = DATA_BLOB(len(data), ctypes.cast(buf, ctypes.POINTER(ctypes.c_byte)))
        blob_out = DATA_BLOB()
        if protect:
            ok = crypt32.CryptProtectData(
                ctypes.byref(blob_in), APP_NAME, None, None, None, 0,
                ctypes.byref(blob_out))
        else:
            ok = crypt32.CryptUnprotectData(
                ctypes.byref(blob_in), None, None, None, None, 0,
                ctypes.byref(blob_out))
        if not ok:
            raise RuntimeError("DPAPI de Windows no pudo procesar las credenciales.")
        try:
            return ctypes.string_at(blob_out.pbData, blob_out.cbData)
        finally:
            kernel32.LocalFree(blob_out.pbData)

    # -- API común -----------------------------------------------------
    def load(self):
        """Devuelve el dict de sesión guardado o None."""
        try:
            if sys.platform == "darwin" and shutil.which("security"):
                blob = self._mac_load()
                return json.loads(blob) if blob else None
            if sys.platform.startswith("win"):
                if not self.dpapi_file.exists():
                    return None
                plain = self._dpapi(self.dpapi_file.read_bytes(), protect=False)
                return json.loads(plain.decode("utf-8"))
            if self.fallback_file.exists():
                return json.loads(self.fallback_file.read_text(encoding="utf-8"))
        except Exception:
            return None
        return None

    def save(self, session: dict) -> None:
        blob = json.dumps(session, ensure_ascii=False)
        try:
            if sys.platform == "darwin" and shutil.which("security"):
                self._mac_save(blob)
                return
            if sys.platform.startswith("win"):
                self.dir.mkdir(parents=True, exist_ok=True)
                self.dpapi_file.write_bytes(self._dpapi(blob.encode("utf-8"), protect=True))
                return
            raise RuntimeError("sin almacén seguro del sistema")
        except Exception:
            # Último recurso, avisando: archivo local 0600 en carpeta 0700.
            self.backend = "archivo local con permisos restringidos"
            self.warning = (
                "Aviso: no se pudo usar el almacén seguro del sistema; las "
                "credenciales quedan en un archivo local protegido solo por "
                "permisos de tu usuario. No compartas ese archivo."
            )
            self.dir.mkdir(parents=True, exist_ok=True)
            try:
                os.chmod(self.dir, 0o700)
            except OSError:
                pass
            self.fallback_file.write_text(blob, encoding="utf-8")
            try:
                os.chmod(self.fallback_file, 0o600)
            except OSError:
                pass

    def clear(self) -> None:
        """Borra las credenciales guardadas (cerrar sesión)."""
        try:
            if sys.platform == "darwin" and shutil.which("security"):
                self._mac_clear()
        except Exception:
            pass
        for path in (self.dpapi_file, self.fallback_file):
            try:
                path.unlink(missing_ok=True)
            except OSError:
                pass


# ------------------------------------------------------------ API Libre
class LibreError(Exception):
    """Error comprensible para mostrar en la ventana."""


class AuthError(LibreError):
    """401/403: sesión caducada o credenciales rechazadas."""


@dataclass
class Reading:
    value: int
    trend: int
    timestamp: float                     # epoch (segundos) de la lectura
    graph: list = field(default_factory=list)   # [(epoch, mg/dL), ...] ordenado
    delta15: object = None               # int mg/dL en ~15 min, o None si no hay dato
    patient_name: str = ""


def parse_timestamp(text):
    """Hora de LibreLinkUp -> epoch. Formatos vistos: '12/16/2026 1:05:00 PM'
    e ISO. Sin zona horaria se interpreta como hora local del ordenador."""
    if not text or not isinstance(text, str):
        return None
    text = text.strip()
    for fmt in ("%m/%d/%Y %I:%M:%S %p", "%m/%d/%Y %I:%M %p",
                "%m/%d/%Y %H:%M:%S", "%m/%d/%Y %H:%M"):
        try:
            return datetime.strptime(text, fmt).astimezone().timestamp()
        except ValueError:
            pass
    try:
        dt = datetime.fromisoformat(text.replace("Z", "+00:00"))
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=datetime.now().astimezone().tzinfo)
        return dt.timestamp()
    except ValueError:
        return None


def compute_delta15(graph, value, timestamp):
    """Cambio en ~15 min contra el punto del gráfico más cercano a hace
    15 min (acepta entre 8 y 25 min). None si no hay punto válido."""
    best = None
    best_dist = None
    for t, v in graph:
        ago = timestamp - t
        if ago < 8 * 60 or ago > 25 * 60:
            continue
        dist = abs(ago - 15 * 60)
        if best_dist is None or dist < best_dist:
            best_dist, best = dist, v
    return None if best is None else int(value) - int(best)


def parse_graph_response(payload) -> Reading:
    """data.connection.glucoseMeasurement + data.graphData -> Reading."""
    try:
        data = payload["data"]
        conn = data["connection"]
        gm = conn["glucoseMeasurement"]
        value = int(gm["Value"])
        trend = int(gm.get("TrendArrow") or 3)
        ts = parse_timestamp(gm.get("Timestamp", ""))
    except (KeyError, TypeError, ValueError, AttributeError) as e:
        raise LibreError("Respuesta inesperada de LibreLinkUp (sin lectura de glucosa).") from e
    if ts is None:
        ts = time.time()
    graph = []
    for point in data.get("graphData") or []:
        try:
            t = parse_timestamp(point.get("Timestamp", ""))
            if t is not None:
                graph.append((t, int(point["Value"])))
        except (KeyError, TypeError, ValueError, AttributeError):
            continue
    graph.sort()
    name = " ".join(p for p in (conn.get("firstName", ""), conn.get("lastName", "")) if p).strip()
    return Reading(value=value, trend=trend, timestamp=ts, graph=graph,
                   delta15=compute_delta15(graph, value, ts), patient_name=name)


class LibreClient:
    """Cliente de la API NO oficial de LibreLinkUp, igual que la APK."""

    def __init__(self, session=None, on_session_changed=None):
        self.session = dict(session or {})
        self.on_session_changed = on_session_changed

    def _persist(self):
        if self.on_session_changed:
            self.on_session_changed(dict(self.session))

    @property
    def base(self):
        return self.session.get("base") or DEFAULT_BASE

    def _request(self, method, url, body=None, auth=False):
        headers = {
            "product": PRODUCT,
            "version": API_VERSION,
            "Content-Type": "application/json",
            "Accept": "application/json",
        }
        if auth:
            token = self.session.get("token")
            if token:
                headers["authorization"] = "Bearer " + token
            uid = self.session.get("user_id")
            if uid:
                headers["account-id"] = hashlib.sha256(uid.encode("utf-8")).hexdigest()
        data = json.dumps(body).encode("utf-8") if body is not None else None
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                text = resp.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            detail = ""
            try:
                detail = e.read().decode("utf-8", "replace")[:300]
            except Exception:
                pass
            if e.code in (401, 403):
                raise AuthError(f"Sesión caducada o rechazada ({e.code}).") from e
            raise LibreError(f"LibreLinkUp respondió {e.code}. {detail}".strip()) from e
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            raise LibreError("Sin conexión con LibreLinkUp. Revisa internet y "
                             "que LibreLink tenga señal.") from e
        try:
            return json.loads(text)
        except ValueError as e:
            raise LibreError("LibreLinkUp devolvió algo que no se entiende.") from e

    def login(self, email, password):
        """Login con la cuenta seguidora LibreLinkUp; sigue la redirección
        de región (data.redirect / data.region)."""
        base = DEFAULT_BASE
        for _ in range(3):
            r = self._request("POST", base + "/llu/auth/login",
                              {"email": email, "password": password}, auth=False)
            data = r.get("data") if isinstance(r, dict) else None
            if not isinstance(data, dict):
                raise LibreError("Respuesta inesperada de LibreLinkUp al iniciar sesión.")
            if data.get("redirect"):
                region = str(data.get("region") or "eu").lower()
                if not re.fullmatch(r"[a-z]{2,10}", region):
                    raise LibreError("LibreLinkUp pidió una región desconocida.")
                base = f"https://api-{region}.libreview.io"
                continue
            try:
                user_id = data["user"]["id"]
                token = data["authTicket"]["token"]
            except (KeyError, TypeError) as e:
                raise LibreError(
                    "No se pudo iniciar sesión. Comprueba email y contraseña de la "
                    "cuenta seguidora LibreLinkUp.") from e
            self.session = {
                "email": email, "password": password, "token": token,
                "user_id": user_id, "base": base,
            }
            self._persist()
            return
        raise LibreError("LibreLinkUp redirige de región sin parar.")

    def _patient_id(self):
        pid = self.session.get("patient_id")
        if pid:
            return pid
        r = self._request("GET", self.base + "/llu/connections", auth=True)
        data = r.get("data") if isinstance(r, dict) else None
        if not isinstance(data, list) or not data:
            raise LibreError(
                "Tu cuenta LibreLinkUp no sigue a ningún sensor. Desde LibreLink "
                "(Compartir / LibreLinkUp) invita a esta cuenta y acepta la "
                "invitación en el correo.")
        first = data[0]
        pid = first.get("patientId")
        if not pid:
            raise LibreError("LibreLinkUp no devolvió el sensor seguido.")
        name = " ".join(p for p in (first.get("firstName", ""),
                                    first.get("lastName", "")) if p).strip()
        self.session["patient_id"] = pid
        self.session["patient_name"] = name
        self._persist()
        return pid

    def _fetch_graph(self) -> Reading:
        r = self._request(
            "GET", f"{self.base}/llu/connections/{self._patient_id()}/graph",
            auth=True)
        reading = parse_graph_response(r)
        if not reading.patient_name:
            reading.patient_name = self.session.get("patient_name", "")
        return reading

    def fetch(self) -> Reading:
        """Lectura actual; si el token caducó (401/403), re-login una vez."""
        try:
            return self._fetch_graph()
        except AuthError:
            email = self.session.get("email")
            password = self.session.get("password")
            if not email or not password:
                raise
            self.login(email, password)
            return self._fetch_graph()


# ------------------------------------------------------- colores y avisos
def color_for(value, settings: Settings):
    """(color, etiqueta): verde en rango, amarillo fuera, rojo en los límites."""
    if value is None or value <= 0:
        return COLOR_NEUTRAL, "sin lectura"
    if value < settings.red_low:
        return COLOR_RED, "MUY BAJA"
    if value > settings.red_high:
        return COLOR_RED, "MUY ALTA"
    if value < settings.low:
        return COLOR_YELLOW, "BAJA"
    if value > settings.high:
        return COLOR_YELLOW, "ALTA"
    return COLOR_GREEN, "en rango"


def arrow_for(trend) -> str:
    return ARROWS.get(int(trend) if trend else 3, "→")


def format_delta(delta15) -> str:
    if delta15 is None:
        return "Δ15 —"
    sign = "+" if delta15 > 0 else ""
    return f"Δ15 {sign}{delta15} mg/dL"


def format_age(timestamp, now=None) -> str:
    now = time.time() if now is None else now
    seconds = max(0, int(now - timestamp))
    if seconds < 60:
        return "hace menos de 1 min"
    minutes = seconds // 60
    if minutes < 60:
        return f"hace {minutes} min"
    hours, minutes = divmod(minutes, 60)
    return f"hace {hours} h {minutes:02d} min"


@dataclass
class Alert:
    key: str
    title: str
    body: str


def evaluate_alerts(reading, settings: Settings, now=None, failures=0):
    """Avisos que tocarían ahora (sin aplicar silencio ni anti-spam)."""
    now = time.time() if now is None else now
    alerts = []
    if failures >= FAILURES_BEFORE_ALERT:
        alerts.append(Alert(
            "sin-conexion", "Mi Diabetes: sin conexión",
            "No se puede contactar con LibreLinkUp desde hace varios minutos. "
            "LibreLink sigue siendo tu app principal."))
    if reading is None:
        return alerts
    v, arrow = reading.value, arrow_for(reading.trend)
    if now - reading.timestamp > STALE_SECONDS:
        alerts.append(Alert(
            "sin-senal", "Mi Diabetes: sin señal reciente",
            f"Última lectura {v} mg/dL {arrow}, {format_age(reading.timestamp, now)}. "
            "Revisa LibreLink y la conexión del móvil."))
    if v < settings.red_low:
        alerts.append(Alert("muy-baja", "Mi Diabetes: glucosa muy baja",
                            f"{v} mg/dL {arrow} (por debajo de {settings.red_low})."))
    elif v < settings.low:
        alerts.append(Alert("baja", "Mi Diabetes: glucosa baja",
                            f"{v} mg/dL {arrow} (por debajo de {settings.low})."))
    elif v > settings.red_high:
        alerts.append(Alert("muy-alta", "Mi Diabetes: glucosa muy alta",
                            f"{v} mg/dL {arrow} (por encima de {settings.red_high})."))
    elif v > settings.high:
        alerts.append(Alert("alta", "Mi Diabetes: glucosa alta",
                            f"{v} mg/dL {arrow} (por encima de {settings.high})."))
    if reading.delta15 is not None and abs(reading.delta15) >= settings.rapid_delta:
        direction = "subiendo" if reading.delta15 > 0 else "bajando"
        alerts.append(Alert(
            f"rapida-{'sube' if reading.delta15 > 0 else 'baja'}",
            f"Mi Diabetes: {direction} rápido",
            f"{v} mg/dL {arrow}, {format_delta(reading.delta15)} en 15 min."))
    return alerts


def should_notify(key, now, last_notified) -> bool:
    """Anti-spam: no repetir el mismo aviso en 15 minutos."""
    return now - last_notified.get(key, 0) >= ANTI_SPAM_SECONDS


def send_system_notification(title, body) -> None:
    """Notificación del sistema, sin bloquear. Título/cuerpo viajan por
    variables de entorno para no tener problemas de comillas."""
    env = dict(os.environ, MI_DIABETES_TITULO=title, MI_DIABETES_TEXTO=body)
    try:
        if sys.platform == "darwin":
            script = ('display notification (system attribute "MI_DIABETES_TEXTO") '
                      'with title (system attribute "MI_DIABETES_TITULO")')
            subprocess.Popen(["osascript", "-e", script], env=env,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        elif sys.platform.startswith("win"):
            toast = r"""
$ErrorActionPreference = 'Stop'
try {
  [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
  $xml = [Windows.UI.Notifications.ToastNotificationManager]::GetTemplateContent(
      [Windows.UI.Notifications.ToastTemplateType]::ToastText02)
  $texts = $xml.GetElementsByTagName('text')
  $texts.Item(0).AppendChild($xml.CreateTextNode($env:MI_DIABETES_TITULO)) | Out-Null
  $texts.Item(1).AppendChild($xml.CreateTextNode($env:MI_DIABETES_TEXTO)) | Out-Null
  $toast = [Windows.UI.Notifications.ToastNotification]::new($xml)
  $appId = '{1AC14E77-02E7-4D5D-9449-2E15C1B846F7}\WindowsPowerShell\v1.0\powershell.exe'
  [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier($appId).Show($toast)
} catch {
  Add-Type -AssemblyName System.Windows.Forms
  Add-Type -AssemblyName System.Drawing
  $n = New-Object System.Windows.Forms.NotifyIcon
  $n.Icon = [System.Drawing.SystemIcons]::Information
  $n.Visible = $true
  $n.ShowBalloonTip(10000, $env:MI_DIABETES_TITULO, $env:MI_DIABETES_TEXTO,
                    [System.Windows.Forms.ToolTipIcon]::Info)
  Start-Sleep -Seconds 11
  $n.Dispose()
}
"""
            subprocess.Popen(
                ["powershell", "-NoProfile", "-NonInteractive",
                 "-WindowStyle", "Hidden", "-Command", toast],
                env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        elif shutil.which("notify-send"):
            subprocess.Popen(["notify-send", title, body], env=env,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception:
        pass  # si el sistema no deja notificar, la ventana sigue mostrando el dato


# ------------------------------------------- login nativo Mac (v6)
# En el Mac de la persona usuaria tkinter no dibujaba los campos de credenciales
# (v4/v5: ventana oscura, solo se veían las casillas). El login en Mac
# usa diálogos nativos de macOS vía osascript: correo -> contraseña
# oculta -> confirmar guardar. Las credenciales nunca van en el script
# ni en los argumentos del proceso ni a ningún registro: el texto del
# diálogo viaja por variables de entorno y la respuesta se captura en
# memoria; solo se envían a libreview.io y, si la persona usuaria acepta, al Llavero.
class NativeLoginCancelled(Exception):
    """la persona usuaria pulsó Cancelar en un diálogo nativo de inicio de sesión."""


class NativeLoginUnavailable(Exception):
    """osascript no está disponible o falló: hace falta un fallback claro."""


def _applescript_string(text):
    return '"' + str(text).replace("\\", "\\\\").replace('"', '\\"') + '"'


def _osascript_script(buttons, default_button, cancel_button,
                      answer=False, hidden=False):
    """AppleScript del diálogo. Sin credenciales dentro: el texto y la
    respuesta por defecto llegan por variables de entorno."""
    script = ["activate",
              'set r to display dialog (system attribute "MD_PROMPT")']
    if answer:
        script[1] += ' default answer (system attribute "MD_DEFAULT")'
        if hidden:
            script[1] += " with hidden answer"
    script[1] += (" buttons {" + ", ".join(_applescript_string(b)
                                            for b in buttons) + "}"
                  + " default button " + _applescript_string(default_button)
                  + " cancel button " + _applescript_string(cancel_button)
                  + ' with title (system attribute "MD_TITLE")')
    if answer:
        script.append("return (button returned of r) & linefeed & "
                      "(text returned of r)")
    else:
        script.append("return button returned of r")
    return "\n".join(script)


def _osascript_dialog(prompt, buttons, default_button,
                      cancel_button="Cancelar", default_answer=None,
                      hidden=False, runner=None):
    """Un diálogo nativo de macOS. Devuelve (botón, texto escrito).
    Lanza NativeLoginCancelled si la persona usuaria cancela y
    NativeLoginUnavailable si osascript no funciona."""
    if runner is None:
        if sys.platform != "darwin" or not shutil.which("osascript"):
            raise NativeLoginUnavailable(
                "No se encontró osascript, la herramienta de diálogos "
                "nativos de macOS.")
        runner = subprocess.run
    env = dict(os.environ,
               MD_PROMPT=prompt,
               MD_DEFAULT=default_answer or "",
               MD_TITLE=f"{APP_NAME} v{VERSION}")
    script = _osascript_script(buttons, default_button, cancel_button,
                               answer=default_answer is not None,
                               hidden=hidden)
    try:
        result = runner(["osascript", "-e", script], env=env,
                        capture_output=True, text=True, timeout=900)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise NativeLoginUnavailable(
            "No se pudo abrir el diálogo nativo de macOS.") from e
    if result.returncode != 0:
        # Cancelar en AppleScript es el error -128. No se registra el
        # stderr: no hace falta y así nada sensible puede acabar en logs.
        if "-128" in (result.stderr or "") or \
                "cancel" in (result.stderr or "").lower():
            raise NativeLoginCancelled()
        raise NativeLoginUnavailable(
            "macOS rechazó abrir el diálogo de inicio de sesión.")
    out = result.stdout or ""
    if default_answer is not None:
        button, _sep, text = out.partition("\n")
        button = button.strip()
        if text.endswith("\n"):
            text = text[:-1]
        if text.endswith("\r"):
            text = text[:-1]
    else:
        button, text = out.strip(), ""
    if button not in buttons:
        raise NativeLoginUnavailable(
            "El diálogo de macOS devolvió una respuesta inesperada.")
    return button, text


def mac_native_credentials(existing_email="", message="", dialog_fn=None):
    """Correo -> contraseña oculta -> confirmar guardar, con diálogos
    nativos en español. Devuelve (correo, contraseña, guardar)."""
    dialog = dialog_fn or _osascript_dialog
    email = (existing_email or "").strip()
    aviso = (message.strip() + "\n\n") if message and message.strip() else ""
    while True:
        _button, email = dialog(
            f"{APP_NAME} v{VERSION} — Iniciar sesión\n\n{aviso}"
            "Escribe el correo de tu cuenta seguidora de LibreLinkUp "
            "(la que recibe la invitación desde LibreLink).",
            buttons=("Cancelar", "Continuar"), default_button="Continuar",
            default_answer=email)
        email = email.strip()
        if "@" in email and " " not in email and \
                not email.startswith("@") and not email.endswith("@"):
            break
        aviso = "Ese correo no parece válido. Revísalo y prueba otra vez.\n\n"
    aviso = ""
    while True:
        _button, password = dialog(
            f"{APP_NAME} v{VERSION} — Iniciar sesión\n\n{aviso}"
            f"Escribe la contraseña de LibreLinkUp para {email}.\n\n"
            "Se escribe oculta y solo se envía a libreview.io.",
            buttons=("Cancelar", "Entrar"), default_button="Entrar",
            default_answer="", hidden=True)
        if password:
            break
        aviso = "La contraseña está vacía. Escríbela y pulsa Entrar.\n\n"
    button, _text = dialog(
        f"{APP_NAME} v{VERSION} — Guardar sesión\n\n"
        "¿Guardar la sesión en el Llavero de este Mac para no tener que "
        "entrar cada vez?\n\nSi eliges «No guardar», tendrás que iniciar "
        "sesión cada vez que abras la app.",
        buttons=("Cancelar", "No guardar", "Guardar"),
        default_button="Guardar")
    return email, password, button == "Guardar"


def mac_login_flow(store=None, existing_email="", message="",
                   dialog_fn=None, client_factory=None):
    """Login completo en Mac con diálogos nativos. Devuelve
    (cliente, lectura, guardar). Cancelar lanza NativeLoginCancelled;
    si osascript falla, NativeLoginUnavailable (fallback claro)."""
    store = store or SecureStore()
    dialog = dialog_fn or _osascript_dialog
    while True:
        email, password, remember = mac_native_credentials(
            existing_email=existing_email, message=message,
            dialog_fn=dialog)

        def _changed(session, _remember=remember):
            if _remember:
                try:
                    store.save(session)
                except Exception:
                    pass

        client = (client_factory or LibreClient)(
            on_session_changed=_changed)
        try:
            client.login(email, password)
            reading = client.fetch()
        except LibreError as e:
            button, _text = dialog(
                f"{APP_NAME} v{VERSION} — No se pudo entrar\n\n{e}\n\n"
                "Comprueba el correo y la contraseña de la cuenta "
                "seguidora de LibreLinkUp. ¿Quieres intentarlo otra vez?",
                buttons=("Cancelar", "Reintentar"),
                default_button="Reintentar")
            if button != "Reintentar":
                raise NativeLoginCancelled()
            existing_email = email
            message = ""
            continue
        if remember:
            try:
                store.save(client.session)
            except Exception:
                pass
        else:
            store.clear()   # no dejar credenciales viejas si no quiere guardar
        return client, reading, remember



def mac_session_or_login(message=""):
    """Mac v6: si ya hay sesión guardada devuelve None (se reutiliza);
    si no, hace el login con diálogos nativos y devuelve
    (cliente, lectura, guardar). Cancelar lanza NativeLoginCancelled
    y un fallo de osascript NativeLoginUnavailable."""
    store = SecureStore()
    session = store.load() or {}
    if session.get("email") and (session.get("token")
                                  or session.get("password")):
        return None
    return mac_login_flow(store=store,
                          existing_email=session.get("email") or "",
                          message=message)


def run_mac_login_fallback(message):
    """Fallback claro si osascript falla en Mac: nada de campos
    invisibles; un aviso legible con Reintentar/Salir. Devuelve el
    login hecho o False si la persona usuaria sale/cancela."""
    try:
        import tkinter as tk
    except ImportError:
        print(message, file=sys.stderr)
        return False
    result = {"initial": False}
    root = tk.Tk()
    root.title(f"{APP_NAME} v{VERSION} — ordenador")
    root.configure(bg=DARK_BG, padx=24, pady=20)
    root.geometry("440x360")
    root.minsize(420, 320)

    def lab(text, size=13, bold=False, color=TEXT):
        return tk.Label(root, text=text, bg=DARK_BG, fg=color,
                        font=("TkDefaultFont", size,
                              "bold" if bold else "normal"),
                        wraplength=390, justify="left")

    lab(f"Mi Diabetes v{VERSION}", 22, bold=True).pack(anchor="w")
    status = lab(
        "No se pudo abrir el diálogo nativo de inicio de sesión de "
        f"macOS.\n\n{message}\n\nPulsa Reintentar. Si sigue igual, "
        "cierra la app, vuelve a abrirla y manda una foto de este aviso.",
        13)
    status.pack(anchor="w", pady=(14, 20))

    def retry():
        try:
            result["initial"] = mac_login_flow(
                store=SecureStore(),
                existing_email=(SecureStore().load() or {}).get("email") or "")
        except NativeLoginCancelled:
            result["initial"] = False
        except NativeLoginUnavailable as e:
            status.configure(text=f"Sigue sin poder abrirse el diálogo "
                                  f"nativo.\n\n{e}\n\nPulsa Reintentar o "
                                  "Salir y manda una foto de este aviso.")
            return
        root.destroy()

    for text, cmd, bg, fg in (
            ("Reintentar inicio de sesión", retry, COLOR_GREEN, "#06281a"),
            ("Salir", root.destroy, CARD_BG, TEXT)):
        b = tk.Label(root, text=text, bg=bg, fg=fg, cursor="hand2",
                     font=("TkDefaultFont", 13, "bold"), pady=10)
        b.bind("<Button-1>", lambda _e, c=cmd: c())
        b.pack(fill="x", pady=4)
    root.update_idletasks()
    x = max(0, (root.winfo_screenwidth() - 440) // 2)
    y = max(0, (root.winfo_screenheight() - 360) // 2)
    root.geometry(f"440x360+{x}+{y}")
    root.lift()
    root.focus_force()
    root.mainloop()
    return result["initial"]



# ------------------------------------------------------------------- GUI
def run_gui(panel_only=False, open_settings=False, initial=None):
    try:
        import tkinter as tk
        from tkinter import messagebox, ttk
    except ImportError:
        print("Falta tkinter, la parte gráfica de Python.\n"
              "Instala Python desde https://www.python.org/downloads/ "
              "(en Windows marca «Add python.exe to PATH») y vuelve a abrirlo.\n"
              "En Mac no uses el python3 del sistema si no trae tkinter: "
              "instala el de python.org.", file=sys.stderr)
        return 2

    class App:
        def __init__(self, root):
            self.root = root
            self.settings = load_settings()
            self.store = SecureStore()
            session = self.store.load() or {}
            if initial is not None:
                # Login nativo Mac v6 ya hecho: puede no estar guardado
                # en el Llavero si la persona usuaria eligió «No guardar».
                self.client, initial_reading, self.remember = initial
                self.client.on_session_changed = self._session_changed
                session = dict(self.client.session)
            else:
                self.remember = True
                initial_reading = None
                self.client = LibreClient(session, on_session_changed=self._session_changed)
            self.logged_in = bool(session.get("email") and
                                  (session.get("token") or session.get("password")))
            self.reading = initial_reading
            self.failures = 0
            self.fetching = False
            self.next_fetch = 0
            self.generation = 0          # invalida resultados tras cerrar sesión
            self.last_notified = {}
            self.events = queue.Queue()

            root.title(f"{APP_NAME} v{VERSION} — ordenador")
            if self.logged_in:
                root.geometry("360x560")
                root.minsize(340, 520)
                root.configure(bg=DARK_BG)
            else:
                root.geometry(f"{LOGIN_WIDTH}x{LOGIN_HEIGHT}")
                root.minsize(420, 660)
                root.configure(bg=LOGIN_BG)
            root.attributes("-topmost", bool(self.settings.always_on_top))

            self._build_login(tk, ttk)
            self._build_main(tk, ttk)
            if session.get("email"):
                self.email_var.set(session["email"])
            if self.logged_in:
                self._show_main()
                if self.reading is not None:
                    self._on_reading(self.reading, dispatch=False)
            elif sys.platform == "darwin":
                # v6: en Mac jamás la ventana tkinter de credenciales.
                self._show_main()
                root.after(200, lambda: self._native_relogin(
                    "Inicia sesión con tu cuenta seguidora de LibreLinkUp."))
            else:
                self._show_login()
            root.after(300, self._tick)
            if open_settings and self.logged_in:
                root.after(500, lambda: self._open_settings(tk, ttk))

        # ---------- construcción ----------
        def _label(self, tk, parent, text, size=11, color=TEXT, bold=False, **kw):
            return tk.Label(parent, text=text, bg=kw.pop("bg", DARK_BG), fg=color,
                            font=("TkDefaultFont", size, "bold" if bold else "normal"),
                            wraplength=kw.pop("wraplength", 300),
                            justify=kw.pop("justify", "left"), **kw)

        def _button(self, tk, parent, text, command, bg, fg):
            # Etiqueta-botón: en Mac tk.Button ignora bg/fg (Aqua) y el
            # texto blanco quedaba invisible sobre botón claro.
            b = tk.Label(parent, text=text, bg=bg, fg=fg, cursor="hand2",
                         font=("TkDefaultFont", 12, "bold"), pady=8)
            b.bind("<Button-1>", lambda _e: command())
            return b

        def _center(self, win, width, height):
            win.update_idletasks()
            x = max(0, (win.winfo_screenwidth() - width) // 2)
            y = max(0, (win.winfo_screenheight() - height) // 2)
            win.geometry(f"{width}x{height}+{x}+{y}")
            win.lift()
            try:
                win.attributes("-topmost", True)
                win.after(600, lambda: win.attributes(
                    "-topmost", bool(self.settings.always_on_top)))
            except Exception:
                pass
            win.focus_force()

        def _build_login(self, tk, ttk):
            # Fondo claro y texto oscuro FORZADOS en cada widget: nada
            # depende del tema de Mac (en la v4 no se veían los campos).
            f = self.login_frame = tk.Frame(self.root, bg=LOGIN_BG, padx=24, pady=20)
            def lab(text, size=12, color=LOGIN_FG, bold=False):
                return tk.Label(f, text=text, bg=LOGIN_BG, fg=color,
                                font=("TkDefaultFont", size, "bold" if bold else "normal"),
                                wraplength=380, justify="left")
            lab("Mi Diabetes", 24, bold=True).pack(anchor="w")
            lab("Inicia sesión con tu cuenta seguidora de LibreLinkUp. "
                "Solo informativo.", 12, LOGIN_MUTED).pack(anchor="w", pady=(4, 18))
            lab("Correo", 13, bold=True).pack(anchor="w")
            self.email_var = tk.StringVar()
            self.email_entry = tk.Entry(f, textvariable=self.email_var,
                                        **LOGIN_ENTRY_STYLE)
            self.email_entry.pack(fill="x", pady=(5, 14), ipady=8)
            lab("Contraseña", 13, bold=True).pack(anchor="w")
            self.password_var = tk.StringVar()
            self.password_entry = tk.Entry(
                f, textvariable=self.password_var, show="•", **LOGIN_ENTRY_STYLE)
            self.password_entry.pack(fill="x", pady=(5, 6), ipady=8)
            self.password_entry.bind("<Return>", lambda _e: self._login())
            self.email_entry.bind("<Return>", lambda _e: self.password_entry.focus_set())
            self.show_pw = tk.BooleanVar(value=False)
            tk.Checkbutton(f, text="Mostrar contraseña", variable=self.show_pw,
                           command=lambda: self.password_entry.configure(
                               show="" if self.show_pw.get() else "•"),
                           bg=LOGIN_BG, fg=LOGIN_FG, selectcolor="#dddddd",
                           activebackground=LOGIN_BG, activeforeground=LOGIN_FG,
                           font=("TkDefaultFont", 12)).pack(anchor="w")
            self.remember_var = tk.BooleanVar(value=True)
            tk.Checkbutton(
                f, text="Guardar en este ordenador (seguro)", variable=self.remember_var,
                bg=LOGIN_BG, fg=LOGIN_FG, selectcolor="#dddddd",
                activebackground=LOGIN_BG, activeforeground=LOGIN_FG,
                font=("TkDefaultFont", 12)).pack(anchor="w", pady=(4, 16))
            self.login_button = self._button(tk, f, "Entrar", self._login,
                                             COLOR_GREEN, "#06281a")
            self.login_button.pack(fill="x", ipady=4)
            self.login_status = lab("", 12, "#b00020", bold=True)
            self.login_status.pack(anchor="w", pady=(12, 0))
            lab("Usa la cuenta seguidora de LibreLinkUp (la que recibe la "
                "invitación desde LibreLink), no la principal si es distinta.\n\n"
                f"Guardado: {self.store.backend}. Las credenciales solo se "
                "envían a libreview.io y nunca salen de este ordenador.\n\n"
                "API no oficial de Abbott: puede romperse. LibreLink sigue "
                "siendo tu app principal, con sus alarmas.",
                11, LOGIN_MUTED).pack(anchor="w", pady=(14, 0))
            if self.store.warning:
                lab(self.store.warning, 11, "#b00020").pack(anchor="w", pady=(8, 0))

        def _build_main(self, tk, ttk):
            f = self.main_frame = tk.Frame(self.root, bg=DARK_BG, padx=16, pady=14)
            top = tk.Frame(f, bg=DARK_BG)
            top.pack(fill="x")
            self._label(tk, top, f"Mi Diabetes v{VERSION}", 15, bold=True).pack(side="left")
            self.patient_label = self._label(tk, top, "", 10, MUTED)
            self.patient_label.pack(side="right")

            card = self.card = tk.Frame(f, bg=COLOR_NEUTRAL, padx=14, pady=10)
            card.pack(fill="x", pady=(10, 10))
            self.value_label = tk.Label(card, text="—", bg=COLOR_NEUTRAL, fg="#ffffff",
                                        font=("TkDefaultFont", 56, "bold"))
            self.value_label.pack()
            self.unit_label = tk.Label(card, text="mg/dL · sin lectura todavía",
                                       bg=COLOR_NEUTRAL, fg="#ffffff",
                                       font=("TkDefaultFont", 12, "bold"))
            self.unit_label.pack()

            self.delta_label = self._label(tk, f, "Δ15 —", 14, bold=True)
            self.delta_label.pack(anchor="w")
            self.time_label = self._label(tk, f, "Esperando la primera lectura…", 11, MUTED)
            self.time_label.pack(anchor="w", pady=(2, 8))

            self.canvas = tk.Canvas(f, width=300, height=84, bg=CARD_BG,
                                    highlightthickness=0)
            self.canvas.pack(fill="x", pady=(0, 8))
            self._label(tk, f, "Últimas 3 horas", 9, MUTED).pack(anchor="w", pady=(0, 8))

            self.status_label = self._label(tk, f, "", 10, MUTED)
            self.status_label.pack(anchor="w", pady=(0, 8))

            toggles = tk.Frame(f, bg=DARK_BG)
            toggles.pack(fill="x")
            self.silence_var = tk.BooleanVar(value=self.settings.silence)
            self.top_var = tk.BooleanVar(value=self.settings.always_on_top)
            for text, var, cmd in (
                    ("Silenciar avisos", self.silence_var, self._apply_toggles),
                    ("Siempre encima", self.top_var, self._apply_toggles)):
                tk.Checkbutton(toggles, text=text, variable=var, command=cmd,
                               bg=DARK_BG, fg=TEXT, selectcolor=CARD_BG,
                               activebackground=DARK_BG, activeforeground=TEXT
                               ).pack(side="left", padx=(0, 10))

            buttons = tk.Frame(f, bg=DARK_BG)
            buttons.pack(fill="x", pady=(10, 0))
            for text, cmd in (("Actualizar", self._refresh_now),
                              ("Ajustes", lambda: self._open_settings(tk, ttk)),
                              ("Cerrar sesión", lambda: self._logout(tk, messagebox))):
                self._button(tk, buttons, text, cmd, CARD_BG, TEXT).pack(
                    side="left", expand=True, fill="x", padx=2)

            self._label(
                tk, f,
                "Solo informativo · API no oficial de Abbott, puede romperse · "
                "LibreLink sigue siendo la principal con sus alarmas.",
                9, MUTED).pack(anchor="w", pady=(12, 0))
            if self.store.warning:
                self._label(tk, f, self.store.warning, 9, COLOR_YELLOW).pack(
                    anchor="w", pady=(6, 0))

        # ---------- navegación / sesión ----------
        def _show_login(self, message=""):
            self.main_frame.pack_forget()
            self.root.configure(bg=LOGIN_BG)
            self.login_frame.pack(fill="both", expand=True)
            self.login_status.configure(text=message)
            self.login_button.configure(text="Entrar", bg=COLOR_GREEN)
            self._center(self.root, LOGIN_WIDTH, LOGIN_HEIGHT)
            target = self.password_entry if self.email_var.get() else self.email_entry
            self.root.after(150, target.focus_set)

        def _show_main(self):
            self.login_frame.pack_forget()
            self.root.configure(bg=DARK_BG)
            self.root.minsize(340, 520)
            self.main_frame.pack(fill="both", expand=True)
            self._center(self.root, 360, 560)
            self.next_fetch = 0

        def _session_changed(self, session):
            if self.remember:
                try:
                    self.store.save(session)
                except Exception:
                    pass

        def _login(self):
            email = self.email_var.get().strip()
            password = self.password_var.get()
            if "@" not in email or not password:
                self.login_status.configure(
                    text="Escribe el email y la contraseña de LibreLinkUp.")
                return
            self.remember = bool(self.remember_var.get())
            if not self.remember:
                self.store.clear()   # no dejar credenciales viejas si no quiere guardar
            self.login_button.configure(text="Entrando…", bg=COLOR_NEUTRAL)
            self.login_status.configure(text="")
            generation = self.generation

            def work():
                client = LibreClient(on_session_changed=self._session_changed)
                try:
                    client.login(email, password)
                    reading = client.fetch()
                    self.events.put(("login_ok", generation, client, reading))
                except Exception as e:  # mensaje ya en español
                    self.events.put(("login_error", generation, str(e)))

            threading.Thread(target=work, daemon=True).start()

        def _native_relogin(self, message=""):
            """Mac v6: volver a entrar con diálogos nativos. Si la persona usuaria
            cancela o osascript falla, la ventanita se cierra con un
            aviso claro en vez de enseñar campos invisibles."""
            existing = (self.client.session.get("email")
                        or (self.store.load() or {}).get("email") or "")
            try:
                client, reading, remember = mac_login_flow(
                    store=self.store, existing_email=existing,
                    message=message)
            except NativeLoginCancelled:
                self.root.destroy()
                return
            except NativeLoginUnavailable as e:
                self.status_label.configure(
                    text=f"{e} Cierra y vuelve a abrir Mi Diabetes v{VERSION}; "
                         "si sigue, manda una foto de este aviso.")
                self._show_main()
                return
            self.client = client
            self.client.on_session_changed = self._session_changed
            self.remember = remember
            self.logged_in = True
            self.failures = 0
            self._show_main()
            self._on_reading(reading, dispatch=False)

        def _logout(self, tk, messagebox):
            if not messagebox.askyesno(
                    "Cerrar sesión",
                    "Se borrarán las credenciales guardadas en este ordenador "
                    f"({self.store.backend}).\n\n¿Cerrar sesión?"):
                return
            self.generation += 1
            self.logged_in = False
            self.reading = None
            self.failures = 0
            self.client = LibreClient(on_session_changed=self._session_changed)
            self.store.clear()
            self.password_var.set("")
            if sys.platform == "darwin":
                self._native_relogin(
                    "Sesión cerrada y credenciales borradas de este Mac. "
                    "Entra otra vez si quieres seguir viendo tu glucosa.")
            else:
                self._show_login("Sesión cerrada y credenciales borradas de este ordenador.")

        # ---------- actualización ----------
        def _refresh_now(self):
            self.next_fetch = 0
            self.status_label.configure(text="Actualizando…")

        def _start_fetch(self):
            self.fetching = True
            generation, client = self.generation, self.client

            def work():
                try:
                    self.events.put(("reading", generation, client.fetch()))
                except AuthError as e:
                    self.events.put(("auth_error", generation, str(e)))
                except Exception as e:
                    self.events.put(("fetch_error", generation, str(e)))

            threading.Thread(target=work, daemon=True).start()

        def _tick(self):
            try:
                while True:
                    event = self.events.get_nowait()
                    self._handle(event)
            except queue.Empty:
                pass
            now = time.time()
            if self.logged_in and not self.fetching and now >= self.next_fetch:
                self.next_fetch = now + POLL_SECONDS
                self._start_fetch()
            if self.reading is not None:
                self._update_time_label(now)
            self.root.after(500, self._tick)

        def _handle(self, event):
            kind, generation = event[0], event[1]
            if generation != self.generation:
                return
            if kind == "login_ok":
                _, _, self.client, reading = event
                self.logged_in = True
                self.password_var.set("")
                self._show_main()
                self._on_reading(reading)
            elif kind == "login_error":
                if sys.platform == "darwin":
                    self._native_relogin(event[2])
                else:
                    self._show_login(event[2])
            elif kind == "reading":
                self.fetching = False
                self._on_reading(event[2])
            elif kind == "fetch_error":
                self.fetching = False
                self.failures += 1
                self.status_label.configure(
                    text=f"{event[2]} Reintento en 1 min (fallo {self.failures}).")
                self._dispatch_alerts(None) if not panel_only else None
            elif kind == "auth_error":
                self.fetching = False
                self.logged_in = False
                if sys.platform == "darwin":
                    self._native_relogin(
                        "La sesión de LibreLinkUp ya no vale. Vuelve a entrar "
                        "con la cuenta seguidora.")
                else:
                    self._show_login(
                        "La sesión de LibreLinkUp ya no vale. Vuelve a entrar con la "
                        "cuenta seguidora.")

        def _on_reading(self, reading, dispatch=True):
            self.reading = reading
            self.failures = 0
            color, label = color_for(reading.value, self.settings)
            fg = "#1a1a1a" if color == COLOR_YELLOW else "#ffffff"
            self.card.configure(bg=color)
            self.value_label.configure(
                text=f"{reading.value} {arrow_for(reading.trend)}", bg=color, fg=fg)
            self.unit_label.configure(text=f"mg/dL · {label}", bg=color, fg=fg)
            self.delta_label.configure(text=f"{format_delta(reading.delta15)}  (15 min)")
            if reading.patient_name:
                self.patient_label.configure(text=reading.patient_name)
            self._update_time_label()
            self.status_label.configure(
                text=f"Actualizado a las {datetime.now():%H:%M:%S} · cada 60 s"
                     + (" · avisos silenciados" if self.settings.silence else ""))
            self._draw_graph()
            if dispatch:
                self._dispatch_alerts(reading) if not panel_only else None

        def _update_time_label(self, now=None):
            if self.reading is None:
                return
            when = datetime.fromtimestamp(self.reading.timestamp)
            self.time_label.configure(
                text=f"Lectura de las {when:%H:%M} · "
                     f"{format_age(self.reading.timestamp, now)}")

        def _draw_graph(self):
            c = self.canvas
            c.delete("all")
            width = int(c.winfo_width()) or 300
            height = 84
            if self.reading is None or len(self.reading.graph) < 2:
                c.create_text(width // 2, height // 2, text="Sin gráfico todavía",
                              fill=MUTED, font=("TkDefaultFont", 10))
                return
            end = self.reading.timestamp
            start = end - 3 * 3600
            points = [(t, v) for t, v in self.reading.graph if start <= t <= end + 60]
            if len(points) < 2:
                points = self.reading.graph[-36:]
                start = points[0][0]
            values = [v for _, v in points] + [self.settings.low, self.settings.high]
            lo, hi = min(values + [40]), max(values + [220])
            pad = max(10, (hi - lo) * 0.1)
            lo, hi = lo - pad, hi + pad

            def x(t):
                return 6 + (width - 12) * (t - start) / max(1, end - start)

            def y(v):
                return 6 + (height - 12) * (1 - (v - lo) / (hi - lo))

            c.create_rectangle(0, y(self.settings.high), width, y(self.settings.low),
                               fill="#1b2f26", outline="")
            for limit in (self.settings.low, self.settings.high):
                c.create_line(0, y(limit), width, y(limit), fill="#33503f", dash=(3, 3))
                c.create_text(width - 4, y(limit) - 7, text=str(limit), anchor="e",
                              fill=MUTED, font=("TkDefaultFont", 8))
            coords = []
            for t, v in points:
                coords += [x(t), y(v)]
            color, _ = color_for(self.reading.value, self.settings)
            c.create_line(*coords, fill=color, width=2, smooth=True)
            c.create_oval(x(points[-1][0]) - 3, y(points[-1][1]) - 3,
                          x(points[-1][0]) + 3, y(points[-1][1]) + 3,
                          fill=color, outline="")

        def _dispatch_alerts(self, reading):
            if self.settings.silence:
                return
            now = time.time()
            for alert in evaluate_alerts(reading, self.settings, now, self.failures):
                if should_notify(alert.key, now, self.last_notified):
                    self.last_notified[alert.key] = now
                    send_system_notification(alert.title, alert.body)

        # ---------- ajustes ----------
        def _apply_toggles(self):
            self.settings.silence = bool(self.silence_var.get())
            self.settings.always_on_top = bool(self.top_var.get())
            self.root.attributes("-topmost", self.settings.always_on_top)
            try:
                save_settings(self.settings)
            except Exception:
                pass

        def _open_settings(self, tk, ttk):
            win = tk.Toplevel(self.root)
            win.title(f"Ajustes — Mi Diabetes v{VERSION}")
            # Contraste claro forzado, como el login v5/v6: nada depende
            # del tema oscuro de Mac/tkinter.
            win.configure(bg=LOGIN_BG, padx=16, pady=14)
            win.transient(self.root)
            win.minsize(380, 420)
            self._center(win, 420, 460)
            fields = [
                ("low", "Fuera de rango por abajo (mg/dL)"),
                ("high", "Fuera de rango por arriba (mg/dL)"),
                ("red_low", "Rojo por abajo (mg/dL)"),
                ("red_high", "Rojo por arriba (mg/dL)"),
                ("rapid_delta", "Aviso si cambia en 15 min al menos (mg/dL)"),
            ]
            vars_ = {}
            for row, (key, label) in enumerate(fields):
                tk.Label(win, text=label, bg=LOGIN_BG, fg=LOGIN_FG,
                         font=("TkDefaultFont", 11)).grid(
                    row=row, column=0, sticky="w", pady=4)
                var = tk.StringVar(value=str(getattr(self.settings, key)))
                vars_[key] = var
                tk.Entry(win, textvariable=var, width=8, **LOGIN_ENTRY_STYLE
                         ).grid(row=row, column=1, padx=(10, 0), ipady=4)
            silence = tk.BooleanVar(value=self.settings.silence)
            top = tk.BooleanVar(value=self.settings.always_on_top)
            for row, (text, var) in enumerate(
                    (("Silenciar avisos", silence), ("Siempre encima", top)),
                    start=len(fields)):
                tk.Checkbutton(win, text=text, variable=var, bg=LOGIN_BG,
                               fg=LOGIN_FG, selectcolor="#dddddd",
                               activebackground=LOGIN_BG,
                               activeforeground=LOGIN_FG).grid(
                    row=row, column=0, columnspan=2, sticky="w", pady=3)
            error = tk.Label(win, text="", bg=LOGIN_BG, fg="#b00020",
                             font=("TkDefaultFont", 10, "bold"),
                             wraplength=320, justify="left")
            error.grid(row=len(fields) + 2, column=0, columnspan=2, sticky="w", pady=(6, 0))
            tk.Label(
                win,
                text="Verde dentro de rango, amarillo fuera, rojo en los límites "
                     "rojos. El mismo aviso no se repite en 15 min. Los ajustes "
                     "se guardan solo en este ordenador.",
                bg=LOGIN_BG, fg=LOGIN_MUTED, font=("TkDefaultFont", 9),
                wraplength=320, justify="left").grid(
                row=len(fields) + 3, column=0, columnspan=2, sticky="w", pady=(8, 0))

            def save():
                try:
                    data = self.settings.to_dict()
                    data.update({k: int(v.get()) for k, v in vars_.items()})
                    data.update(silence=bool(silence.get()),
                                always_on_top=bool(top.get()))
                    # Directo, sin from_dict: si algo no valida queremos
                    # avisar, no guardar valores de serie en silencio.
                    new = Settings(**data).validate()
                except (ValueError, TypeError) as e:
                    error.configure(text=str(e) or "Revisa los números.")
                    return
                self.settings = new
                self.silence_var.set(new.silence)
                self.top_var.set(new.always_on_top)
                self._apply_toggles()
                if self.reading is not None:
                    # recolorea con los nuevos umbrales, sin re-disparar avisos
                    self._on_reading(self.reading, dispatch=False)
                win.destroy()

            tk.Label(
                win,
                text=f"✍️ Acerca de: Mi Diabetes v{VERSION}, creada por {AUTHOR}. "
                     "Solo informativo y no oficial: LibreLink sigue siendo "
                     "tu app principal. © 2026 " + AUTHOR,
                bg=LOGIN_BG, fg=LOGIN_MUTED, font=("TkDefaultFont", 9),
                wraplength=320, justify="left").grid(
                row=len(fields) + 4, column=0, columnspan=2,
                sticky="w", pady=(8, 0))
            buttons = tk.Frame(win, bg=LOGIN_BG)
            buttons.grid(row=len(fields) + 5, column=0, columnspan=2,
                         sticky="ew", pady=(12, 0))
            self._button(tk, buttons, "Guardar", save,
                         COLOR_GREEN, "#06281a").pack(
                side="left", expand=True, fill="x", padx=2)
            self._button(tk, buttons, "Cancelar", win.destroy,
                         "#dddddd", LOGIN_FG).pack(
                side="left", expand=True, fill="x", padx=2)

    root = tk.Tk()
    App(root)
    root.mainloop()
    return 0



# ------------------------------------------------- bandeja / barra menús
def tray_text(reading, settings):
    """Texto corto para bandeja/menús: '133 →' o '—' sin lectura."""
    if reading is None:
        return "—"
    return f"{reading.value} {arrow_for(reading.trend)}"


def tray_tooltip(reading, settings, error=""):
    if reading is None:
        return "Mi Diabetes: sin lectura todavía" + (f"\n{error}" if error else "")
    color, label = color_for(reading.value, settings)
    when = datetime.fromtimestamp(reading.timestamp)
    return (f"Mi Diabetes: {reading.value} mg/dL {arrow_for(reading.trend)} · {label}\n"
            f"{format_delta(reading.delta15)} (15 min) · lectura {when:%H:%M} "
            f"({format_age(reading.timestamp)})")


def draw_tray_icon(reading, settings, size=64):
    """Icono dinámico (Pillow): fondo de color por rango, valor grande y
    flecha dibujada a mano (las fuentes no siempre traen ↗↘)."""
    from PIL import Image, ImageDraw, ImageFont
    color, _ = color_for(reading.value if reading else None, settings)
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([1, 1, size - 2, size - 2], radius=12, fill=color)
    fg = "#1a1a1a" if color == COLOR_YELLOW else "#ffffff"
    text = str(reading.value) if reading else "—"
    font = None
    for path in (r"C:\Windows\Fonts\arialbd.ttf", r"C:\Windows\Fonts\arial.ttf",
                 "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
                 "/System/Library/Fonts/Helvetica.ttc",
                 "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"):
        try:
            font = ImageFont.truetype(path, 30 if len(text) <= 2 else 26)
            break
        except Exception:
            continue
    if font is None:
        try:
            font = ImageFont.load_default(size=28)
        except TypeError:
            font = ImageFont.load_default()
    d.text((size / 2, size / 2 - 9), text, font=font, fill=fg, anchor="mm")
    # Flecha según tendencia (1 baja fuerte … 5 sube fuerte)
    trend = reading.trend if reading else 3
    cx, cy, r = size / 2, size - 12, 11
    dy = {1: r, 2: r // 2, 3: 0, 4: -r // 2, 5: -r}.get(trend, 0)
    x0, y0, x1, y1 = cx - r, cy - dy, cx + r, cy + dy
    d.line([x0, y0, x1, y1], fill=fg, width=5)
    d.line([x1, y1, x1 - 7, y1], fill=fg, width=4)
    d.line([x1, y1, x1, y1 + (7 if dy <= 0 else -7)], fill=fg, width=4)
    return img


class TrayEngine:
    """Motor común Windows/Mac: consulta LibreLinkUp cada 60 s, dispara
    avisos y avisa a la interfaz (on_update) para repintar icono/título.
    La ventanita con gráfico/ajustes/login es un proceso aparte
    (--ventana), así no se pelean los bucles gráficos."""

    def __init__(self, on_update, notify, initial=None):
        self.on_update = on_update
        self.notify = notify
        self.settings = load_settings()
        self.store = SecureStore()
        if initial is not None:
            self.client, self.reading, self.remember = initial
            self.client.on_session_changed = self._session_changed
        else:
            self.remember = True
            self.reading = None
            self.client = LibreClient(self.store.load() or {},
                                      on_session_changed=self._session_changed)
        self.error = ""
        self.failures = 0
        self.last_notified = {}
        self._wake = threading.Event()
        self._stop = threading.Event()
        self._panel = None

    @property
    def logged_in(self):
        s = self.client.session
        return bool(s.get("email") and (s.get("token") or s.get("password")))

    def _session_changed(self, session):
        if not getattr(self, "remember", True):
            return   # la persona usuaria eligió «No guardar»: solo en memoria
        try:
            self.store.save(session)
        except Exception:
            pass

    def adopt_login(self, initial):
        """Adopta un login nativo hecho desde el menú (Mac v6)."""
        self.client, self.reading, self.remember = initial
        self.client.on_session_changed = self._session_changed
        self.error = ""
        self.failures = 0
        self.refresh()
        self.on_update(self)

    def start(self):
        threading.Thread(target=self._loop, daemon=True).start()
        if sys.platform == "darwin":
            threading.Thread(target=self._heartbeat, daemon=True).start()

    def _heartbeat(self):
        # Latido para el widget de escritorio: si este proceso muere, el
        # widget se cierra solo en vez de quedarse con un valor viejo.
        while not self._stop.is_set():
            write_estado(self.reading, self.settings, self.error)
            self._stop.wait(5)

    def stop(self):
        self._stop.set()
        self._wake.set()

    def refresh(self):
        self._wake.set()

    def toggle_silence(self):
        self.settings = load_settings()
        self.settings.silence = not self.settings.silence
        try:
            save_settings(self.settings)
        except Exception:
            pass
        self.on_update(self)
        return self.settings.silence

    def open_panel(self, settings=False):
        if self._panel is not None and self._panel.poll() is None and not settings:
            return  # ya está abierta
        try:
            self._panel = spawn_self("--ventana", *(["--ajustes"] if settings else []))
        except Exception:
            pass

    def _loop(self):
        while not self._stop.is_set():
            self.settings = load_settings()
            if not self.logged_in:
                session = self.store.load() or {}
                if session.get("email"):
                    self.client = LibreClient(
                        session, on_session_changed=self._session_changed)
            if self.logged_in:
                try:
                    self.reading = self.client.fetch()
                    self.failures = 0
                    self.error = ""
                    self._dispatch(self.reading)
                except AuthError:
                    self.error = ("Sesión caducada: usa «Iniciar sesión» en el menú de arriba."
                              if sys.platform == "darwin" else
                              "Sesión caducada: abre la ventanita y vuelve a entrar.")
                    self.client = LibreClient(
                        on_session_changed=self._session_changed)
                except Exception as e:
                    self.failures += 1
                    self.error = str(e)
                    self._dispatch(None)
            else:
                self.error = ("Sin sesión: usa «Iniciar sesión» en el menú de arriba."
                              if sys.platform == "darwin" else
                              "Sin sesión: haz clic para entrar con LibreLinkUp.")
            if sys.platform == "darwin":
                write_estado(self.reading, self.settings, self.error)
            self.on_update(self)
            self._wake.wait(POLL_SECONDS)
            self._wake.clear()

    def _dispatch(self, reading):
        if self.settings.silence:
            return
        now = time.time()
        for alert in evaluate_alerts(reading, self.settings, now, self.failures):
            if should_notify(alert.key, now, self.last_notified):
                self.last_notified[alert.key] = now
                try:
                    self.notify(alert.title, alert.body)
                except Exception:
                    send_system_notification(alert.title, alert.body)



# ------------------------------------- texto sobre la barra de tareas (v3)
# Windows no permite poner texto propio en la barra de tareas (los antiguos
# "deskbands" murieron con Windows 11). Las apps como la de batería
# Bluetooth que usa la persona usuaria lo hacen con una ventanita transparente siempre
# encima, anclada sobre la barra. Eso hacemos aquí: «● 131 →» grande y
# legible, arrastrable a lo largo de la barra, sin tapar el reloj.
# Honesto: es un truco; puede quedar bajo el menú Inicio, bajo una app a
# pantalla completa o desplazarse si cambia la resolución (se re-ancla solo).
CLOCK_RESERVE = 300   # px a la derecha que no se tapan: reloj/wifi/batería


def overlay_parts(reading, settings):
    """(color del punto/flecha, texto) para la barra: «● 131 →»."""
    color, _ = color_for(reading.value if reading else None, settings)
    if reading is None:
        return color, "—"
    return color, f"{reading.value} {arrow_for(reading.trend)}"


def clamp_overlay_x(x, width, screen_w, reserve_right=CLOCK_RESERVE):
    """Mantiene el texto dentro de la barra y sin tapar el reloj."""
    max_x = max(0, screen_w - reserve_right - width)
    return max(0, min(int(x), max_x))


def default_overlay_x(width, screen_w):
    """Por defecto, a la izquierda de los iconos junto al reloj."""
    return clamp_overlay_x(screen_w - CLOCK_RESERVE - width - 170,
                           width, screen_w)


def _taskbar_rect():
    """(left, top, right, bottom) de la barra de tareas de Windows, o None."""
    if not sys.platform.startswith("win"):
        return None
    try:
        import ctypes
        from ctypes import wintypes
        user32 = ctypes.windll.user32
        hwnd = user32.FindWindowW("Shell_TrayWnd", None)
        if not hwnd:
            return None
        rect = wintypes.RECT()
        if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
            return None
        return rect.left, rect.top, rect.right, rect.bottom
    except Exception:
        return None


def _startup_shortcut_path():
    if not sys.platform.startswith("win"):
        return None
    appdata = os.environ.get("APPDATA") or str(
        Path.home() / "AppData" / "Roaming")
    return (Path(appdata) / "Microsoft" / "Windows" / "Start Menu"
            / "Programs" / "Startup" / "Mi Diabetes.lnk")


def start_with_windows_enabled():
    path = _startup_shortcut_path()
    return bool(path and path.exists())


def set_start_with_windows(enabled):
    """Crea/borra el acceso directo de inicio de Windows. True si lo logra."""
    path = _startup_shortcut_path()
    if path is None:
        return False
    try:
        if not enabled:
            path.unlink(missing_ok=True)
            return True
        script = Path(__file__).resolve()
        if getattr(sys, "frozen", False):      # .exe de PyInstaller
            target, args = sys.executable, ""
        else:
            exe = Path(sys.executable)
            pythonw = exe.with_name("pythonw.exe")
            target = str(pythonw if pythonw.exists() else exe)
            args = f'"{script}"'
        path.parent.mkdir(parents=True, exist_ok=True)
        env = dict(os.environ, MI_DIABETES_LNK=str(path),
                   MI_DIABETES_TARGET=str(target), MI_DIABETES_ARGS=args,
                   MI_DIABETES_WORKDIR=str(script.parent))
        ps = ("$s=(New-Object -ComObject WScript.Shell)"
              ".CreateShortcut($env:MI_DIABETES_LNK);"
              "$s.TargetPath=$env:MI_DIABETES_TARGET;"
              "$s.Arguments=$env:MI_DIABETES_ARGS;"
              "$s.WorkingDirectory=$env:MI_DIABETES_WORKDIR;"
              "$s.Description='Mi Diabetes: glucosa en la barra de tareas';"
              "$s.Save()")
        subprocess.run(["powershell", "-NoProfile", "-NonInteractive",
                        "-Command", ps], env=env, timeout=20,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                       creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        return path.exists()
    except Exception:
        return False


class _TrayBackup:
    """Icono de bandeja de respaldo (pystray en hilo aparte). Si pystray
    no está o falla, no pasa nada: el texto de la barra sigue y los avisos
    salen por el toast de PowerShell."""

    def __init__(self, engine, on_quit):
        self.engine = engine
        self.on_quit = on_quit
        self.icon = None

    def start(self):
        if self.icon is not None:
            return True
        try:
            import pystray
        except Exception:
            return False
        engine = self.engine
        menu = pystray.Menu(
            pystray.MenuItem(lambda item: tray_tooltip(
                engine.reading, engine.settings, engine.error).split("\n")[0],
                None, enabled=False),
            pystray.MenuItem("Abrir ventanita (gráfico)",
                             lambda: engine.open_panel(), default=True),
            pystray.MenuItem("Actualizar ahora", lambda: engine.refresh()),
            pystray.MenuItem(
                lambda item: ("🔇 Avisos silenciados" if engine.settings.silence
                              else "Silenciar avisos"),
                lambda: engine.toggle_silence(),
                checked=lambda item: engine.settings.silence),
            pystray.MenuItem("Ajustes…",
                             lambda: engine.open_panel(settings=True)),
            pystray.Menu.SEPARATOR,
            pystray.MenuItem("Salir", lambda: self.on_quit()),
        )
        try:
            self.icon = pystray.Icon(
                "mi-diabetes", draw_tray_icon(engine.reading, engine.settings),
                "Mi Diabetes: cargando…", menu)
            self.icon.run_detached()
            self.update()
            return True
        except Exception:
            self.icon = None
            return False

    def update(self):
        if self.icon is None:
            return
        try:
            self.icon.icon = draw_tray_icon(self.engine.reading,
                                            self.engine.settings)
            self.icon.title = tray_tooltip(self.engine.reading,
                                           self.engine.settings,
                                           self.engine.error)
            self.icon.update_menu()
        except Exception:
            pass

    def notify(self, title, body):
        if self.icon is not None:
            try:
                self.icon.notify(body, title)
                return True
            except Exception:
                pass
        return False

    def stop(self):
        if self.icon is not None:
            try:
                self.icon.stop()
            except Exception:
                pass
            self.icon = None


def run_overlay_windows():
    """Windows v3: «● 131 →» como texto sobre la barra de tareas."""
    import tkinter as tk

    try:  # que Windows no escale el texto borroso en pantallas HiDPI
        import ctypes
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except Exception:
        pass

    TRANSPARENT = "#010203"   # color clave que Windows vuelve transparente
    updates = queue.Queue()
    holder = {}

    def notify(title, body):
        tray = holder.get("tray")
        if tray is None or not tray.notify(title, body):
            send_system_notification(title, body)

    engine = TrayEngine(lambda e: updates.put(True), notify)
    tray = _TrayBackup(engine, lambda: updates.put("quit"))
    holder["tray"] = tray

    root = tk.Tk()
    root.overrideredirect(True)
    root.attributes("-topmost", True)
    try:
        root.attributes("-transparentcolor", TRANSPARENT)
    except Exception:
        pass
    root.configure(bg=TRANSPARENT)
    frame = tk.Frame(root, bg=TRANSPARENT, cursor="hand2")
    frame.pack()
    dot = tk.Label(frame, text="●", bg=TRANSPARENT, fg=COLOR_NEUTRAL,
                   font=("Segoe UI", 13, "bold"), padx=1)
    dot.pack(side="left")
    value = tk.Label(frame, text="—", bg=TRANSPARENT, fg="#ffffff",
                     font=("Segoe UI", 15, "bold"), padx=1)
    value.pack(side="left")

    state = {"x": None, "bar": None, "drag": None, "moved": False,
             "locked": load_settings().overlay_locked, "menu_vars": []}

    def save_position():
        if state["x"] is None:
            return
        settings = load_settings()
        settings.overlay_x = int(state["x"])
        try:
            save_settings(settings)
        except Exception:
            pass
        engine.settings = settings

    def place():
        """Ancla el texto dentro de la banda de la barra de tareas."""
        root.update_idletasks()
        width = max(root.winfo_reqwidth(), 70)
        height = root.winfo_reqheight()
        bar = _taskbar_rect()
        screen_w = root.winfo_screenwidth()
        screen_h = root.winfo_screenheight()
        if bar and (bar[2] - bar[0]) >= (bar[3] - bar[1]):
            # barra horizontal (abajo o arriba)
            left, top, right, bottom = bar
            y = top + max(0, (bottom - top - height) // 2)
            if state["x"] is None:
                saved = load_settings().overlay_x
                state["x"] = (saved if saved >= 0
                              else default_overlay_x(width, right))
            state["x"] = clamp_overlay_x(state["x"], width, right)
            x = left + state["x"] if left else state["x"]
            if left:   # barra que no empieza en 0 (otro monitor)
                x = clamp_overlay_x(x, width, right)
        elif bar:
            # barra vertical: texto pegado a su banda, sin tapar el reloj
            left, top, right, bottom = bar
            x = left + max(0, (right - left - width) // 2)
            y = clamp_overlay_x(
                state["x"] if state["x"] is not None else bottom - 320,
                height, bottom)
        else:
            # sin barra localizada: esquina inferior, sobre donde suele estar
            if state["x"] is None:
                saved = load_settings().overlay_x
                state["x"] = (saved if saved >= 0
                              else default_overlay_x(width, screen_w))
            state["x"] = clamp_overlay_x(state["x"], width, screen_w)
            x, y = state["x"], screen_h - height - 8
        root.geometry(f"+{int(x)}+{int(y)}")
        state["bar"] = bar

    def apply_noactivate():
        """Sin botón en la barra ni robar el foco al hacer clic."""
        try:
            import ctypes
            hwnd = root.winfo_id()
            user32 = ctypes.windll.user32
            GWL_EXSTYLE, WS_EX_TOOLWINDOW, WS_EX_NOACTIVATE = -20, 0x80, 0x08000000
            style = user32.GetWindowLongW(hwnd, GWL_EXSTYLE)
            user32.SetWindowLongW(hwnd, GWL_EXSTYLE,
                                  style | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE)
        except Exception:
            pass

    def refresh_text():
        color, text = overlay_parts(engine.reading, engine.settings)
        dot.configure(fg=color)
        value.configure(text=text, fg=color if color == COLOR_RED else "#ffffff")
        tray.update()
        place()

    # ---------------------------------------------------------- menú
    def toggle_locked():
        settings = load_settings()
        settings.overlay_locked = not settings.overlay_locked
        save_settings(settings)
        engine.settings = settings
        state["locked"] = settings.overlay_locked

    def toggle_tray():
        settings = load_settings()
        settings.tray_icon = not settings.tray_icon
        save_settings(settings)
        engine.settings = settings
        if settings.tray_icon:
            tray.start()
        else:
            tray.stop()

    def toggle_startup():
        set_start_with_windows(not start_with_windows_enabled())

    def quit_app():
        engine.stop()
        tray.stop()
        root.destroy()

    def show_menu(event):
        settings = load_settings()
        menu = tk.Menu(root, tearoff=0)
        menu.add_command(
            label=tray_tooltip(engine.reading, engine.settings,
                               engine.error).split("\n")[0], state="disabled")
        menu.add_command(label="Abrir ventanita (gráfico)",
                         command=engine.open_panel)
        menu.add_command(label="Actualizar ahora", command=engine.refresh)
        menu.add_command(
            label="🔇 Avisos silenciados" if settings.silence
            else "Silenciar avisos",
            command=engine.toggle_silence)
        menu.add_command(label="Ajustes…",
                         command=lambda: engine.open_panel(settings=True))
        menu.add_separator()
        state["menu_vars"] = [
            tk.BooleanVar(value=settings.overlay_locked),
            tk.BooleanVar(value=settings.tray_icon),
            tk.BooleanVar(value=start_with_windows_enabled()),
        ]
        menu.add_checkbutton(label="Bloquear posición en la barra",
                             variable=state["menu_vars"][0],
                             command=toggle_locked)
        menu.add_checkbutton(label="Icono de bandeja de respaldo",
                             variable=state["menu_vars"][1],
                             command=toggle_tray)
        menu.add_checkbutton(label="Iniciar con Windows",
                             variable=state["menu_vars"][2],
                             command=toggle_startup)
        menu.add_separator()
        menu.add_command(label="Salir", command=quit_app)
        try:
            menu.tk_popup(event.x_root, event.y_root)
        finally:
            menu.grab_release()

    # ---------------------------------------------- clic / arrastrar
    def on_press(event):
        state["drag"] = (event.x_root, state["x"])
        state["moved"] = False

    def on_motion(event):
        if state["drag"] is None or state["locked"]:
            return
        start_root, start_x = state["drag"]
        dx = event.x_root - start_root
        if abs(dx) > 4:
            state["moved"] = True
        if state["moved"] and start_x is not None:
            bar = _taskbar_rect()
            limit = bar[2] if bar else root.winfo_screenwidth()
            state["x"] = clamp_overlay_x(start_x + dx,
                                         root.winfo_reqwidth(), limit)
            place()

    def on_release(event):
        if state["moved"]:
            save_position()
        elif state["drag"] is not None:
            engine.open_panel()   # clic sin arrastrar: ventanita con gráfico
        state["drag"] = None
        state["moved"] = False

    for widget in (root, frame, dot, value):
        widget.bind("<ButtonPress-1>", on_press)
        widget.bind("<B1-Motion>", on_motion)
        widget.bind("<ButtonRelease-1>", on_release)
        widget.bind("<ButtonPress-3>", show_menu)

    def foreground_state():
        """'fullscreen' si hay app a pantalla completa (el texto se esconde
        para no tapar un vídeo o un juego), 'shell' si está el menú Inicio
        o el escritorio delante (no pelear por quedar encima), '' si no."""
        try:
            import ctypes
            from ctypes import wintypes
            user32 = ctypes.windll.user32
            hwnd = user32.GetForegroundWindow()
            if not hwnd or hwnd == root.winfo_id():
                return ""
            cls = ctypes.create_unicode_buffer(64)
            user32.GetClassNameW(hwnd, cls, 64)
            if cls.value in ("Shell_TrayWnd", "Progman", "WorkerW",
                             "Shell_SecondaryTrayWnd",
                             "Windows.UI.Core.CoreWindow",   # menú Inicio
                             "Microsoft.UI.Content.DesktopChildSiteBridge"):
                return "shell"
            rect = wintypes.RECT()
            user32.GetWindowRect(hwnd, ctypes.byref(rect))
            if (rect.left <= 0 and rect.top <= 0
                    and rect.right >= root.winfo_screenwidth()
                    and rect.bottom >= root.winfo_screenheight()):
                return "fullscreen"
            return ""
        except Exception:
            return ""

    def tick():
        try:
            while True:
                item = updates.get_nowait()
                if item == "quit":
                    quit_app()
                    return
                refresh_text()
        except queue.Empty:
            pass
        # re-anclar si la barra cambió de sitio/tamaño (resolución, etc.)
        if _taskbar_rect() != state["bar"]:
            place()
        fg = foreground_state()
        if fg == "fullscreen":
            if root.state() != "withdrawn":
                root.withdraw()
        else:
            if root.state() == "withdrawn":
                root.deiconify()
            root.attributes("-topmost", True)
            if fg != "shell":   # no tapar el menú Inicio
                root.lift()
        root.after(2000, tick)

    place()
    apply_noactivate()
    if load_settings().tray_icon:
        tray.start()
    engine.start()
    if not engine.logged_in:
        engine.open_panel()   # primera vez: login en la ventanita
    root.after(500, tick)
    root.mainloop()
    return 0


def run_tray_windows():
    """Bandeja del sistema de Windows (junto al reloj) con pystray."""
    import pystray
    icon_holder = {}

    def notify(title, body):
        icon = icon_holder.get("icon")
        if icon is not None:
            try:
                icon.notify(body, title)
                return
            except Exception:
                pass
        send_system_notification(title, body)

    def on_update(engine):
        icon = icon_holder.get("icon")
        if icon is None:
            return
        try:
            icon.icon = draw_tray_icon(engine.reading, engine.settings)
            icon.title = tray_tooltip(engine.reading, engine.settings, engine.error)
            icon.update_menu()
        except Exception:
            pass

    engine = TrayEngine(on_update, notify)

    def silence_label(item):
        return "🔇 Avisos silenciados" if engine.settings.silence else "Silenciar avisos"

    menu = pystray.Menu(
        pystray.MenuItem(lambda item: tray_tooltip(
            engine.reading, engine.settings, engine.error).split("\n")[0],
            None, enabled=False),
        pystray.MenuItem("Abrir ventanita (gráfico)", lambda: engine.open_panel(),
                         default=True),
        pystray.MenuItem("Actualizar ahora", lambda: engine.refresh()),
        pystray.MenuItem(silence_label, lambda: engine.toggle_silence(),
                         checked=lambda item: engine.settings.silence),
        pystray.MenuItem("Ajustes…", lambda: engine.open_panel(settings=True)),
        pystray.Menu.SEPARATOR,
        pystray.MenuItem("Salir", lambda: (engine.stop(), icon_holder["icon"].stop())),
    )
    icon = pystray.Icon("mi-diabetes", draw_tray_icon(None, engine.settings),
                        "Mi Diabetes: cargando…", menu)
    icon_holder["icon"] = icon
    engine.start()
    if not engine.logged_in:
        engine.open_panel()   # primera vez: login en la ventanita
    icon.run()                # clic en el icono = ventanita; derecho = menú
    return 0



def run_widget_mac():
    """Widget de escritorio tipo reloj (Mac): ventanita flotante sin bordes
    con la glucosa grande, arrastrable, posición y tamaño guardados.
    Proceso aparte: lee estado.json que escribe la barra de menús.
    No es un widget WidgetKit oficial (eso exigiría Xcode y firma)."""
    import tkinter as tk

    settings = load_settings()
    root = tk.Tk()
    root.title("Mi Diabetes — widget")
    root.overrideredirect(True)
    try:
        root.attributes("-alpha", 0.94)
    except Exception:
        pass

    state = {"size": settings.widget_size if settings.widget_size in WIDGET_SIZES
             else "mediano", "on_top": settings.widget_on_top,
             "drag": None, "moved": False, "last_latido": time.time()}

    frame = tk.Frame(root, bg=CARD_BG, highlightthickness=2,
                     highlightbackground=COLOR_NEUTRAL)
    frame.pack(fill="both", expand=True)
    value_lbl = tk.Label(frame, text="—", bg=CARD_BG, fg=TEXT)
    value_lbl.pack(expand=True, pady=(8, 0))
    detail_lbl = tk.Label(frame, text="Abriendo…", bg=CARD_BG, fg=MUTED)
    detail_lbl.pack(pady=(0, 10))

    def apply_size():
        w, h, fval, fdet = WIDGET_SIZES[state["size"]]
        value_lbl.config(font=("Helvetica", fval, "bold"))
        detail_lbl.config(font=("Helvetica", fdet))
        x = root.winfo_x() if root.winfo_ismapped() else settings.widget_x
        y = root.winfo_y() if root.winfo_ismapped() else settings.widget_y
        if x < 0 or y < 0:   # primera vez: arriba a la derecha, como el reloj
            x = max(0, root.winfo_screenwidth() - w - 24)
            y = 48
        x = min(max(0, x), max(0, root.winfo_screenwidth() - 80))
        y = min(max(0, y), max(0, root.winfo_screenheight() - 60))
        root.geometry(f"{w}x{h}+{x}+{y}")

    def apply_top():
        try:
            root.attributes("-topmost", bool(state["on_top"]))
        except Exception:
            pass
        if not state["on_top"]:
            root.lower()   # pegado al escritorio, tras las ventanas

    def persist(**changes):
        s = load_settings()          # no pisar ajustes de otro proceso
        for k, v in changes.items():
            setattr(s, k, v)
        try:
            save_settings(s)
        except Exception:
            pass

    def refresh():
        data = read_estado()
        if data and data.get("latido"):
            state["last_latido"] = data["latido"]
        elif time.time() - state["last_latido"] > 45:
            root.destroy()           # la barra de menús murió: no dejar
            return                   # un valor viejo en el escritorio
        s = load_settings()
        reading = estado_to_reading(data)
        color, label = color_for(reading.value if reading else None, s)
        frame.config(highlightbackground=color)
        if reading is None:
            value_lbl.config(text="—", fg=COLOR_NEUTRAL)
            detail_lbl.config(text=(data or {}).get("error") or "Sin lectura todavía")
        else:
            value_lbl.config(
                text=f"● {reading.value} {arrow_for(reading.trend)}",
                fg=color if color == COLOR_RED else TEXT)
            when = datetime.fromtimestamp(reading.timestamp)
            detail_lbl.config(
                text=f"mg/dL · {label} · {format_delta(reading.delta15)}"
                     f" · {when:%H:%M} ({format_age(reading.timestamp)})"
                     f" · v{VERSION}")
        root.after(2000, refresh)

    # --- arrastrar / clic (gráfico) / clic derecho (menú)
    def on_press(e):
        state["drag"] = (e.x_root - root.winfo_x(), e.y_root - root.winfo_y())
        state["moved"] = False

    def on_motion(e):
        if state["drag"] is None:
            return
        dx, dy = state["drag"]
        nx, ny = e.x_root - dx, e.y_root - dy
        if abs(nx - root.winfo_x()) + abs(ny - root.winfo_y()) > 4:
            state["moved"] = True
        root.geometry(f"+{nx}+{ny}")

    def on_release(_e):
        if state["moved"]:
            persist(widget_x=root.winfo_x(), widget_y=root.winfo_y())
        elif state["drag"] is not None:
            try:
                spawn_self("--ventana")     # clic: gráfico de 3 horas
            except Exception:
                pass
        state["drag"] = None

    def set_size(name):
        state["size"] = name
        persist(widget_size=name)
        apply_size()

    def toggle_top():
        state["on_top"] = not state["on_top"]
        persist(widget_on_top=state["on_top"])
        apply_top()

    def hide_widget():
        persist(widget_visible=False)
        root.destroy()

    def show_menu(e):
        menu = tk.Menu(root, tearoff=0)
        menu.add_command(label="Abrir gráfico",
                         command=lambda: spawn_self("--ventana"))
        menu.add_command(label="Actualizar ahora",
                         command=lambda: write_peticion("actualizar"))
        size_menu = tk.Menu(menu, tearoff=0)
        for name, label in (("pequeno", "Pequeño"), ("mediano", "Mediano"),
                            ("grande", "Grande")):
            size_menu.add_command(
                label=("✓ " if state["size"] == name else "   ") + label,
                command=lambda n=name: set_size(n))
        menu.add_cascade(label="Tamaño", menu=size_menu)
        menu.add_command(
            label=("✓ " if state["on_top"] else "   ") + "Siempre encima",
            command=toggle_top)
        menu.add_separator()
        menu.add_command(label="Ocultar widget", command=hide_widget)
        menu.add_command(label="Salir de Mi Diabetes",
                         command=lambda: write_peticion("salir"))
        try:
            menu.tk_popup(e.x_root, e.y_root)
        finally:
            menu.grab_release()

    for widget in (root, frame, value_lbl, detail_lbl):
        widget.bind("<ButtonPress-1>", on_press)
        widget.bind("<B1-Motion>", on_motion)
        widget.bind("<ButtonRelease-1>", on_release)
        widget.bind("<Button-2>", show_menu)   # clic derecho / Control+clic
        widget.bind("<Button-3>", show_menu)
        widget.bind("<Control-Button-1>", show_menu)

    apply_size()
    apply_top()
    root.after(200, refresh)
    root.mainloop()
    return 0


def run_menubar_mac():
    """Barra de menús de Mac (arriba, junto al reloj) con rumps.
    v6: si no hay sesión, login con diálogos nativos antes de arrancar;
    cancelar no impide abrir la barra (se puede entrar desde el menú)."""
    import rumps
    initial = None
    login_error = ""
    try:
        initial = mac_session_or_login()
    except NativeLoginCancelled:
        pass
    except NativeLoginUnavailable as e:
        login_error = (f"{e} Usa «Iniciar sesión» en este menú para "
                       "reintentarlo.")

    class MenuBarApp(rumps.App):
        def __init__(self):
            super().__init__("Mi Diabetes", title="—", quit_button=None)
            self.detail = rumps.MenuItem("Sin lectura todavía")
            self.silence_item = rumps.MenuItem(
                "Silenciar avisos", callback=self._silence)
            self.widget_item = rumps.MenuItem(
                "Widget de escritorio", callback=self._toggle_widget)
            self.menu = [
                rumps.MenuItem(f"Mi Diabetes v{VERSION}"),
                self.detail,
                rumps.MenuItem("Iniciar sesión…", callback=self._login),
                rumps.MenuItem("Abrir ventanita (gráfico)", callback=self._panel),
                rumps.MenuItem("Actualizar ahora", callback=self._refresh),
                self.widget_item,
                self.silence_item,
                rumps.MenuItem("Ajustes…", callback=self._settings),
                None,
                rumps.MenuItem("Salir", callback=self._quit),
            ]
            self.engine = TrayEngine(self._on_update, self._notify,
                                     initial=initial)
            if login_error:
                self.engine.error = login_error
                self.detail.title = login_error
            self._logging_in = False
            self.engine.start()
            self._widget = None
            self._peticion_ts = 0
            if load_settings().widget_visible:
                self._spawn_widget()
            rumps.Timer(self._tick, 3).start()

        def _spawn_widget(self):
            if self._widget is not None and self._widget.poll() is None:
                return
            try:
                self._widget = spawn_self("--widget")
            except Exception:
                self._widget = None

        def _tick(self, _timer):
            # Peticiones del widget (actualizar/salir) y reabrirlo si se cerró
            try:
                pet = json.loads(peticion_path().read_text(encoding="utf-8"))
            except Exception:
                pet = None
            if pet and pet.get("ts", 0) > self._peticion_ts:
                self._peticion_ts = pet["ts"]
                if pet.get("accion") == "actualizar":
                    self.engine.refresh()
                elif pet.get("accion") == "salir":
                    self._quit(None)
                    return
            if load_settings().widget_visible:
                self._spawn_widget()

        def _toggle_widget(self, _sender):
            s = load_settings()
            s.widget_visible = not s.widget_visible
            try:
                save_settings(s)
            except Exception:
                pass
            if s.widget_visible:
                self._spawn_widget()
            elif self._widget is not None and self._widget.poll() is None:
                self._widget.terminate()
            self._on_update(self.engine)

        def _notify(self, title, body):
            try:
                rumps.notification(title, "", body)
            except Exception:
                send_system_notification(title, body)

        def _on_update(self, engine):
            # rumps no colorea el título: círculo de color + valor + flecha
            color, _ = color_for(engine.reading.value if engine.reading else None,
                                 engine.settings)
            dot = {COLOR_GREEN: "🟢", COLOR_YELLOW: "🟡",
                   COLOR_RED: "🔴"}.get(color, "⚪")
            title = f"{dot} {tray_text(engine.reading, engine.settings)}"
            if (engine.reading is not None
                    and time.time() - engine.reading.timestamp > 10 * 60):
                title += " · " + format_age(engine.reading.timestamp)
            self.title = title
            self.detail.title = tray_tooltip(
                engine.reading, engine.settings, engine.error).replace("\n", " · ")
            self.silence_item.title = ("🔇 Avisos silenciados"
                                       if engine.settings.silence
                                       else "Silenciar avisos")
            self.widget_item.title = (
                "✓ Widget de escritorio" if load_settings().widget_visible
                else "Widget de escritorio")

        def _login(self, _sender):
            # Diálogos nativos (osascript): correo, contraseña oculta y
            # confirmar guardar. Bloquea el menú mientras dura, pero el
            # motor sigue actualizando en su hilo.
            if self._logging_in:
                return
            self._logging_in = True
            try:
                existing = (self.engine.client.session.get("email")
                            or (self.engine.store.load() or {}).get("email")
                            or "")
                message = ("Ya hay una sesión iniciada. Entra otra vez "
                           "solo si quieres cambiar de cuenta."
                           if self.engine.logged_in else
                           "Inicia sesión con tu cuenta seguidora de "
                           "LibreLinkUp.")
                initial = mac_login_flow(store=self.engine.store,
                                         existing_email=existing,
                                         message=message)
            except NativeLoginCancelled:
                return
            except NativeLoginUnavailable as e:
                self.detail.title = (f"{e} Pulsa «Iniciar sesión» para "
                                     "reintentarlo; si sigue, manda una "
                                     "foto de este menú.")
                return
            finally:
                self._logging_in = False
            self.engine.adopt_login(initial)

        def _panel(self, _sender):
            if not self.engine.logged_in:
                self._login(_sender)
                if not self.engine.logged_in:
                    return
            self.engine.open_panel()

        def _settings(self, _sender):
            if not self.engine.logged_in:
                self._login(_sender)
                if not self.engine.logged_in:
                    return
            self.engine.open_panel(settings=True)

        def _refresh(self, _sender):
            self.engine.refresh()

        def _silence(self, _sender):
            self.engine.toggle_silence()

        def _quit(self, _sender):
            self.engine.stop()
            if self._widget is not None and self._widget.poll() is None:
                self._widget.terminate()
            rumps.quit_application()

    MenuBarApp().run()
    return 0


def run_tray():
    """Modo principal: bandeja Windows / barra de menús Mac.
    Si faltan las librerías, cae a la ventanita de siempre avisando."""
    if sys.platform.startswith("win"):
        try:
            return run_overlay_windows()
        except Exception as e:
            print(f"El texto sobre la barra de tareas falló ({e}); "
                  "se usa el icono de bandeja.", file=sys.stderr)
            try:
                return run_tray_windows()
            except ImportError:
                pass
        return run_gui(panel_only=False)
    try:
        if sys.platform == "darwin":
            return run_menubar_mac()
    except ImportError as e:
        print(f"Falta una librería para la bandeja/barra de menús ({e.name}).\n"
              "Abre el lanzador («Abrir en Windows.bat» o «Abrir en Mac.command»): "
              "prepara todo solo la primera vez.\n"
              "De momento se abre la ventanita.", file=sys.stderr)
    return run_gui(panel_only=False)


# ------------------------------------------------------------- autoprueba
def autoprueba() -> int:
    """Prueba parseo, delta, colores y avisos con datos simulados.
    Sin red y sin credenciales reales."""
    now = time.time()
    fmt = "%m/%d/%Y %I:%M:%S %p"

    def stamp(epoch):
        return datetime.fromtimestamp(epoch).strftime(fmt)

    payload = {"data": {
        "connection": {
            "firstName": "Persona", "lastName": "Ejemplo",
            "glucoseMeasurement": {
                "Value": 142, "TrendArrow": 4, "Timestamp": stamp(now - 120)},
        },
        "graphData": [
            {"Timestamp": stamp(now - 120 - 30 * 60), "Value": 100},
            {"Timestamp": stamp(now - 120 - 15 * 60), "Value": 110},
            {"Timestamp": stamp(now - 120 - 5 * 60), "Value": 130},
            {"Timestamp": stamp(now - 120), "Value": 142},
        ],
    }}
    r = parse_graph_response(payload)
    assert r.value == 142 and r.trend == 4 and arrow_for(r.trend) == "↗", r
    assert r.delta15 == 32, r.delta15           # 142 - 110 (hace 15 min)
    assert r.patient_name == "Persona Ejemplo"
    assert compute_delta15([], 142, now) is None
    assert parse_timestamp("12/16/2026 1:05:00 PM") is not None
    assert parse_timestamp("2026-12-16T13:05:00") is not None
    assert parse_timestamp("basura") is None

    s = Settings()
    assert color_for(120, s)[0] == COLOR_GREEN
    assert color_for(70, s)[0] == COLOR_GREEN and color_for(180, s)[0] == COLOR_GREEN
    assert color_for(69, s)[0] == COLOR_YELLOW and color_for(181, s)[0] == COLOR_YELLOW
    assert color_for(54, s)[0] == COLOR_YELLOW and color_for(250, s)[0] == COLOR_YELLOW
    assert color_for(53, s)[0] == COLOR_RED and color_for(251, s)[0] == COLOR_RED
    assert [arrow_for(i) for i in (1, 2, 3, 4, 5)] == ["⬇", "↘", "→", "↗", "⬆"]

    keys = [a.key for a in evaluate_alerts(r, s, now=now)]
    assert keys == ["rapida-sube"], keys        # +32 en 15 min, en rango
    low = Reading(48, 1, now - 60, [], -35)
    keys = [a.key for a in evaluate_alerts(low, s, now=now)]
    assert keys == ["muy-baja", "rapida-baja"], keys
    stale = Reading(120, 3, now - 20 * 60, [], 0)
    assert [a.key for a in evaluate_alerts(stale, s, now=now)] == ["sin-senal"]
    assert [a.key for a in evaluate_alerts(None, s, now=now, failures=3)] == ["sin-conexion"]
    assert evaluate_alerts(None, s, now=now, failures=2) == []

    last = {"alta": now}
    assert not should_notify("alta", now + 60, last)          # anti-spam 15 min
    assert should_notify("alta", now + ANTI_SPAM_SECONDS, last)
    assert Settings.from_dict({"low": 65, "silence": True}).low == 65
    assert Settings.from_dict({"low": 999}).low == 70         # corrupto -> serie

    # texto sobre la barra de tareas (v3) / bandeja / barra de menús
    assert overlay_parts(r, s) == (COLOR_GREEN, "142 ↗")
    assert overlay_parts(Reading(62, 2, now, [], None), s) == (COLOR_YELLOW, "62 ↘")
    assert overlay_parts(Reading(268, 5, now, [], None), s) == (COLOR_RED, "268 ⬆")
    assert overlay_parts(None, s) == (COLOR_NEUTRAL, "—")
    # no tapa el reloj: máximo = pantalla - reserva - ancho
    assert clamp_overlay_x(99999, 110, 1920) == 1920 - CLOCK_RESERVE - 110
    assert clamp_overlay_x(-50, 110, 1920) == 0
    assert clamp_overlay_x(800, 110, 1920) == 800
    assert 0 <= default_overlay_x(110, 1920) <= 1920 - CLOCK_RESERVE - 110
    assert Settings.from_dict({"overlay_x": 640, "overlay_locked": True,
                               "tray_icon": False}).overlay_x == 640
    assert tray_text(r, s) == "142 ↗"
    assert tray_text(None, s) == "—"
    tip = tray_tooltip(r, s)
    assert "142 mg/dL" in tip and "Δ15 +32" in tip and "lectura" in tip, tip
    try:
        img = draw_tray_icon(r, s)
        assert img.size == (64, 64)
        assert draw_tray_icon(Reading(48, 1, now, [], None), s).size == (64, 64)
        icon_msg = "icono dinámico 64x64"
    except ImportError:
        icon_msg = "icono no probado (falta Pillow aquí)"
    # widget de escritorio (v4): ajustes y estado compartido
    ws = Settings.from_dict({"widget_visible": False, "widget_x": 120,
                             "widget_y": 80, "widget_size": "grande",
                             "widget_on_top": True})
    assert not ws.widget_visible and ws.widget_x == 120 and ws.widget_size == "grande"
    assert Settings.from_dict({"widget_size": "enorme"}).widget_size == "mediano"
    assert set(WIDGET_SIZES) == {"pequeno", "mediano", "grande"}
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        ep = Path(td) / "estado.json"
        write_estado(r, s, path=ep)
        data = read_estado(ep)
        assert data["latido"] > 0 and estado_to_reading(data).value == 142
        write_estado(None, s, error="sin sesión", path=ep)
        assert estado_to_reading(read_estado(ep)) is None
    # login v5: contraste forzado y tamaño suficiente (fallo real en Mac)
    def lum(hexcolor):
        r, g, b = (int(hexcolor[i:i+2], 16) / 255 for i in (1, 3, 5))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    assert lum(LOGIN_BG) - lum(LOGIN_FG) > 0.7
    assert lum(LOGIN_ENTRY_BG) - lum(LOGIN_ENTRY_FG) > 0.9
    assert LOGIN_ENTRY_STYLE["bg"] == "#ffffff"
    assert LOGIN_ENTRY_STYLE["fg"] == "#000000"
    assert LOGIN_ENTRY_STYLE["insertbackground"] == "#000000"
    assert LOGIN_ENTRY_STYLE["relief"] == "solid" and LOGIN_ENTRY_STYLE["bd"] >= 1
    assert LOGIN_WIDTH >= 420 and LOGIN_HEIGHT >= 660
    # login nativo Mac v6: diálogos osascript simulados, sin credenciales
    # reales y sin que la contraseña viaje en el script ni en argv.
    seen = []
    class FakeResult:
        def __init__(self, stdout="", returncode=0, stderr=""):
            self.stdout, self.returncode, self.stderr = stdout, returncode, stderr
    def fake_runner(cmd, env=None, capture_output=None, text=None, timeout=None):
        seen.append((cmd, dict(env or {})))
        assert cmd[0] == "osascript" and "secreto" not in cmd[2]
        return FakeResult("Entrar\nsecreto\n")
    button, text = _osascript_dialog(
        "Contraseña", buttons=("Cancelar", "Entrar"),
        default_button="Entrar", default_answer="", hidden=True,
        runner=fake_runner)
    assert (button, text) == ("Entrar", "secreto")
    assert "with hidden answer" in seen[-1][0][2]
    assert "default answer" in seen[-1][0][2]
    assert seen[-1][1]["MD_TITLE"] == f"Mi Diabetes v{VERSION}"
    def cancel_runner(*a, **k):
        return FakeResult("", 1, "execution error: User canceled. (-128)")
    try:
        _osascript_dialog("Correo", buttons=("Cancelar", "Continuar"),
                          default_button="Continuar", default_answer="",
                          runner=cancel_runner)
        raise AssertionError("cancelar debe lanzar NativeLoginCancelled")
    except NativeLoginCancelled:
        pass
    def broken_runner(*a, **k):
        return FakeResult("", 1, "execution error: algo raro (-2700)")
    try:
        _osascript_dialog("Correo", buttons=("Cancelar", "Continuar"),
                          default_button="Continuar", default_answer="",
                          runner=broken_runner)
        raise AssertionError("fallo debe lanzar NativeLoginUnavailable")
    except NativeLoginUnavailable:
        pass
    answers = iter([("Continuar", "no-es-correo"),
                    ("Continuar", "usuario@example.com"),
                    ("Entrar", ""), ("Entrar", "secreto"),
                    ("No guardar", "")])
    hidden_flags, prompts = [], []
    def fake_dialog(prompt, buttons, default_button, cancel_button="Cancelar",
                    default_answer=None, hidden=False):
        hidden_flags.append(hidden)
        prompts.append(prompt)
        return next(answers)
    email, password, remember = mac_native_credentials(dialog_fn=fake_dialog)
    assert (email, password, remember) == ("usuario@example.com", "secreto", False)
    assert hidden_flags == [False, False, True, True, False], hidden_flags
    assert all(f"v{VERSION}" in prompt for prompt in prompts)
    class FakeStore:
        def __init__(self):
            self.saved, self.cleared = None, False
        def save(self, session):
            self.saved = dict(session)
        def clear(self):
            self.cleared = True
        def load(self):
            return self.saved
    class FakeClient:
        def __init__(self, on_session_changed=None):
            self.session, self.on_session_changed = {}, on_session_changed
        def login(self, email, password):
            assert password == "secreto"
            self.session = {"email": email, "password": password,
                            "token": "t"}
            if self.on_session_changed:
                self.on_session_changed(dict(self.session))
        def fetch(self):
            return r
    answers = iter([("Continuar", "usuario@example.com"),
                    ("Entrar", "secreto"), ("No guardar", "")])
    store = FakeStore()
    client, reading, remember = mac_login_flow(
        store=store, dialog_fn=lambda *a, **k: next(answers),
        client_factory=FakeClient)
    assert reading is r and remember is False
    assert store.cleared and store.saved is None   # no guardar: nada al Llavero
    answers = iter([("Continuar", "usuario@example.com"),
                    ("Entrar", "secreto"), ("Guardar", "")])
    store = FakeStore()
    client, reading, remember = mac_login_flow(
        store=store, dialog_fn=lambda *a, **k: next(answers),
        client_factory=FakeClient)
    assert remember is True and store.saved["email"] == "usuario@example.com"
    print(f"Autoprueba OK ({icon_msg}): login nativo Mac v6 (correo/contraseña oculta/guardar, cancelar y fallo), "
          "parseo LibreLinkUp, delta 15 min (+32), colores "
          "70–180/54/250, flechas, texto de barra «● 142 ↗» sin tapar el reloj, "
          "widget escritorio (tamaños/posición/estado), "
          "avisos rápido/baja/sin señal/sin conexión "
          "y anti-spam de 15 min. Sin red ni credenciales.")
    return 0


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Mi Diabetes — widget de ordenador")
    parser.add_argument("--autoprueba", action="store_true",
                        help="prueba la lógica con datos simulados y sale")
    parser.add_argument("--version", action="store_true", help="muestra la versión")
    parser.add_argument("--ventana", action="store_true",
                        help="solo la ventanita con gráfico/ajustes/login")
    parser.add_argument("--crear-icono", metavar="RUTA",
                        help="crea el .ico para compilar el .exe y sale")
    parser.add_argument("--widget", action="store_true",
                        help="solo el widget de escritorio tipo reloj (Mac)")
    parser.add_argument("--ajustes", action="store_true",
                        help="con --ventana, abre directamente los ajustes")
    args = parser.parse_args(argv)
    if args.version:
        print(f"{APP_NAME} ordenador v{VERSION} (Python {platform.python_version()})")
        return 0
    if args.autoprueba:
        return autoprueba()
    if args.crear_icono:
        img = draw_tray_icon(Reading(131, 3, time.time(), [], None),
                             Settings(), size=256)
        img.save(args.crear_icono, format="ICO",
                 sizes=[(16, 16), (24, 24), (32, 32), (48, 48),
                        (64, 64), (128, 128), (256, 256)])
        print(f"Icono creado: {args.crear_icono}")
        return 0
    if args.widget:
        return run_widget_mac()
    if args.ventana:
        initial = None
        if sys.platform == "darwin":
            try:
                initial = mac_session_or_login()
            except NativeLoginCancelled:
                return 0
            except NativeLoginUnavailable as e:
                initial = run_mac_login_fallback(str(e))
                if initial is False:
                    return 0
        return run_gui(panel_only=True, open_settings=args.ajustes,
                       initial=initial)
    return run_tray()


if __name__ == "__main__":
    raise SystemExit(main())
