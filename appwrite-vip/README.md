# Guía Completa: Sistema VIP con USDT (BEP-20) para Nexus OS

Esta guía explica paso a paso —sin necesidad de saber programar— cómo activar el sistema completo de compra **VIP con USDT en red BEP-20 (Binance Smart Chain)** usando **Appwrite** + **PayerURL** dentro de **Nexus OS**.

---

## Arquitectura de los 6 Bloques

1. **Bloque 1 (`appwrite-vip/setup/` y `appwrite.config.json`)**:
   - Base de datos `vip_db`.
   - Colección `users` con atributo booleano `esVIP` (`default: false`). **La app Android SOLO puede leer su propio documento y NUNCA puede modificar `esVIP`.**
   - Colección `vip_orders` para registrar cada intento de pago y evitar duplicados.
2. **Bloque 2 (`appwrite-vip/functions/create-vip-payment/`)**:
   - Appwrite Function autenticada (`execute: ["users"]`) que calcula el precio en el servidor, registra la orden pendiente y llama a la API oficial de PayerURL (`https://api-v2.payerurl.com/api/payment`) firmando con HMAC-SHA256 para devolver `redirectUrl`.
   - *Nota técnica*: En `npm` público no existe un paquete llamado `@payerurl/crypto-checkout`, por eso implementamos directamente el protocolo oficial REST v2 de PayerURL con `crypto` + `fetch` nativos de Node.js 22 (sin errores `npm 404` al desplegar).
3. **Bloque 3 (`appwrite-vip/functions/verify-vip-webhook/`)**:
   - Appwrite Function pública (`execute: ["any"]`) que recibe las notificaciones POST de PayerURL (`notify_url`).
   - Verifica la firma HMAC-SHA256 (`Authorization: Bearer ...` o `body.authStr`), valida la orden de forma idempotente, marca `esVIP = true` en `vip_db.users` y **SIEMPRE responde HTTP 200** (`{"status": 2040}` si fue válido, `{"status": 2030}` si falló la firma, nunca HTTP 400).
4. **Bloque 4 (`AppwriteVipManager.kt` y `AppwriteVipModels.kt`)**:
   - Integración en Android con el SDK oficial `io.appwrite:sdk-for-android:8.1.0` *(compatible con `compileSdk 34` / AGP `8.8.2` de Nexus OS; `29.0.0` requiere AGP `9.1+` y `compileSdk 37`)*.
   - Inicia sesión/crea cuenta y **solo lee `esVIP`** desde `vip_db.users`.
5. **Bloque 5 (`VipMembershipScreen.kt`, `NexusDashboardScreen.kt`, `Home.java`)**:
   - Pestaña **VIP** en el Centro Material 3 y accesos directos desde Inicio/Ajustes.
   - Botón **"Comprar VIP (USDT BEP-20)"** que invoca `create-vip-payment`, abre `redirectUrl` en el navegador y recarga `esVIP` automáticamente al volver a la app.
6. **Bloque 6 (Este `README.md`)**:
   - Configuración exacta en Appwrite, PayerURL y prueba real con **0.10 USDT BEP-20**.

---

## Paso 1: Crear tu cuenta y obtener credenciales en PayerURL

