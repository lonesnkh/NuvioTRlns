import { normalize } from 'node:path';
import { sourceOrigins } from '../server/model.js';
import { readJson, writeJson } from '../server/state.js';
import { prepareVideoCatalog } from '../server/video/prepare.js';

try {
  const file = normalize(process.env.VIDEO_SOURCES_FILE || 'data/state.json');
  const data = await readJson(file);
  const snapshot = await prepareVideoCatalog(Array.isArray(data) ? data : data?.sources, sourceOrigins(process.env.SOURCE_ORIGINS), {
    inputFeed: Array.isArray(data?.items) ? data : undefined,
    report: (id, status, count) => console.log(id, status, count)
  });
  await writeJson('data/video-catalog.json', JSON.parse(snapshot));
  console.log(JSON.parse(snapshot).videos.length + ' doğrulanmış akış yerel aile kataloğuna yazıldı.');
} catch (error) {
  const text = String(error.message);
  console.error(/^(?:Etkin |Doğrulanmış |TMDB_READ_TOKEN |Video listesi )/.test(text) ? text : 'Video kataloğu hazırlanamadı. Önceki liste korundu.');
  process.exitCode = 1;
}
