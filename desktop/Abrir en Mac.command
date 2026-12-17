#!/bin/bash
# Mi Diabetes v6 — barra de menús de Mac (arriba, junto al reloj)
# Doble clic para abrir. La primera vez prepara su entorno solo
# (carpeta .venv con rumps y Pillow); no tienes que tocar terminal.
cd "$(dirname "$0")" || exit 1

# Buscar un Python 3 que traiga tkinter (la ventanita con gráfico)
PY=""
for CAND in python3 /opt/homebrew/bin/python3 /usr/local/bin/python3 \
            python3.13 python3.12 python3.11; do
  if command -v "$CAND" >/dev/null 2>&1 && \
     "$CAND" -c "import tkinter" >/dev/null 2>&1; then
    PY="$CAND"; break
  fi
done

if [ -z "$PY" ]; then
  echo ""
  echo "No se ha encontrado un Python 3 con ventana (tkinter) en este Mac."
  echo ""
  echo "1. Entra en https://www.python.org/downloads/ y descarga Python para macOS."
  echo "   (El python3 que trae el sistema a veces no trae tkinter; el de"
  echo "   python.org sí.)"
  echo "2. Instálalo como cualquier programa."
  echo "3. Vuelve a hacer doble clic en «Abrir en Mac.command»."
  echo ""
  read -r -p "Pulsa Intro para cerrar esta ventana…"
  exit 1
fi

# Entorno propio la primera vez
if [ ! -x ".venv/bin/python" ]; then
  echo "Preparando Mi Diabetes por primera vez, un momento…"
  "$PY" -m venv .venv || { echo "No se pudo crear el entorno."; read -r -p "Pulsa Intro…"; exit 1; }
fi
if ! ".venv/bin/python" -c "import rumps, PIL, tkinter" >/dev/null 2>&1; then
  echo "Instalando lo necesario para la barra de menús…"
  ".venv/bin/python" -m pip install --upgrade pip >/dev/null
  if ! ".venv/bin/python" -m pip install rumps Pillow; then
    echo ""
    echo "Algo falló instalando. Revisa tu conexión y vuelve a hacer doble clic."
    echo "Si sigue fallando, borra la carpeta .venv junto a este archivo y prueba otra vez."
    read -r -p "Pulsa Intro para cerrar…"
    exit 1
  fi
fi

# Arrancar en la barra de menús y cerrar esta ventana de terminal
nohup ".venv/bin/python" mi_diabetes.py >/tmp/mi-diabetes.log 2>&1 &
echo "Mi Diabetes está arriba, en la barra de menús, junto al reloj."
sleep 1
