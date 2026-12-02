import { EMPTY_CATALOG, MAX_SOURCES, MAX_ITEMS, InputError, normalizeFeed, normalizeSource, isTurkishVideo } from './model.js';
import { sourceRequest } from './source-request.js';
import { adaptFeed } from './feed.js';
import { applyLanguageEvidence } from './language.js';
import { prioritize, subtitleHints } from './subtitles/match.js';
import { adaptiveEvidence, safeAdaptiveReferences } from './video/adaptive.js';

export function normalizeSources(value, origins) {
  if (!Array.isArray(value) || value.length > MAX_SOURCES) throw new InputError('En fazla 30 kaynak eklenebilir.');
  const sources = value.map(source => normalizeSource(source, origins));
  if (new Set(sources.map(source => source.id)).size !== sources.length) throw new InputError('Kaynak kimlikleri benzersiz olmalı.');
  return sources;
}

async function withRetry(operation) {
  try { return await operation(); }
  catch (error) {
    if (!(error.status >= 500 || ['ECONNRESET', 'EAI_AGAIN', 'ETIMEDOUT'].includes(error.code))) throw error;
    await new Promise(resolve => setTimeout(resolve, 250));
    return operation();
  }
}

export async function testSource(source, origins, request = sourceRequest, { env = process.env, partialVideo = false, inputFeed } = {}) {
  const started = Date.now();
  function result(status, detail, info = {}) {
    return { status, detail, durationMs: Date.now() - started, ...info };
  }
  try {
    const bearer = source.authEnv && env[source.authEnv];
    if (source.authEnv && !bearer) throw new InputError('Kaynak için tanımlanan ortam değişkeni eksik.');
    const data = inputFeed ?? await withRetry(() => bearer ? request(source.url, { bearer }) : request(source.url));
    const items = normalizeFeed(adaptFeed(data, source, MAX_ITEMS), source, origins);
    const candidates = source.kind === 'subtitle' ? items.filter(item => item.language === 'tr') : items;
    const urls = [...new Set(candidates.map(item => item.url))];
    const probes = new Map();
    const issues = new Map();
    await Promise.all(Array.from({ length: Math.min(6, urls.length) }, async (_, slot) => {
      for (let index = slot; index < urls.length; index += 6) {
        const url = urls[index];
        try {
          const start = Date.now();
          const probe = await withRetry(() => request(url, { probe: true }));
          if (source.kind === 'subtitle' && probe?.sample && !/-->|\[Script Info\]/i.test(probe.sample)) {
            issues.set(url, 'subtitle-format');
          } else if (/\.m3u8$/i.test(new URL(url).pathname) && probe?.sample && !probe.sample.trimStart().startsWith('#EXTM3U')) {
            issues.set(url, 'playlist-format');
          } else if (/\.mpd$/i.test(new URL(url).pathname) && probe?.sample &&
              (!/<(?:[\w.-]+:)?MPD(?:\s|>)/i.test(probe.sample) || /<!DOCTYPE|<!ENTITY/i.test(probe.sample))) {
            issues.set(url, 'dash-format');
          } else if (partialVideo && /\.(?:m3u8|mpd)$/i.test(new URL(url).pathname) &&
              (!probe?.complete || typeof probe.sample !== 'string' || !safeAdaptiveReferences(url, probe.sample, origins))) {
            issues.set(url, 'playlist-format');
          } else probes.set(url, partialVideo ? { ...probe, latencyMs: Date.now() - start } : probe);
        } catch (error) { issues.set(url, error.status ? 'http-' + error.status : 'unreachable'); }
      }
    }));
    const failures = Object.fromEntries([...new Set(issues.values())].map(code =>
      [code, [...issues.values()].filter(value => value === code).length]));
    const partial = partialVideo && source.kind === 'video' && probes.size > 0;
    if (issues.size && !partial) return result('failed', issues.size + ' / ' + urls.length + ' dosya doğrulanamadı.',
      { checked: urls.length, failures });
    const verified = source.kind === 'video' ? candidates.filter(item => !issues.has(item.url)).map(item => {
      const probe = probes.get(item.url);
      const checked = applyLanguageEvidence(item, probe);
      return partialVideo ? { ...adaptiveEvidence(checked, probe), latencyMs: probe.latencyMs } : checked;
    }) : candidates;
    const audioVerified = verified.filter(item => item.languageEvidence?.audio.status === 'verified').length;
    const subtitleVerified = verified.filter(item => item.languageEvidence?.subtitles.status === 'verified').length;
    return result(issues.size ? 'partial' : 'ok', probes.size + ' bağlantı doğrulandı.',
      { checked: urls.length, audioVerified, subtitleVerified, ...(issues.size ? { failures } : {}), items: verified });
  } catch (error) {
    const detail = error instanceof InputError || (error.status && error.message.startsWith('Kaynak HTTP '))
      ? error.message : 'Kaynak okunamadı veya bağlantı zaman aşımına uğradı.';
    return result('failed', detail, { failures: { [error.status ? 'http-' + error.status : error instanceof InputError ? 'schema-or-config' : 'network']: 1 } });
  }
}

