export class FamilyState {
  constructor(state) {
    this.sql = state.storage.sql;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS budget (key TEXT PRIMARY KEY, used INTEGER NOT NULL, expiry INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS cache (key TEXT PRIMARY KEY, value TEXT NOT NULL, expiry INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS cache_expiry ON cache(expiry);
      CREATE INDEX IF NOT EXISTS budget_expiry ON budget(expiry);
    `);
  }

  async fetch(request) {
    const { action, key, value, ttl, gates } = await request.json();
    const now = Date.now();
    if ((this.nextSweep ?? 0) < now) {
      this.sql.exec('DELETE FROM budget WHERE expiry <= ?', now);
      this.sql.exec('DELETE FROM cache WHERE expiry <= ?', now);
      this.nextSweep = now + 60_000;
    }
    if (action === 'claim') {
      const keys = gates.map(({ scope, limit, period }) => {
        const bucket = Math.floor(now / period);
        return { key: scope + ':' + bucket, limit, expiry: (bucket + 1) * period };
      });
      for (const gate of keys) {
        const row = this.sql.exec('SELECT used FROM budget WHERE key = ?', gate.key).toArray()[0];
        if (row?.used >= gate.limit) return Response.json(false);
      }
      for (const gate of keys) {
        this.sql.exec('INSERT INTO budget VALUES (?, 1, ?) ON CONFLICT(key) DO UPDATE SET used = used + 1', gate.key, gate.expiry);
      }
      return Response.json(true);
    }
    if (action === 'get') {
      const row = this.sql.exec('SELECT value FROM cache WHERE key = ? AND expiry > ?', key, now).toArray()[0];
      return Response.json(row ? JSON.parse(row.value) : null);
    }
    if (action === 'put') {
      const encoded = JSON.stringify(value);
      if (new TextEncoder().encode(encoded).byteLength > 512 * 1024) return Response.json(false);
      this.sql.exec('INSERT OR REPLACE INTO cache VALUES (?, ?, ?)', key, encoded, now + ttl);
      return Response.json(true);
    }
    return Response.json(null);
  }
}

export function cloudState(env) {
  const ns = env.FAMILY_STATE;
  const stub = ns.get(ns.idFromName('nuviotrlns-free-v1'));
  async function request(body) {
    const response = await stub.fetch('https://family-state.invalid/', { method: 'POST', body: JSON.stringify(body) });
    if (!response.ok) throw Error('state-unavailable');
    return response.json();
  }
  return {
    claim: (...gates) => request({ action: 'claim', gates }),
    get: key => request({ action: 'get', key }),
    put: (key, value, ttl) => request({ action: 'put', key, value, ttl })
  };
}
