function releaseKey(value) {
  return typeof value === 'string' ? value.toLowerCase().split(/[\\/]/).at(-1)
    .replace(/\.(srt|vtt|ass|ssa|zip|mkv|mp4|m3u8|avi|ts|mpd)$/i, '').replace(/[^a-z0-9]+/g, ' ').trim() : '';
}

function medium(normalized) {
  if (/\b(?:bluray|blu ray|bdrip|brrip)\b/.test(normalized)) return 'bluray';
  if (/\b(?:web|webrip|webdl)\b/.test(normalized)) return 'web';
  if (/\bhdtv\b/.test(normalized)) return 'hdtv';
  if (/\b(?:dvd|dvdrip)\b/.test(normalized)) return 'dvd';
  return '';
}

export function subtitleHints(extras, item) {
  const input = new URLSearchParams(extras || '');
  const rawName = input.get('filename') || item?.filename || item?.release || '';
  const rawHash = input.get('videoHash') || item?.videoHash;
  const size = Number(input.get('videoSize') || item?.videoSize);
  return {
    filename: rawName.split(/[\\/]/).at(-1).slice(0, 220),
    hash: /^[a-f0-9]{16}$/i.test(rawHash ?? '') ? rawHash.toLowerCase() : undefined,
    size: Number.isSafeInteger(size) && size > 0 ? size : undefined,
    fps: Number(item?.fps) || undefined
  };
}

export function prioritize(candidates, hints) {
  const expected = releaseKey(hints.filename);
  const want = medium(expected);
  const seen = new Set();
  const releases = new Map();
  return candidates.flatMap(candidate => {
    const keys = [releaseKey(candidate.release), releaseKey(candidate.filename)].filter(Boolean);
    const name = keys[0] ?? '';
    const hz = Number(candidate.fps);
    const closeRate = !!(hints.fps && hz);
    if (!candidate.hashMatch && ((want && medium(name) && want !== medium(name)) ||
        (closeRate && Math.abs(hints.fps - hz) > 0.2))) return [];
    const exact = expected && keys.includes(expected);
    const score = candidate.hashMatch ? 100 : exact ? 80 : want && want === medium(name) ? 30 : 0;
    return [{ ...candidate, score, match: candidate.hashMatch ? 'Dosya özeti eşleşiyor' :
      exact ? 'Sürüm adı eşleşiyor' : score ? 'Yayın türü eşleşiyor' : 'Senkron doğrulanmadı' }];
  }).sort((a, b) => b.score - a.score).filter(candidate => {
    const key = [candidate.service, candidate.id, candidate.fileId].join(':');
    if (seen.has(key)) return false;
    seen.add(key);
    // Different providers sometimes index the same named release. Keep alternate files within one provider.
    const release = releaseKey(candidate.release);
    const crossKey = release.length > 12 ? release + '|' + (Number(candidate.fps) || '') : '';
    if (crossKey && releases.has(crossKey) && releases.get(crossKey) !== candidate.service) return false;
    if (crossKey) releases.set(crossKey, candidate.service);
    return true;
  });
}
