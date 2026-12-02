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
