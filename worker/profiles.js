import { createHmac, timingSafeEqual } from 'node:crypto';
import { Buffer } from 'node:buffer';
import { gate } from './subtitles.js';

const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
const avatars = new Set(['blue', 'green', 'gold', 'pink', 'violet', 'gray']);
const protectedScope = new Set(['progress', 'history', 'continue', 'favorites', 'lists', 'preferences']);
export const profileScope = (scope, item) => protectedScope.has(scope) || (scope === 'catalogs' && item === 'playback-controls');

const sign = (key, domain, input) => createHmac('sha256', key).update(domain).update('\0').update(input).digest('hex');
const equals = (left, right) => /^[a-f0-9]{64}$/.test(left ?? '') && /^[a-f0-9]{64}$/.test(right ?? '') &&
  timingSafeEqual(Buffer.from(left, 'hex'), Buffer.from(right, 'hex'));
const pinDigest = (key, account, id, salt, pin) => sign(key, 'household-pin-v1', [account, id, salt, pin].join(':'));

function ticket(key, account, id, version, locked) {
  const data = Buffer.from(JSON.stringify({ account, id, version, expires: Date.now() + (locked ? 12 : 24) * 3600_000 })).toString('base64url');
  return data + '.' + sign(key, 'household-ticket-v1', data);
}

function parseTicket(key, account, value) {
  if (typeof value !== 'string' || !/^[a-zA-Z0-9_-]{8,384}\.[a-f0-9]{64}$/.test(value)) return null;
  const [payload, signature] = value.split('.');
  if (!equals(signature, sign(key, 'household-ticket-v1', payload))) return null;
  try {
    const data = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8'));
    return data.account === account && uuid.test(data.id) && Number.isInteger(data.version) && data.expires > Date.now()
      ? data : null;
  } catch { return null; }
}

const failure = (status, error) => ({ status, data: { error } });
const invalid = () => failure(400, 'Profil isteği geçersiz.');
const denied = () => failure(403, 'Profil kilitli veya PIN geçersiz.');
const unauthenticated = () => failure(401, 'Aile oturumu doğrulanamadı.');
const unavailable = () => failure(503, 'Profil hizmeti geçici olarak kullanılamıyor.');

async function owner(db, access) {
  const [account, active] = await Promise.all([db.accountForToken(access), db.memberActive(access)]);
  return active && uuid.test(account) ? account : null;
}

function changes(input, key, account, id) {
  const name = typeof input.name === 'string' ? input.name.trim() : '';
  if (!name || name.length > 40 || /[\p{Cc}\p{Cf}]/u.test(name) || !avatars.has(input.avatar)) return null;
  const result = { name, avatar: input.avatar };
  if (!Object.hasOwn(input, 'pin')) return result;
  if (input.pin === null) return { ...result, salt: null, digest: null };
  if (typeof input.pin !== 'string' || !/^\d{4}$/.test(input.pin)) return null;
  const salt = crypto.randomUUID();
  return { ...result, salt, digest: pinDigest(key, account, id, salt, input.pin) };
}

export async function manageProfiles(db, state, key, access, input) {
  if (!key) return unavailable();
  const account = await owner(db, access);
  if (!account) return unauthenticated();
  if (!input || typeof input.action !== 'string') return invalid();
  if (input.action === 'list') {
    const listed = await db.profile(account, 'list', null);
    return listed.ok ? { data: { profiles: listed.data } } : unavailable();
  }
  if (input.action === 'create') {
    const id = crypto.randomUUID();
    const details = changes(input, key, account, id);
    if (!details) return invalid();
    const result = await db.profile(account, 'create', id, details);
    return result.ok ? { data: result.data } : result.status === 400 ? invalid() : unavailable();
  }
  if (!uuid.test(input.id ?? '')) return invalid();
  const id = input.id;
  if (input.action === 'open') {
    const result = await db.profile(account, 'inspect', id);
    if (!result.ok) return unavailable();
    if (!result.data) return denied();
    const { salt, digest, version } = result.data;
    if (digest) {
      if (typeof input.pin !== 'string' || !/^\d{4}$/.test(input.pin)) return denied();
      if (!await state.claim(gate('profile-pin:' + account + ':' + id, 5, 10 * 60_000)))
        return failure(429, 'PIN deneme sınırı doldu. Daha sonra tekrar deneyin.');
      if (!equals(digest, pinDigest(key, account, id, salt, input.pin))) return denied();
    }
    return { data: { id, ticket: ticket(key, account, id, version, Boolean(digest)) } };
  }
  if (input.action !== 'update' && input.action !== 'remove') return invalid();
  const session = parseTicket(key, account, input.ticket);
  if (!session || session.id !== id) return denied();
  const updated = input.action === 'update' ? changes(input, key, account, id) : {};
  if (!updated) return invalid();
  const result = await db.profile(account, input.action, id, { ...updated, version: session.version });
  return result.ok && result.data ? { data: result.data } : result.status === 400 ? invalid() : denied();
}

export async function profileSync(db, key, access, mode, value, suppliedTicket) {
  if (!key || !profileScope(value.p_scope, value.p_item)) return denied();
  const account = await owner(db, access);
  if (!account) return unauthenticated();
  const session = parseTicket(key, account, suppliedTicket);
  if (!session) return denied();
  const data = Object.fromEntries(Object.entries(value).map(([name, content]) => [name.slice(2), content]));
  const result = await db.profile(account, mode, session.id, { ...data, version: session.version });
  if (result.ok && result.data) return { data: mode === 'read' ? { items: result.data } : result.data };
  if (result.status === 400) return invalid();
  return [401, 403].includes(result.status) || result.ok ? denied() : unavailable();
}
