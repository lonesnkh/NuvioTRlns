const generic = ['application/vnd.apple.mpegurl', 'application/x-mpegurl', 'application/mpegurl',
  'text/x-mpegurl', 'text/mpegurl'];

function hlsTracks(text, kind) {
  const lines = text.split(/\r?\n/).filter(line => line.startsWith('#EXT-X-MEDIA:'));
  const values = lines.filter(line => new RegExp('(?:^|[:,])TYPE=' + kind + '(?:,|$)', 'i').test(line));
  const languages = values.map(line => /(?:^|[:,])LANGUAGE="([^"]+)"/i.exec(line)?.[1]?.toLowerCase());
  if (!values.length || languages.some(lang => !lang)) return { status: 'unverified' };
  return { status: languages.some(lang => /^(?:tr|tur|tr-tr)$/.test(lang)) ? 'verified' : 'absent' };
}

export function languageEvidence(url, probe, entry) {
  const declared = {
    audio: { status: entry.audio.includes('tr') ? 'declared' : 'unverified' },
    subtitles: { status: entry.subtitles.includes('tr') ? 'declared' : 'unverified' }
  };
  if (typeof probe?.sample !== 'string' || !probe.complete ||
      !(/\.m3u8$/i.test(new URL(url).pathname) || generic.includes(probe.contentType)) ||
      !probe.sample.startsWith('#EXTM3U')) return declared;
  const audio = hlsTracks(probe.sample, 'AUDIO');
  const subtitles = hlsTracks(probe.sample, 'SUBTITLES');
  return {
    audio: audio.status === 'unverified' ? declared.audio : audio,
    subtitles: subtitles.status === 'unverified' ? declared.subtitles : subtitles
  };
}

export function applyLanguageEvidence(entry, probe) {
  const evidence = languageEvidence(entry.url, probe, entry);
  const next = { ...entry, languageEvidence: evidence };
  for (const key of ['audio', 'subtitles']) {
    if (evidence[key].status === 'verified' && !entry[key].includes('tr')) next[key] = [...entry[key], 'tr'];
    if (evidence[key].status === 'absent') next[key] = entry[key].filter(value => value !== 'tr');
  }
  return next;
}
