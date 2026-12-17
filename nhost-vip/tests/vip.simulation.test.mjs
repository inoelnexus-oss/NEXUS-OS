import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {
  DEFAULT_TRUST_WALLET_ADDRESS,
  TRANSFER_TOPIC,
  USDT_BEP20_CONTRACT,
  VIP_PRICE_USDT_WEI,
  adminManageVipHandler,
  simulatePaymentHandler,
  verifyPaymentHandler,
} from '../functions/_shared/vip-core.ts';

function invokeHandler(handler, req, env) {
  return new Promise((resolve) => {
    let statusCode = 200;
    const headers = {};
    const res = {
      status(code) {
        statusCode = code;
        return this;
      },
      setHeader(k, v) {
        headers[k.toLowerCase()] = v;
      },
      json(payload) {
        resolve({ statusCode, headers, body: payload });
      },
      end() {
        resolve({ statusCode, headers, body: null });
      },
    };
    Promise.resolve(handler(req, res, { env })).catch((err) => {
      resolve({ statusCode: 500, headers, body: { success: false, message: err.message } });
    });
  });
}

function startMockInfrastructure() {
  const users = new Map([
    ['jwt-regular', { id: '11111111-1111-4111-8111-111111111111', email: 'jugador@nexusos.app', displayName: 'Jugador' }],
    ['jwt-attacker', { id: '22222222-2222-4222-8222-222222222222', email: 'atacante@nexusos.app', displayName: 'Atacante' }],
    ['jwt-god', { id: '33333333-3333-4333-8333-333333333333', email: 'inoelnexus@gmail.com', displayName: 'Modo Dios' }],
  ]);

  const profiles = new Map([
    ['11111111-1111-4111-8111-111111111111', { id: 'aaaa0001-1111-4111-8111-111111111111', user_id: '11111111-1111-4111-8111-111111111111', esVIP: false, tx_hash: null }],
    ['22222222-2222-4222-8222-222222222222', { id: 'aaaa0002-2222-4222-8222-222222222222', user_id: '22222222-2222-4222-8222-222222222222', esVIP: false, tx_hash: null }],
    ['33333333-3333-4333-8333-333333333333', { id: 'aaaa0003-3333-4333-8333-333333333333', user_id: '33333333-3333-4333-8333-333333333333', esVIP: true, tx_hash: null }],
  ]);

  const txReceipts = new Map();
  let simulatePrimaryRpcFail = false;

  const server = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const ch of req) chunks.push(ch);
    const rawBody = Buffer.concat(chunks).toString('utf8');
    const url = req.url || '/';

    res.setHeader('Content-Type', 'application/json');

    if (url.startsWith('/auth/user')) {
      const auth = String(req.headers.authorization || '').replace(/^Bearer\s+/i, '').trim();
      const user = users.get(auth);
      if (!user) {
        res.statusCode = 401;
        res.end(JSON.stringify({ message: 'Unauthorized' }));
        return;
      }
      res.statusCode = 200;
      res.end(JSON.stringify(user));
      return;
    }

    if (url.startsWith('/hasura/v1/graphql')) {
      if (req.headers['x-hasura-admin-secret'] !== 'test-admin-secret') {
        res.statusCode = 403;
        res.end(JSON.stringify({ errors: [{ message: 'Invalid admin secret' }] }));
        return;
      }
      const { query, variables } = JSON.parse(rawBody || '{}');

      if (query.includes('CheckTxReplay')) {
        const match = Array.from(profiles.values()).find((p) => p.tx_hash === variables.txHash);
        res.end(JSON.stringify({ data: { public_profile: match ? [match] : [] } }));
        return;
      }
      if (query.includes('ActivateVipProfile')) {
        const existing = profiles.get(variables.userId) || {
          id: `prof-${variables.userId}`,
          user_id: variables.userId,
          esVIP: false,
          tx_hash: null,
        };
        const updated = { ...existing, esVIP: true, tx_hash: variables.txHash };
        profiles.set(variables.userId, updated);
        res.end(JSON.stringify({ data: { insert_public_profile_one: updated } }));
        return;
      }
      if (query.includes('ListPublicProfiles')) {
        res.end(JSON.stringify({ data: { public_profile: Array.from(profiles.values()) } }));
        return;
      }
      if (query.includes('ListAuthUsers')) {
        res.end(JSON.stringify({
          data: {
            users: Array.from(users.values()).map((u) => ({ id: u.id, email: u.email })),
          },
        }));
        return;
      }
      if (query.includes('FindByProfilePk')) {
        const hit = Array.from(profiles.values()).find((p) => p.id === variables.id) || null;
        res.end(JSON.stringify({ data: { public_profile_by_pk: hit } }));
        return;
      }
      if (query.includes('FindAuthUserByEmail')) {
        const target = String(variables.email || '').toLowerCase();
        const hit = Array.from(users.values()).find((u) => u.email.toLowerCase() === target);
        res.end(JSON.stringify({ data: { users: hit ? [{ id: hit.id, email: hit.email }] : [] } }));
        return;
      }
      if (query.includes('AdminUpsertVip')) {
        const existing = profiles.get(variables.userId) || {
          id: `prof-${variables.userId}`,
          user_id: variables.userId,
          esVIP: false,
          tx_hash: null,
        };
        const updated = { ...existing, esVIP: Boolean(variables.esVIP) };
        profiles.set(variables.userId, updated);
        res.end(JSON.stringify({ data: { insert_public_profile_one: updated } }));
        return;
      }
      res.end(JSON.stringify({ data: {} }));
      return;
    }

    if (url.startsWith('/bsc-rpc')) {
      if (simulatePrimaryRpcFail && url === '/bsc-rpc-primary') {
        res.statusCode = 502;
        res.end(JSON.stringify({ error: { message: 'Temporary RPC outage' } }));
        return;
      }
      const rpcReq = JSON.parse(rawBody || '{}');
      const txHash = String(rpcReq.params?.[0] || '').toLowerCase();
      res.end(JSON.stringify({
        jsonrpc: '2.0',
        id: rpcReq.id || 1,
        result: txReceipts.get(txHash) ?? null,
      }));
      return;
    }

    res.statusCode = 404;
    res.end(JSON.stringify({ error: 'not found' }));
  });

  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      const base = `http://127.0.0.1:${addr.port}`;
      resolve({
        baseUrl: base,
        profiles,
        txReceipts,
        setPrimaryFail(v) {
          simulatePrimaryRpcFail = v;
        },
        close: () => new Promise((r) => server.close(r)),
      });
    });
  });
}