1. Entra a [https://payerurl.com](https://payerurl.com) y crea tu cuenta de comercio.
2. En tu panel de PayerURL:
   - Configura tu **billetera receptora de USDT en red BEP-20 (BSC / Binance Smart Chain)** donde recibirás tanto los pagos VIP como las donaciones:
     - **`0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca`**
   - Copia tus dos credenciales API:
     - **`PAYERURL_PUBLIC_KEY`**
     - **`PAYERURL_SECRET_KEY`**

> **ADVERTENCIA DE SEGURIDAD CRÍTICA:**
> **NUNCA** escribas `PAYERURL_PUBLIC_KEY`, `PAYERURL_SECRET_KEY` ni tu `APPWRITE_API_KEY` dentro del código fuente Android ni en archivos subidos a GitHub.
> Estas llaves deben guardarse **ÚNICAMENTE** como **Variables de Entorno (Environment Variables)** dentro de la consola de Appwrite para cada Function.

---

## Paso 2: Crear el proyecto y la base de datos en Appwrite

1. Entra a [https://cloud.appwrite.io](https://cloud.appwrite.io) (o tu servidor Appwrite), crea un proyecto nuevo (por ejemplo `Nexus OS VIP`) y copia tu **Project ID**.
2. En **Overview → Integrations → Platforms → Add Platform → Android**:
   - Name: `Nexus OS`
   - Package Name: `me.champdev.weblock` *(exactamente este package name)*.
3. Ve a **Settings → API Keys → Create API Key** (solo para correr el instalador inicial del Bloque 1):
   - Scopes necesarios: `databases.read`, `databases.write`, `collections.read`, `collections.write`, `attributes.read`, `attributes.write`, `indexes.read`, `indexes.write`.
4. En tu computadora, dentro de `appwrite-vip/setup/`:
   - Copia `.env.example` a `.env` y coloca tu `APPWRITE_PROJECT_ID` y `APPWRITE_API_KEY`.
   - Ejecuta:
     ```bash
     npm install
     npm run setup
     ```
   - Esto creará automáticamente `vip_db`, `users` (con `esVIP = false`) y `vip_orders`.

---

## Paso 3: Desplegar las 2 Appwrite Functions (Bloques 2 y 3)

En Appwrite Console → **Functions**, despliega primero **Bloque 3** para obtener su URL pública (`notify_url`) y luego **Bloque 2**:

### A) Desplegar `verify-vip-webhook` (Bloque 3)
1. Sube la carpeta `appwrite-vip/functions/verify-vip-webhook/` (o usa `appwrite push functions`).
   - Function ID: `verify-vip-webhook`
   - Runtime: `Node.js 22`
   - Entrypoint: `src/main.js`
   - Build commands: `npm install`
   - **Execute access**: marca `Any` (`any`), para que PayerURL pueda enviar notificaciones sin sesión de usuario.
   - **Scopes** (en Settings → Scopes de la Function): activa `documents.read` y `documents.write`.
2. En **Settings → Variables** de `verify-vip-webhook`, agrega:
   - `PAYERURL_PUBLIC_KEY` = *(tu Public Key)*
   - `PAYERURL_SECRET_KEY` = *(tu Secret Key)*
3. Copia la **URL de dominio** de `verify-vip-webhook` en Appwrite (ejemplo: `https://67a123...appwrite.global/`). Esa será tu `PAYERURL_NOTIFY_URL`.

### B) Desplegar `create-vip-payment` (Bloque 2)
1. Sube la carpeta `appwrite-vip/functions/create-vip-payment/`.
   - Function ID: `create-vip-payment`
   - Runtime: `Node.js 22`
   - Entrypoint: `src/main.js`
   - Build commands: `npm install`
   - **Execute access**: marca `Users` (`users`) — *solo usuarios autenticados en la app*.
   - **Scopes**: activa `documents.read`, `documents.write` y `users.read`.
2. En **Settings → Variables** de `create-vip-payment`, agrega:
   - `PAYERURL_PUBLIC_KEY` = *(tu Public Key)*
   - `PAYERURL_SECRET_KEY` = *(tu Secret Key)*
   - `PAYERURL_NOTIFY_URL` = *(la URL de tu Function `verify-vip-webhook` del paso A)*
   - `PAYERURL_REDIRECT_TO` = `https://cloud.appwrite.io` *(o tu página de agradecimiento)*
   - `PAYERURL_CANCEL_URL` = `https://cloud.appwrite.io`
    - `VIP_PRICE_USD` = `7.00` *(Plan **Nexus VIP**: 7 USDT / mes. Puedes empezar probando con `0.10` y luego volver a `7.00`)*

### C) Desplegar `admin-manage-vip` (Panel Nivel Dios ∞)
1. Sube la carpeta `appwrite-vip/functions/admin-manage-vip/`.
   - Function ID: `admin-manage-vip`
   - Runtime: `Node.js 22`
   - Entrypoint: `src/main.js`
   - Build commands: `npm install`
   - **Execute access**: marca `Users` (`users`) — *la función valida en servidor que el correo autenticado pertenezca al Nivel Dios (`∞`)*.
   - **Scopes**: activa `documents.read`, `documents.write` y `users.read`.

---

## Paso 4: Conectar Nexus OS (Android) con tu Project ID

Tienes dos opciones sencillas:
- **Opción rápida (sin recompilar)**: Abre **Nexus OS → Ajustes → Membresía Nexus VIP (7 USDT/mes)** (o la pestaña **VIP** en **Centro M3**), toca **Editar ID**, pega tu `Project ID` de Appwrite y pulsa **Guardar conexión Appwrite**.
- **Opción fija en código**: Edita `DEFAULT_PROJECT_ID` en `android-2.21.0/src/me/champdev/weblock/AppwriteVipManager.kt` antes de compilar tu APK.
- **Cuenta opcional**: Ningún usuario está obligado a crear cuenta para usar Nexus OS, y cualquier persona puede iniciar sesión gratis incluso sin comprar VIP (`esVIP = false`).

---

## Paso 5: Protocolo de Prueba Real con PayerURL (BEP-20)

Antes de anunciar tu sistema, verifica el flujo completo:

1. Para probar con monto mínimo configura temporalmente `VIP_PRICE_USD=0.10` (o usa `7.00` directo para el plan **Nexus VIP**).
2. En **Nexus OS → VIP**:
   - Crea o inicia sesión con una cuenta (correo y contraseña de mínimo 8 caracteres).
   - Verás en pantalla: `Estado leído de Appwrite: esVIP = false`.
3. Pulsa **"Suscribirse · 7 USDT/mes (USDT BEP-20)"**:
   - La app llamará a `create-vip-payment` y abrirá el navegador en el checkout oficial de **PayerURL**.
4. En PayerURL selecciona **USDT (BEP-20 / BSC)** y envía el monto exacto desde Trust Wallet, MetaMask, Binance u otra billetera BEP-20.
5. Verifica los registros:
   - En Appwrite → `verify-vip-webhook` → **Executions**, confirma que la ejecución devolvió HTTP **200** con JSON `{"status": 2040, "ok": true, ...}`.
   - En Appwrite → **Databases → `vip_db` → `vip_orders`**, confirma `status = "paid"` y `transactionId` guardado.
   - En Appwrite → **Databases → `vip_db` → `users`**, confirma `esVIP = true`.
6. Regresa a **Nexus OS** (o pulsa **"Actualizar VIP"** / **"Ya pagué"**):
   - Verás **"MEMBRESÍA NEXUS VIP ACTIVA"** con los **12 hilos de descarga simultáneos**, 4K+ en streams/torrents, bloqueo parental PIN+Patrón+Huella, insignias exclusivas y personalizador visual de temas tecnológicos desbloqueados.
7. Cuando termines las pruebas con `0.10`, asegúrate de dejar `VIP_PRICE_USD` en `7.00`.
