import { lookup } from 'node:dns';
import { request } from 'node:https';
import ipaddr from 'ipaddr.js';
import { videoAvailability } from './video/availability.js';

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

export function videoHead(url) {
  const start = Date.now();
  return new Promise(resolve => {
    const req = request(url, { method: 'HEAD', lookup: publicLookup, signal: AbortSignal.timeout(1800) }, response => {
      response.resume();
      resolve(videoAvailability(response.statusCode, response.headers['content-type'], Date.now() - start));
    });
    req.on('error', () => resolve({ status: 'down' }));
    req.end();
  });
}

export function sourceRequest(url, { probe = false, bearer } = {}) {
  return new Promise((resolve, reject) => {
    const playlist = probe && /\.(?:m3u8|mpd)$/i.test(new URL(url).pathname);
    const subtitle = probe && /\.(srt|vtt|ass|ssa)$/i.test(new URL(url).pathname);
    const req = request(url, {
      lookup: publicLookup, signal: AbortSignal.timeout(8000),
      headers: probe ? (playlist ? {} : { Range: subtitle ? 'bytes=0-4095' : 'bytes=0-63' })
        : { Accept: 'application/json', ...(bearer ? { Authorization: 'Bearer ' + bearer } : {}) }
    }, response => {
      response.on('error', reject);
      const status = response.statusCode;
      if (status !== 200 && !(probe && status === 206)) {
        response.destroy();
        const error = new Error('Kaynak HTTP ' + status + ' döndürdü.');
        error.status = status;
        reject(error);
        return;
      }
      const contentType = String(response.headers['content-type'] || '').toLowerCase().split(';')[0];
      if (probe && !/^(?:video\/|audio\/|application\/(?:octet-stream|dash\+xml|vnd\.apple\.mpegurl|(?:x-)?mpegurl|x-subrip)|text\/(?:plain|vtt|(?:x-)?ssa|(?:x-)?ass|(?:x-)?mpegurl))/.test(contentType)) {
        response.destroy();
        reject(new Error('Medya veya altyazı içerik türü alınamadı.'));
        return;
      }
      let size = 0;
      const chunks = [];
      const cap = playlist || subtitle ? 32 * 1024 : 1024 * 1024;
      response.on('data', chunk => {
        if (probe && !playlist && !subtitle) {
          resolve(undefined);
          response.destroy();
          return;
        }
        const remaining = cap - size;
        size += chunk.length;
        if (size > cap) {
          if (probe) {
            chunks.push(chunk.subarray(0, remaining));
            resolve({ sample: Buffer.concat(chunks).toString('utf8'), contentType, complete: false });
          } else reject(new Error('Kaynak JSON dosyası 1 MiB sınırını aşıyor.'));
          response.destroy();
          return;
        }
        chunks.push(chunk);
      });
      response.on('end', () => {
        if (probe) {
          if (!size) { reject(new Error('Medya veya altyazı yanıtı boş.')); return; }
          resolve({ sample: Buffer.concat(chunks).toString('utf8'), contentType, complete: status === 200 });
          return;
        }
        try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))); }
        catch { reject(new Error('Kaynak JSON olarak okunamadı.')); }
      });
    });
    req.on('error', reject);
    req.end();
  });
}
