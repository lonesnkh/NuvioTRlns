import { bytes } from '../server/subtitles/transport.js';

const memberId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export function supabaseApi(env, fetcher) {
  const url = new URL(env.SUPABASE_URL);
  if (url.protocol !== 'https:' || !/^[a-z0-9]+\.supabase\.co$/.test(url.hostname) ||
      url.username || url.password || url.port || url.pathname !== '/' || url.search || url.hash ||
      !env.SUPABASE_PUBLISHABLE_KEY) throw Error('auth-config');
  async function call(path, { token, body, method, maxResponse = 64 * 1024 } = {}) {
    const response = await fetcher(url.origin + path, {
      method: method ?? (body === undefined ? 'GET' : 'POST'),
      headers: {
        apikey: env.SUPABASE_PUBLISHABLE_KEY,
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {})
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(5000),
      redirect: 'manual'
    });
    if (!response.ok) {
      await response.body?.cancel();
      return { ok: false, status: response.status };
    }
    if (response.status === 204) return { ok: true };
    const raw = await bytes(response, maxResponse);
    return { ok: true, data: raw.length ? JSON.parse(raw.toString('utf8')) : undefined };
  }

  const rpc = (name, body, token) => call('/rest/v1/rpc/nuviotrlns_' + name, { body, token });
  const memberActive = async token => (await rpc('member_active', {}, token)).data === true;
  async function session(result, withSync) {
    const token = result.data?.access_token;
    if (!token || !await memberActive(token)) return null;
    const identity = { token, expiresIn: result.data.expires_in };
    if (withSync && memberId.test(result.data?.user?.id ?? '') && typeof result.data.refresh_token === 'string') {
      identity.sync = { account: result.data.user.id, refresh: result.data.refresh_token };
    }
    return identity;
  }
  return {
    memberActive,
    async login(email, password, withSync = false) {
      const result = await call('/auth/v1/token?grant_type=password', { body: { email, password } });
      return session(result, withSync);
    },
    async pair(tokenHash, withSync = false) {
      const result = await call('/auth/v1/verify', { body: { type: 'email', token_hash: tokenHash } });
      const identity = await session(result, withSync);
      const account = result.data?.user?.id;
      return identity && memberId.test(account ?? '') ? { ...identity, account } : null;
    },
    async refreshSync(refresh) {
      const result = await call('/auth/v1/token?grant_type=refresh_token', { body: { refresh_token: refresh } });
      return session(result, true);
    },
    sync: (mode, body, token) => call('/rest/v1/rpc/nuviotrlns_sync_' + mode, { body, token, maxResponse: 256 * 1024 }),
    async setPassword(token, password) {
      if (!await memberActive(token)) return false;
      return (await call('/auth/v1/user', { token, method: 'PUT', body: { password } })).ok;
    },
    async issueLink(token, hash) {
      const result = await rpc('issue_link', { sha256: hash }, token);
      return result.ok && typeof result.data === 'string' ? result.data : null;
    },
    async ownerForLink(hash) {
      const result = await rpc('verify_link', { sha256: hash });
      if (!result.ok) throw Error('membership-unavailable');
      return memberId.test(result.data ?? '') ? result.data : null;
    },
    async revokeLinks(token) {
      return (await rpc('revoke_links', {}, token)).ok;
    }
  };
}
