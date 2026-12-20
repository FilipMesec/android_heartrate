# puls

Android aplikacija za mjerenje pulsa preko stražnje kamere i bljeskalice (PPG s jagodice prsta).
Bez oglasa, bez interneta; jedina dozvola je kamera.

- Camera2, uključen torch, ~30 fps, YUV ImageReader; prosjek crvenog kanala u središtu slike
  uz stvarni timestamp senzora.
- Zaključavanje AE/AWB kad je prst stabilan, band-pass 0,7–3,5 Hz, detekcija otkucaja
  (slope sum function), BPM iz medijana intervala, ocjena kvalitete signala.
- Mjerenje zadanog trajanja (zadano 12 s) s konačnim rezultatom ili kontinuirano mjerenje.
- Postavke (trajanje mjerenja, prikaz grafa) spremaju se lokalno.

Kotlin, Jetpack Compose, minSdk 26.

## Build

```sh
./gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk
./gradlew testReleaseUnitTest      # testovi obrade signala (sintetički PPG)
adb install -r app/build/outputs/apk/release/app-release.apk
```

Build traži instaliran JDK 21 (Gradle ga sam pronalazi, vidi `gradle/gradle-daemon-jvm.properties`)
i Android SDK (`local.properties` sa `sdk.dir`, ili `ANDROID_HOME`).
Release build je potpisan debug ključem.
