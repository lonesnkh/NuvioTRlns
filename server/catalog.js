import { EMPTY_CATALOG, MAX_SOURCES, InputError, normalizeFeed, normalizeSource, isTurkishVideo } from './model.js';
import { sourceRequest } from './source-request.js';

export function normalizeSources(value, origins) {
  if (!Array.isArray(value) || value.length > MAX_SOURCES) throw new InputError('En fazla 30 kaynak eklenebilir.');
  const sources = value.map(source => normalizeSource(source, origins));
  if (new Set(sources.map(source => source.id)).size !== sources.length) throw new InputError('Kaynak kimlikleri benzersiz olmalı.');
  return sources;
}

export async function testSource(source, origins, request = sourceRequest) {
  try {
    const items = normalizeFeed(await request(source.url), source, origins);
    const candidates = source.kind === 'subtitle' ? items.filter(item => item.language === 'tr') : items;
    const urls = [...new Set(candidates.map(item => item.url))];
    let failures = 0;
    if (urls.length) {
      await Promise.all(Array.from({ length: Math.min(6, urls.length) }, async (_, slot) => {
        for (let index = slot; index < urls.length; index += 6) {
          try { await request(urls[index], { probe: true }); }
          catch { failures++; }
        }
      }));
    }
    if (failures) return { status: 'failed', detail: failures + ' / ' + urls.length + ' dosya erişilemiyor.' };
    return { status: 'ok', detail: urls.length + ' bağlantı doğrulandı.', items: candidates };
  } catch (error) {
    const detail = error instanceof InputError || (error instanceof Error && error.message.startsWith('Kaynak HTTP '))
      ? error.message : 'Kaynak okunamadı veya bağlantı zaman aşımına uğradı.';
    return { status: 'failed', detail };
  }
}

function titleKey(item) {
  return JSON.stringify([item.type, item.tmdbId, item.season, item.episode]);
}

export function unique(items) {
  const seen = new Set();
  return items.filter(item => {
    const key = JSON.stringify([titleKey(item), item.imdbId, item.url, item.audio, item.subtitles]);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

export async function refreshCatalog(sources, previous = EMPTY_CATALOG, origins, request = sourceRequest) {
  const health = Object.create(null);
  const videos = [];
  const subtitles = [];
  for (const source of sources) {
    const result = source.enabled
      ? await testSource(source, origins, request)
      : { status: 'disabled', detail: 'Kaynak devre dışı.' };
    health[source.id] = { status: result.status, detail: result.detail, checkedAt: new Date().toISOString() };
    if (result.items) (source.kind === 'video' ? videos : subtitles).push(...result.items);
  }
  const failed = Object.values(health).some(entry => entry.status === 'failed');
  if (failed) return { ok: false, health, catalog: previous };

  const external = new Set(subtitles.map(titleKey));
  const catalog = { schema: 1, videos: unique(videos).flatMap(video => {
    const externalTurkish = external.has(titleKey(video));
    return isTurkishVideo(video) || externalTurkish ? [{ ...video, externalTurkish }] : [];
  }), subtitles: unique(subtitles) };
  return { ok: true, health, catalog };
}

export async function checkAndPublish(state, origins, request) {
  let ok;
  const next = await state.change(async current => {
    const sources = normalizeSources(current.sources, origins);
    const result = await refreshCatalog(sources, current.catalog, origins, request);
    ok = result.ok;
    return { ...current, health: result.health, catalog: result.catalog,
      refreshedAt: ok ? new Date().toISOString() : current.refreshedAt };
  });
  return { next, ok };
}
