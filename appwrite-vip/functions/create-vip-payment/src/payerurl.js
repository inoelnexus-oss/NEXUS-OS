/**
 * ============================================================================
 * BLOQUE 2: CLIENTE OFICIAL REST v2 DE PAYERURL (USDT BEP-20)
 * ============================================================================
 * ¿Por qué usamos la API oficial v2 directamente con Node.js (crypto + fetch)?
 * - En npm no existe un paquete llamado "@payerurl/crypto-checkout"; usar
 *   directamente el endpoint oficial https://api-v2.payerurl.com/api/payment
 *   evita errores 404 al desplegar en Appwrite Cloud.
 * - Sigue exactamente la documentación oficial de PayerURL:
 *     1) Ordenar parámetros alfabéticamente (equivalente a ksort en PHP).
 *     2) Serializar como application/x-www-form-urlencoded (http_build_query).
 *     3) Firmar con HMAC-SHA256 usando PAYERURL_SECRET_KEY.
 *     4) Enviar Header: Authorization: Bearer base64(PAYERURL_PUBLIC_KEY:firma).
 *     5) Leer la propiedad "redirectTO" de la respuesta oficial.
 */

import crypto from 'node:crypto';

const PAYERURL_ENDPOINT = 'https://api-v2.payerurl.com/api/payment';

/**
 * Ordena recursivamente las llaves de un objeto alfabéticamente (como ksort).
 */
function sortKeysRecursive(input) {
  if (Array.isArray(input)) {
    return input.map(sortKeysRecursive);
  }
  if (input !== null && typeof input === 'object') {
    const sorted = {};
    for (const key of Object.keys(input).sort()) {
      const value = input[key];
      if (value !== undefined && value !== null) {
        sorted[key] = sortKeysRecursive(value);
      }
    }
    return sorted;
  }
  return input;
}

/**
 * Serializa objetos y arreglos anidados (como items[0][name]) igual que
 * http_build_query() en PHP, codificando los espacios como '+'.
 */
function encodePart(str) {
  return encodeURIComponent(String(str))
    .replace(/%20/g, '+')
    .replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());
}

export function httpBuildQuery(obj, prefix = '') {
  const parts = [];
  if (Array.isArray(obj)) {
    obj.forEach((value, idx) => {
      const key = `${prefix}[${idx}]`;
      if (value !== null && typeof value === 'object') {
        const nested = httpBuildQuery(value, key);
        if (nested) parts.push(nested);
      } else if (value !== undefined && value !== null) {
        parts.push(`${encodePart(key)}=${encodePart(value)}`);
      }
    });
  } else if (obj !== null && typeof obj === 'object') {
    for (const prop of Object.keys(obj)) {
      const value = obj[prop];
      if (value === undefined || value === null) continue;
      const key = prefix ? `${prefix}[${prop}]` : prop;
      if (typeof value === 'object') {
        const nested = httpBuildQuery(value, key);
        if (nested) parts.push(nested);
      } else {
        parts.push(`${encodePart(key)}=${encodePart(value)}`);
      }
    }
  }
  return parts.join('&');
}

/**
 * Crea una factura alojada en PayerURL (compatible con USDT BEP-20 BSC).
 * @param {object} config - { publicKey, secretKey }
 * @param {object} params - Datos de la orden
 * @returns {Promise<{ redirectUrl: string, raw: object }>}
 */
export async function createPayerUrlPayment(config, params) {
  const { publicKey, secretKey } = config;
  if (!publicKey || !secretKey) {
    throw new Error('Faltan PAYERURL_PUBLIC_KEY o PAYERURL_SECRET_KEY en las variables de entorno.');
  }

  // Armamos el cuerpo oficial requerido por PayerURL API v2
  const payload = {
    order_id: String(params.orderId),
    amount: Number(params.amount).toFixed(2),
    currency: String(params.currency || 'usd').toLowerCase(),
    billing_fname: String(params.firstName || 'Usuario').slice(0, 50),
    billing_lname: String(params.lastName || 'NexusOS').slice(0, 50),
    billing_email: String(params.email || 'usuario@nexusos.app'),
    redirect_to: String(params.redirectTo),
    notify_url: String(params.notifyUrl),
    cancel_url: String(params.cancelUrl),
    type: 'nodejs',
    items: [
      {
        name: String(params.itemName || 'Nexus_OS_VIP').replace(/\s+/g, '_'),
        qty: '1',
        price: Number(params.amount).toFixed(2),
      },
    ],
  };

  // 1. Ordenar llaves y construir query string canónica
  const sortedPayload = sortKeysRecursive(payload);
  const queryString = httpBuildQuery(sortedPayload);

  // 2. Generar firma HMAC-SHA256 con PAYERURL_SECRET_KEY
  const signature = crypto
    .createHmac('sha256', secretKey)
    .update(queryString)
    .digest('hex');

  // 3. Construir cabecera Authorization: Bearer base64(publicKey:signature)
  const authStr = Buffer.from(`${publicKey}:${signature}`).toString('base64');

  // 4. Enviar petición POST oficial a PayerURL
  const response = await fetch(PAYERURL_ENDPOINT, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
      Authorization: `Bearer ${authStr}`,
      Accept: 'application/json',
    },
    body: queryString,
  });

  const rawText = await response.text();
  let data;
  try {
    data = JSON.parse(rawText);
  } catch {
    throw new Error(`Respuesta no válida de PayerURL (HTTP ${response.status}): ${rawText.slice(0, 200)}`);
  }

  // PayerURL devuelve el enlace de pago en "redirectTO"
  const redirectUrl = data?.redirectTO || data?.redirectUrl || '';
  if (!response.ok || !redirectUrl) {
    const detail = data?.message || data?.error || rawText.slice(0, 200);
    throw new Error(`PayerURL rechazó la creación del pago (HTTP ${response.status}): ${detail}`);
  }

  return {
    redirectUrl,
    raw: data,
  };
}
