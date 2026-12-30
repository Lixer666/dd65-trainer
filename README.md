# DD-65 Trainer (Kotlin + Compose Multiplatform)

Кросплатформний **Play-Along** тренажер для **Yamaha DD-65 (Kit 01 — Stereo Kit 1)** під **Android** та **Linux Desktop JVM** із єдиним рушієм, єдиною версією (`APP_VERSION`) і автооновленням через GitHub Releases.

## Єдине джерело версії
Редагуй лише `APP_VERSION` та `APP_VERSION_CODE` у [`gradle.properties`](gradle.properties).
Gradle автоматично генерує `AppVersion.kt` для `commonMain` і передає ту саму версію в Android (`versionName`/`versionCode`) та Linux Desktop (`packageVersion` + JAR).

## Структура
- `composeApp/src/commonMain/` — спільний рушій Play-Along, 8 треків (`songs.json`), Canvas-схема Yamaha DD-65 Kit 01, вертикальний таймлайн, адаптивний UI, перевірка оновлень GitHub Releases.
- `composeApp/src/commonMain/composeResources/files/samples/` — **тільки** нейтральні fallback-семпли (`FluidR3_GM Power Kit`), придатні для відкритого репозиторію.
- `composeApp/src/androidMain/` — `SoundPool`, `SharedPreferences`, імпорт WAV/ZIP через `OpenDocument`, оновлення APK через `FileProvider`.
- `composeApp/src/desktopMain/` — низьколатентний PCM-мікшер (44100 Hz, 16-bit stereo `SourceDataLine`), налаштування у `~/.config/dd65-trainer/`, локальні семпли у `~/.local/share/dd65-trainer/samples/`, атомарне оновлення у `~/.local/share/dd65-trainer/app/` без `sudo`.

## Розкладка Yamaha DD-65 Kit 01
- `U1` — `CRASH` (`49`), `U2` — `HI-HAT` (`42` / `46`)
- `D1` — `SNARE` (`38`), `D2` — `TOM HI` (`50` / `48`), `D3` — `TOM MID` (`47` / `45`), `D4` — `FLOOR TOM` (`43` / `41`)
- `U3` — `SPLASH` (`55`), `U4` — `RIDE` (`51`)
- `P2` — `PEDAL HH` (`44`), `P1` — `KICK` (`36`)

## Як додати реальні семпли Yamaha DD-65 (поза git)
Пропрієтарні семпли Yamaha **не зберігаються в репозиторії** (`.gitignore`).

- **Linux Desktop:** скопіюй 10 WAV (`kick.wav`, `snare.wav`, `hihat.wav`, `hihat_pedal.wav`, `tom_hi.wav`, `tom_mid.wav`, `tom_floor.wav`, `crash.wav`, `ride.wav`, `splash.wav`) у `~/.local/share/dd65-trainer/samples/` або обери **«Налаштування → Імпортувати семпли (ZIP / папка WAV)»**.
- **Android:** відкрий **«Налаштування → Імпортувати семпли (ZIP / папка WAV)»** і вибери `Yamaha DD-65.zip` (або свій ZIP із 10 WAV-файлами). Додаток автоматично розпакує потрібні звуки у внутрішню пам'ять (`filesDir/samples/`) і перекриє вбудовані fallback-семпли.

## Баланс гучності
За замовчуванням `hihat_pedal` має множник **`0.42`** (42%), а `kick` і `snare` — **`1.00`** (100%). У **Налаштуваннях** є окремий повзунок для кожного з 10 педів.

## Локальна збірка та тести
```bash
# Юніт-тести спільного рушія та парсера релізів
./gradlew :composeApp:desktopTest

# Запуск Desktop-версії
./gradlew :composeApp:run

# Збірка Linux JAR
./gradlew :composeApp:desktopUberJar

# Збірка Android debug APK
./gradlew :composeApp:assembleDebug
```

## Підпис Android APK для стабільного автооновлення
GitHub Actions (`.github/workflows/release.yml`) підтримує секрети:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Якщо секрети **не задано**, реліз підписується стандартним `debug`-ключем runner'а. Щоб нові релізи завжди ставилися поверх старих без видалення додатку на телефоні, **обов'язково** згенеруй власний постійний keystore і додай його в GitHub Secrets:
```bash
keytool -genkey -v -keystore dd65-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias dd65
base64 -w 0 dd65-release.jks
```

## Перший пуш і реліз `v1.0.0`
```bash
cd /home/lixer/.gemini/antigravity/scratch/dd65-trainer-app
git add .
git commit -m "Initial KMP DD-65 Trainer v1.0.0"
gh repo create Lixer666/dd65-trainer --public --source=. --remote=origin --push
git tag v1.0.0
git push origin v1.0.0
```
