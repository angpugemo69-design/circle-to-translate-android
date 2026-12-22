# CircleToTranslate

Android overlay that translates on-screen Chinese into English with on-device ML Kit.

## Run
1. Open the folder in Android Studio and let it sync (Gradle 8.9).
2. Run on a phone with Android 8.0 or newer.
3. Tap Start and allow the overlay and screen capture permissions.

The translation model downloads on first use.

## Limits
- Translates the whole screen (no circle gesture yet).
- Translations appear above the original text and can cover nearby lines.
- Restart the translator after rotating the screen.
