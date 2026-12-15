/**
 * ============================================================================
 * BLOQUE 2: APPWRITE FUNCTION - CREAR PAGO VIP EN PAYERURL (USDT BEP-20)
 * ============================================================================
 * ¿Qué hace esta función?
 * 1) Recibe la petición desde la app Android cuando el usuario toca "Comprar VIP".
 * 2) Verifica quién es el usuario usando el encabezado seguro "x-appwrite-user-id"
 *    que Appwrite inyecta automáticamente (nadie puede suplantar a otro usuario).
 * 3) Se asegura de que el usuario tenga su documento en "vip_db.users" con
 *    esVIP = false y permiso SOLO de lectura para ese usuario.
 * 4) Registra la orden pendiente en "vip_db.vip_orders".
 * 5) Llama a PayerURL (api-v2.payerurl.com/api/payment) usando las llaves
 *    secretas guardadas como variables de entorno en Appwrite.
 * 6) Devuelve el enlace "redirectUrl" para que Android lo abra en el navegador
 *    y el usuario pague con USDT BEP-20 desde cualquier billetera.
 */

import crypto from 'node:crypto';
import { Client, Databases, Users, ID, Permission, Role } from 'node-appwrite';
import { createPayerUrlPayment } from './payerurl.js';

const DATABASE_ID = 'vip_db';
const USERS_COLLECTION_ID = 'users';
const ORDERS_COLLECTION_ID = 'vip_orders';
const OFFICIAL_BEP20_WALLET = '0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca';

