/**
 * ============================================================================
 * BLOQUE 3: PROCESADOR PURO DEL WEBHOOK DE PAYERURL
 * ============================================================================
 * Separado de node-appwrite para mantener la lógica 100% verificable con
 * pruebas unitarias locales y desacoplada del cliente HTTP.
 */

import { parseWebhookBody, verifyPayerUrlWebhook } from './verifySignature.js';

export const DATABASE_ID = 'vip_db';
export const USERS_COLLECTION_ID = 'users';
export const ORDERS_COLLECTION_ID = 'vip_orders';
export const OFFICIAL_BEP20_WALLET = '0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca';

function getHeaderCaseInsensitive(headers = {}, target) {
  const lower = target.toLowerCase();
  for (const [k, v] of Object.entries(headers || {})) {
    if (k.toLowerCase() === lower) return v;
  }
  return '';
}

function isCancelledStatus(statusCode) {
  const s = String(statusCode || '').trim().toLowerCase();
  return s === '20000' || s === 'cancelled' || s === 'canceled' || s === 'failed';
}

function isIncompleteStatus(statusCode) {
  const s = String(statusCode || '').trim().toLowerCase();
  if (!s) return false;
  return !['2040', '200', 'completed', 'paid', 'success'].includes(s);
}

export async function processPayerUrlWebhook({
  req,
  res,
  log = console.log,
  error = console.error,
  getDatabases,
  Query,
  Permission,
  Role,
}) {
  try {
    if (req.method !== 'POST') {
      return res.json(
        { status: 2050, ok: false, message: 'Método no soportado. Se requiere POST.' },
        200
      );
    }

    const publicKey = process.env.PAYERURL_PUBLIC_KEY || '';
    const secretKey = process.env.PAYERURL_SECRET_KEY || '';

    const body = parseWebhookBody(req);
    const authorization = getHeaderCaseInsensitive(req.headers, 'authorization');

    // 1. Verificación estricta de firma HMAC-SHA256
    const sigResult = verifyPayerUrlWebhook({
      authorization,
      authStr: body?.authStr,
      body,
      publicKey,
      secretKey,
    });

    if (!sigResult.valid) {
      error(`Webhook rechazado (2030): ${sigResult.reason}`);
      return res.json(
        {
          status: 2030,
          ok: false,
          message: 'Error de autenticación en webhook PayerURL.',
        },
        200
      );
    }

    // 2. Extraemos y validamos los datos de la orden enviada por PayerURL
    const orderId = String(body.order_id || body.orderId || '').trim();
    const transactionId = String(body.transaction_id || body.transactionId || '').trim();
    const statusCode = body.status_code ?? body.status ?? '';

    if (!orderId) {
      error('Webhook válido en firma pero sin order_id (2050).');
      return res.json(
        { status: 2050, ok: false, message: 'Falta order_id en el webhook.' },
        200
      );
    }

    // 3. Obtenemos instancia de Appwrite Databases
    const databases = await getDatabases();
    if (!databases) {
      return res.json(
        { status: 2050, ok: false, message: 'Configuración de servidor Appwrite incompleta.' },
        200
      );
    }

    // 4. Buscamos la orden registrada previamente por create-vip-payment
    const orderList = await databases.listDocuments(
      DATABASE_ID,
      ORDERS_COLLECTION_ID,
      [Query.equal('orderId', orderId), Query.limit(1)]
    );

    if (!orderList.documents || orderList.documents.length === 0) {
      error(`Orden no encontrada en vip_orders: ${orderId}`);
      return res.json(
        { status: 2050, ok: false, message: 'Orden no registrada en Appwrite.' },
        200
      );
    }

    const orderDoc = orderList.documents[0];
    const userId = orderDoc.userId;

    // 5. Si PayerURL reportó cancelación (status_code 20000)
    if (isCancelledStatus(statusCode)) {
      if (orderDoc.status === 'pending') {
        await databases.updateDocument(DATABASE_ID, ORDERS_COLLECTION_ID, orderDoc.$id, {
          status: 'cancelled',
        });
      }
      log(`Orden ${orderId} marcada como cancelada (20000).`);
      return res.json(
        { status: 20000, ok: false, orderId, message: 'Pago cancelado.' },
        200
      );
    }

    // 6. Idempotencia: si esta orden ya fue pagada antes, devolvemos 2040 sin duplicar
    if (orderDoc.status === 'paid') {
      log(`Webhook repetido para orden ya acreditada: ${orderId} (2040).`);
      return res.json(
        {
          status: 2040,
          ok: true,
          alreadyProcessed: true,
          orderId,
          userId,
          message: 'Orden ya verificada y VIP activo.',
        },
        200
      );
    }

    // 7. Exigimos transaction_id no vacío y estado completado
    if (!transactionId || isIncompleteStatus(statusCode)) {
      error(`Pago incompleto para ${orderId}: transactionId="${transactionId}" status_code="${statusCode}"`);
      return res.json(
        {
          status: 2050,
          ok: false,
          orderId,
          message: 'Pago pendiente o sin transaction_id confirmado.',
        },
        200
      );
    }

    // 8. Activamos la orden y encendemos esVIP = true en vip_db.users (vigencia 30 días)
    const nowMs = Date.now();
    const nowIso = new Date(nowMs).toISOString();
    const expiresAtIso = new Date(nowMs + 30 * 24 * 60 * 60 * 1000).toISOString();

    await databases.updateDocument(DATABASE_ID, ORDERS_COLLECTION_ID, orderDoc.$id, {
      status: 'paid',
      transactionId: transactionId.slice(0, 128),
      paidAt: nowIso,
    });

    try {
      await databases.updateDocument(DATABASE_ID, USERS_COLLECTION_ID, userId, {
        esVIP: true,
        vipPlan: 'Nexus VIP',
        vipExpiresAt: expiresAtIso,
        grantedByAdmin: '',
        lastOrderId: orderId,
        vipUpdatedAt: nowIso,
      });
    } catch (userErr) {
      if (userErr && userErr.code === 404) {
        await databases.createDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          userId,
          {
            userId,
            esVIP: true,
            vipPlan: 'Nexus VIP',
            vipExpiresAt: expiresAtIso,
            grantedByAdmin: '',
            lastOrderId: orderId,
            vipUpdatedAt: nowIso,
          },
          [Permission.read(Role.user(userId))]
        );
      } else {
        throw userErr;
      }
    }

    const recipientWallet = (process.env.VIP_RECIPIENT_WALLET || OFFICIAL_BEP20_WALLET).trim();
    log(`VIP ACTIVADO con éxito -> userId=${userId} orderId=${orderId} tx=${transactionId} wallet=${recipientWallet} exp=${expiresAtIso}`);

    return res.json(
      {
        status: 2040,
        ok: true,
        plan: 'Nexus VIP',
        vipExpiresAt: expiresAtIso,
        orderId,
        userId,
        transactionId,
        recipientWallet,
        message: 'Pago USDT BEP-20 verificado y Nexus VIP activado.',
      },
      200
    );
  } catch (err) {
    error(`Error inesperado en verify-vip-webhook: ${err?.message || err}`);
    // NUNCA devolver 400/500 a PayerURL para evitar reintentos infinitos
    return res.json(
      {
        status: 2050,
        ok: false,
        message: 'Error interno al procesar webhook.',
      },
      200
    );
  }
}
