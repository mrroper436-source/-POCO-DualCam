# POCO DualCam Lab — исходный проект

Это исходный проект Android-приложения, а не готовый APK.

## Что умеет версия 0.1
- Запрашивает разрешение на камеру.
- Читает список камер через Android Camera2 API.
- Проверяет getConcurrentCameraIds() (Android 11+).
- Ищет совместимую пару «задняя + фронтальная».
- Если Android объявляет такую пару — пробует открыть обе камеры одновременно.
- Показывает заднюю камеру на основном экране и фронтальную в маленьком окне справа сверху.

## Чего пока нет
- Записи видео в MP4.
- Гарантии, что HyperOS разрешит одновременный запуск.
- Обхода системных ограничений камер.

## Сборка
Требования: Android SDK Platform 35, JDK 17, Android Gradle Plugin 8.9.2 и Gradle 8.11.1.
Команда: gradle assembleDebug
APK: app/build/outputs/apk/debug/app-debug.apk
Package ID: com.openai.pocodualcam
Минимальная версия: Android 11 (API 30). Целевая: Android 15 (API 35).
