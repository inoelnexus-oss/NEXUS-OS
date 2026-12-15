/**
 * ============================================================================
 * BLOQUE 1: SCRIPT AUTOMÁTICO DE CONFIGURACIÓN EN APPWRITE
 * ============================================================================
 * ¿Qué hace este archivo?
 * Se conecta a tu proyecto de Appwrite usando el SDK oficial de servidor
 * (node-appwrite) y crea automáticamente:
 *   1) La base de datos "vip_db".
 *   2) La colección "users" con el campo booleano "esVIP" (false por defecto).
 *   3) La colección "vip_orders" para registrar cada intento de pago en USDT BEP-20.
 *   4) Los índices únicos para evitar usuarios u órdenes duplicadas.
 *
 * SEGURIDAD:
 * - La colección "users" se crea con permisos generales vacíos ([]) y
 *   documentSecurity = true.
 * - Cuando se cree el documento de un usuario, SOLO tendrá permiso de lectura
 *   para ese usuario (Permission.read(Role.user(userId))).
 * - La app Android NUNCA podrá editar "esVIP". Únicamente la Appwrite Function
 *   del Bloque 3 (usando la API Key del servidor) podrá cambiar "esVIP" a true.
 *
 * CÓMO USARLO:
 * 1) Entra a esta carpeta y ejecuta: npm install
 * 2) Define las variables de entorno con tus datos de Appwrite:
 *      APPWRITE_ENDPOINT="https://cloud.appwrite.io/v1" \
 *      APPWRITE_PROJECT_ID="TU_PROJECT_ID" \
 *      APPWRITE_API_KEY="TU_API_KEY_DE_SERVIDOR" \
 *      node setup-appwrite.js
 */

const sdk = require('node-appwrite');

// 1. Leemos la configuración desde variables de entorno (nunca escribas claves fijas aquí)
const ENDPOINT = process.env.APPWRITE_ENDPOINT || 'https://cloud.appwrite.io/v1';
const PROJECT_ID = process.env.APPWRITE_PROJECT_ID;
const API_KEY = process.env.APPWRITE_API_KEY;

// IDs fijos para que coincidan con las Functions (Bloques 2 y 3) y la app Android (Bloques 4 y 5)
const DATABASE_ID = 'vip_db';
const USERS_COLLECTION_ID = 'users';
const ORDERS_COLLECTION_ID = 'vip_orders';
const COMMENTS_COLLECTION_ID = 'comments';

if (!PROJECT_ID || !API_KEY) {
  console.error('❌ ERROR: Faltan variables de entorno.');
  console.error('Debes definir APPWRITE_PROJECT_ID y APPWRITE_API_KEY antes de ejecutar.');
  process.exit(1);
}

// 2. Inicializamos el cliente oficial de servidor de Appwrite
const client = new sdk.Client()
  .setEndpoint(ENDPOINT)
  .setProject(PROJECT_ID)
  .setKey(API_KEY);

const databases = new sdk.Databases(client);

/**
 * Espera a que un atributo recién creado termine de construirse en Appwrite.
 * En Appwrite los atributos se procesan en segundo plano; si creamos un índice
 * antes de que esté en estado "available", la API devuelve error.
 */
