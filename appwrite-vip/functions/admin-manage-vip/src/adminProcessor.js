/**
 * ============================================================================
 * PANEL NIVEL DIOS (∞): GESTIÓN GRATUITA DE NEXUS VIP POR ID
 * ============================================================================
 * Autorización estricta en servidor:
 *   Solo las cuentas cuya dirección de correo en Appwrite Auth pertenezca a:
 *     - yeusatorres78@gmail.com
 *     - inoelnexus@gmail.com
 *     - inoelnexus2@gmail.com
 *   pueden consultar, otorgar o revocar Nexus VIP sin costo y por cualquier
 *   duración (7 días, 30 días, 90 días, 1 año o Permanente ∞).
 */

export const DATABASE_ID = 'vip_db';
export const USERS_COLLECTION_ID = 'users';

export const GOD_MODE_EMAILS = Object.freeze([
  'yeusatorres78@gmail.com',
  'inoelnexus@gmail.com',
  'inoelnexus2@gmail.com',
]);

export function normalizeEmail(email) {
  return String(email || '').trim().toLowerCase();
}

export function isGodModeEmail(email) {
  const clean = normalizeEmail(email);
  return clean.length > 0 && GOD_MODE_EMAILS.includes(clean);
}

function getHeaderCaseInsensitive(headers = {}, target) {
  const lower = target.toLowerCase();
  for (const [k, v] of Object.entries(headers || {})) {
    if (k.toLowerCase() === lower) return v;
  }
  return '';
}

function parseBody(req) {
  if (req?.bodyJson && typeof req.bodyJson === 'object') {
    return req.bodyJson;
  }
  if (typeof req?.bodyText === 'string' && req.bodyText.trim()) {
    try {
      return JSON.parse(req.bodyText);
    } catch {
      return {};
    }
  }
  if (typeof req?.body === 'string' && req.body.trim()) {
    try {
      return JSON.parse(req.body);
    } catch {
      return {};
    }
  }
  return {};
}

async function resolveTargetAccount({ targetQuery, databases, usersService, Query }) {
  const q = String(targetQuery || '').trim();
  if (!q) return null;

  const upperCode = q.toUpperCase();
  const lowerEmail = normalizeEmail(q);

  // 1. Buscar en vip_db.users por userId exacto
  try {
    const doc = await databases.getDocument(DATABASE_ID, USERS_COLLECTION_ID, q);
    if (doc) {
      let authEmail = doc.email || '';
      if (!authEmail && usersService?.get) {
        try {
          const acc = await usersService.get(doc.userId || doc.$id);
          authEmail = normalizeEmail(acc?.email);
        } catch {
          // ignore if deleted in auth
        }
      }
      return {
        userId: doc.userId || doc.$id,
        email: authEmail,
        profileCode: doc.profileCode || '',
        doc,
      };
    }
  } catch (err) {
    if (!err || err.code !== 404) throw err;
  }

  // 2. Buscar en vip_db.users por profileCode (ej. NX-A1B2C3)
  if (upperCode.startsWith('NX-') || upperCode.length <= 32) {
    try {
      const byCode = await databases.listDocuments(DATABASE_ID, USERS_COLLECTION_ID, [
        Query.equal('profileCode', upperCode),
        Query.limit(1),
      ]);
      if (byCode.documents && byCode.documents.length > 0) {
        const doc = byCode.documents[0];
        return {
          userId: doc.userId || doc.$id,
          email: doc.email || '',
          profileCode: doc.profileCode || upperCode,
          doc,
        };
      }
    } catch {
      // fallback if index isn't created yet
    }
  }

  // 3. Buscar en vip_db.users por email
  if (lowerEmail.includes('@')) {
    try {
      const byEmail = await databases.listDocuments(DATABASE_ID, USERS_COLLECTION_ID, [
        Query.equal('email', lowerEmail),
        Query.limit(1),
      ]);
      if (byEmail.documents && byEmail.documents.length > 0) {
        const doc = byEmail.documents[0];
        return {
          userId: doc.userId || doc.$id,
          email: doc.email || lowerEmail,
          profileCode: doc.profileCode || '',
          doc,
        };
      }
    } catch {
      // fallback to Appwrite Auth
    }
  }

  // 4. Buscar directamente en Appwrite Auth Users (para usuarios que aún no han abierto VIP)
  if (usersService) {
    try {
      const acc = await usersService.get(q);
      if (acc && acc.$id) {
        return {
          userId: acc.$id,
          email: normalizeEmail(acc.email),
          profileCode: '',
          doc: null,
        };
      }
    } catch {
      // try email lookup in Auth
    }

    if (lowerEmail.includes('@') && typeof usersService.list === 'function') {
      try {
        const list = await usersService.list([Query.equal('email', lowerEmail), Query.limit(1)]);
        if (list.users && list.users.length > 0) {
          const acc = list.users[0];
          let existingDoc = null;
          try {
            existingDoc = await databases.getDocument(DATABASE_ID, USERS_COLLECTION_ID, acc.$id);
          } catch {
            existingDoc = null;
          }
          return {
            userId: acc.$id,
            email: normalizeEmail(acc.email),
            profileCode: existingDoc?.profileCode || '',
            doc: existingDoc,
          };
        }
      } catch {
        // ignore
      }
    }
  }

  return null;
}

