@echo off
chcp 65001 >nul
rem Mi Diabetes v3 - glucosa como texto en la barra de tareas de Windows
rem Doble clic para abrir. La primera vez prepara su entorno solo
rem (carpeta .venv con pystray y Pillow); no tienes que tocar terminal.
cd /d "%~dp0"
setlocal

rem --- Buscar Python ---
set "PY="
where py >nul 2>nul && set "PY=py -3"
if not defined PY ( where python >nul 2>nul && set "PY=python" )
if not defined PY goto :sin_python

rem --- Entorno propio la primera vez ---
if not exist ".venv\Scripts\pythonw.exe" (
  echo Preparando Mi Diabetes por primera vez, un momento...
  %PY% -m venv .venv
  if errorlevel 1 goto :error
)
".venv\Scripts\python.exe" -c "import pystray, PIL, tkinter" >nul 2>nul
if errorlevel 1 (
  echo Instalando lo necesario para la barra de tareas...
  ".venv\Scripts\python.exe" -m pip install --upgrade pip >nul
  ".venv\Scripts\python.exe" -m pip install pystray Pillow
  if errorlevel 1 goto :error
)

rem --- Arrancar: texto sobre la barra de tareas, sin consola ---
start "" ".venv\Scripts\pythonw.exe" mi_diabetes.py
exit /b 0

:sin_python
echo.
echo No se ha encontrado Python en este ordenador.
echo.
echo 1. Entra en https://www.python.org/downloads/ y descarga Python para Windows.
echo 2. Al instalar, marca "Add python.exe to PATH" y deja marcado "tcl/tk and IDLE".
echo 3. Cuando termine, vuelve a hacer doble clic en este archivo.
echo.
pause
exit /b 1

:error
echo.
echo Algo fallo preparando el entorno. Revisa tu conexion a internet
echo y vuelve a hacer doble clic. Si sigue fallando, borra la carpeta
echo .venv que hay junto a este archivo y prueba otra vez.
echo.
pause
exit /b 1
