// ============================================================================
// NEXUS OS VIP - Nucleo Serverless Nhost + Verificacion USDT BEP-20 (BSC)
// ============================================================================

export const DEFAULT_AUTH_URL = 'https://ttygwjniacijmdcrfgig.auth.eu-central-1.nhost.run/v1';
export const DEFAULT_HASURA_GRAPHQL_URL = 'https://ttygwjniacijmdcrfgig.hasura.eu-central-1.nhost.run/v1/graphql';

export const BSC_CHAIN_ID = 56;
export const USDT_BEP20_CONTRACT = '0x55d398326f99059ff775485246999027b3197955';
export const TRANSFER_TOPIC = '0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef';
export const VIP_PRICE_USDT_WEI = 10000000000000000000n; // 10 USDT (18 decimales en BSC)

export const DEFAULT_TRUST_WALLET_ADDRESS = '0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca';
export const BACKUP_ADMIN_EMAILS = [
  'inoelnexus@gmail.com',
  'yeusatorres78@gmail.com',
  'inoelnexus2@gmail.com',
];

export const BSC_RPC_ENDPOINTS = [
  'https://bsc-dataseed.binance.org/',
  'https://bsc-rpc.publicnode.com',
];

export interface NhostRequest {
  method?: string;
  headers?: Record<string, string | string[] | undefined>;
  body?: unknown;
  query?: Record<string, string | undefined>;
}

export interface NhostResponse {
  status: (code: number) => NhostResponse;
  setHeader: (name: string, value: string) => void;
  json: (payload: unknown) => void;
  end?: () => void;
}

export interface AuthUser {
  id: string;
  email: string;
  displayName?: string;
}

export interface BscReceiptLog {
  address?: string;
  topics?: string[];
  data?: string;
}

export interface BscReceipt {
  status?: string;
  transactionHash?: string;
  from?: string;
  to?: string;
  blockNumber?: string;
  logs?: BscReceiptLog[];
}

export interface VipEnvDeps {
  env?: Record<string, string | undefined>;
  fetchFn?: typeof fetch;
}

const TX_HASH_REGEX = /^0x[a-fA-F0-9]{64}$/;
const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ADDRESS_REGEX = /^0x[a-fA-F0-9]{40}$/;

function readEnv(deps?: VipEnvDeps): Record<string, string | undefined> {
  return deps?.env ?? process.env;
}

function getFetch(deps?: VipEnvDeps): typeof fetch {
  return deps?.fetchFn ?? fetch;
}

export function getAuthUrl(deps?: VipEnvDeps): string {
  const e = readEnv(deps);
  return (e.NHOST_AUTH_URL || (e.NHOST_SUBDOMAIN && e.NHOST_REGION
    ? `https://${e.NHOST_SUBDOMAIN}.auth.${e.NHOST_REGION}.nhost.run/v1`
    : DEFAULT_AUTH_URL)).replace(/\/+$/, '');
}

export function getHasuraAdminUrl(deps?: VipEnvDeps): string {
  const e = readEnv(deps);
  return (e.HASURA_GRAPHQL_URL || e.NHOST_GRAPHQL_ADMIN_URL || (e.NHOST_SUBDOMAIN && e.NHOST_REGION
    ? `https://${e.NHOST_SUBDOMAIN}.hasura.${e.NHOST_REGION}.nhost.run/v1/graphql`
    : DEFAULT_HASURA_GRAPHQL_URL)).replace(/\/+$/, '');
}

export function getAdminSecret(deps?: VipEnvDeps): string {
  const e = readEnv(deps);
  return (e.NHOST_ADMIN_SECRET || e.HASURA_GRAPHQL_ADMIN_SECRET || '').trim();
}

export function getTrustWalletAddress(deps?: VipEnvDeps): string {
  const e = readEnv(deps);
  const raw = (e.TRUST_WALLET_ADDRESS || DEFAULT_TRUST_WALLET_ADDRESS).trim();
  return ADDRESS_REGEX.test(raw) ? raw : DEFAULT_TRUST_WALLET_ADDRESS;
}

export function getAdminEmails(deps?: VipEnvDeps): string[] {
  const e = readEnv(deps);
  const raw = (e.ADMIN_EMAILS || '').trim();
  const parsed = raw
    ? raw.split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)
    : [];
  const merged = new Set<string>([...BACKUP_ADMIN_EMAILS.map((s) => s.toLowerCase()), ...parsed]);
  return Array.from(merged);
}

