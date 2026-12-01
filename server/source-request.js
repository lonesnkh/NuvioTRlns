import { lookup } from 'node:dns';
import { request } from 'node:https';
import ipaddr from 'ipaddr.js';

function publicLookup(host, options, callback) {
  lookup(host, { ...options, all: true }, (error, addresses) => {
    if (error) return callback(error);
    if (!addresses.length || addresses.some(({ address }) => ipaddr.process(address).range() !== 'unicast')) {
      return callback(new Error('Kaynak genel IP adreslerine çözülmeli.'));
    }
    if (options.all) return callback(null, addresses);
    return callback(null, addresses[0].address, addresses[0].family);
  });
}

export function sourceRequest(url, { probe = false } = {}) {
  return new Promise((resolve, reject) => {
    const req = request(url, {
      lookup: publicLookup,
      signal: AbortSignal.timeout(8000),
      headers: probe ? { Range: 'bytes=0-63' } : { Accept: 'application/json' }
    }, response => {
      if (response.statusCode !== 200 && !(probe && response.statusCode === 206)) {
        response.destroy();
        reject(new Error('Kaynak HTTP ' + response.statusCode + ' döndürdü.'));
        return;
      }
      const contentType = String(response.headers['content-type'] || '').toLowerCase();
      if (probe && !/^(?:video\/|audio\/|application\/(?:octet-stream|dash\+xml|vnd\.apple\.mpegurl|(?:x-)?mpegurl|x-subrip)|text\/(?:plain|vtt|(?:x-)?ssa|(?:x-)?ass|(?:x-)?mpegurl))/.test(contentType)) {
        response.destroy();
        reject(new Error('Medya veya altyazı içerik türü alınamadı.'));
        return;
      }
      let bytes = 0;
      const chunks = [];
      response.on('error', reject);
      response.on('data', chunk => {
        if (probe) {
          resolve();
          response.destroy();
          return;
        }
        bytes += chunk.length;
        if (bytes > 1024 * 1024) {
          reject(new Error('Kaynak JSON dosyası 1 MiB sınırını aşıyor.'));
          response.destroy();
          return;
        }
        chunks.push(chunk);
      });
      response.on('end', () => {
        if (probe) return reject(new Error('Medya veya altyazı yanıtı boş.'));
        try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))); }
        catch { reject(new Error('Kaynak JSON olarak okunamadı.')); }
      });
    });
    req.on('error', reject);
    req.end();
  });
}
