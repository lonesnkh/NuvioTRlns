import { parseVideoCatalog, videoStreams } from '../server/video/engine.js';
import { dayGate, digest } from './subtitles.js';
import { videoAvailability } from '../server/video/availability.js';

const audits = new Map();
let configured;
let catalog;

export function cloudVideoCatalog(value) {
  if (value !== configured || !catalog || Date.now() - Date.parse(catalog.checkedAt) > 604800000) {
    configured = value;
    catalog = parseVideoCatalog(value);
  }
  return catalog;
}

export function playbackStreams(catalog, route, state, fetcher, publicAccess = false, providerBias) {
  return videoStreams(catalog, route.key, { preference: new URLSearchParams(route.extras).get('audioLanguage'), providerBias,
    probe: async url => {
      const key = 'video:head:' + await digest(url);
      const cached = await state.get(key);
      if (cached) return cached;
      if (audits.has(key)) return { status: 'unknown' };
      audits.set(key, true);
      try {
        if (!await state.claim(publicAccess ? dayGate('public-video-origin-probes', 240) :
          dayGate('video-origin-probes', 1200))) return { status: 'unknown' };
        const start = Date.now();
        let health;
        try {
          const result = await fetcher(url, { method: 'HEAD', redirect: 'manual', signal: AbortSignal.timeout(1800) });
          await result.body?.cancel();
          health = videoAvailability(result.status, result.headers.get('content-type'), Date.now() - start);
        } catch { health = { status: 'down' }; }
        await state.put(key, health, health.status === 'ok' ? 600_000 : 90_000);
        return health;
      } finally { audits.delete(key); }
    }
  });
}