export function isEmailAuthorizedAdmin(email: string | undefined, deps?: VipEnvDeps): boolean {
  if (!email) return false;
  return getAdminEmails(deps).includes(email.trim().toLowerCase());
}

export function getBscRpcList(deps?: VipEnvDeps): string[] {
  const e = readEnv(deps);
  if (e.BSC_RPC_URL && e.BSC_RPC_URL.trim()) {
    return [e.BSC_RPC_URL.trim(), ...BSC_RPC_ENDPOINTS];
  }
  return BSC_RPC_ENDPOINTS;
}

export function applyStandardHeaders(req: NhostRequest, res: NhostResponse): void {
  const originHeader = readHeader(req, 'origin');
  if (originHeader) {
    res.setHeader('Access-Control-Allow-Origin', originHeader);
    res.setHeader('Vary', 'Origin');
  }
  res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization');
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
}

export function readHeader(req: NhostRequest, key: string): string {
  const headers = req.headers || {};
  const target = key.toLowerCase();
  for (const [k, v] of Object.entries(headers)) {
    if (k.toLowerCase() === target && v) {
      return Array.isArray(v) ? (v[0] || '') : String(v);
    }
  }
  return '';
}

export function parseRequestBody(req: NhostRequest): Record<string, unknown> {
  if (!req.body) return {};
  if (typeof req.body === 'string') {
    try {
      const parsed = JSON.parse(req.body);
      return typeof parsed === 'object' && parsed !== null ? (parsed as Record<string, unknown>) : {};
    } catch {
      return {};
    }
  }
  if (typeof req.body === 'object') {
    return req.body as Record<string, unknown>;
  }
  return {};
}

export async function authenticateNhostUser(
  req: NhostRequest,
  deps?: VipEnvDeps
): Promise<{ ok: true; user: AuthUser } | { ok: false; message: string }> {
  const authHeader = readHeader(req, 'authorization').trim();
  const bearerToken = authHeader.toLowerCase().startsWith('bearer ')
    ? authHeader.slice(7).trim()
    : '';
  if (!bearerToken) {
    return { ok: false, message: 'Falta token de sesión Bearer en Authorization.' };
  }
  const fetchFn = getFetch(deps);
  const authUrl = getAuthUrl(deps);
  try {
    const resp = await fetchFn(`${authUrl}/user`, {
      method: 'GET',
      headers: {
        Authorization: authHeader,
        Accept: 'application/json',
      },
    });
    if (!resp.ok) {
      return { ok: false, message: 'Sesión inválida o expirada. Inicia sesión nuevamente.' };
    }
    const data = (await resp.json()) as Record<string, unknown>;
    const id = typeof data.id === 'string' ? data.id.trim() : '';
    const email = typeof data.email === 'string' ? data.email.trim() : '';
    const displayName = typeof data.displayName === 'string' ? data.displayName.trim() : '';
    if (!id || !UUID_REGEX.test(id)) {
      return { ok: false, message: 'Respuesta de autenticación sin UUID de usuario válido.' };
    }
    return { ok: true, user: { id, email, displayName } };
  } catch (err) {
    return { ok: false, message: `No se pudo validar sesión con Nhost Auth: ${(err as Error).message}` };
  }
}

export async function queryHasuraAdmin<T = Record<string, unknown>>(
  query: string,
  variables: Record<string, unknown>,
  deps?: VipEnvDeps
): Promise<T> {
  const adminSecret = getAdminSecret(deps);
  if (!adminSecret) {
    throw new Error('Falta configurar el secreto NHOST_ADMIN_SECRET / HASURA_GRAPHQL_ADMIN_SECRET en el backend.');
  }
  const hasuraUrl = getHasuraAdminUrl(deps);
  const fetchFn = getFetch(deps);
  const resp = await fetchFn(hasuraUrl, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-hasura-admin-secret': adminSecret,
    },
    body: JSON.stringify({ query, variables }),
  });
  if (!resp.ok) {
    throw new Error(`Error HTTP ${resp.status} en Hasura Admin GraphQL.`);
  }
  const json = (await resp.json()) as { data?: T; errors?: Array<{ message?: string }> };
  if (json.errors && json.errors.length > 0) {
    throw new Error(json.errors[0]?.message || 'Error en consulta Hasura Admin GraphQL.');
  }
  if (!json.data) {
    throw new Error('Hasura devolvió respuesta vacía.');
  }
  return json.data;
}