export default async ({ req, res, log, error }) => {
  try {
    // 1. Solo aceptamos POST
    if (req.method !== 'POST') {
      return res.json({ ok: false, error: 'Método no permitido. Usa POST.' }, 405);
    }

    // 2. Verificamos que el usuario haya iniciado sesión en Appwrite
    // Appwrite inyecta "x-appwrite-user-id" de forma segura en el servidor.
    const userId = req.headers['x-appwrite-user-id'];
    if (!userId) {
      return res.json(
        { ok: false, error: 'Debes iniciar sesión antes de comprar VIP.' },
        401
      );
    }

    // 3. Leemos la clave dinámica que Appwrite entrega a esta ejecución
    const dynamicKey = req.headers['x-appwrite-key'] || process.env.APPWRITE_API_KEY;
    const endpoint = process.env.APPWRITE_FUNCTION_API_ENDPOINT || 'https://cloud.appwrite.io/v1';
    const projectId = process.env.APPWRITE_FUNCTION_PROJECT_ID;

    if (!projectId || !dynamicKey) {
      error('Falta APPWRITE_FUNCTION_PROJECT_ID o x-appwrite-key en la configuración de la Function.');
      return res.json(
        { ok: false, error: 'Configuración incompleta del servidor Appwrite.' },
        500
      );
    }

    // 4. Validamos las variables de entorno de PayerURL (NUNCA escritas en el código)
    const payerPublicKey = process.env.PAYERURL_PUBLIC_KEY;
    const payerSecretKey = process.env.PAYERURL_SECRET_KEY;
    const notifyUrl = process.env.PAYERURL_NOTIFY_URL;
    const redirectTo = process.env.PAYERURL_REDIRECT_TO || 'https://cloud.appwrite.io';
    const cancelUrl = process.env.PAYERURL_CANCEL_URL || redirectTo;

    if (!payerPublicKey || !payerSecretKey || !notifyUrl) {
      error('Faltan PAYERURL_PUBLIC_KEY, PAYERURL_SECRET_KEY o PAYERURL_NOTIFY_URL.');
      return res.json(
        { ok: false, error: 'Pasarela de pago aún no configurada en el servidor.' },
        500
      );
    }

    // 5. Inicializamos SDK oficial de servidor de Appwrite
    const client = new Client()
      .setEndpoint(endpoint)
      .setProject(projectId)
      .setKey(dynamicKey);

    const databases = new Databases(client);
    const usersService = new Users(client);

    // 6. Obtenemos datos reales de la cuenta del usuario
    const userAccount = await usersService.get(userId);
    const fullName = (userAccount.name || 'Usuario NexusOS').trim();
    const nameParts = fullName.split(/\s+/);
    const firstName = nameParts[0] || 'Usuario';
    const lastName = nameParts.slice(1).join(' ') || 'NexusOS';
    const email = userAccount.email || `${userId}@nexusos.app`;

    // 7. Calculamos el monto en el SERVIDOR (evita que un cliente manipule el precio)
    // Plan oficial Nexus VIP: 7.00 USDT / mes (para pruebas con 0.10 USDT usa VIP_PRICE_USD="0.10").
    const defaultPrice = parseFloat(process.env.VIP_PRICE_USD || '7.00');
    const allowTestAmount = String(process.env.VIP_ALLOW_TEST_AMOUNT || 'false').toLowerCase() === 'true';

    let body = {};
    try {
      body = req.bodyJson || (req.bodyText ? JSON.parse(req.bodyText) : {});
    } catch {
      body = {};
    }

    const rawProfileCode = typeof body?.profileCode === 'string'
      ? body.profileCode.trim().toUpperCase().slice(0, 32)
      : '';

    let finalAmount = Number.isFinite(defaultPrice) && defaultPrice > 0 ? defaultPrice : 7.0;
    if (allowTestAmount && body && Number(body.testAmount) >= 0.1) {
      finalAmount = Number(body.testAmount);
    }

    // 8. Nos aseguramos de que exista el documento del usuario en "vip_db.users"
    // Usamos el mismo userId como Document ID para consultas rápidas y seguras.
    // Permiso: SOLO lectura para ese usuario; NINGÚN permiso de escritura desde Android.
    const cleanEmail = (userAccount.email || '').trim().toLowerCase();
    try {
      const existingUserDoc = await databases.getDocument(
        DATABASE_ID,
        USERS_COLLECTION_ID,
        userId
      );
      const expMs = existingUserDoc.vipExpiresAt ? Date.parse(existingUserDoc.vipExpiresAt) : NaN;
      const isStillValid = existingUserDoc.esVIP === true &&
        (!Number.isFinite(expMs) || expMs > Date.now());
      if (isStillValid) {
        return res.json({
          ok: true,
          alreadyVip: true,
          plan: 'Nexus VIP',
          message: 'Tu cuenta ya tiene Nexus VIP activo.',
        }, 200);
      }
      const patch = {};
      if (cleanEmail && existingUserDoc.email !== cleanEmail) patch.email = cleanEmail;
      if (rawProfileCode && existingUserDoc.profileCode !== rawProfileCode) patch.profileCode = rawProfileCode;
      if (Object.keys(patch).length > 0) {
        await databases.updateDocument(DATABASE_ID, USERS_COLLECTION_ID, userId, patch);
      }
    } catch (e) {
      if (e && e.code === 404) {
        const initDoc = {
          userId,
          esVIP: false,
          vipPlan: 'Nexus VIP',
        };
        if (cleanEmail) initDoc.email = cleanEmail;
        if (rawProfileCode) initDoc.profileCode = rawProfileCode;
        await databases.createDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          userId,
          initDoc,
          [Permission.read(Role.user(userId))] // Android SOLO puede leer esVIP
        );
        log(`Documento inicial creado en users para ${userId} (esVIP=false).`);
      } else {
        throw e;
      }
    }

    // 9. Generamos un orderId único (alfanumérico limpio) y registramos la orden pendiente
    const shortRand = crypto.randomBytes(3).toString('hex');
    const orderId = `VIP${Date.now()}${shortRand}`;
    const nowIso = new Date().toISOString();

    await databases.createDocument(
      DATABASE_ID,
      ORDERS_COLLECTION_ID,
      ID.unique(),
      {
        orderId,
        userId,
        status: 'pending',
        amount: Number(finalAmount.toFixed(2)),
        currency: 'USDT',
        network: 'BEP20',
        createdAt: nowIso,
      },
      [] // Permisos vacíos: solo las Appwrite Functions leen/escriben órdenes
    );

    // Guardamos la última orden generada en el perfil del usuario
    await databases.updateDocument(
      DATABASE_ID,
      USERS_COLLECTION_ID,
      userId,
      {
        lastOrderId: orderId,
      }
    );

    const recipientWallet = (process.env.VIP_RECIPIENT_WALLET || OFFICIAL_BEP20_WALLET).trim();

    // 10. Solicitamos la factura alojada a PayerURL (compatible con USDT BEP-20)
    log(`Creando factura PayerURL Nexus VIP orderId=${orderId} userId=${userId} amount=${finalAmount.toFixed(2)} USDT wallet=${recipientWallet}`);

    const payerResult = await createPayerUrlPayment(
      {
        publicKey: payerPublicKey,
        secretKey: payerSecretKey,
      },
      {
        orderId,
        amount: finalAmount,
        currency: 'usd',
        firstName,
        lastName,
        email,
        redirectTo,
        notifyUrl,
        cancelUrl,
        itemName: 'Nexus_VIP_7USDT_Mes',
      }
    );

    log(`Factura creada con éxito en PayerURL para orderId=${orderId} -> ${recipientWallet}`);

    return res.json({
      ok: true,
      plan: 'Nexus VIP',
      orderId,
      amount: Number(finalAmount.toFixed(2)),
      currency: 'USDT',
      network: 'BEP20',
      recipientWallet,
      redirectUrl: payerResult.redirectUrl,
    }, 200);
  } catch (err) {
    error(`Error en create-vip-payment: ${err.message || err}`);
    return res.json(
      {
        ok: false,
        error: 'No se pudo iniciar el pago con PayerURL. Intenta de nuevo en unos segundos.',
      },
      500
    );
  }
};
