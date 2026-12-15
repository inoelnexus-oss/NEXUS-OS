import test from 'node:test';
import assert from 'node:assert/strict';
import { processAdminManageVip, isGodModeEmail } from '../src/adminProcessor.js';

const FakeQuery = {
  equal: (field, val) => ({ field, val }),
  limit: (n) => ({ limit: n }),
};
const FakePermission = { read: (r) => `read(${r})` };
const FakeRole = { user: (id) => `user:${id}` };

function makeMockRes() {
  return {
    statusCode: null,
    payload: null,
    json(data, status = 200) {
      this.payload = data;
      this.statusCode = status;
      return { status, data };
    },
  };
}

function makeMockServices({ accounts = [], initialDocs = [] }) {
  const docs = initialDocs.map((d) => structuredClone(d));
  return {
    docs,
    usersService: {
      async get(id) {
        const found = accounts.find((a) => a.$id === id);
        if (!found) {
          const e = new Error('User not found');
          e.code = 404;
          throw e;
        }
        return found;
      },
      async list(queries = []) {
        const eqEmail = queries.find((q) => q.field === 'email')?.val;
        const filtered = eqEmail
          ? accounts.filter((a) => String(a.email || '').toLowerCase() === eqEmail)
          : accounts;
        return { users: filtered };
      },
    },
    databases: {
      async getDocument(dbId, colId, docId) {
        const found = docs.find((d) => d.$id === docId);
        if (!found) {
          const e = new Error('Doc not found');
          e.code = 404;
          throw e;
        }
        return found;
      },
      async listDocuments(dbId, colId, queries = []) {
        let out = [...docs];
        for (const q of queries) {
          if (q.field) {
            out = out.filter((d) => d[q.field] === q.val);
          }
        }
        return { documents: out };
      },
      async createDocument(dbId, colId, docId, data) {
        const doc = { $id: docId, ...data };
        docs.push(doc);
        return doc;
      },
      async updateDocument(dbId, colId, docId, patch) {
        const found = docs.find((d) => d.$id === docId);
        if (!found) {
          const e = new Error('Doc not found');
          e.code = 404;
          throw e;
        }
        Object.assign(found, patch);
        return found;
      },
    },
  };
}

test('Nivel Dios (∞) reconoce exactamente los 3 correos autorizados (case-insensitive)', () => {
  assert.equal(isGodModeEmail('Yeusatorres78@gmail.com'), true);
  assert.equal(isGodModeEmail(' Inoelnexus@gmail.com '), true);
  assert.equal(isGodModeEmail('INOELNEXUS2@GMAIL.COM'), true);
  assert.equal(isGodModeEmail('usuario_normal@gmail.com'), false);
});

test('Bloquea con HTTP 403 a cualquier usuario que NO sea Nivel Dios (∞)', async () => {
  const services = makeMockServices({
    accounts: [
      { $id: 'user_regular', email: 'normal@gmail.com' },
      { $id: 'user_target', email: 'objetivo@gmail.com' },
    ],
  });
  const res = makeMockRes();
  await processAdminManageVip({
    req: {
      method: 'POST',
      headers: { 'x-appwrite-user-id': 'user_regular' },
      bodyJson: { action: 'grant', targetId: 'user_target', durationDays: 30 },
    },
    res,
    log: () => {},
    error: () => {},
    getServices: async () => services,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(res.statusCode, 403);
  assert.equal(res.payload.ok, false);
  assert.equal(services.docs.length, 0);
});

test('Nivel Dios otorga VIP gratis por días (30d), permanente (∞) por NX-code y luego revoca', async () => {
  const services = makeMockServices({
    accounts: [
      { $id: 'god_1', email: 'Yeusatorres78@gmail.com' },
      { $id: 'u_100', email: 'fan@nexus.app' },
      { $id: 'u_200', email: 'amigo@nexus.app' },
    ],
    initialDocs: [
      {
        $id: 'u_200',
        userId: 'u_200',
        email: 'amigo@nexus.app',
        profileCode: 'NX-99AABB',
        esVIP: false,
      },
    ],
  });

  // 1. Otorgar 30 días gratis a u_100 (sin documento previo en vip_db.users)
  const grantRes = makeMockRes();
  await processAdminManageVip({
    req: {
      method: 'POST',
      headers: { 'x-appwrite-user-id': 'god_1' },
      bodyJson: { action: 'grant', targetId: 'u_100', durationDays: 30 },
    },
    res: grantRes,
    log: () => {},
    error: () => {},
    getServices: async () => services,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(grantRes.statusCode, 200);
  assert.equal(grantRes.payload.ok, true);
  assert.equal(grantRes.payload.target.esVIP, true);
  assert.equal(grantRes.payload.target.grantedByAdmin, 'yeusatorres78@gmail.com');
  assert.ok(grantRes.payload.target.vipExpiresAt);

  // 2. Otorgar VIP permanente (∞) buscando por profileCode NX-99AABB
  const permRes = makeMockRes();
  await processAdminManageVip({
    req: {
      method: 'POST',
      headers: { 'x-appwrite-user-id': 'god_1' },
      bodyJson: { action: 'grant', targetId: 'NX-99AABB', durationDays: 0 },
    },
    res: permRes,
    log: () => {},
    error: () => {},
    getServices: async () => services,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(permRes.statusCode, 200);
  assert.equal(permRes.payload.target.esVIP, true);
  assert.equal(permRes.payload.target.vipExpiresAt, null);

  // 3. Revocar VIP de u_100
  const revokeRes = makeMockRes();
  await processAdminManageVip({
    req: {
      method: 'POST',
      headers: { 'x-appwrite-user-id': 'god_1' },
      bodyJson: { action: 'revoke', targetId: 'u_100' },
    },
    res: revokeRes,
    log: () => {},
    error: () => {},
    getServices: async () => services,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(revokeRes.statusCode, 200);
  assert.equal(revokeRes.payload.target.esVIP, false);
});
