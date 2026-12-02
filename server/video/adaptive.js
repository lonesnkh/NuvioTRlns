import { cleanUrl } from '../model.js';

const language = value => {
  const code = value?.trim().toLowerCase();
  return /^(?:tr|tur|tr-tr)$/.test(code) ? 'tr' : code && /^[a-z]{2,3}(?:-[a-z]{2})?$/.test(code) ? code : '';
};

function hls(text) {
  const audio = [], heights = [];
  for (const line of text.split(/\r?\n/)) {
    if (line.startsWith('#EXT-X-MEDIA:') && /(?:[:,])TYPE=AUDIO(?:,|$)/i.test(line)) {
      audio.push(language(/(?:[:,])LANGUAGE="([^"]+)"/i.exec(line)?.[1]));
    }
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      heights.push(Number(/(?:[:,])RESOLUTION=\d+x(\d{1,4})(?:,|$)/i.exec(line)?.[1]) || 0);
    }
  }
  return { audio, heights };
}

function dash(text) {
  const audio = [];
  for (const match of text.matchAll(/<AdaptationSet\b([^>]*?)(?:\/>|>([\s\S]*?)<\/AdaptationSet\s*>)/gi)) {
    const mime = match[1] + (match[2] ?? '');
    if (!/(?:contentType|mimeType)\s*=\s*["']audio(?:\/|["'])/i.test(mime)) continue;
    audio.push(language(/\blang\s*=\s*["']([^"']+)["']/i.exec(match[1])?.[1]));
  }
  const heights = [...text.matchAll(/\bheight\s*=\s*["'](\d{1,4})["']/gi)].map(match => Number(match[1]));
  return { audio, heights };
}

export function adaptiveEvidence(video, probe) {
  if (!probe.complete || typeof probe.sample !== 'string') return video;
  const path = new URL(video.url).pathname;
  const metadata = /\.mpd$/i.test(path) ? dash(probe.sample) : /\.m3u8$/i.test(path) ? hls(probe.sample) : null;
  if (!metadata) return video;
  const height = Math.max(0, ...metadata.heights);
  const trackLanguages = new Set(metadata.audio.filter(Boolean));
  const exactAudio = trackLanguages.size > 0 && metadata.audio.every(Boolean);
  return { ...video,
    ...(height ? { quality: height + 'p' } : {}),
    ...(exactAudio ? { audio: [...trackLanguages], languageEvidence: { ...video.languageEvidence,
      audio: { status: trackLanguages.has('tr') ? 'verified' : 'absent' } }, verifiedTrackLanguages: true } : {}) };
}

export function safeAdaptiveReferences(url, sample, origins) {
  const hls = /\.m3u8$/i.test(new URL(url).pathname);
  const references = hls
    ? [...sample.split(/\r?\n/).map(line => line.trim()).filter(line => line && !line.startsWith('#')),
      ...[...sample.matchAll(/(?:^|[:,])URI="([^"]+)"/gim)].map(match => match[1])]
    : [...[...sample.matchAll(/<(?:[\w.-]+:)?BaseURL\b[^>]*>([^<]+)</gi)].map(match => match[1]),
      ...[...sample.matchAll(/\b(?:media|initialization|sourceURL)\s*=\s*["']([^"']+)["']/gi)].map(match => match[1])];
  return references.length > 0 && references.every(reference => {
    try {
      const target = new URL(reference.trim(), url);
      target.search = '';
      return !!cleanUrl(target.href, origins);
    } catch { return false; }
  });
}
