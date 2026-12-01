export const origin = 'https://arsiv.example.org';
export const origins = new Set([origin]);
export const videoSource = {
  id: 'video', kind: 'video', enabled: true, rightsConfirmed: true,
  name: 'Örnek arşiv', url: origin + '/video.json'
};
export const subtitleSource = {
  ...videoSource, id: 'subtitle', kind: 'subtitle', url: origin + '/subtitle.json'
};

const movie = { type: 'movie', tmdbId: 42, imdbId: 'tt0000042', title: 'Örnek film' };
const episode = { type: 'tv', tmdbId: 42, imdbId: 'tt0001420', season: 0, episode: 2, title: 'Özel bölüm' };
export const videos = [
  { ...movie, url: origin + '/film.mp4', audio: ['tr-TR'], quality: '1080p' },
  { ...movie, url: origin + '/film-eng.mp4', audio: ['en'] },
  { ...movie, tmdbId: 62, url: origin + '/film-unmatched.mp4' },
  { ...episode, url: origin + '/dizi.m3u8', subtitles: ['TUR'] },
  { ...episode, episode: 3, url: origin + '/dizi-3.m3u8', audio: ['tr'] }
];
export const subtitles = [
  { ...movie, url: origin + '/film.srt', language: 'tur' },
  { ...episode, url: origin + '/dizi.vtt', language: 'en' }
];

export async function fakeSourceRequest(url, options) {
  if (options?.probe) return undefined;
  if (url === videoSource.url) return { schema: 1, items: videos };
  if (url === subtitleSource.url) return { schema: 1, items: subtitles };
  throw new Error('Bilinmeyen kaynak');
}
