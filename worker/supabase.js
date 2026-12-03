import { bytes } from '../server/subtitles/transport.js';

const memberId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export function supabaseApi(env, fetcher) {
  const url = new URL(env.SUPABASE_URL);
  if (url.protocol !== 'https:' || !/^[a-z0-9]+\.supabase\.co$/.test(url.hostname) ||
      url.username || url.password || url.port || url.pathname !== '/' || url.search || url.hash ||
      !env.SUPABASE_PUBLISHABLE_KEY) throw Error('auth-config');
  async function call(path, { token, body, method, admin = false, maxResponse = 64 * 1024 } = {}) {
    const key = admin ? env.FAMILY_ACCESS_AUTH_KEY : env.SUPABASE_PUBLISHABLE_KEY;
    if (!key) throw Error('auth-config');
    const response = await fetcher(url.origin + path, {
      method: method ?? (body === undefined ? 'GET' : 'POST'),
      headers: {
        apikey: key,
        ...(token || (admin && key.startsWith('eyJ')) ? { Authorization: 'Bearer ' + (token ?? key) } : {}),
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
  async function pair(tokenHash, withSync) {
    const result = await call('/auth/v1/verify', { body: { type: 'email', token_hash: tokenHash } });
    const identity = await session(result, withSync);
    const account = result.data?.user?.id;
    return identity && memberId.test(account ?? '') ? { ...identity, account } : null;
  }
  return {
    profile: (owner, action, id, data = {}) => call('/rest/v1/rpc/nuviotrlns_household_profile', {
      admin: true, maxResponse: 128 * 1024, body: { p_owner: owner, p_action: action, p_profile: id, p_data: data }
    }),
    memberActive,
    async login(email, password, withSync = false) {
      const result = await call('/auth/v1/token?grant_type=password', { body: { email, password } });
      return session(result, withSync);
    },
    async accountForToken(token) {
      const result = await call('/auth/v1/user', { token });
      return result.ok && memberId.test(result.data?.id ?? '') ? result.data.id : null;
    },
    async openFamilySession(account) {
      if (!memberId.test(account)) return null;
      const lookup = await call('/auth/v1/admin/users/' + account, { admin: true });
      const member = lookup.data?.user ?? lookup.data;
      if (member?.id !== account || !member.email_confirmed_at || typeof member.email !== 'string') return null;
      const generated = await call('/auth/v1/admin/generate_link', {
        admin: true, body: { type: 'magiclink', email: member.email }
      });
      const proof = generated.data?.hashed_token ?? generated.data?.properties?.hashed_token;
      if ((generated.data?.id ?? generated.data?.user?.id) !== account || !/^[a-f0-9]{56}$/.test(proof ?? '')) return null;
      const result = await pair(proof, true);
      return result?.account === account && result.sync ? result : null;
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
