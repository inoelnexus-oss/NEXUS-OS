# Bloque 4: Integración Android Kotlin (`io.appwrite:sdk-for-android:8.1.0`) y Lectura de `esVIP`

Este bloque conecta Nexus OS con tu proyecto de Appwrite usando el SDK oficial de Appwrite (**8.1.0**, compatible con `compileSdk 34` y AGP `8.8.2`; la versión `29.0.0` exige AGP `9.1+` y `compileSdk 37`) exclusivamente para **autenticar al usuario y leer `esVIP`**.

## Cambios realizados en la app Android
- `app/build.gradle.kts`: agregada la dependencia oficial `io.appwrite:sdk-for-android:8.1.0`.
- `app/proguard-rules.pro`: agregadas reglas `-keep` para `io.appwrite.**` y `@Keep` en los modelos de datos para que R8 no rompa serialización en APK Release.
- `android-2.21.0/src/me/champdev/weblock/AppwriteVipModels.kt`: modelos de datos y estado de cuenta VIP (`VipStatusState`).
- `android-2.21.0/src/me/champdev/weblock/AppwriteVipManager.kt`:
  - Lee únicamente el campo `esVIP` de `vip_db.users` mediante `Databases.getDocument(...)`.
  - Si el documento aún no existe (`404`), asume `esVIP = false` de forma segura.
  - **Nunca** modifica `esVIP` desde Android.
  - Permite guardar tu `Project ID` y `Endpoint` de Appwrite directo desde la app o en las constantes `DEFAULT_ENDPOINT` / `DEFAULT_PROJECT_ID`.
