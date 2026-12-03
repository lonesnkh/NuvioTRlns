import manifest from '../plugins/v1/manifest.json' with { type: 'json' };
import release from '../plugins/v1/release.json' with { type: 'json' };
import sourceLines from './native-provider-source.json' with { type: 'json' };
import presets from '../config/addon-presets.json' with { type: 'json' };
import { digest } from './subtitles.js';

const directory = '/native/v1/';
const upstreamRuntime = 'https://raw.githubusercontent.com/lonesnkh/NuvioTRlns/main/plugins/v1/runtime.json';
const source = sourceLines.join('\n');

export const nativeAsset = path => /^\/native\/v1\/(?:manifest\.json|runtime\.json|release\.json|dynamic\.js)$/.test(path);

export async function nativeRepository(path, origin) {
  const headers = { 'Access-Control-Allow-Origin': '*', 'Cache-Control': 'public, max-age=300',
    'X-Content-Type-Options': 'nosniff' };
  if (path === presets.familyNative) return Response.json(manifest, { headers });
  if (path === directory + 'runtime.json') {
    return Response.json({ schema: 1, origin }, { headers });
  }
  if (await digest(source) !== release.sha256) throw Error('native-provider-integrity');
  const parts = source.split("'" + upstreamRuntime + "'");
  if (parts.length !== 2) throw Error('native-provider-integrity');
  const bundle = parts.join(JSON.stringify(origin + directory + 'runtime.json'));
  if (path === directory + 'release.json') return Response.json({
    version: release.version, sha256: await digest(bundle)
  }, { headers });
  return new Response(bundle, {
    headers: { ...headers, 'Content-Type': 'application/javascript; charset=utf-8',
      'Cache-Control': 'public, max-age=3600' }
  });
}