export async function fetchBscTransactionReceipt(
  txHash: string,
  deps?: VipEnvDeps
): Promise<BscReceipt | null> {
  const fetchFn = getFetch(deps);
  const rpcs = getBscRpcList(deps);
  let lastError: string | null = null;

  for (const rpcUrl of rpcs) {
    try {
      const resp = await fetchFn(rpcUrl, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          jsonrpc: '2.0',
          id: 1,
          method: 'eth_getTransactionReceipt',
          params: [txHash],
        }),
      });
      if (!resp.ok) {
        lastError = `RPC HTTP ${resp.status}`;
        continue;
      }
      const data = (await resp.json()) as { result?: BscReceipt | null; error?: { message?: string } };
      if (data.error) {
        lastError = data.error.message || 'RPC error';
        continue;
      }
      return data.result ?? null;
    } catch (err) {
      lastError = (err as Error).message;
    }
  }
  if (lastError) {
    throw new Error(`No se pudo consultar BNB Smart Chain: ${lastError}`);
  }
  return null;
}

export function extractAddressFromTopic(topic: string | undefined): string {
  if (!topic || typeof topic !== 'string') return '';
  const clean = topic.trim().toLowerCase();
  if (!clean.startsWith('0x') || clean.length < 42) return '';
  return `0x${clean.slice(-40)}`;
}

export function verifyUsdtTransferInReceipt(
  receipt: BscReceipt | null,
  expectedRecipient: string,
  minWei: bigint = VIP_PRICE_USDT_WEI
): { valid: true; totalWei: bigint; sender: string } | { valid: false; reason: string } {
  if (!receipt) {
    return { valid: false, reason: 'Transacción aún no confirmada o inexistente en BSC.' };
  }
  if (String(receipt.status || '').toLowerCase() !== '0x1') {
    return { valid: false, reason: 'La transacción falló o fue revertida en BNB Smart Chain.' };
  }
  const logs = Array.isArray(receipt.logs) ? receipt.logs : [];
  const recipientLower = expectedRecipient.trim().toLowerCase();
  let matchedTotal = 0n;
  let senderAddress = '';

  for (const log of logs) {
    const contract = (log.address || '').trim().toLowerCase();
    const topics = Array.isArray(log.topics) ? log.topics : [];
    const topic0 = (topics[0] || '').trim().toLowerCase();
    if (contract !== USDT_BEP20_CONTRACT || topic0 !== TRANSFER_TOPIC || topics.length < 3) {
      continue;
    }
    const toAddr = extractAddressFromTopic(topics[2]);
    if (toAddr !== recipientLower) {
      continue;
    }
    const rawData = (log.data || '0x0').trim();
    if (!/^0x[0-9a-fA-F]+$/.test(rawData)) {
      continue;
    }
    const amountWei = BigInt(rawData);
    matchedTotal += amountWei;
    if (!senderAddress) {
      senderAddress = extractAddressFromTopic(topics[1]);
    }
  }

  if (matchedTotal === 0n) {
    return {
      valid: false,
      reason: `No se encontró transferencia USDT BEP-20 hacia ${expectedRecipient}.`,
    };
  }
  if (matchedTotal < minWei) {
    return {
      valid: false,
      reason: 'El monto recibido en USDT BEP-20 es menor a los 10 USDT requeridos.',
    };
  }
  return { valid: true, totalWei: matchedTotal, sender: senderAddress };
}