function titleKey(item) {
  return JSON.stringify([item.type, item.tmdbId, item.season, item.episode]);
}

export function unique(items) {
  const deduped = new Map();
  for (const item of items) {
    const key = JSON.stringify([titleKey(item), item.url]);
    const previous = deduped.get(key);
    if (!previous) { deduped.set(key, item); continue; }
    const merged = { ...previous, ...(item.imdbId && !previous.imdbId ? { imdbId: item.imdbId } : {}) };
    if (item.audio) {
      const evidence = { ...previous.languageEvidence };
      for (const field of ['audio', 'subtitles']) {
        const left = previous.languageEvidence?.[field]?.status;
        const right = item.languageEvidence?.[field]?.status;
        const status = ['verified', 'absent', 'declared', 'unverified'].find(value => value === left || value === right);
        if (status) evidence[field] = { status };
        merged[field] = [...new Set([...previous[field], ...item[field]])].filter(value => value !== 'tr' || status !== 'absent');
      }
      merged.languageEvidence = evidence;
    }
    deduped.set(key, merged);
  }
  return [...deduped.values()];
}

export function healthRecord(result, previous) {
  const { items, ...data } = result;
  const checkedAt = new Date().toISOString();
  return { ...data, checkedAt, lastOkAt: data.status === 'ok' ? checkedAt : previous?.lastOkAt,
    consecutiveFailures: data.status === 'failed' ? (previous?.consecutiveFailures ?? 0) + 1 : 0 };
}

export async function refreshCatalog(sources, previous = EMPTY_CATALOG, origins, request = sourceRequest, previousHealth = {}) {
  const health = Object.create(null);
  const videos = [];
  const subtitles = [];
  for (const source of sources) {
    const result = source.enabled ? await testSource(source, origins, request)
      : { status: 'disabled', detail: 'Kaynak devre dışı.' };
    health[source.id] = healthRecord(result, Object.hasOwn(previousHealth, source.id) ? previousHealth[source.id] : undefined);
    if (result.items) (source.kind === 'video' ? videos : subtitles).push(...result.items);
  }
  const failed = Object.values(health).some(entry => entry.status === 'failed');
  if (failed) return { ok: false, health, catalog: previous };

  const external = Map.groupBy(unique(subtitles), titleKey);
  const catalog = { schema: 1, videos: unique(videos).flatMap(video => {
    const candidates = external.get(titleKey(video)) ?? [];
    const externalTurkish = prioritize(candidates.map(item => ({ ...item, id: item.url, service: 'direct' })),
      subtitleHints('', video)).length > 0;
    return isTurkishVideo(video) || externalTurkish ? [{ ...video, externalTurkish }] : [];
  }), subtitles: unique(subtitles) };
  return { ok: true, health, catalog };
}

export async function checkAndPublish(state, origins, request) {
  let ok;
  const next = await state.change(async current => {
    const sources = normalizeSources(current.sources, origins);
    const result = await refreshCatalog(sources, current.catalog, origins, request, current.health);
    ok = result.ok;
    return { ...current, health: result.health, catalog: result.catalog,
      refreshedAt: ok ? new Date().toISOString() : current.refreshedAt };
  });
  return { next, ok };
}
