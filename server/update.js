import { normalizeSources, refreshCatalog } from './catalog.js';
import { EMPTY_CATALOG, sourceOrigins } from './model.js';
import { readJson, writeJson } from './state.js';

try {
  const origins = sourceOrigins(process.env.SOURCE_ORIGINS);
  const sources = normalizeSources(await readJson(process.env.CATALOG_SOURCES_FILE || 'config/public-sources.json'), origins);
  if (sources.some(source => source.authEnv)) throw new Error('Kimlik doğrulamalı kaynaklar açık kataloğa aktarılamaz.');
  const path = process.env.CATALOG_FILE || 'catalog.json';
  const previous = await readJson(path, EMPTY_CATALOG);
  const result = await refreshCatalog(sources, previous, origins);
  for (const source of sources) {
    const entry = result.health[source.id];
    console.log(source.id + ' | ' + entry.status + ' | ' + entry.detail);
  }
  if (process.env.HEALTH_FILE) await writeJson(process.env.HEALTH_FILE, result.health);
  if (result.ok) {
    if (JSON.stringify(result.catalog) !== JSON.stringify(previous)) await writeJson(path, result.catalog);
    console.log('Katalog doğrulandı. Video: ' + result.catalog.videos.length + ', altyazı: ' + result.catalog.subtitles.length);
  } else {
    console.error('Başarısız kontrol. Önceki katalog korundu.');
    process.exitCode = 1;
  }
} catch {
  console.error('Kaynak yapılandırması veya katalog dosyası okunamadı/yazılamadı.');
  process.exitCode = 1;
}