export async function verifyPaymentHandler(
  req: NhostRequest,
  res: NhostResponse,
  deps?: VipEnvDeps
): Promise<void> {
  applyStandardHeaders(req, res);
  if (req.method === 'OPTIONS') {
    res.status(204).end?.();
    return;
  }

  try {
    const auth = await authenticateNhostUser(req, deps);
    if (!auth.ok) {
      res.status(200).json({ success: false, message: auth.message });
      return;
    }

    const body = parseRequestBody(req);
    const rawTxHash = typeof body.txHash === 'string' ? body.txHash.trim() : '';
    if (!TX_HASH_REGEX.test(rawTxHash)) {
      res.status(200).json({
        success: false,
        message: 'Formato de txHash inválido. Debe comenzar con 0x seguido de 64 caracteres hexadecimales.',
      });
      return;
    }
    const txHash = rawTxHash.toLowerCase();

    // Anti-replay: verificar si este tx_hash ya existe en public_profile
    const existing = await queryHasuraAdmin<{
      public_profile: Array<{ id: string; user_id: string; tx_hash: string | null }>;
    }>(
      `query CheckTxReplay($txHash: String!) {
        public_profile(where: { tx_hash: { _eq: $txHash } }, limit: 1) {
          id
          user_id
          tx_hash
        }
      }`,
      { txHash },
      deps
    );
    if (existing.public_profile && existing.public_profile.length > 0) {
      res.status(200).json({
        success: false,
        message: 'Este txHash ya fue utilizado anteriormente (protección anti-replay).',
      });
      return;
    }

    const recipientWallet = getTrustWalletAddress(deps);
    const receipt = await fetchBscTransactionReceipt(txHash, deps);
    const check = verifyUsdtTransferInReceipt(receipt, recipientWallet, VIP_PRICE_USDT_WEI);
    if (!check.valid) {
      res.status(200).json({ success: false, message: check.reason });
      return;
    }

    const upserted = await queryHasuraAdmin<{
      insert_public_profile_one: { id: string; user_id: string; esVIP: boolean; tx_hash: string | null };
    }>(
      `mutation ActivateVipProfile($userId: uuid!, $txHash: String!) {
        insert_public_profile_one(
          object: { user_id: $userId, esVIP: true, tx_hash: $txHash }
          on_conflict: {
            constraint: public_profile_user_id_key
            update_columns: [esVIP, tx_hash]
          }
        ) {
          id
          user_id
          esVIP
          tx_hash
        }
      }`,
      { userId: auth.user.id, txHash },
      deps
    );

    res.status(200).json({
      success: true,
      message: 'VIP activado',
      esVIP: true,
      txHash,
      recipientWallet,
      amountUsdt: '10',
      profile: upserted.insert_public_profile_one,
    });
  } catch (err) {
    res.status(200).json({
      success: false,
      message: (err as Error).message || 'Error interno verificando pago USDT BEP-20.',
    });
  }
}

interface JoinedProfileRow {
  id: string;
  user_id: string;
  esVIP: boolean;
  tx_hash: string | null;
  email?: string;
}

async function fetchAllProfilesWithOptionalEmails(deps?: VipEnvDeps): Promise<JoinedProfileRow[]> {
  const res = await queryHasuraAdmin<{
    public_profile: Array<{ id: string; user_id: string; esVIP: boolean; tx_hash: string | null }>;
  }>(
    `query ListPublicProfiles {
      public_profile(order_by: { id: asc }, limit: 200) {
        id
        user_id
        esVIP
        tx_hash
      }
    }`,
    {},
    deps
  );

  const emailMap = new Map<string, string>();
  try {
    const authRes = await queryHasuraAdmin<{
      users: Array<{ id: string; email?: string | null }>;
    }>(
      `query ListAuthUsers {
        users(limit: 200) {
          id
          email
        }
      }`,
      {},
      deps
    );
    for (const u of authRes.users || []) {
      if (u.id && u.email) emailMap.set(u.id, u.email);
    }
  } catch {
    // Si auth.users no esta expuesto en Hasura como "users", mantenemos public_profile limpio sin fallar.
  }

  return (res.public_profile || []).map((row) => ({
    ...row,
    email: emailMap.get(row.user_id) || '',
  }));
}

async function resolveTargetUserId(
  target: { profileId?: string; userId?: string; email?: string },
  deps?: VipEnvDeps
): Promise<{ userId?: string; profileId?: string; email?: string } | null> {
  if (target.userId && UUID_REGEX.test(target.userId)) {
    return { userId: target.userId, profileId: target.profileId, email: target.email };
  }
  if (target.profileId && UUID_REGEX.test(target.profileId)) {
    const byId = await queryHasuraAdmin<{
      public_profile_by_pk: { id: string; user_id: string } | null;
    }>(
      `query FindByProfilePk($id: uuid!) {
        public_profile_by_pk(id: $id) {
          id
          user_id
        }
      }`,
      { id: target.profileId },
      deps
    );
    if (byId.public_profile_by_pk) {
      return { userId: byId.public_profile_by_pk.user_id, profileId: byId.public_profile_by_pk.id };
    }
  }
  if (target.email && target.email.includes('@')) {
    try {
      const byEmail = await queryHasuraAdmin<{
        users: Array<{ id: string; email: string }>;
      }>(
        `query FindAuthUserByEmail($email: citext!) {
          users(where: { email: { _eq: $email } }, limit: 1) {
            id
            email
          }
        }`,
        { email: target.email.trim().toLowerCase() },
        deps
      );
      const u = byEmail.users?.[0];
      if (u) {
        return { userId: u.id, email: u.email };
      }
    } catch {
      // Fallback via String query si citext no aplica en el entorno Hasura
      const byEmailStr = await queryHasuraAdmin<{
        users: Array<{ id: string; email: string }>;
      }>(
        `query FindAuthUserByEmailStr($email: String!) {
          users(where: { email: { _ilike: $email } }, limit: 1) {
            id
            email
          }
        }`,
        { email: target.email.trim() },
        deps
      );
      const u = byEmailStr.users?.[0];
      if (u) {
        return { userId: u.id, email: u.email };
      }
    }
  }
  return null;
}

