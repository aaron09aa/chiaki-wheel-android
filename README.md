# Chiaki Wheel para Android

Modificación experimental de los controles táctiles de Chiaki por **Aaron Alvarado**, orientada a juegos de conducción mediante Remote Play. **[Descargar APK de prueba](https://github.com/aaron09aa/chiaki-wheel-android/releases).** Android 7+.

## Aportación de Wheel

- Volante táctil con retorno al centro, sensibilidad y zona muerta configurables.
- Editor de posición y tamaño de los controles, con diseños de volante alternativos.
- Opciones de pantalla y zona muerta del joystick derecho.
- Ajuste de entrega de movimientos táctiles en el último APK.

Durante una sesión, activa los controles en pantalla y utiliza el botón de edición para mover o redimensionar un control, ajustar el volante, el joystick derecho o las opciones de pantalla. El volante representa un eje de mando; no añade force feedback ni compatibilidad de hardware G27.

**El efecto del último ajuste sobre el retraso percibido no se ha confirmado en un teléfono.** Compilar y verificar la firma no demuestra una mejora de latencia. Consulta [VALIDATION.md](VALIDATION.md).

## Procedencia y alcance

Base: [`chiaki-ng/chiaki-ng@43728af`](https://github.com/chiaki-ng/chiaki-ng/commit/43728af2e639fecb8a7af1cd68c29820a40de973). Se conserva el historial, [documentación y créditos originales](README.upstream.md), [COPYING](COPYING), [LICENSES](LICENSES) y los submódulos fijados por upstream. Los nuevos archivos Android conservan el identificador de licencia `LicenseRef-AGPL-3.0-only-OpenSSL`.

Esta publicación aplica **ocho archivos de Android** sobre esa base. Los archivos de escritorio de upstream permanecen como referencia, pero **no incluye las modificaciones locales de Windows ni el puente Logitech G27**. [WHEEL_SOURCE_MANIFEST.json](WHEEL_SOURCE_MANIFEST.json) permite comprobar el alcance.

## Compilación verificada en Linux / WSL2

JDK 17, SDK Android 35, NDK Linux `28.2.13676358`, CMake `3.22.1`, y wrapper Gradle incluido. Se usa el archivo original de OpenSSL de upstream. Instala también las herramientas habituales de compilación de Linux; revisa las dependencias de [upstream](README.upstream.md).

```sh
git clone --recurse-submodules https://github.com/aaron09aa/chiaki-wheel-android.git
cd chiaki-wheel-android
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/android-sdk"
bash scripts/build-wheel-android.sh
```

El script compila el APK, ejecuta las pruebas unitarias y verifica la firma. Para una primera compilación necesita Internet para dependencias Gradle y nativas. No requiere rutas personales del equipo original. El APK está en `android/app/build/outputs/apk/debug/app-debug.apk`.

## Instalación y privacidad

El APK publicado conserva el identificador `com.metallic.chiaki` y la versión heredada **1.10.1 / 12**. Puede entrar en conflicto con otra instalación de Chiaki que tenga una firma diferente; respalda la configuración antes de cambiar de instalación. No es una versión oficial de Chiaki ni de Sony.

Empareja tu propia consola mediante el flujo de Chiaki. No publiques registros de sesión, PIN de registro, identificadores de cuenta ni claves de la consola. El repositorio no incluye configuraciones personales, cachés, claves de firma o datos de emparejamiento. Usa únicamente acceso autorizado a tu consola y red.
