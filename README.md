# Chiaki Wheel Pro para Android

Cliente experimental de Remote Play para PS4 y PS5, basado en Chiaki-ng y personalizado por Aaron Alvarado para conducción con controles táctiles.

[Descargar Chiaki Wheel Pro v2.0](https://github.com/aaron09aa/chiaki-wheel-android/releases/latest)

## Funciones

- Volante táctil con retorno al centro, grados por lado, zona muerta y diseños gráficos seleccionables.
- Editor visual de posición, tamaño y apariencia de los controles.
- Pedales analógicos, joystick de cámara y respuesta háptica de botones.
- Opciones de baja latencia del decodificador, pausa de sensores y preferencia de refresco de pantalla.
- Telemetría de FPS del decodificador y tiempo de permanencia en él. Estos valores no miden el retraso completo entre un toque y su imagen en pantalla.
- Video de 360p, 540p, 720p o 1080p, a 30 o 60 FPS, con H.264 o H.265. Modos Ajustar, Llenar y Estirar.

Durante una sesión, abre Ajustes para editar los controles y las opciones de video. La resolución seleccionada se aplica a la próxima conexión. La preferencia de 120 Hz depende de la pantalla y no cambia el límite de FPS de la transmisión.

## Entrega v2.0

Esta entrega reemplaza como versión más reciente la compilación táctil inicial. El APK proporcionado por el autor se conserva sin modificaciones. Mantiene el identificador `com.metallic.chiaki`, versión interna `1.10.1`, código `12`, y requiere Android 7.0 o posterior. La etiqueta v2.0 identifica la entrega del fork.

Exporta tu configuración antes de actualizar. Para instalar encima de una copia existente, ambas deben tener una firma compatible. Consulta [VALIDATION.md](VALIDATION.md) para conocer las comprobaciones y sus límites.

## Compilación en Linux / WSL2

Se utilizan JDK 17, SDK Android 35, NDK Linux `28.2.13676358` y CMake del SDK `3.22.1`. Instala también las dependencias de compilación indicadas por [upstream](README.upstream.md).

```sh
git clone --recurse-submodules https://github.com/aaron09aa/chiaki-wheel-android.git
cd chiaki-wheel-android
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/android-sdk"
bash scripts/build-wheel-android.sh
```

El script ejecuta las pruebas unitarias, compila el APK y verifica su firma. El resultado está en `android/app/build/outputs/apk/debug/app-debug.apk`.

## Procedencia y licencia

Base upstream `chiaki-ng/chiaki-ng`, commit `43728af2e639fecb8a7af1cd68c29820a40de973`. Se conservan el historial, los submódulos, [créditos originales](README.upstream.md), [COPYING](COPYING) y [LICENSES](LICENSES). El código Android utiliza `LicenseRef-AGPL-3.0-only-OpenSSL`. El manifiesto [WHEEL_SOURCE_MANIFEST.json](WHEEL_SOURCE_MANIFEST.json) identifica los archivos Android modificados respecto de upstream.

Este proyecto no está certificado ni respaldado por Sony. Utiliza tu propia consola y conserva los datos de emparejamiento en privado.
