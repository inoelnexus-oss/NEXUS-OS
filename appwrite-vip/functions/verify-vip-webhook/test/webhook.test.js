import test from 'node:test';
import assert from 'node:assert/strict';
import { processPayerUrlWebhook } from '../src/webhookProcessor.js';
import { buildPayerUrlAuthStr } from '../src/verifySignature.js';

const PUBLIC_KEY = 'pub_test_nexus_123';
const SECRET_KEY = 'sec_test_nexus_456';

const FakeQuery = {
  equal: (field, val) => `equal(${field},${val})`,
  limit: (n) => `limit(${n})`,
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

function makeMockDb({ initialOrder, initialUser }) {
  const orders = initialOrder ? [structuredClone(initialOrder)] : [];
  const users = initialUser ? [structuredClone(initialUser)] : [];

  return {
    orders,
    users,
    async listDocuments(dbId, colId, queries) {
      if (colId === 'vip_orders') {
        const eq = queries.find((q) => String(q).startsWith('equal(orderId,'));
        const wanted = eq ? eq.slice('equal(orderId,'.length, -1) : null;
        const target = wanted ? orders.filter((o) => o.orderId === wanted) : orders;
        return { documents: target };
      }
      return { documents: [] };
    },
    async updateDocument(dbId, colId, docId, patch) {
      const list = colId === 'vip_orders' ? orders : users;
      const found = list.find((d) => d.$id === docId);
      if (!found) {
        const err = new Error('Not found');
        err.code = 404;
        throw err;
      }
      Object.assign(found, patch);
      return found;
    },
    async createDocument(dbId, colId, docId, data) {
      const doc = { $id: docId, ...data };
      if (colId === 'users') users.push(doc);
      else orders.push(doc);
      return doc;
    },
  };
}

test('Bloque 3: firma HMAC válida activa esVIP=true y responde HTTP 200 con status 2040', async () => {
  process.env.PAYERURL_PUBLIC_KEY = PUBLIC_KEY;
  process.env.PAYERURL_SECRET_KEY = SECRET_KEY;

  const mockDb = makeMockDb({
    initialOrder: {
      $id: 'doc_ord_1',
      orderId: 'VIP1700001',
      userId: 'user_abc',
      status: 'pending',
      amount: 0.1,
    },
    initialUser: {
      $id: 'user_abc',
      userId: 'user_abc',
      esVIP: false,
    },
  });

  const payload = {
    order_id: 'VIP1700001',
    transaction_id: '0xabc123def456',
    status_code: '2040',
    received_coin_amount: '0.10',
    coin_name: 'USDT',
  };

  const authStr = buildPayerUrlAuthStr({
    publicKey: PUBLIC_KEY,
    secretKey: SECRET_KEY,
    body: payload,
  });

  const res = makeMockRes();
  await processPayerUrlWebhook({
    req: {
      method: 'POST',
      headers: { authorization: `Bearer ${authStr}` },
      bodyJson: payload,
    },
    res,
    log: () => {},
    error: () => {},
    getDatabases: async () => mockDb,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(res.statusCode, 200);
  assert.equal(res.payload.status, 2040);
  assert.equal(res.payload.ok, true);
  assert.equal(mockDb.users[0].esVIP, true);
  assert.equal(mockDb.orders[0].status, 'paid');
  assert.equal(mockDb.orders[0].transactionId, '0xabc123def456');
});

test('Bloque 3: firma HMAC inválida devuelve HTTP 200 con status 2030 y NO activa VIP', async () => {
  process.env.PAYERURL_PUBLIC_KEY = PUBLIC_KEY;
  process.env.PAYERURL_SECRET_KEY = SECRET_KEY;

  const mockDb = makeMockDb({
    initialOrder: {
      $id: 'doc_ord_2',
      orderId: 'VIP1700002',
      userId: 'user_xyz',
      status: 'pending',
      amount: 5.0,
    },
    initialUser: {
      $id: 'user_xyz',
      userId: 'user_xyz',
      esVIP: false,
    },
  });

  const res = makeMockRes();
  await processPayerUrlWebhook({
    req: {
      method: 'POST',
      headers: { authorization: 'Bearer aW52YWxpZDpzaWc=' },
      bodyJson: {
        order_id: 'VIP1700002',
        transaction_id: '0xfake',
        status_code: '2040',
      },
    },
    res,
    log: () => {},
    error: () => {},
    getDatabases: async () => mockDb,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(res.statusCode, 200);
  assert.equal(res.payload.status, 2030);
  assert.equal(res.payload.ok, false);
  assert.equal(mockDb.users[0].esVIP, false);
  assert.equal(mockDb.orders[0].status, 'pending');
});

test('Bloque 3: cuerpo form-urlencoded con body.authStr funciona e idempotencia responde 2040', async () => {
  process.env.PAYERURL_PUBLIC_KEY = PUBLIC_KEY;
  process.env.PAYERURL_SECRET_KEY = SECRET_KEY;

  const mockDb = makeMockDb({
    initialOrder: {
      $id: 'doc_ord_3',
      orderId: 'VIP1700003',
      userId: 'user_form',
      status: 'pending',
      amount: 0.1,
    },
    initialUser: {
      $id: 'user_form',
      userId: 'user_form',
      esVIP: false,
    },
  });

  const rawFields = {
    order_id: 'VIP1700003',
    transaction_id: '0xtx999',
    status_code: '2040',
  };
  const authStr = buildPayerUrlAuthStr({
    publicKey: PUBLIC_KEY,
    secretKey: SECRET_KEY,
    body: rawFields,
  });

  const formBody = new URLSearchParams({ ...rawFields, authStr }).toString();

  const res1 = makeMockRes();
  await processPayerUrlWebhook({
    req: {
      method: 'POST',
      headers: {},
      bodyText: formBody,
    },
    res: res1,
    log: () => {},
    error: () => {},
    getDatabases: async () => mockDb,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(res1.statusCode, 200);
  assert.equal(res1.payload.status, 2040);
  assert.equal(mockDb.users[0].esVIP, true);

  const res2 = makeMockRes();
  await processPayerUrlWebhook({
    req: {
      method: 'POST',
      headers: { authorization: `Bearer ${authStr}` },
      bodyJson: rawFields,
    },
    res: res2,
    log: () => {},
    error: () => {},
    getDatabases: async () => mockDb,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(res2.statusCode, 200);
  assert.equal(res2.payload.status, 2040);
  assert.equal(res2.payload.alreadyProcessed, true);
});

test('E2E Nexus VIP (7.00 USDT BEP-20): crea factura PayerURL, recibe webhook HMAC y desbloquea esVIP=true automáticamente', async () => {
  process.env.PAYERURL_PUBLIC_KEY = PUBLIC_KEY;
  process.env.PAYERURL_SECRET_KEY = SECRET_KEY;

  const { createPayerUrlPayment } = await import('../../create-vip-payment/src/payerurl.js');

  const userId = 'nexus_user_7usdt';
  const orderId = `VIP7USDT_${Date.now()}`;
  const mockDb = makeMockDb({
    initialOrder: null,
    initialUser: {
      $id: userId,
      userId,
      esVIP: false,
    },
  });

  // 1. El servidor registra la orden pendiente en vip_orders por 7.00 USDT BEP-20 (esVIP sigue false)
  await mockDb.createDocument('vip_db', 'vip_orders', 'doc_ord_7usdt', {
    orderId,
    userId,
    status: 'pending',
    amount: 7.0,
    currency: 'USDT',
    network: 'BEP20',
  });
  assert.equal(mockDb.users[0].esVIP, false);

  // 2. Simulamos respuesta real de PayerURL API v2 al crear factura de 7.00 USDT
  const origFetch = globalThis.fetch;
  let capturedAuth = '';
  let capturedBody = '';
  globalThis.fetch = async (url, init) => {
    assert.equal(url, 'https://api-v2.payerurl.com/api/payment');
    capturedAuth = init.headers.Authorization;
    capturedBody = init.body;
    return new Response(
      JSON.stringify({
        redirectTO: `https://checkout.payerurl.com/pay/${orderId}?coin=USDT&network=BEP20&amount=7.00`,
      }),
      { status: 200, headers: { 'Content-Type': 'application/json' } }
    );
  };

  let checkout;
  try {
    checkout = await createPayerUrlPayment(
      { publicKey: PUBLIC_KEY, secretKey: SECRET_KEY },
      {
        orderId,
        amount: 7.0,
        currency: 'usd',
        firstName: 'Carlos',
        lastName: 'Nexus',
        email: 'carlos@nexusos.app',
        redirectTo: 'https://cloud.appwrite.io',
        notifyUrl: 'https://verify-vip.appwrite.global/',
        cancelUrl: 'https://cloud.appwrite.io',
        itemName: 'Nexus_VIP_7USDT_Mes',
      }
    );
  } finally {
    globalThis.fetch = origFetch;
  }

  assert.ok(checkout.redirectUrl.includes(orderId));
  assert.ok(capturedAuth.startsWith('Bearer '));
  assert.ok(capturedBody.includes('amount=7.00'));
  assert.ok(capturedBody.includes('Nexus_VIP_7USDT_Mes'));
  assert.equal(mockDb.users[0].esVIP, false, 'Antes del pago real, esVIP debe permanecer en false');

  // 3. PayerURL envía el webhook firmado tras confirmar 7.00 USDT BEP-20 en blockchain BSC
  const webhookPayload = {
    order_id: orderId,
    transaction_id: '0x998877665544332211bep20usdt700',
    status_code: '2040',
    received_coin_amount: '7.00',
    coin_name: 'USDT',
    network: 'BEP20',
  };
  const authStr = buildPayerUrlAuthStr({
    publicKey: PUBLIC_KEY,
    secretKey: SECRET_KEY,
    body: webhookPayload,
  });

  const webhookRes = makeMockRes();
  await processPayerUrlWebhook({
    req: {
      method: 'POST',
      headers: { authorization: `Bearer ${authStr}` },
      bodyJson: webhookPayload,
    },
    res: webhookRes,
    log: () => {},
    error: () => {},
    getDatabases: async () => mockDb,
    Query: FakeQuery,
    Permission: FakePermission,
    Role: FakeRole,
  });

  assert.equal(webhookRes.statusCode, 200);
  assert.equal(webhookRes.payload.status, 2040);
  assert.equal(webhookRes.payload.ok, true);
  assert.equal(webhookRes.payload.plan, 'Nexus VIP');
  assert.equal(webhookRes.payload.recipientWallet, '0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca');
  assert.ok(webhookRes.payload.vipExpiresAt);
  assert.equal(mockDb.orders[0].status, 'paid');
  assert.equal(mockDb.orders[0].transactionId, '0x998877665544332211bep20usdt700');
  assert.equal(mockDb.users[0].esVIP, true, 'Al recibir el webhook de 7.00 USDT válido, esVIP debe pasar automáticamente a true');
  assert.equal(mockDb.users[0].vipPlan, 'Nexus VIP');
});

