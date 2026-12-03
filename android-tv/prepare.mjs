import { copyFileSync, existsSync, mkdirSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const upstream = 'https://github.com/NuvioMedia/NuvioTV.git';
const tag = '1.1.1';
const revision = '4cb3e3492a1e17a911702e74926bedecd593edea';
const patch = fileURLToPath(new URL('./nuviotrlns.patch', import.meta.url));
const checkout = resolve(process.argv[2] ?? '.android-build/NuvioTV');

function git(...args) {
  const result = spawnSync('git', args, { encoding: 'utf8', windowsHide: true });
  if (result.status !== 0) throw Error('Git işlemi başarısız: ' + args[0]);
  return result.stdout.trim();
}

try {
  if (!existsSync(checkout)) git('clone', '--depth', '1', '--branch', tag, upstream, checkout);
  if (git('-C', checkout,'rev-parse','HEAD') !== revision || git('-C', checkout, 'remote', 'get-url', 'origin') !== upstream) {
    throw Error('NuvioTV kaynak sürümü doğrulanamadı.');
  }
  const reverse = spawnSync('git', ['-C', checkout, 'apply', '--reverse', '--check', patch], { windowsHide: true });
  if (reverse.status !== 0) {
    if (git('-C', checkout, 'status', '--porcelain')) throw Error('Derleme kopyasında yerel değişiklikler var. Yeni bir dizin kullanın.');
    git('-C', checkout, 'apply', '--check', patch);
    git('-C', checkout, 'apply', patch);
  }
  const sharedClient = new URL('../android-release/client/org/nuviotrlns/update/', import.meta.url);
  const target = resolve(checkout, 'app/src/main/java/org/nuviotrlns/update');
  mkdirSync(target, { recursive: true });
  for (const name of ['AppUpdater.java', 'ReleaseManifest.java', 'ReleaseNetwork.java', 'UpdateFileProvider.java']) {
    copyFileSync(fileURLToPath(new URL(name, sharedClient)), resolve(target, name));
  }
  for (const name of ['FamilyNativePreset.kt', 'FamilyRepoSync.kt']) {
    copyFileSync(fileURLToPath(new URL('./' + name, import.meta.url)),
      resolve(checkout, 'app/src/main/java/com/nuvio/tv/core/family', name));
  }
  const nativeRepos = resolve(checkout, 'app/src/main/java/org/nuviotrlns/repos');
  mkdirSync(nativeRepos, { recursive: true });
  copyFileSync(fileURLToPath(new URL('../android-shared/RepoList.java', import.meta.url)), resolve(nativeRepos, 'RepoList.java'));
  console.log(checkout);
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