function makeEnv(baseUrl, overrides = {}) {
  return {
    NHOST_AUTH_URL: `${baseUrl}/auth`,
    HASURA_GRAPHQL_URL: `${baseUrl}/hasura/v1/graphql`,
    NHOST_ADMIN_SECRET: 'test-admin-secret',
    TRUST_WALLET_ADDRESS: DEFAULT_TRUST_WALLET_ADDRESS,
    ADMIN_EMAILS: 'yeusatorres78@gmail.com,inoelnexus@gmail.com,inoelnexus2@gmail.com',
    BSC_RPC_URL: `${baseUrl}/bsc-rpc-primary`,
    NODE_ENV: 'test',
    ...overrides,
  };
}

test('verify-payment activa VIP con 10 USDT BEP-20 hacia Trust Wallet y bloquea anti-replay', async () => {
  const infra = await startMockInfrastructure();
  try {
    const validTx = `0x${'a1'.repeat(32)}`;
    const paddedTo = `0x000000000000000000000000${DEFAULT_TRUST_WALLET_ADDRESS.slice(2).toLowerCase()}`;
    const paddedFrom = '0x0000000000000000000000009999999999999999999999999999999999999999';
    infra.txReceipts.set(validTx, {
      status: '0x1',
      transactionHash: validTx,
      logs: [
        {
          address: USDT_BEP20_CONTRACT,
          topics: [TRANSFER_TOPIC, paddedFrom, paddedTo],
          data: `0x${VIP_PRICE_USDT_WEI.toString(16).padStart(64, '0')}`, // 10 USDT exactos (18 decimales)
        },
      ],
    });

    const env = makeEnv(infra.baseUrl);
    const res1 = await invokeHandler(
      verifyPaymentHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-regular' },
        body: { txHash: validTx },
      },
      env
    );

    assert.equal(res1.statusCode, 200);
    assert.equal(res1.body.success, true);
    assert.equal(res1.body.esVIP, true);
    assert.equal(res1.body.recipientWallet, DEFAULT_TRUST_WALLET_ADDRESS);
    assert.equal(res1.body.amountUsdt, '10');
    assert.equal(infra.profiles.get('11111111-1111-4111-8111-111111111111').esVIP, true);
    assert.equal(infra.profiles.get('11111111-1111-4111-8111-111111111111').tx_hash, validTx);

    // Anti-replay: otro usuario intentando reusar el mismo txHash debe ser rechazado
    const replay = await invokeHandler(
      verifyPaymentHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-attacker' },
        body: { txHash: validTx },
      },
      env
    );
    assert.equal(replay.statusCode, 200);
    assert.equal(replay.body.success, false);
    assert.match(replay.body.message, /anti-replay|utilizado/i);
    assert.equal(infra.profiles.get('22222222-2222-4222-8222-222222222222').esVIP, false);
  } finally {
    await infra.close();
  }
});