async function esperarAtributoDisponible(databaseId, collectionId, key) {
  for (let intento = 0; intento < 25; intento++) {
    const lista = await databases.listAttributes(databaseId, collectionId);
    const encontrado = lista.attributes.find((attr) => attr.key === key);
    if (encontrado && encontrado.status === 'available') {
      return;
    }
    if (encontrado && encontrado.status === 'failed') {
      throw new Error(`El atributo "${key}" falló al crearse en Appwrite.`);
    }
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
  throw new Error(`Tiempo agotado esperando a que "${key}" esté disponible.`);
}

/**
 * Ejecuta la creación e ignora el error 409 (cuando el recurso ya existe),
 * permitiendo ejecutar este script varias veces de forma segura.
 */
async function crearSiNoExiste(nombrePaso, accion) {
  try {
    await accion();
    console.log(`✅ Creado: ${nombrePaso}`);
  } catch (error) {
    if (error && error.code === 409) {
      console.log(`ℹ️ Ya existía (se conserva): ${nombrePaso}`);
    } else {
      throw error;
    }
  }
}

async function main() {
  console.log('🚀 Iniciando configuración de Appwrite para el sistema VIP...\n');

  // PASO 1: Crear la Base de Datos principal
  await crearSiNoExiste(`Base de datos "${DATABASE_ID}"`, () =>
    databases.create(DATABASE_ID, 'NexusVIP_DB', true)
  );

  // PASO 2: Crear la colección "users"
  // Permisos generales vacíos ([]) + documentSecurity = true:
  // Ninguna app Android podrá crear ni editar documentos aquí; solo leer su propio documento.
  await crearSiNoExiste(`Colección "${USERS_COLLECTION_ID}"`, () =>
    databases.createCollection(
      DATABASE_ID,
      USERS_COLLECTION_ID,
      'users',
      [],
      true
    )
  );

  await crearSiNoExiste('users.userId (texto obligatorio)', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'userId', 64, true)
  );

  // Nota oficial de Appwrite: un atributo con valor por defecto (false) debe tener required = false
  await crearSiNoExiste('users.esVIP (booleano, false por defecto)', () =>
    databases.createBooleanAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'esVIP', false, false)
  );

  await crearSiNoExiste('users.lastOrderId (texto opcional)', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'lastOrderId', 64, false)
  );

  await crearSiNoExiste('users.vipUpdatedAt (fecha opcional)', () =>
    databases.createDatetimeAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'vipUpdatedAt', false)
  );

  await crearSiNoExiste('users.email (correo opcional para búsqueda Nivel Dios)', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'email', 128, false)
  );

  await crearSiNoExiste('users.profileCode (ID corto NX-XXXXXX opcional)', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'profileCode', 32, false)
  );

  await crearSiNoExiste('users.vipPlan (nombre del plan, default "Nexus VIP")', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'vipPlan', 32, false, 'Nexus VIP')
  );

  await crearSiNoExiste('users.vipExpiresAt (fecha de expiración VIP opcional, null = ∞)', () =>
    databases.createDatetimeAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'vipExpiresAt', false)
  );

  await crearSiNoExiste('users.grantedByAdmin (correo Nivel Dios que otorgó VIP sin costo)', () =>
    databases.createStringAttribute(DATABASE_ID, USERS_COLLECTION_ID, 'grantedByAdmin', 128, false)
  );

  console.log('⏳ Esperando a que users.userId, profileCode y email estén disponibles...');
  await esperarAtributoDisponible(DATABASE_ID, USERS_COLLECTION_ID, 'userId');
  await esperarAtributoDisponible(DATABASE_ID, USERS_COLLECTION_ID, 'profileCode');
  await esperarAtributoDisponible(DATABASE_ID, USERS_COLLECTION_ID, 'email');

  await crearSiNoExiste('Índice único users.idx_userId', () =>
    databases.createIndex(
      DATABASE_ID,
      USERS_COLLECTION_ID,
      'idx_userId',
      sdk.IndexType.Unique,
      ['userId'],
      ['ASC']
    )
  );

  await crearSiNoExiste('Índice users.idx_profileCode', () =>
    databases.createIndex(
      DATABASE_ID,
      USERS_COLLECTION_ID,
      'idx_profileCode',
      sdk.IndexType.Key,
      ['profileCode'],
      ['ASC']
    )
  );

  await crearSiNoExiste('Índice users.idx_email', () =>
    databases.createIndex(
      DATABASE_ID,
      USERS_COLLECTION_ID,
      'idx_email',
      sdk.IndexType.Key,
      ['email'],
      ['ASC']
    )
  );

  // PASO 3: Crear la colección "vip_orders" (registro interno de facturas PayerURL)
  await crearSiNoExiste(`Colección "${ORDERS_COLLECTION_ID}"`, () =>
    databases.createCollection(
      DATABASE_ID,
      ORDERS_COLLECTION_ID,
      'vip_orders',
      [],
      true
    )
  );

  await crearSiNoExiste('vip_orders.orderId', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'orderId', 64, true)
  );

  await crearSiNoExiste('vip_orders.userId', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'userId', 64, true)
  );

  await crearSiNoExiste('vip_orders.status (default "pending")', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'status', 32, false, 'pending')
  );

  await crearSiNoExiste('vip_orders.amount', () =>
    databases.createFloatAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'amount', true)
  );

  await crearSiNoExiste('vip_orders.currency (default "USDT")', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'currency', 16, false, 'USDT')
  );

  await crearSiNoExiste('vip_orders.network (default "BEP20")', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'network', 32, false, 'BEP20')
  );

  await crearSiNoExiste('vip_orders.transactionId', () =>
    databases.createStringAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'transactionId', 128, false)
  );

  await crearSiNoExiste('vip_orders.createdAt', () =>
    databases.createDatetimeAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'createdAt', true)
  );

  await crearSiNoExiste('vip_orders.paidAt', () =>
    databases.createDatetimeAttribute(DATABASE_ID, ORDERS_COLLECTION_ID, 'paidAt', false)
  );

  console.log('⏳ Esperando a que vip_orders.orderId esté disponible...');
  await esperarAtributoDisponible(DATABASE_ID, ORDERS_COLLECTION_ID, 'orderId');

  await crearSiNoExiste('Índice único vip_orders.idx_orderId', () =>
    databases.createIndex(
      DATABASE_ID,
      ORDERS_COLLECTION_ID,
      'idx_orderId',
      sdk.IndexType.Unique,
      ['orderId'],
      ['ASC']
    )
  );

  // PASO 4: Crear la colección "comments" (comentarios solo texto y emojis en películas/series)
  await crearSiNoExiste(`Colección "${COMMENTS_COLLECTION_ID}"`, () =>
    databases.createCollection(
      DATABASE_ID,
      COMMENTS_COLLECTION_ID,
      'comments',
      [
        sdk.Permission.read(sdk.Role.any()),
        sdk.Permission.create(sdk.Role.users()),
      ],
      true
    )
  );

  await crearSiNoExiste('comments.contentId', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'contentId', 128, true)
  );
  await crearSiNoExiste('comments.contentTitle', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'contentTitle', 160, true)
  );
  await crearSiNoExiste('comments.contentType', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'contentType', 32, false, 'movie')
  );
  await crearSiNoExiste('comments.userId', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'userId', 64, false, 'guest')
  );
  await crearSiNoExiste('comments.authorName', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'authorName', 64, true)
  );
  await crearSiNoExiste('comments.authorBadge', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'authorBadge', 16, false, '')
  );
  await crearSiNoExiste('comments.text', () =>
    databases.createStringAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'text', 600, true)
  );
  await crearSiNoExiste('comments.createdAt', () =>
    databases.createDatetimeAttribute(DATABASE_ID, COMMENTS_COLLECTION_ID, 'createdAt', true)
  );

  console.log('⏳ Esperando a que comments.contentId y comments.createdAt estén disponibles...');
  await esperarAtributoDisponible(DATABASE_ID, COMMENTS_COLLECTION_ID, 'contentId');
  await esperarAtributoDisponible(DATABASE_ID, COMMENTS_COLLECTION_ID, 'createdAt');

  await crearSiNoExiste('Índice comments.idx_content_created', () =>
    databases.createIndex(
      DATABASE_ID,
      COMMENTS_COLLECTION_ID,
      'idx_content_created',
      sdk.IndexType.Key,
      ['contentId', 'createdAt'],
      ['ASC', 'DESC']
    )
  );

  console.log('\n🎉 ¡Bloque 1 completado en Appwrite!');
  console.log('Resumen de configuración:');
  console.log(` - Base de datos: ${DATABASE_ID}`);
  console.log(` - Colección usuarios: ${USERS_COLLECTION_ID} (esVIP = false por defecto)`);
  console.log(` - Colección órdenes: ${ORDERS_COLLECTION_ID}`);
  console.log(` - Colección comentarios: ${COMMENTS_COLLECTION_ID} (solo texto y emojis)`);
}

main().catch((err) => {
  console.error('\n❌ Error configurando Appwrite:', err.message || err);
  process.exit(1);
});
