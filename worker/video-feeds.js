import sample from '../config/approved-video-sample.json' with { type: 'json' };
import { cleanUrl, normalizeFeed, sourceOrigins } from '../server/model.js';
import { videoIdentity } from '../server/video/identity.js';
import { bytes } from '../server/subtitles/transport.js';

export const intervalMs = 300_000;
export const refreshMs = 12 * 60 * 60 * 1000;
export const sampleKey = 'blender-sample-v2';
const maxRows = 20;
const sampleSource = { id: 'blender-sample', key: sampleKey, name: 'Blender Foundation · CC BY 3.0',
  origins: ['https://test-streams.mux.dev', 'https://dash.akamaized.net', 'https://media.w3.org'] };

export function videoFeedConfig(input) {
  if (input?.schema !== 1 || !Array.isArray(input.feeds) || input.feeds.length > 16 ||
      (input.includeSample !== undefined && typeof input.includeSample !== 'boolean')) throw Error('Video akış ayarları geçersiz.');
  const seen = new Set([sampleSource.id]);
  const feeds = input.feeds.map(value => {
    if (!value || typeof value.id !== 'string' || !/^[a-z0-9][a-z0-9-]{0,39}$/.test(value.id) || seen.has(value.id) ||
        value.rightsConfirmed !== true || typeof value.name !== 'string' || !value.name.trim() ||
        value.name.length > 80 || /[\u0000-\u001f\u007f]/.test(value.name) || !Array.isArray(value.origins) ||
        value.origins.length < 1 || value.origins.length > 8 ||
        value.origins.some(origin => typeof origin !== 'string' || origin.includes(','))) throw Error('Video akış ayarları geçersiz.');
    seen.add(value.id);
    const origins = [...sourceOrigins(value.origins.join(','))].sort();
    const url = cleanUrl(value.url, new Set(origins));
    const name = value.name.trim();
    return { id: value.id, name, url, origins, rightsConfirmed: true,
      key: JSON.stringify([value.id, url, origins, name]) };
  });
  return { feeds: input.includeSample === false ? feeds : [sampleSource, ...feeds],
    includeSample: input.includeSample !== false,
    selectedAudio: input.selectedAudio === 'original' || /^[a-z]{2,3}(?:-[a-z]{2})?$/i.test(input.selectedAudio ?? '')
      ? input.selectedAudio.toLowerCase() : 'tr' };
}

let previousValue;
let previousConfig;
export function configuredVideoFeeds(value) {
  if (value !== previousValue) {
    previousValue = value;
    try { previousConfig = value === 'disabled' ? null : videoFeedConfig(JSON.parse(value)); }
    catch { previousConfig = null; }
  }
  return previousConfig;
}

function normalizeRows(data, feed) {
  if (data?.schema !== 1 || data.rightsConfirmed !== true || !Array.isArray(data.items) || data.items.length > maxRows) {
    throw Error('video-feed-schema');
  }
  return normalizeFeed(data, { kind: 'video', name: feed.name }, new Set(feed.origins));
}

export function bundledVideos() {
  return normalizeRows(sample, sampleSource);
}

export async function loadVideoFeed(feed, env, fetcher) {
  let data = sample;
  if (feed.url) {
    const response = await fetcher(feed.url, {
      redirect: 'manual', headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(8000)
    });
    if (!response.ok || !/^application\/(?:json|[a-z0-9.+-]+\+json)(?:[; ]|$)/i.test(response.headers.get('content-type') ?? '')) {
      await response.body?.cancel();
      throw Error('video-feed-unavailable');
    }
    data = JSON.parse((await bytes(response, 48 * 1024)).toString('utf8'));
  }
  if (feed.url && data?.schema === 1 && data.rightsConfirmed === false) return [];
  const rows = normalizeRows(data, feed);
  const verify = videoIdentity(env, fetcher);
  const verified = [];
  for (const row of rows) {
    const item = await verify(row);
    if (!item) throw Error('video-feed-identity');
    verified.push(item);
  }
  return verified;
}
