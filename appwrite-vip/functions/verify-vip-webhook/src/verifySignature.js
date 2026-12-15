/**
 * ============================================================================
 * BLOQUE 3: VERIFICADOR DE FIRMA HMAC-SHA256 PARA WEBHOOKS DE PAYERURL
 * ============================================================================
 * Implementación oficial según la documentación de PayerURL:
 *  - PayerURL envía una firma en:
 *      Header "Authorization: Bearer <base64(publicKey:hmacHex)>"
 *    o como respaldo en el campo del cuerpo "authStr".
 *  - Al decodificar Base64 se obtiene "publicKeyRecibida:firmaHex".
 *  - Se ordenan alfabéticamente las llaves del cuerpo (ksort recursivo),
 *    excluyendo "authStr", se serializan estilo http_build_query y se calcula
 *    HMAC-SHA256 con PAYERURL_SECRET_KEY.
 *  - Comparamos tanto la Public Key como la firma usando crypto.timingSafeEqual
 *    para evitar ataques de tiempo (timing attacks).
 */

import crypto from 'node:crypto';

export function sortKeysRecursive(input) {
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

function timingSafeEqualUtf8(a, b) {
  const bufA = Buffer.from(String(a), 'utf8');
  const bufB = Buffer.from(String(b), 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

/**
 * Parsea un cuerpo application/x-www-form-urlencoded (incluyendo claves simples
 * y anotación tipo items[0][name]) o JSON proveniente de Appwrite req.
 */
export function parseWebhookBody(req) {
  if (req?.bodyJson && typeof req.bodyJson === 'object' && Object.keys(req.bodyJson).length > 0) {
    return req.bodyJson;
  }

  const rawText = typeof req?.bodyText === 'string'
    ? req.bodyText
    : (typeof req?.body === 'string' ? req.body : '');

  if (req?.body && typeof req.body === 'object' && !req.bodyText) {
    return req.body;
  }

  const trimmed = rawText.trim();
  if (!trimmed) return {};

  if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
    try {
      const parsed = JSON.parse(trimmed);
      if (parsed && typeof parsed === 'object') return parsed;
    } catch {
      // Continuamos al parser urlencoded
    }
  }

  const params = new URLSearchParams(trimmed);
  const result = {};
  for (const [rawKey, value] of params.entries()) {
    const bracketParts = rawKey.match(/^([^\[]+)((?:\[[^\]]*\])+)$/);
    if (!bracketParts) {
      result[rawKey] = value;
      continue;
    }
    const rootKey = bracketParts[1];
    const segments = [...bracketParts[2].matchAll(/\[([^\]]*)\]/g)].map((m) => m[1]);
    let cursor = result;
    let currentKey = rootKey;

    for (let i = 0; i < segments.length; i++) {
      const nextSeg = segments[i];
      const shouldBeArray = /^\d+$/.test(nextSeg);
      if (cursor[currentKey] === undefined || typeof cursor[currentKey] !== 'object') {
        cursor[currentKey] = shouldBeArray ? [] : {};
      }
      cursor = cursor[currentKey];
      currentKey = shouldBeArray ? Number(nextSeg) : nextSeg;
    }
    cursor[currentKey] = value;
  }
  return result;
}

/**
 * Genera el valor Authorization/authStr compatible con PayerURL (útil también en tests).
 */
export function buildPayerUrlAuthStr({ publicKey, secretKey, body }) {
  const cleanBody = { ...(body || {}) };
  delete cleanBody.authStr;
  const sorted = sortKeysRecursive(cleanBody);
  const queryString = httpBuildQuery(sorted);
  const signature = crypto
    .createHmac('sha256', secretKey)
    .update(queryString)
    .digest('hex');
  return Buffer.from(`${publicKey}:${signature}`).toString('base64');
}

/**
 * Verifica la autenticidad HMAC-SHA256 de una notificación de PayerURL.
 * @returns {{ valid: boolean, reason: string }}
 */
export function verifyPayerUrlWebhook({
  authorization = '',
  authStr = '',
  body = {},
  publicKey = '',
  secretKey = '',
}) {
  if (!publicKey || !secretKey) {
    return { valid: false, reason: 'Faltan PAYERURL_PUBLIC_KEY o PAYERURL_SECRET_KEY en el servidor.' };
  }

  let token = '';
  const authHeader = String(authorization || '').trim();
  if (/^Bearer\s+/i.test(authHeader)) {
    token = authHeader.replace(/^Bearer\s+/i, '').trim();
  } else if (authStr) {
    token = String(authStr).trim();
  } else if (body && typeof body.authStr === 'string') {
    token = body.authStr.trim();
  }

  if (!token) {
    return { valid: false, reason: 'Falta cabecera Authorization Bearer o authStr.' };
  }

  let decoded;
  try {
    decoded = Buffer.from(token, 'base64').toString('utf8');
  } catch {
    return { valid: false, reason: 'authStr no tiene formato Base64 válido.' };
  }

  const colonIdx = decoded.indexOf(':');
  if (colonIdx <= 0) {
    return { valid: false, reason: 'authStr decodificado no contiene publicKey:signature.' };
  }

  const receivedPublicKey = decoded.slice(0, colonIdx);
  const receivedSignature = decoded.slice(colonIdx + 1).trim().toLowerCase();

  if (!timingSafeEqualUtf8(receivedPublicKey, publicKey)) {
    return { valid: false, reason: 'Public Key de PayerURL no coincide.' };
  }

  // Construimos la cadena canónica exactamente igual que al firmar
  const cleanBody = { ...(body || {}) };
  delete cleanBody.authStr;

  const sortedBody = sortKeysRecursive(cleanBody);
  const canonicalQuery = httpBuildQuery(sortedBody);
  const expectedSignature = crypto
    .createHmac('sha256', secretKey)
    .update(canonicalQuery)
    .digest('hex')
    .toLowerCase();

  if (!timingSafeEqualUtf8(receivedSignature, expectedSignature)) {
    return { valid: false, reason: 'Firma HMAC-SHA256 inválida.' };
  }

  return { valid: true, reason: 'Firma verificada correctamente.' };
}
