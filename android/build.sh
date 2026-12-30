set -e
# Build manual sin Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Requisitos: JDK 17 y Android SDK (plataforma android-34; build-tools 36
# recomendado: el d8 de 34 falla con las clases de Health Connect 1.1.0).
# Define ANDROID_SDK_ROOT (o ANDROID_HOME) y, si hace falta, JAVA_HOME.
# Las dependencias de Android Auto (Car App Library 1.4.0 y transitivas)
# y de Health Connect (connect-client 1.1.0 y transitivas)
# se esperan en libs/ como AAR/JAR (descargables de Google Maven);
# con Gradle se resuelven solas desde app/build.gradle.
SDK=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Android/Sdk}}
BT=$SDK/build-tools/36.0.0
[ -x $BT/d8 ] || BT=$SDK/build-tools/34.0.0
AJ=$SDK/platforms/android-34/android.jar
P=$(cd "$(dirname "$0")" && pwd)
B=$P/build-manual; rm -rf $B; mkdir -p $B/res $B/gen $B/classes $B/dex $B/aar

# --- Extraer AARs (classes.jar + res) ---
AARS="app-1.4.0 app-projected-1.4.0 activity-1.2.0 annotation-experimental-1.3.1 core-1.7.0 lifecycle-runtime-2.2.0 lifecycle-viewmodel-2.2.0 lifecycle-viewmodel-savedstate-2.3.0 lifecycle-livedata-2.0.0 lifecycle-livedata-core-2.3.0 media-1.6.0 savedstate-1.1.0 tracing-1.0.0 versionedparcelable-1.1.1 customview-1.0.0 fragment-1.3.0 loader-1.0.0 viewpager-1.0.0 core-runtime-2.1.0 connect-client-1.1.0"
RES_ZIPS=""
for a in $AARS; do
  mkdir -p $B/aar/$a
  (cd $B/aar/$a && unzip -q -o $P/libs/$a.aar)
  if [ -d $B/aar/$a/res ] && [ -n "$(find $B/aar/$a/res -type f | head -1)" ]; then
    $BT/aapt2 compile --dir $B/aar/$a/res -o $B/res-$a.zip
    RES_ZIPS="$RES_ZIPS $B/res-$a.zip"
  fi
done
JARS="$P/libs/annotation-1.2.0.jar $P/libs/collection-1.0.0.jar $P/libs/concurrent-futures-1.1.0.jar $P/libs/core-common-2.1.0.jar $P/libs/failureaccess-1.0.1.jar $P/libs/guava-31.1-android.jar $P/libs/kotlin-stdlib-2.0.21.jar $P/libs/connect-client-proto.jar $P/libs/connect-client-external-protobuf.jar $P/libs/kotlinx-coroutines-guava-1.7.3.jar $P/libs/kotlinx-coroutines-android-1.7.3.jar $P/libs/kotlinx-coroutines-core-jvm-1.7.3.jar $P/libs/lifecycle-common-2.2.0.jar $P/libs/lifecycle-common-java8-2.2.0.jar"
for a in $AARS; do JARS="$JARS $B/aar/$a/classes.jar"; done
CP=$(echo $JARS | tr ' ' ':')

# --- Recursos + manifiesto (R de la app y de cada librería) ---
$BT/aapt2 compile --dir $P/app/src/main/res -o $B/res.zip
$BT/aapt2 link -o $B/base.apk -I $AJ --manifest $P/app/src/main/AndroidManifest.xml \
  $B/res.zip $RES_ZIPS --java $B/gen \
  --extra-packages androidx.car.app:androidx.car.app.projected:androidx.activity:androidx.annotation.experimental:androidx.core:androidx.lifecycle:androidx.lifecycle.viewmodel:androidx.lifecycle.viewmodel.savedstate:androidx.lifecycle.livedata:androidx.lifecycle.livedata.core:androidx.media:androidx.savedstate:androidx.tracing:androidx.versionedparcelable:androidx.customview:androidx.fragment:androidx.loader:androidx.viewpager:androidx.arch.core:androidx.health.connect.client \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 19 --version-name 2.8

find $P/app/src/main/java $B/gen -name "*.java" > $B/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp $AJ:$CP -d $B/classes @$B/sources.txt
$BT/d8 --lib $AJ --min-api 26 --output $B/dex $(find $B/classes -name "*.class") $JARS
cd $B && cp base.apk unsigned.apk && zip -q unsigned.apk -j dex/*.dex
$BT/zipalign -f -p 4 unsigned.apk aligned.apk
if [ ! -f $P/debug.keystore ]; then
  keytool -genkeypair -keystore $P/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=MiDiabetes,C=ES"
fi
mkdir -p $P/dist
$BT/apksigner sign --ks $P/debug.keystore --ks-pass pass:android --key-pass pass:android --out $P/dist/mi-diabetes-v2.8.apk aligned.apk
$BT/apksigner verify --verbose $P/dist/mi-diabetes-v2.8.apk
$BT/aapt dump badging $P/dist/mi-diabetes-v2.8.apk | head -8
ls -lh $P/dist/mi-diabetes-v2.8.apk
