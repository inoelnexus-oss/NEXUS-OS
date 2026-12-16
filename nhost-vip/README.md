# NEXUS OS VIP — Backend Nhost + Pagos Directos USDT BEP-20 (BSC) + Modo Dios

Sistema completo de membresía **Nexus VIP (7.00 USDT BEP-20 / mes)** sin pasarelas externas ni Cloudflare, verificando transacciones reales directamente en **BNB Smart Chain (Chain ID 56)** hacia tu Trust Wallet y controlando el acceso desde PostgreSQL / Hasura + Nhost Functions.

---

## 1. Arquitectura y Endpoints Nhost Configurados

- **Subdomain:** `ttygwjniacijmdcrfgig`
- **Region:** `eu-central-1`
- **Auth REST:** `https://ttygwjniacijmdcrfgig.auth.eu-central-1.nhost.run/v1`
- **GraphQL:** `https://ttygwjniacijmdcrfgig.graphql.eu-central-1.nhost.run/v1`
- **Hasura Admin:** `https://ttygwjniacijmdcrfgig.hasura.eu-central-1.nhost.run/v1/graphql`
- **Functions:** `https://ttygwjniacijmdcrfgig.functions.eu-central-1.nhost.run/v1`

### Parámetros Técnicos BEP-20 (BSC)
- **Red:** BNB Smart Chain (Chain ID `56`)
- **Contrato oficial USDT BEP-20:** `0x55d398326f99059fF775485246999027B3197955`
- **Decimales en BSC:** `18` (`7 USDT = 7000000000000000000` unidades mínimas)
- **Transfer Event Topic:** `0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef`
- **RPCs con fallback:** `https://bsc-dataseed.binance.org/` → `https://bsc-rpc.publicnode.com`
- **Billetera receptora oficial:** `0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca`

---

## 2. Secretos Requeridos en Nhost Dashboard

En tu proyecto Nhost (**Settings → Secrets / Environment Variables**), verifica o configura:

1. `NHOST_ADMIN_SECRET` *(o `HASURA_GRAPHQL_ADMIN_SECRET`)*: Secreto administrativo de Hasura GraphQL. **Nunca va en la app Android.**
2. `TRUST_WALLET_ADDRESS`: `0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca`
3. `ADMIN_EMAILS`: Lista separada por comas para el Panel **Modo Dios**:
   ```
   yeusatorres78@gmail.com,inoelnexus@gmail.com,inoelnexus2@gmail.com
   ```

---

## 3. Base de Datos y Permisos Hasura

Ejecuta `sql/001_public_profile_and_trigger.sql` en **Nhost Database → SQL Editor**:
- Garantiza `public.public_profile` con:
  - `id uuid PRIMARY KEY DEFAULT gen_random_uuid()`
  - `user_id uuid UNIQUE REFERENCES auth.users(id)`
  - `"esVIP" boolean DEFAULT false`
  - `tx_hash text UNIQUE` (protección estricta **anti-replay**)
- Crea el trigger `on_auth_user_created_public_profile` para insertar automáticamente la fila `esVIP = false` en cada registro.

### Permisos en Hasura Console (`public_profile`)
- **Rol `user`:**
  - **SELECT:** `{"user_id":{"_eq":"X-Hasura-User-Id"}}` · Columnas permitidas: `id`, `user_id`, `esVIP`.
  - **INSERT / UPDATE / DELETE:** Sin permisos para `user` (la app Android solo lee su propio `esVIP`).
- **Rol `admin`:** Acceso completo únicamente desde las Nhost Functions mediante `NHOST_ADMIN_SECRET`.

---

## 4. Funciones Serverless (`nhost/functions/`)

Copia el contenido de `nhost-vip/functions/` dentro de `nhost/functions/` en tu repositorio conectado a Nhost:

1. **`verify-payment.ts`** (`POST /v1/verify-payment`)
   - Valida JWT llamando a Auth `/v1/user`.
   - Valida formato `txHash` (`^0x[a-fA-F0-9]{64}$`).
   - Revisa en Hasura Admin que `tx_hash` no haya sido usado antes (anti-replay).
   - Consulta `eth_getTransactionReceipt` en BSC (con fallback RPC), confirma `status === "0x1"` y suma los eventos `Transfer` del contrato USDT BEP-20 hacia `TRUST_WALLET_ADDRESS` verificando monto `>= 7000000000000000000`.
   - Hace `UPSERT` en `public_profile` (`"esVIP" = true`, `tx_hash = txHash`) y responde `{ "success": true, "message": "VIP activado" }`.

2. **`admin-manage-vip.ts`** (`POST /v1/admin-manage-vip`)
   - Valida JWT y comprueba que el email esté en `ADMIN_EMAILS`.
   - Acciones:
     - `check`: confirma si la cuenta tiene acceso al panel Modo Dios.
     - `list`: lista perfiles (`id`, `user_id`, `email`, `esVIP`, `tx_hash`).
     - `lookup`, `activate` / `grant`, `deactivate` / `revoke`, `force_vip`: modifica `"esVIP"` por `profile_id`, `user_id` o `email` sin requerir pago.

3. **`simulate-payment.ts`** (`POST /v1/simulate-payment`)
   - Endpoint exclusivo de pruebas/desarrollo (`NODE_ENV !== "production"`): genera un recibo mock de 7 USDT hacia `TRUST_WALLET_ADDRESS` y ejecuta la lógica real de verificación.

---

## 5. Cómo Ejecutar la Simulación de Pruebas Localmente

```bash
cd nhost-vip
npm test
```

Las pruebas automatizadas (`tests/vip.simulation.test.mjs`) levantan servidores HTTP reales simulando Nhost Auth, Hasura GraphQL Admin y BSC JSON-RPC para validar:
- Activación automática de `esVIP = true` con recibo de 7 USDT hacia `0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca`.
- Rechazo anti-replay al reutilizar un `txHash`.
- Rechazo de montos menores a 7 USDT.
- Panel Modo Dios (listado, activación sin pago, revocación y bloqueo a cuentas no autorizadas).

Para probar un pago real desde Android:
1. Inicia sesión en la pestaña **VIP** de NEXUS OS.
2. Envía **7 USDT por red BEP-20 (BNB Smart Chain)** escaneando el QR o copiando la dirección oficial.
3. Pega el **TxHash (`0x...`)** y pulsa **Verificar pago**: la app consultará `verify-payment`, refrescará `"esVIP"` vía GraphQL y desbloqueará 12 hilos, velocidad ilimitada, 4K+, bloqueo biométrico/patrón y temas VIP al instante.