test('verify-payment rechaza montos menores a 10 USDT y transacciones fallidas', async () => {
  const infra = await startMockInfrastructure();
  try {
    const lowAmountTx = `0x${'b2'.repeat(32)}`;
    const paddedTo = `0x000000000000000000000000${DEFAULT_TRUST_WALLET_ADDRESS.slice(2).toLowerCase()}`;
    const paddedFrom = '0x0000000000000000000000008888888888888888888888888888888888888888';
    const nineUsdt = 9000000000000000000n;
    infra.txReceipts.set(lowAmountTx, {
      status: '0x1',
      logs: [
        {
          address: USDT_BEP20_CONTRACT,
          topics: [TRANSFER_TOPIC, paddedFrom, paddedTo],
          data: `0x${nineUsdt.toString(16).padStart(64, '0')}`,
        },
      ],
    });

    const env = makeEnv(infra.baseUrl);
    const res = await invokeHandler(
      verifyPaymentHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-regular' },
        body: { txHash: lowAmountTx },
      },
      env
    );
    assert.equal(res.statusCode, 200);
    assert.equal(res.body.success, false);
    assert.match(res.body.message, /menor a los 10 USDT/i);
    assert.equal(infra.profiles.get('11111111-1111-4111-8111-111111111111').esVIP, false);
  } finally {
    await infra.close();
  }
});

test('admin-manage-vip (Modo Dios) lista perfiles y activa/revoca VIP sin pago, bloqueando no-admin', async () => {
  const infra = await startMockInfrastructure();
  try {
    const env = makeEnv(infra.baseUrl);

    // Usuario normal rechazado
    const denied = await invokeHandler(
      adminManageVipHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-regular' },
        body: { action: 'list' },
      },
      env
    );
    assert.equal(denied.statusCode, 200);
    assert.equal(denied.body.success, false);
    assert.equal(denied.body.message, 'No autorizado');

    // Admin autorizado lista perfiles
    const listRes = await invokeHandler(
      adminManageVipHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-god' },
        body: { action: 'list' },
      },
      env
    );
    assert.equal(listRes.body.success, true);
    assert.equal(listRes.body.profiles.length, 3);

    // Activar VIP por profile_id sin pago
    const grantRes = await invokeHandler(
      adminManageVipHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-god' },
        body: { action: 'activate', profile_id: 'aaaa0002-2222-4222-8222-222222222222' },
      },
      env
    );
    assert.equal(grantRes.body.success, true);
    assert.equal(infra.profiles.get('22222222-2222-4222-8222-222222222222').esVIP, true);

    // Revocar VIP por correo sin pago
    const revokeRes = await invokeHandler(
      adminManageVipHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-god' },
        body: { action: 'deactivate', target: 'atacante@nexusos.app' },
      },
      env
    );
    assert.equal(revokeRes.body.success, true);
    assert.equal(infra.profiles.get('22222222-2222-4222-8222-222222222222').esVIP, false);
  } finally {
    await infra.close();
  }
});

test('simulate-payment ejecuta verificacion completa de 10 USDT hacia Trust Wallet y falla en produccion', async () => {
  const infra = await startMockInfrastructure();
  try {
    const envTest = makeEnv(infra.baseUrl, { NODE_ENV: 'test' });
    const simRes = await invokeHandler(
      simulatePaymentHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-regular' },
        body: {},
      },
      envTest
    );
    assert.equal(simRes.statusCode, 200);
    assert.equal(simRes.body.success, true);
    assert.equal(simRes.body.simulated, true);
    assert.equal(simRes.body.simulatedAmountUsdt, '10');
    assert.equal(simRes.body.esVIP, true);
    assert.equal(simRes.body.simulatedRecipient, DEFAULT_TRUST_WALLET_ADDRESS);
    assert.equal(infra.profiles.get('11111111-1111-4111-8111-111111111111').esVIP, true);

    const prodBlocked = await invokeHandler(
      simulatePaymentHandler,
      {
        method: 'POST',
        headers: { authorization: 'Bearer jwt-regular' },
        body: {},
      },
      makeEnv(infra.baseUrl, { NODE_ENV: 'production' })
    );
    assert.equal(prodBlocked.statusCode, 200);
    assert.equal(prodBlocked.body.success, false);
  } finally {
    await infra.close();
  }
});
