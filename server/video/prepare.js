import { normalizeSources, testSource } from '../catalog.js';
import { serializeVideoCatalog, rankVideos } from './engine.js';
import { videoIdentity } from './identity.js';

export async function prepareVideoCatalog(sources, origins, { env = process.env, request, verify, inputFeed, report = () => {} } = {}) {
  const eligible = normalizeSources(sources || [], origins).filter(source => source.enabled && source.kind === 'video');
  if (inputFeed?.schema === 1 && inputFeed.rightsConfirmed === true && origins.size) {
    eligible.push(...normalizeSources([{ id: 'direct', name: inputFeed.name, kind: 'video', url: [...origins][0],
      enabled: true, rightsConfirmed: true }], origins));
  } else if (inputFeed) throw Error('Etkin ve izinli video kaynağı bulunamadı.');
  if (!eligible.length) throw Error('Etkin ve izinli video kaynağı bulunamadı.');
  const verifiedIdentity = verify ?? videoIdentity(env);
  const titles = new Map();
  for (const source of eligible) {
    const result = await testSource(source, origins, request, { env, partialVideo: true,
      inputFeed: source.id === 'direct' ? inputFeed : undefined });
    report(source.id, result.status, result.checked ?? 0);
    for (const item of result.items ?? []) {
      let video;
      try { video = await verifiedIdentity(item); }
      catch { report(source.id, 'id-error', 1); continue; }
      if (!video) { report(source.id, 'id-mismatch', 1); continue; }
      const key = [video.type, video.tmdbId, video.season, video.episode].join(':');
      const entries = titles.get(key) ?? [];
      entries.push(video);
      titles.set(key, entries);
    }
  }
  const preference = env.VIDEO_PREFERRED_AUDIO || 'tr';
  const videos = [...titles.values()].flatMap(group => {
    const urls = new Set();
    return rankVideos(group, group[0], preference).map(row => row.video).filter(item => {
      if (urls.has(item.url)) return false;
      urls.add(item.url);
      return true;
    }).slice(0, 8);
  });
  if (!videos.length) throw Error('Doğrulanmış video bulunamadı. Önceki liste korundu.');
  return serializeVideoCatalog({
    schema: 1, rightsConfirmed: true, checkedAt: new Date().toISOString(), preferredAudio: preference,
    origins: [...new Set(videos.map(item => new URL(item.url).origin))], videos
  });
}
