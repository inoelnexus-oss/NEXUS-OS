/**
 * ============================================================================
 * BLOQUE 3: APPWRITE FUNCTION - VERIFICAR WEBHOOK DE PAYERURL Y ACTIVAR VIP
 * ============================================================================
 * REGLAS CRÍTICAS DE SEGURIDAD Y PROTOCOLO:
 *  1) Esta función tiene permiso "execute: ['any']" porque PayerURL la llama
 *     directamente desde sus servidores cuando detecta el pago USDT BEP-20.
 *  2) SIEMPRE devuelve HTTP 200, incluso si la firma falla o hay un error.
 *     El resultado real va en el JSON:
 *       - {"status": 2040} -> Firma válida y VIP activado (o ya acreditado).
 *       - {"status": 2030} -> Firma HMAC / Public Key inválida (NO activa VIP).
 *       - {"status": 2050} -> Faltan datos, orden no existe o error interno.
 *       - {"status": 20000} -> Pago cancelado.
 *     Si devolviéramos HTTP 400 o 500, PayerURL reintentaría el webhook sin parar.
 *  3) Solo esta Function (lado servidor) puede cambiar esVIP = true en Appwrite.
 */

import { Client, Databases, Permission, Query, Role } from 'node-appwrite';
import { processPayerUrlWebhook } from './webhookProcessor.js';

function getHeaderCaseInsensitive(headers = {}, target) {
  const lower = target.toLowerCase();
  for (const [k, v] of Object.entries(headers || {})) {
    if (k.toLowerCase() === lower) return v;
  }
  return '';
}

export default async ({ req, res, log, error }) => {
  return processPayerUrlWebhook({
    req,
    res,
    log,
    error,
    Query,
    Permission,
    Role,
    getDatabases: async () => {
      const dynamicKey =
        getHeaderCaseInsensitive(req.headers, 'x-appwrite-key') ||
        process.env.APPWRITE_API_KEY;
      const endpoint =
        process.env.APPWRITE_FUNCTION_API_ENDPOINT || 'https://cloud.appwrite.io/v1';
      const projectId = process.env.APPWRITE_FUNCTION_PROJECT_ID;

      if (!projectId || !dynamicKey) {
        error('Falta APPWRITE_FUNCTION_PROJECT_ID o x-appwrite-key.');
        return null;
      }

      const client = new Client()
        .setEndpoint(endpoint)
        .setProject(projectId)
        .setKey(dynamicKey);
      return new Databases(client);
    },
  });
};
