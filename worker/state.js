import { providerDayMs, providerHealthDays } from './provider-health.js';

export class FamilyState {
  constructor(state) {
    this.sql = state.storage.sql;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS budget (key TEXT PRIMARY KEY, used INTEGER NOT NULL, expiry INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS cache (key TEXT PRIMARY KEY, value TEXT NOT NULL, expiry INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS cache_expiry ON cache(expiry);
      CREATE INDEX IF NOT EXISTS budget_expiry ON budget(expiry);
      CREATE TABLE IF NOT EXISTS provider_runs (
        source TEXT NOT NULL, scope TEXT NOT NULL, day INTEGER NOT NULL, success INTEGER NOT NULL,
        empty INTEGER NOT NULL, errors INTEGER NOT NULL, total_ms INTEGER NOT NULL,
        PRIMARY KEY (source, scope, day)
      );
      CREATE INDEX IF NOT EXISTS provider_run_day ON provider_runs(day);
    `);
  }

  async fetch(request) {
    const { action, key, value, ttl, gates, keys, scope, runs } = await request.json();
    const now = Date.now();
    const day = Math.floor(now / providerDayMs);
    if ((this.nextSweep ?? 0) < now) {
      this.sql.exec('DELETE FROM budget WHERE expiry <= ?', now);
      this.sql.exec('DELETE FROM cache WHERE expiry <= ?', now);
      this.sql.exec('DELETE FROM provider_runs WHERE day < ?', day - providerHealthDays + 1);
      this.nextSweep = now + 60_000;
    }
    if (action === 'recordProviderRuns') {
      for (const run of runs) {
        this.sql.exec(
          'INSERT INTO provider_runs VALUES (?, ?, ?, ?, ?, ?, ?) ' +
          'ON CONFLICT(source, scope, day) DO UPDATE SET success=success+excluded.success, ' +
          'empty=empty+excluded.empty, errors=errors+excluded.errors, total_ms=total_ms+excluded.total_ms',
          run.source, scope, day, Number(run.result === 'success'), Number(run.result === 'empty'),
          Number(run.result === 'error'), run.duration);
      }
      return Response.json(true);
    }
    if (action === 'providerHealth') {
      if (!keys.length) return Response.json([]);
      const placeholders = keys.map(() => '?').join(',');
      const rows = this.sql.exec('SELECT source, scope, SUM(success) AS success, SUM(empty) AS empty, ' +
        'SUM(errors) AS errors, SUM(total_ms) AS totalMs FROM provider_runs WHERE day >= ? AND day <= ? ' +
        'AND source IN (' + placeholders + ') GROUP BY source, scope',
      day - providerHealthDays + 1, day, ...keys).toArray();
      return Response.json(rows);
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
    put: (key, value, ttl) => request({ action: 'put', key, value, ttl }),
    recordProviderRuns: (scope, runs) => request({ action: 'recordProviderRuns', scope, runs }),
    providerHealth: keys => request({ action: 'providerHealth', keys })
  };
}
