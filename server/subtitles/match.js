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

function edition(name) {
  if (/\b(?:director s cut|directors cut)\b/.test(name)) return 'director';
  if (/\btheatrical\b/.test(name)) return 'theatrical';
  if (/\b(?:extended|special extended)\b/.test(name)) return 'extended';
  if (/\bunrated\b/.test(name)) return 'unrated';
  if (/\bfinal cut\b/.test(name)) return 'final';
  return '';
}

function frameRate(value) {
  const [numerator, denominator = 1] = String(value ?? '').split('/');
  const fps = Number(numerator) / Number(denominator);
  return Number.isFinite(fps) && fps >= 10 && fps <= 240 ? fps : undefined;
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
    fps: frameRate(input.get('fps')) ?? frameRate(item?.fps)
  };
}

// Keep copies from different services in the ranked list, so a broken link has a fallback.
export function rankCandidates(candidates, hints, media) {
  const expected = releaseKey(hints.filename);
  const wantedMedium = medium(expected);
  const wantedEdition = edition(expected);
  const videoFps = frameRate(hints.fps);
  const seen = new Set();
  return candidates.flatMap(candidate => {
    const names = [releaseKey(candidate.release), releaseKey(candidate.filename)].filter(Boolean);
    const candidateMedium = medium(names[0] ?? '') || medium(names[1] ?? '');
    const candidateEdition = edition(names[0] ?? '') || edition(names[1] ?? '');
    const fps = frameRate(candidate.fps);
    const hasEpisode = Number.isInteger(candidate.season) && Number.isInteger(candidate.episode);
    const wrongEpisode = media?.type === 'tv' && (
      (Number.isInteger(candidate.season) && media.season !== candidate.season) ||
      (Number.isInteger(candidate.episode) && media.episode !== candidate.episode)
    );
    const hash = !!hints.hash && candidate.hashMatch === true;
    const wrongMedium = wantedMedium && candidateMedium && wantedMedium !== candidateMedium;
    const ratesKnown = !!(videoFps && fps);
    const difference = ratesKnown ? Math.abs(videoFps - fps) : undefined;
    const wrongEdition = wantedEdition && candidateEdition && wantedEdition !== candidateEdition;
    if (wrongEpisode || (!hash && (wrongMedium || wrongEdition || difference > 0.2))) return [];

    const evidence = {
      hash,
      release: !!expected && names.includes(expected),
      medium: !!wantedMedium && wantedMedium === candidateMedium,
      fps: ratesKnown && difference <= 0.015,
      episode: media?.type === 'tv' && hasEpisode,
      archive: media?.type === 'tv' && candidate.requireEpisodeFile === true
    };
    const score = (evidence.hash ? 120 : 0) +
      (evidence.release ? 80 : evidence.medium ? 25 : 0) +
      (evidence.fps ? 15 : 0) + (evidence.episode ? 10 : evidence.archive ? 3 : 0);
    const match = evidence.hash ? 'Dosya özeti eşleşiyor' : evidence.release ? 'Sürüm adı eşleşiyor' :
      evidence.medium ? 'Yayın türü eşleşiyor' : evidence.fps ? 'Kare hızı eşleşiyor' :
      evidence.episode ? 'Bölüm eşleşiyor' : 'Senkron doğrulanmadı';
    return [{ ...candidate, evidence, score, match }];
  }).sort((a, b) => b.score - a.score).filter(candidate => {
    const key = JSON.stringify([candidate.service, candidate.id, candidate.fileId]);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

export function manualOptions(ranked) {
  const releases = new Map();
  return ranked.filter(candidate => {
    const release = releaseKey(candidate.release);
    const key = release.length > 12 ? release + '|' + (frameRate(candidate.fps) ?? '') : '';
    if (!key) return true;
    if (releases.has(key) && releases.get(key) !== candidate.service) return false;
    releases.set(key, candidate.service);
    return true;
  });
}

export function prioritize(candidates, hints) {
  return manualOptions(rankCandidates(candidates, hints));
}
