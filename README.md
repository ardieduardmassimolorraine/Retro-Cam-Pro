# RetroCam 11.0 — Android nativo (Kotlin)

Cámara emuladora de aparatos antiguos, ahora 100 % nativa: **sin HTML, sin WebView, sin generador de APK**.
Los permisos los pide Android directamente y la cámara, el flash, el micrófono y el MP4 usan las APIs nativas.

## Cómo abrirlo y compilarlo
1. Instala **Android Studio** (Koala o más nuevo). Trae el JDK 17 que necesita.
2. `File ▸ Open` y elige esta carpeta (`RetroCamNative`). Espera a que termine el *Gradle Sync* (necesita internet la primera vez).
3. Conecta el teléfono con **Depuración USB** y pulsa ▶ **Run**, o genera un APK:
   `Build ▸ Build Bundle(s) / APK(s) ▸ Build APK(s)` → `app/build/outputs/apk/debug/app-debug.apk`.
4. Para un APK "release" ya firmado con la clave de depuración (instalable directo):
   `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.

Requisitos del teléfono: Android 8.0 (API 26) o superior. Probado en teoría con el Huawei P30 Lite (Android 9/10).

## Qué incluye
- Visor en vivo con las **36 cámaras** (Digicam, VHS, Hi8, Found Tape, Backrooms, Daguerre, Game Boy…), categorías y selector.
- Motor de imagen portado tal cual del HTML (`Pipeline.kt`): tono, saturación, grano, viñeteo, aberración, ojo de pez, compresión por bloques, bloom, polvo, glitch…
- Foto (JPG o PNG) con fecha de la época de cada cámara y marca de agua opcional.
- Video **MP4 real** (H.264 + AAC) con el audio degradado de cada aparato (`AudioFx.kt`). Sale vertical u horizontal según cómo sostengas el teléfono; la orientación se fija al empezar a grabar.
- Flash real en la cámara trasera (OFF / AUTO / ON) y linterna durante el video; flash de pantalla en la frontal.
- Ajustes: EV, brillo, contraste, saturación, temperatura, sombras, 12 ajustes rápidos + **ajustes propios** (valen para todas las cámaras), niveles SUAVE/MEDIO/FUERTE.
- Zoom con pellizco, temporizador 3/10 s, cuadrícula, giro de cámara.
- Sonidos reales (obturador mecánico / digital / cinta) solo al disparar y al iniciar/detener grabación.
- Galería propia (filtros por tipo y por cámara, visor, compartir, borrar) y editor de fotos con las 36 cámaras.
- Español / inglés.

## Pendiente (siguiente fase)
- **Editor de video** (pasar un video existente por una cámara): no está en esta primera versión nativa.

## Mapa del código (`app/src/main/java/com/retrocam/app`)
| Archivo | Qué hace |
|---|---|
| `Cams.kt` | Las 36 cámaras y sus perfiles de audio (generado del HTML) |
| `Pipeline.kt` | Motor de imagen (puro Kotlin) |
| `AudioFx.kt` | Degradación de audio (puro Kotlin) |
| `CameraEngine.kt` | CameraX: cuadros, foto, orientación, linterna |
| `VideoRecorder.kt` | MediaCodec + MediaMuxer → MP4 |
| `MainActivity.kt` | Pantalla de cámara |
| `AdjustPanel.kt` | Panel de ajustes y presets |
| `GalleryActivity.kt` / `EditorActivity.kt` | Galería y editor de fotos |
| `MediaSaver.kt` | Guardado en Pictures/RetroCam y Movies/RetroCam |

## Si algo falla al compilar
Copia el mensaje de error de la pestaña **Build** de Android Studio y envíamelo: es lo más rápido para corregirlo.