export async function adminManageVipHandler(
  req: NhostRequest,
  res: NhostResponse,
  deps?: VipEnvDeps
): Promise<void> {
  applyStandardHeaders(req, res);
  if (req.method === 'OPTIONS') {
    res.status(204).end?.();
    return;
  }

  try {
    const auth = await authenticateNhostUser(req, deps);
    if (!auth.ok) {
      res.status(200).json({ success: false, message: 'No autorizado' });
      return;
    }
    if (!isEmailAuthorizedAdmin(auth.user.email, deps)) {
      res.status(200).json({ success: false, message: 'No autorizado' });
      return;
    }

    const body = parseRequestBody(req);
    const action = typeof body.action === 'string' ? body.action.trim().toLowerCase() : 'check';
    const rawTarget = typeof body.target === 'string' ? body.target.trim() : '';
    const profileId = typeof body.profile_id === 'string' ? body.profile_id.trim() : '';
    const userId = typeof body.user_id === 'string' ? body.user_id.trim() : '';
    const email = typeof body.email === 'string' ? body.email.trim() : '';

    if (action === 'check') {
      res.status(200).json({
        success: true,
        authorized: true,
        adminEmail: auth.user.email,
        message: 'Modo Dios autorizado',
      });
      return;
    }

    if (action === 'list') {
      const profiles = await fetchAllProfilesWithOptionalEmails(deps);
      res.status(200).json({
        success: true,
        authorized: true,
        profiles,
        message: `${profiles.length} perfiles cargados`,
      });
      return;
    }

    const resolvedInput = {
      profileId: profileId || (UUID_REGEX.test(rawTarget) ? rawTarget : undefined),
      userId: userId || (UUID_REGEX.test(rawTarget) ? rawTarget : undefined),
      email: email || (rawTarget.includes('@') ? rawTarget : undefined),
    };

    // Si llega un solo UUID en target, primero probar user_id y si no existe en auth/public_profile probar profile_id
    let target = await resolveTargetUserId(
      { profileId, userId, email },
      deps
    );
    if (!target && rawTarget) {
      if (rawTarget.includes('@')) {
        target = await resolveTargetUserId({ email: rawTarget }, deps);
      } else if (UUID_REGEX.test(rawTarget)) {
        // Primero chequear como profile_id en public_profile; si no existe, usar como user_id
        const asProfile = await resolveTargetUserId({ profileId: rawTarget }, deps);
        target = asProfile || { userId: rawTarget };
      }
    } else if (!target && (resolvedInput.userId || resolvedInput.profileId)) {
      target = resolvedInput;
    }

    if (!target || !target.userId) {
      res.status(200).json({
        success: false,
        authorized: true,
        message: 'Usuario o perfil no encontrado. Usa profile_id, user_id (UUID) o correo válido.',
      });
      return;
    }

    if (action === 'lookup') {
      const rows = await fetchAllProfilesWithOptionalEmails(deps);
      const found = rows.find((r) => r.user_id === target!.userId || r.id === target!.profileId);
      res.status(200).json({
        success: true,
        authorized: true,
        profile: found || {
          id: target.profileId || '',
          user_id: target.userId,
          email: target.email || '',
          esVIP: false,
          tx_hash: null,
        },
        message: found ? 'Perfil encontrado' : 'Usuario encontrado (sin fila VIP aún)',
      });
      return;
    }

    const enableVip =
      action === 'activate' ||
      action === 'grant' ||
      action === 'force_vip' ||
      (action === 'simulate_force' && body.esVIP !== false);
    const disableVip = action === 'deactivate' || action === 'revoke';

    if (!enableVip && !disableVip) {
      res.status(200).json({
        success: false,
        authorized: true,
        message: `Acción no soportada: ${action}`,
      });
      return;
    }

    const nextVip = enableVip && !disableVip;
    const updated = await queryHasuraAdmin<{
      insert_public_profile_one: { id: string; user_id: string; esVIP: boolean; tx_hash: string | null };
    }>(
      `mutation AdminUpsertVip($userId: uuid!, $esVIP: Boolean!) {
        insert_public_profile_one(
          object: { user_id: $userId, esVIP: $esVIP }
          on_conflict: {
            constraint: public_profile_user_id_key
            update_columns: [esVIP]
          }
        ) {
          id
          user_id
          esVIP
          tx_hash
        }
      }`,
      { userId: target.userId, esVIP: nextVip },
      deps
    );

    res.status(200).json({
      success: true,
      authorized: true,
      message: nextVip
        ? `VIP activado manualmente (Modo Dios) para ${target.email || target.userId}`
        : `VIP desactivado para ${target.email || target.userId}`,
      profile: {
        ...updated.insert_public_profile_one,
        email: target.email || '',
      },
    });
  } catch (err) {
    res.status(200).json({
      success: false,
      message: (err as Error).message || 'Error en Panel Modo Dios.',
    });
  }
}

