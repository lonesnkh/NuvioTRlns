import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { addonRequest } from '../server/addon.js';
import { parseVideoCatalog, videoStreams } from '../server/video/engine.js';
import { videoHead } from '../server/source-request.js';

const port = 4186;
const origin = '127.0.0.1:' + port;
const manifest = { id: 'org.nuviotrlns.video.preview', version: '0.1.0', name: 'NuvioTRlns · Yerel Video Testi',
  description: 'Bu bilgisayardaki doğrulanmış video kaynakları.', resources: ['stream'],
  types: ['movie', 'series'], idPrefixes: ['tt', 'tmdb:'], catalogs: [] };
const server = createServer(async (request, response) => {
  const json = (status, body) => {
    response.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff' });
    response.end(request.method === 'HEAD' ? undefined : JSON.stringify(body));
  };
  if (![origin, 'localhost:' + port].includes(request.headers.host) ||
      !['GET', 'HEAD'].includes(request.method)) return json(403, {});
  try {
    const url = new URL(request.url, 'http://' + origin);
    if (url.pathname === '/manifest.json') return json(200, manifest);
    const route = addonRequest('/addon' + url.pathname);
    if (route?.resource !== 'stream') return json(404, {});
    const catalog = parseVideoCatalog(JSON.stringify(JSON.parse(await readFile('data/video-catalog.json', 'utf8'))));
    if (!catalog) return json(503, { streams: [] });
    return json(200, route.key ? { streams: await videoStreams(catalog, route.key, {
      preference: new URLSearchParams(route.extras).get('audioLanguage'), probe: videoHead
    }) } : route.empty);
  } catch { return json(503, { streams: [] }); }
});
server.listen(port, '127.0.0.1', () => console.log('Nuvio yerel video eklentisi: http://' + origin + '/manifest.json'));
