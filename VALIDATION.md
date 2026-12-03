# Verificación — 3 de diciembre de 2026

- Base upstream exacta `43728af2e639fecb8a7af1cd68c29820a40de973`.
- Los ocho archivos Android de `WHEEL_SOURCE_MANIFEST.json` coinciden por SHA-256 con los del entorno WSL2 usado para generar el APK final. No se incorporaron las modificaciones locales de `gui/` ni `windows-wheel/`.
- Ubuntu WSL2, JDK 17, SDK 35, NDK Linux 28.2.13676358 y CMake 3.22.1. OpenSSL conserva el archivo original de upstream.
- `testDebugUnitTest assembleDebug`: **BUILD SUCCESSFUL**. Fue necesario descargar JUnit 4.13.2, que no estaba en la caché inicial.
- **16 pruebas unitarias**, 0 fallos y 0 errores: ControllerState (4), MacAddressJson (3), MacAddress (9). Son pruebas de las clases indicadas; no cubren visualmente el editor ni miden la latencia del volante.
- Firma APK v2 verificada con `apksigner`. El APK final entregado coincide por SHA-256 con el APK del entorno WSL verificado.

## Límites de validación

No se probó una sesión real con una consola ni se usaron credenciales o claves de emparejamiento durante esta publicación. **El efecto del último ajuste de movimientos sobre el retraso percibido sigue sin confirmarse en el teléfono.** El editor, los modos de pantalla y los ajustes de conducción requieren validación manual en dispositivos y juegos reales. No se presenta esta entrega como una versión de producción ni como una auditoría completa de Chiaki.
