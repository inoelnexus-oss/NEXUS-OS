/**
 * ============================================================================
 * APPWRITE FUNCTION: ADMIN-MANAGE-VIP (PANEL NIVEL DIOS ∞)
 * ============================================================================
 * Permite únicamente a las 3 cuentas Nivel Dios otorgar o revocar Nexus VIP
 * gratis a cualquier usuario por su ID, código NX-XXXXXX o correo, eligiendo
 * la duración exacta (7 días, 30 días, 90 días, 1 año o Permanente ∞).
 */

import { Client, Databases, Permission, Query, Role, Users } from 'node-appwrite';
import { processAdminManageVip } from './adminProcessor.js';

function getHeaderCaseInsensitive(headers = {}, target) {
  const lower = target.toLowerCase();
  for (const [k, v] of Object.entries(headers || {})) {
    if (k.toLowerCase() === lower) return v;
  }
  return '';
}

export default async ({ req, res, log, error }) => {
  return processAdminManageVip({
    req,
    res,
    log,
    error,
    Query,
    Permission,
    Role,
    getServices: async () => {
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

      return {
        databases: new Databases(client),
        usersService: new Users(client),
      };
    },
  });
};