function summarizeDoc(target) {
  const doc = target.doc || {};
  const expIso = doc.vipExpiresAt || null;
  const expMs = expIso ? Date.parse(expIso) : NaN;
  const expired = Number.isFinite(expMs) && expMs <= Date.now();
  const effectiveVip = doc.esVIP === true && !expired;
  return {
    userId: target.userId,
    email: target.email || doc.email || '',
    profileCode: target.profileCode || doc.profileCode || '',
    esVIP: effectiveVip,
    rawEsVIP: doc.esVIP === true,
    vipPlan: doc.vipPlan || 'Nexus VIP',
    vipExpiresAt: expIso,
    grantedByAdmin: doc.grantedByAdmin || '',
    vipUpdatedAt: doc.vipUpdatedAt || null,
  };
}

export async function processAdminManageVip({
  req,
  res,
  log = console.log,
  error = console.error,
  getServices,
  Query,
  Permission,
  Role,
}) {
  try {
    if (req.method !== 'POST') {
      return res.json({ ok: false, error: 'Método no permitido. Usa POST.' }, 405);
    }

    const callerId = String(getHeaderCaseInsensitive(req.headers, 'x-appwrite-user-id') || '').trim();
    if (!callerId) {
      return res.json({ ok: false, error: 'Debes iniciar sesión en Appwrite.' }, 401);
    }

    const services = await getServices();
    if (!services || !services.databases || !services.usersService) {
      return res.json({ ok: false, error: 'Configuración incompleta del servidor Appwrite.' }, 500);
    }

    const { databases, usersService } = services;
    const callerAccount = await usersService.get(callerId);
    const callerEmail = normalizeEmail(callerAccount?.email);

    if (!isGodModeEmail(callerEmail)) {
      error(`Acceso denegado a Panel Nivel Dios para callerId=${callerId} email=${callerEmail}`);
      return res.json(
        {
          ok: false,
          error: 'Acceso restringido: solo las cuentas Nivel Dios (∞) pueden gestionar VIP sin costo.',
        },
        403
      );
    }

    const body = parseBody(req);
    const action = String(body.action || 'lookup').trim().toLowerCase();

    if (action === 'list') {
      const resList = await databases.listDocuments(DATABASE_ID, USERS_COLLECTION_ID, [
        Query.equal('esVIP', true),
        Query.limit(25),
      ]);
      const items = (resList.documents || []).map((doc) =>
        summarizeDoc({
          userId: doc.userId || doc.$id,
          email: doc.email || '',
          profileCode: doc.profileCode || '',
          doc,
        })
      );
      return res.json({ ok: true, godMode: true, callerEmail, items }, 200);
    }

    const targetId = String(body.targetId || body.userId || '').trim();
    if (!targetId) {
      return res.json(
        { ok: false, error: 'Ingresa el ID de usuario (Appwrite ID, NX-... o correo).' },
        400
      );
    }

    const target = await resolveTargetAccount({
      targetQuery: targetId,
      databases,
      usersService,
      Query,
    });

    if (!target) {
      return res.json(
        {
          ok: true,
          found: false,
          godMode: true,
          message: `No se encontró ninguna cuenta para "${targetId}".`,
        },
        200
      );
    }

    if (action === 'lookup') {
      return res.json(
        {
          ok: true,
          found: true,
          godMode: true,
          target: summarizeDoc(target),
        },
        200
      );
    }

    const nowMs = Date.now();
    const nowIso = new Date(nowMs).toISOString();

    if (action === 'grant') {
      const rawDur = body.durationDays;
      const isPermanent =
        rawDur === null ||
        rawDur === undefined ||
        rawDur === '' ||
        String(rawDur).trim().toLowerCase() === 'permanent' ||
        String(rawDur).trim().toLowerCase() === 'infinite' ||
        Number(rawDur) <= 0;

      let durationDays = 0;
      let vipExpiresAt = null;
      if (!isPermanent) {
        durationDays = Math.min(3650, Math.max(1, Math.round(Number(rawDur))));
        vipExpiresAt = new Date(nowMs + durationDays * 24 * 60 * 60 * 1000).toISOString();
      }

      const patch = {
        esVIP: true,
        vipPlan: 'Nexus VIP',
        vipExpiresAt,
        grantedByAdmin: callerEmail,
        vipUpdatedAt: nowIso,
      };
      if (target.email) patch.email = target.email;
      if (target.profileCode) patch.profileCode = target.profileCode;

      let updatedDoc;
      if (target.doc) {
        updatedDoc = await databases.updateDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          target.userId,
          patch
        );
      } else {
        updatedDoc = await databases.createDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          target.userId,
          {
            userId: target.userId,
            ...patch,
          },
          [Permission.read(Role.user(target.userId))]
        );
      }

      const durLabel = vipExpiresAt ? `${durationDays} días` : 'Permanente (∞)';
      log(`Nivel Dios (${callerEmail}) otorgó Nexus VIP gratis a ${target.userId} [${durLabel}]`);

      return res.json(
        {
          ok: true,
          found: true,
          godMode: true,
          durationDays: vipExpiresAt ? durationDays : 0,
          target: summarizeDoc({ ...target, doc: updatedDoc }),
          message: `Nexus VIP activado gratis (${durLabel}) para ${target.email || target.userId}.`,
        },
        200
      );
    }

    if (action === 'revoke') {
      const patch = {
        esVIP: false,
        vipExpiresAt: null,
        grantedByAdmin: callerEmail,
        vipUpdatedAt: nowIso,
      };
      let updatedDoc;
      if (target.doc) {
        updatedDoc = await databases.updateDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          target.userId,
          patch
        );
      } else {
        updatedDoc = await databases.createDocument(
          DATABASE_ID,
          USERS_COLLECTION_ID,
          target.userId,
          {
            userId: target.userId,
            vipPlan: 'Nexus VIP',
            ...patch,
          },
          [Permission.read(Role.user(target.userId))]
        );
      }

      log(`Nivel Dios (${callerEmail}) revocó Nexus VIP de ${target.userId}`);

      return res.json(
        {
          ok: true,
          found: true,
          godMode: true,
          target: summarizeDoc({ ...target, doc: updatedDoc }),
          message: `Nexus VIP revocado para ${target.email || target.userId}.`,
        },
        200
      );
    }

    return res.json({ ok: false, error: `Acción no soportada: ${action}` }, 400);
  } catch (err) {
    error(`Error en admin-manage-vip: ${err?.message || err}`);
    return res.json(
      { ok: false, error: err?.message || 'Error interno en Panel Nivel Dios.' },
      500
    );
  }
}