export async function simulatePaymentHandler(
  req: NhostRequest,
  res: NhostResponse,
  deps?: VipEnvDeps
): Promise<void> {
  applyStandardHeaders(req, res);
  if (req.method === 'OPTIONS') {
    res.status(204).end?.();
    return;
  }

  const env = readEnv(deps);
  if (env.NODE_ENV === 'production' && env.ALLOW_VIP_SIMULATION !== 'true') {
    res.status(200).json({
      success: false,
      simulated: true,
      message: 'Endpoint de simulación deshabilitado en producción.',
    });
    return;
  }

  const body = parseRequestBody(req);
  const recipient = getTrustWalletAddress(deps);
  const paddedRecipient = `0x000000000000000000000000${recipient.slice(2).toLowerCase()}`;
  const paddedSender = '0x0000000000000000000000001111111111111111111111111111111111111111';
  const simTxHash =
    typeof body.txHash === 'string' && TX_HASH_REGEX.test(body.txHash.trim())
      ? body.txHash.trim().toLowerCase()
      : `0x${Date.now().toString(16).padStart(64, 'a').slice(0, 64)}`;

  // 10 USDT * 10^18 = 10000000000000000000 = 0x8ac7230489e80000
  const hexValue10Usdt = `0x${VIP_PRICE_USDT_WEI.toString(16).padStart(64, '0')}`;
  const mockReceipt: BscReceipt = {
    status: '0x1',
    transactionHash: simTxHash,
    blockNumber: '0x2b3c4d',
    logs: [
      {
        address: USDT_BEP20_CONTRACT,
        topics: [TRANSFER_TOPIC, paddedSender, paddedRecipient],
        data: hexValue10Usdt,
      },
    ],
  };

  const baseFetch = getFetch(deps);
  const simFetch: typeof fetch = async (input, init) => {
    const urlStr = typeof input === 'string' ? input : input.toString();
    const rpcUrls = getBscRpcList(deps);
    if (rpcUrls.some((r) => urlStr.startsWith(r))) {
      return new Response(JSON.stringify({ jsonrpc: '2.0', id: 1, result: mockReceipt }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }
    return baseFetch(input, init);
  };

  let capturedStatus = 200;
  let capturedJson: Record<string, unknown> = {};
  const proxyRes: NhostResponse = {
    status(code: number) {
      capturedStatus = code;
      return this;
    },
    setHeader(name: string, value: string) {
      res.setHeader(name, value);
    },
    json(payload: unknown) {
      capturedJson = typeof payload === 'object' && payload !== null ? (payload as Record<string, unknown>) : {};
    },
  };

  await verifyPaymentHandler(
    {
      ...req,
      body: { ...body, txHash: simTxHash },
    },
    proxyRes,
    { env, fetchFn: simFetch }
  );

  res.status(capturedStatus).json({
    ...capturedJson,
    simulated: true,
    simulatedAmountUsdt: '10',
    simulatedNetwork: 'BEP-20 (BSC)',
    simulatedRecipient: recipient,
  });
}
