import { cleanUrl, normalizeFeed, sourceOrigins } from '../model.js';
import { matchMedia } from '../addon.js';

const formats = { mp4: 'mp4', mkv: 'mkv', m3u8: 'hls', mpd: 'dash' };
const maxSnapshotBytes = 4800;
const maxProbes = 8;
const expiryMs = 7 * 24 * 60 * 60 * 1000;

export function formatOf(url) {
  const extension = /\.([a-z0-9]+)$/i.exec(new URL(url).pathname)?.[1]?.toLowerCase();
  return Object.hasOwn(formats, extension) ? formats[extension] : undefined;
}

function resolution(quality) {
  const size = /\b(4320|2160|1440|1080|720|576|540|480|360|240)p\b/i.exec(quality)?.[1];
  return Number(size) || (/\b(uhd|4k)\b/i.test(quality) ? 2160 : 0);
}

export function serializeVideoCatalog(snapshot) {
  const value = JSON.stringify(snapshot);
  if (new TextEncoder().encode(value).length > maxSnapshotBytes) throw new Error('Video listesi 4800 bayt sınırını aşıyor.');
  if (!parseVideoCatalog(value)) throw new Error('Video listesi doğrulanamadı.');
  return value;
}

export function parseVideoCatalog(value, now = Date.now()) {
  if (typeof value !== 'string' || value.length > maxSnapshotBytes ||
      new TextEncoder().encode(value).length > maxSnapshotBytes) return null;
  try {
    const data = JSON.parse(value);
    if (data?.schema !== 1 || data.rightsConfirmed !== true || !Array.isArray(data.origins) ||
        !data.origins.length || data.origins.length > 20 || !Array.isArray(data.videos) ||
        !data.videos.length || data.videos.length > 60) return null;
    const checked = Date.parse(data.checkedAt);
    if (!Number.isFinite(checked) || now - checked > expiryMs || checked - now > 60_000) return null;
    const origins = sourceOrigins(data.origins.join(','));
    const videos = data.videos.map(video => {
      if (typeof video?.source !== 'string' || !video.source.trim() || video.source.length > 80 ||
          /[\u0000-\u001f\u007f]/.test(video.source) || !video.imdbId) throw Error('video');
      const url = cleanUrl(video.url, origins);
      if (!formatOf(url)) throw Error('format');
      const [entry] = normalizeFeed({ schema: 1, items: [video] }, { kind: 'video', name: video.source }, origins);
      return { ...entry, url, ...Number.isFinite(video.latencyMs) && { latencyMs: Math.min(8000, Math.max(0, video.latencyMs)) },
        ...(video.verifiedTrackLanguages === true ? { verifiedAudio: true } : {}) };
    });
    return { videos, checkedAt: data.checkedAt, selectedAudio: audioPreference(data.preferredAudio) };
  } catch { return null; }
}

function audioPreference(value) {
  if (value === 'original') return value;
  return typeof value === 'string' && /^[a-z]{2,3}(?:-[a-z]{2})?$/i.test(value) ? value.toLowerCase() : '';
}

function score(video, preference) {
  const requested = preference === 'original' ? video.originalAudio : preference;
  const matches = requested && video.audio.includes(requested);
  const audio = matches ? 85 + (video.verifiedAudio ? 10 : 0) : 0;
  const source = /\b(?:blu[ .-]?ray|web[ .-]?dl|remux)\b/i.test(video.release ?? '') ? 12 : 0;
  return audio + (video.priority ?? 0) + Math.min(44, resolution(video.quality) / 60) + source;
}

function formatStream(video) {
  const format = formatOf(video.url);
  const audio = video.audio.includes('tr') && video.originalAudio !== 'tr'
    ? [video.originalAudio ? 'Türkçe dublaj' : 'Türkçe ses'] : [];
  if (video.originalAudio && video.audio.includes(video.originalAudio)) {
    audio.push(video.originalAudio === 'tr' ? 'Orijinal Türkçe ses' : 'Orijinal ses');
  }
  if (!audio.length && video.audio.length) audio.push(video.audio.map(value => value.toUpperCase()).join('/'));
  if (video.subtitles.includes('tr')) audio.push('Türkçe altyazı');
  const filename = video.filename || video.release ||
    (format === 'mp4' || format === 'mkv' ? new URL(video.url).pathname.split('/').at(-1) : undefined);
  const behaviorHints = { ...(filename ? { filename } : {}),
    ...(video.videoHash ? { videoHash: video.videoHash } : {}), ...(video.videoSize ? { videoSize: video.videoSize } : {}) };
  return { name: video.source, title: [video.title, video.quality, format.toUpperCase(), ...audio].filter(Boolean).join(' · '),
    url: video.url, ...(Object.keys(behaviorHints).length ? { behaviorHints } : {}) };
}

export function rankVideos(videos, media, preference = 'tr', providerBias = new Map()) {
  const wanted = audioPreference(preference);
  return videos.filter(video => matchMedia(video, media) && (!media.tmdbId || video.tmdbId === media.tmdbId))
    .map(video => ({ video, score: score(video, wanted) + (providerBias.get(video.source) ?? 0) }))
    .sort((a, b) => b.score - a.score || (a.video.latencyMs ?? 8000) - (b.video.latencyMs ?? 8000) ||
      a.video.url.localeCompare(b.video.url));
}

export async function videoStreams(catalog, media, { preference, probe, providerBias } = {}) {
  const ranked = rankVideos(catalog.videos, media, preference || catalog.selectedAudio || 'tr', providerBias);
  const urls = new Set();
  const distinct = ranked.filter(({ video }) => {
    if (urls.has(video.url)) return false;
    urls.add(video.url);
    return true;
  }).slice(0, maxProbes);
  const checked = await Promise.all(distinct.map(async ({ video, score }) => {
    const health = probe ? await probe(video.url).catch(() => ({ status: 'unknown' })) : { status: 'unknown' };
    return { video, score, health };
  }));
  const fingerprints = new Set();
  return checked.filter(row => row.health?.status !== 'down')
    .sort((a, b) => Number(b.health?.status === 'ok') - Number(a.health?.status === 'ok') ||
      (b.score - Math.min(22, (b.health?.latencyMs ?? b.video.latencyMs ?? 0) / 160)) -
      (a.score - Math.min(22, (a.health?.latencyMs ?? a.video.latencyMs ?? 0) / 160)))
    .filter(({ video }) => {
      const key = video.videoHash && video.videoSize ? [video.videoHash, video.videoSize, [...video.audio].sort().join(',')].join(':') : '';
      if (!key) return true;
      if (fingerprints.has(key)) return false;
      fingerprints.add(key);
      return true;
    }).map(({ video }) => formatStream(video));
}
