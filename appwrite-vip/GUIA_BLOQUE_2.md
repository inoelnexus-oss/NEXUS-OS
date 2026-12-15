# Bloque 2: Appwrite Function para crear pagos VIP en PayerURL (USDT BEP-20)

Esta función vive en el servidor de Appwrite (`create-vip-payment`) y es la encargada de hablar de forma segura con **PayerURL** sin exponer tus llaves privadas dentro de la app Android.

---

## Verificación del Bloque 1
Antes de añadir este bloque, se verificó el Bloque 1 y todo está correcto:
- Base de datos `vip_db` y colecciones `users` y `vip_orders` declaradas en `appwrite-vip/appwrite.config.json` y en `appwrite-vip/setup/setup-appwrite.js`.
- `esVIP` configurado como booleano con `required: false` y `default: false` (cumpliendo la regla oficial de Appwrite).
- `documentSecurity: true` con permisos generales vacíos (`[]`) para impedir escrituras desde Android.

---

## Nota importante sobre la documentación oficial de PayerURL
Al verificar los repositorios y la documentación oficial de [PayerURL](https://payerurl.com):
- El endpoint oficial v2 es `https://api-v2.payerurl.com/api/payment` (`POST`, `application/x-www-form-urlencoded`).
- Se firma ordenando alfabéticamente los parámetros (`ksort` + `http_build_query`) con `HMAC-SHA256` usando `PAYERURL_SECRET_KEY` y enviando `Authorization: Bearer base64(PAYERURL_PUBLIC_KEY:firma)`.
- El paquete `@payerurl/crypto-checkout` no existe en el registro público de `npm`; por eso este bloque implementa el cliente oficial REST v2 directamente con `crypto` y `fetch` nativos de Node.js 22 (sin errores `404` al desplegar en Appwrite).

---

## Archivos creados en este bloque
- `appwrite-vip/functions/create-vip-payment/package.json`
- `appwrite-vip/functions/create-vip-payment/src/payerurl.js`
- `appwrite-vip/functions/create-vip-payment/src/main.js`
- `appwrite-vip/functions/create-vip-payment/.env.example`
- `appwrite-vip/appwrite.config.json` (actualizado con la sección `functions`)

---

## Cómo configurarlo en Appwrite Console
1. Ve a **Functions → Create function**:
   - **Name**: `create-vip-payment`
   - **Function ID**: `create-vip-payment`
   - **Runtime**: `Node.js 22` (`node-22`)
   - **Entrypoint**: `src/main.js`
   - **Build commands**: `npm install`
2. En la pestaña **Settings → Execute Access**:
   - Selecciona **`Users`** (para que solo usuarios con sesión iniciada en Nexus OS puedan pedir un enlace de pago).
3. En la pestaña **Settings → Scopes** (permisos internos de la Function):
   - Marca `documents.read`, `documents.write` y `users.read`.
4. En **Settings → Environment Variables**:
   - Agrega las variables indicadas en `appwrite-vip/functions/create-vip-payment/.env.example`:
     - `PAYERURL_PUBLIC_KEY`
     - `PAYERURL_SECRET_KEY`
     - `PAYERURL_NOTIFY_URL` *(la completaremos en el Bloque 3)*
     - `VIP_PRICE_USD` (`0.10` para empezar probando)
5. Sube o despliega la carpeta `appwrite-vip/functions/create-vip-payment` (o ejecuta `appwrite push functions`).
