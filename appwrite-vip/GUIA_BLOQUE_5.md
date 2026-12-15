# Bloque 5: Botón "Comprar VIP" y Flujo en el Navegador (Android Kotlin + Compose)

Este bloque agrega la pantalla VIP completa en Jetpack Compose Material 3 y los accesos directos dentro de Nexus OS.

## Cambios realizados
- `android-2.21.0/src/me/champdev/weblock/VipMembershipScreen.kt`:
  - Formulario de inicio de sesión / creación de cuenta Appwrite.
  - Formulario opcional para pegar tu `Endpoint` y `Project ID` de Appwrite directamente desde la app.
  - Lectura en vivo del campo booleano `esVIP` (solo lectura desde Android).
  - Botón **Comprar VIP (USDT BEP-20)** que ejecuta la Appwrite Function `create-vip-payment`, recibe el `redirectUrl` de PayerURL y lo abre en el navegador del teléfono (`Intent.ACTION_VIEW`).
  - Botón **"Ya pagué"** y recarga automática en `onResume()` al regresar del navegador.
- `android-2.21.0/src/me/champdev/weblock/NexusControlViewModel.kt`: manejo reactivo de sesión, lectura de `esVIP` y checkout.
- `android-2.21.0/src/me/champdev/weblock/NexusComposeActivity.kt`: pestaña **VIP** (`RouteVip`) en el Centro Material 3.
- `android-2.21.0/src/me/champdev/weblock/NexusDashboardScreen.kt`: tarjeta superior con estado VIP en vivo.
- `android-2.21.0/src/me/champdev/weblock/Home.java`: acceso directo **VIP** en la barra multifunción y en Ajustes.
