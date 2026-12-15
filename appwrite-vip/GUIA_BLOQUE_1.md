# Bloque 1: Configurar Appwrite y la colección `users`

Este bloque deja lista la base de datos de Appwrite para el sistema VIP de **Nexus OS** con seguridad estricta:
- **La app Android solo podrá LEER `esVIP`**.
- **Solo tu servidor (Appwrite Functions)** podrá escribir o cambiar `esVIP` a `true` tras verificar un pago real en USDT BEP-20.

---

## Archivos creados en este bloque
- `appwrite-vip/appwrite.config.json`: Configuración oficial declarativa para **Appwrite CLI** (`appwrite push collections`).
- `appwrite-vip/setup/package.json`: Dependencia oficial `node-appwrite`.
- `appwrite-vip/setup/setup-appwrite.js`: Script automático en Node.js con comentarios en español que crea la base de datos, las colecciones, los atributos y los índices.
- `appwrite-vip/setup/.env.example`: Plantilla de variables de entorno necesarias para ejecutar el script.

---

## Cómo aplicarlo en tu proyecto de Appwrite (elige 1 de estas 3 formas)

### Forma 1: Ejecutando el script automático (recomendado)
1. Entra a tu proyecto en [Appwrite Console](https://cloud.appwrite.io).
2. Ve a **Overview → Integrations → API Keys → Create API Key**:
   - Nombre: `SetupVIP`
   - Scopes (permisos) en **Database**: marca `databases.read`, `databases.write`, `collections.read`, `collections.write`, `attributes.read`, `attributes.write`, `indexes.read`, `indexes.write`.
3. En una terminal dentro de `appwrite-vip/setup`:
   ```bash
   npm install
   APPWRITE_ENDPOINT="https://cloud.appwrite.io/v1" \
   APPWRITE_PROJECT_ID="TU_PROJECT_ID" \
   APPWRITE_API_KEY="TU_API_KEY" \
   node setup-appwrite.js
   ```

### Forma 2: Usando Appwrite CLI
1. Edita `"projectId"` en `appwrite-vip/appwrite.config.json` con el ID de tu proyecto.
2. En la carpeta `appwrite-vip` ejecuta:
   ```bash
   appwrite login
   appwrite push collections
   ```

### Forma 3: Manualmente con clics en Appwrite Console
1. Ve a **Databases → Create database** → ID: `vip_db`, Name: `NexusVIP_DB`.
2. Crea la colección **`users`** (ID: `users`) → en **Settings** deja **Permissions** vacío y activa **Document Security (`ON`)**.
3. En **Attributes** de `users` crea:
   - `userId` (String, tamaño `64`, Required `Sí`)
   - `esVIP` (Boolean, Required `No`, Default `false`)
   - `lastOrderId` (String, tamaño `64`, Required `No`)
   - `vipUpdatedAt` (Datetime, Required `No`)
4. En **Indexes** de `users` crea `idx_userId` de tipo `unique` sobre `userId` (`ASC`).
5. Crea la colección **`vip_orders`** (ID: `vip_orders`) con **Permissions** vacío y **Document Security (`ON`)**, y sus atributos (`orderId`, `userId`, `status` default `"pending"`, `amount`, `currency` default `"USDT"`, `network` default `"BEP20"`, `transactionId`, `createdAt`, `paidAt`) más el índice `unique` `idx_orderId` sobre `orderId`.
