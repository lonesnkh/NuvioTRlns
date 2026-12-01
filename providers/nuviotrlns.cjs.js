// Nuvio loads this standalone CommonJS script. Keep it dependency-free.
var catalogUrl = 'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/catalog.json';

function integer(value, minimum) {
  return (typeof value === 'number' || typeof value === 'string') &&
    /^\d+$/.test(String(value)) && Number.isSafeInteger(Number(value)) &&
    Number(value) >= minimum;
}

function getStreams(tmdbId, mediaType, season, episode) {
  if (!integer(tmdbId, 1) || (mediaType !== 'movie' && mediaType !== 'tv') ||
      (mediaType === 'tv' && (!integer(season, 0) || !integer(episode, 1)))) {
    return Promise.resolve([]);
  }

  return Promise.resolve().then(function () {
    return fetch(catalogUrl);
  }).then(function (response) {
    if (!response.ok) return [];
    return response.json().then(function (catalog) {
      if (catalog.schema !== 1 || !Array.isArray(catalog.videos)) return [];
      return catalog.videos.filter(function (video) {
        return video && video.type === mediaType && video.tmdbId === Number(tmdbId) &&
          (mediaType === 'movie' || (video.season === Number(season) && video.episode === Number(episode))) &&
          (Array.isArray(video.audio) && Array.isArray(video.subtitles) &&
           (video.audio.includes('tr') || video.subtitles.includes('tr') || video.externalTurkish === true)) &&
          typeof video.url === 'string' && /^https:\/\//i.test(video.url);
      }).map(function (video) {
        var labels = [];
        if (video.audio.includes('tr')) labels.push('Türkçe dublaj');
        if (video.subtitles.includes('tr')) labels.push('Türkçe altyazı');
        if (video.externalTurkish === true) labels.push('Harici Türkçe altyazı');
        return {
          name: video.source,
          title: [video.title, video.quality].concat(labels).filter(Boolean).join(' · '),
          quality: video.quality || 'Bilinmiyor',
          url: video.url
        };
      });
    });
  }).catch(function () {
    return [];
  });
}

module.exports = { getStreams: getStreams };
