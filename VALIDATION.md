# Validación de Chiaki Wheel Pro v2.0

## Artefacto proporcionado

- Archivo del autor: `chiaki-wheel-pro-v2.0.apk`, conservado sin modificaciones.
- SHA-256: `d968a9b72ccd300872becf2c8c31e0ba2e612c0a70a07519eba4c16b6f16e5a4`.
- Paquete: `com.metallic.chiaki`. Versión interna: `1.10.1`, código `12`. Android mínimo: API 24.
- Firma verificada con apksigner. Certificado SHA-256: `2976885a7578a4a95fba3fd57a1cfbe5e59ea06cdb02105f65bb58e561d8f8a7`.
- El certificado coincide con el de la entrega táctil anterior. La etiqueta v2.0 identifica la entrega del fork y no una nueva versión interna de Android.

## Código publicado

Se conservaron los cambios Android del proyecto Pro proporcionado por el autor. El manifiesto WHEEL_SOURCE_MANIFEST.json identifica 25 archivos modificados o añadidos respecto a la base upstream 43728af. El historial y las licencias de upstream se conservan.

## Límites

La revisión no incluyó una sesión física de PS5 ni una medición de retraso de extremo a extremo. Las opciones de decodificación de baja latencia y refresco dependen del hardware y sus controladores. Las cifras de telemetría describen el decodificador, no la latencia total. Los avisos de compilación y las pruebas unitarias tampoco validan visualmente el editor o todos los gestos.

El APK adjunto a la release procede del autor. Una recompilación independiente confirma que el código puede generar un APK, pero no prueba por sí sola que dos archivos APK sean idénticos byte por byte.

## Comprobación independiente del código

El proyecto del autor se copió a una carpeta nueva de Ubuntu WSL2, conservando el entorno anterior. Se ejecutó `testDebugUnitTest assembleDebug` con JDK 17, NDK Linux 28.2.13676358 y CMake 3.22.1. Las 16 pruebas unitarias finalizaron con 0 fallos y 0 errores. Cubren ControllerState, MacAddress y su serialización JSON.

Resultado de la compilación independiente: **BUILD SUCCESSFUL in 2m 49s**, 55 tareas ejecutadas. El APK recompilado también pasó la verificación de firma. Se generaron bibliotecas para arm64-v8a, armeabi-v7a, x86 y x86_64.
