import { execFileSync } from 'node:child_process';
import { closeSync, copyFileSync, existsSync, mkdirSync, openSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { prepareProduction } from './production.mjs';

const root = fileURLToPath(new URL('../', import.meta.url));
const upstream = 'https://github.com/NuvioMedia/NuvioMobile.git';
const revision = '3cfc311b494f25213f5b95a3afdfa619b83ceb50';
const production = process.argv[2] === '--production';
const target = resolve(root, '.android-build', production ? 'mobile-prod' : 'nuvio-mobile-1.0.1');
const fixture = 'androidApp/src/androidTest/kotlin/com/nuvio/android/NuvioTRlnsBaseTest.kt';
const git = (...args) => execFileSync('git', ['-c', 'core.longpaths=true', '-C', target, ...args], {
  encoding: 'utf8',
  stdio: ['ignore', 'pipe', 'inherit'],
}).trim();

if (!existsSync(resolve(target, '.git'))) {
  mkdirSync(target, { recursive: true });
  git('init', '--quiet');
}

let checkedOutRevision;
try {
  checkedOutRevision = git('rev-parse', '--verify', '--quiet', 'HEAD');
} catch (error) {
  if (error.status !== 1) throw error;
}
if (!checkedOutRevision) {
  git('fetch', '--quiet', '--depth=1', '--no-tags', upstream, 'refs/tags/1.0.1');
  if (git('rev-parse', 'FETCH_HEAD^{commit}') !== revision) {
    throw new Error('Nuvio Mobile 1.0.1 etiketi beklenen revizyonu göstermiyor.');
  }
  git('checkout', '--quiet', '--detach', revision);
}
if (git('rev-parse', 'HEAD') !== revision || (!production && git('status', '--porcelain', '--untracked-files=no'))) {
  throw new Error('Nuvio Mobile çalışma kopyası değişmiş. Kaynakları ayrı bir konuma kaydedip temiz bir kopya hazırlayın.');
}

const test = resolve(target, fixture);
mkdirSync(dirname(test), { recursive: true });
if (production) prepareProduction({ root, target, git });
else copyFileSync(resolve(root, 'android-mobile/NuvioTRlnsBaseTest.kt'), test);
// The upstream generation task declares this file as an input even for a
// credential-free debug build. Do not overwrite an existing local SDK setup.
closeSync(openSync(resolve(target, 'local.properties'), 'a'));
console.log(`Nuvio Mobile 1.0.1 (${revision}) hazır: ${target}`);
