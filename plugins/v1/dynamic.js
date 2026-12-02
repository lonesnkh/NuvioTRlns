// Native Nuvio CommonJS provider. This script requests JSON and returns direct URLs.
var runtimeUrl = 'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/plugins/v1/runtime.json';

function validInteger(value, minimum) {
  var raw = String(value);
  return /^\d+$/.test(raw) && Number.isSafeInteger(Number(raw)) && Number(raw) >= minimum;
}

function getJson(address) {
  return fetch(address).then(function (response) {
    return response.ok ? response.json() : null;
  });
}

function getStreams(id, type, season, episode) {
  if (!validInteger(id, 1) || (type !== 'movie' && type !== 'tv') ||
      (type === 'tv' && (!validInteger(season, 0) || !validInteger(episode, 1)))) return Promise.resolve([]);
  var suffix = type === 'tv' ? ':' + Number(season) + ':' + Number(episode) : '';
  var media = 'tmdb:' + Number(id) + suffix;
  return getJson(runtimeUrl).then(function (config) {
    if (!config || config.schema !== 1 || typeof config.origin !== 'string' ||
        !/^https:\/\/[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev$/.test(config.origin)) return null;
    return getJson(config.origin + '/provider/v1/stream/' + (type === 'tv' ? 'series' : 'movie') +
      '/' + encodeURIComponent(media) + '.json');
  }).then(function (data) {
    if (!data || !Array.isArray(data.streams)) return [];
    return data.streams.slice(0, 8).filter(function (stream) {
      return stream && !stream.infoHash && !stream.ytId && !stream.externalUrl && typeof stream.url === 'string' &&
        /^https:\/\/[a-z0-9.-]+(?::443)?\/[^?#\s]*\.(?:mp4|mkv|m3u8|mpd)$/i.test(stream.url);
    }).map(function (stream) {
      return { url: stream.url, name: stream.name, title: stream.title,
        behaviorHints: stream.behaviorHints };
    });
  }).catch(function () { return []; });
}

module.exports = { getStreams: getStreams };
