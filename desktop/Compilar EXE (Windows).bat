@echo off
chcp 65001 >nul
rem Mi Diabetes v3 - compila MiDiabetes.exe en este Windows, de un clic.
rem Solo hace falta si no tienes el .exe ya hecho: doble clic y espera.
rem Necesita Python 3 (python.org, marca "Add python.exe to PATH") e internet
rem la primera vez. El .exe queda junto a este archivo y ya no necesita Python.
cd /d "%~dp0"
setlocal

set "PY="
where py >nul 2>nul && set "PY=py -3"
if not defined PY ( where python >nul 2>nul && set "PY=python" )
if not defined PY goto :sin_python

if not exist ".venv\Scripts\python.exe" (
  echo Preparando el entorno de compilacion, un momento...
  %PY% -m venv .venv
  if errorlevel 1 goto :error
)
".venv\Scripts\python.exe" -c "import PyInstaller, pystray, PIL, tkinter" >nul 2>nul
if errorlevel 1 (
  echo Instalando PyInstaller y lo necesario, un momento...
  ".venv\Scripts\python.exe" -m pip install --upgrade pip >nul
  ".venv\Scripts\python.exe" -m pip install pyinstaller pystray Pillow
  if errorlevel 1 goto :error
)

".venv\Scripts\python.exe" mi_diabetes.py --crear-icono icono.ico
if errorlevel 1 goto :error

echo Compilando MiDiabetes.exe, puede tardar un par de minutos...
".venv\Scripts\python.exe" -m PyInstaller --noconfirm --clean --onefile ^
  --windowed --name MiDiabetes --icon icono.ico ^
  --hidden-import pystray._win32 mi_diabetes.py
if errorlevel 1 goto :error

copy /y "dist\MiDiabetes.exe" "MiDiabetes.exe" >nul
echo.
echo Listo: MiDiabetes.exe esta junto a este archivo.
echo Doble clic en MiDiabetes.exe y tu glucosa saldra como texto
echo en la barra de tareas. Ya puedes borrar las carpetas build y dist.
echo.
pause
exit /b 0

:sin_python
echo.
echo No se ha encontrado Python en este ordenador.
echo 1. Entra en https://www.python.org/downloads/ y descarga Python.
echo 2. Al instalar, marca "Add python.exe to PATH" y "tcl/tk and IDLE".
echo 3. Vuelve a hacer doble clic en este archivo.
echo.
pause
exit /b 1

:error
echo.
echo Algo fallo compilando. Revisa tu conexion a internet y prueba otra vez.
echo Si sigue fallando, borra la carpeta .venv junto a este archivo.
echo.
pause
exit /b 1
