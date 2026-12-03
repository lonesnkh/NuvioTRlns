import { digest } from './subtitles.js';

export const providerDayMs = 86_400_000;
export const providerHealthDays = 7;

export function providerHealthKey(source) {
  return digest(JSON.stringify(source));
}

export async function providerHealthStatus(state, sources) {
  if (!sources.length) return { windowDays: providerHealthDays, providers: [] };
  const keys = await Promise.all(sources.map(providerHealthKey));
  const rows = await state.providerHealth(keys);
  const providers = sources.map(({ id, adapter, public: availablePublicly }, index) => {
    const counts = Object.fromEntries(rows.filter(row => row.source === keys[index]).map(row => [
      row.scope,
      { success: row.success, empty: row.empty, errors: row.errors,
        averageMs: Math.round(row.totalMs / (row.success + row.empty + row.errors)) }
    ]));
    const noRuns = { success: 0, empty: 0, errors: 0, averageMs: null };
    return { id, adapter, family: counts.family ?? noRuns,
      ...(availablePublicly ? { public: counts.public ?? noRuns } : {}) };
  });
  return { windowDays: providerHealthDays, providers };
}

export async function providerHealthBias(state, sources, access = 'family') {
  const bias = new Map();
  if (!sources.length || typeof state.providerHealth !== 'function') return bias;
  try {
    const { providers } = await providerHealthStatus(state, sources);
    for (let i = 0; i < providers.length; i++) {
      const stats = providers[i][access];
      const count = (stats?.success ?? 0) + (stats?.errors ?? 0);
      if (count < 3) continue;
      const penalty = Math.round(64 * stats.errors / count + Math.min(12, (stats.averageMs ?? 0) / 250));
      const name = sources[i].name;
      bias.set(name, Math.min(bias.get(name) ?? 0, -penalty));
    }
  } catch { /* History does not block playback when the metrics store is unavailable. */ }
  return bias;
}
