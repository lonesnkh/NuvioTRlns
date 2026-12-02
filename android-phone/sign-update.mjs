import { createHash, createPrivateKey, createPublicKey, sign } from 'node:crypto';
import { createReadStream, readFileSync, statSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

const repository = 'https://github.com/lonesnkh/NuvioTRlns/releases/';
const packages = { phone: 'org.nuviotrlns.phone', tv: 'org.nuviotrlns.tv' };

function releaseScope(channel, artifact, platform) {
  if (channel.hostname !== 'github.com') return artifact.origin === channel.origin;
  return channel.href === repository + 'latest/download/' + platform + '.json' &&
    artifact.search === '' && artifact.origin === new URL(repository).origin &&
    new RegExp('^/lonesnkh/NuvioTRlns/releases/download/android-[0-9]+/' + platform + '\\.apk$').test(artifact.pathname);
}

export function signedRelease(metadata, privateKey, now = Math.floor(Date.now() / 1000)) {
  const { artifact, channel, size, sha256, versionCode, expiresAt, platform = 'phone' } = metadata;
  const packageName = Object.hasOwn(packages, platform) ? packages[platform] : null;
  const maxBytes = (platform === 'tv' ? 256 : 125) * 1024 * 1024;
  const apk = new URL(artifact);
  const manifest = new URL(channel);
  if ([apk, manifest].some(url => url.protocol !== 'https:' || url.username || url.password || url.hash ||
      url.port || !/^[a-z0-9-]+(?:\.[a-z0-9-]+)+$/i.test(url.hostname) ||
      /^[.\d]+$/.test(url.hostname) || url.hostname.endsWith('.local')) ||
      !packageName || !releaseScope(manifest, apk, platform) || !apk.pathname.endsWith('.apk') || !Number.isSafeInteger(size) ||
      size < 1 || size > maxBytes || !/^[a-f0-9]{64}$/.test(sha256) || !Number.isSafeInteger(versionCode) ||
      versionCode < 1 || !Number.isSafeInteger(expiresAt) || expiresAt <= now || expiresAt - now > 31 * 86400 ||
      privateKey.asymmetricKeyType !== 'ec' || privateKey.asymmetricKeyDetails?.namedCurve !== 'prime256v1') {
    throw Error('Güncelleme bildirimi sınırları doğrulanamadı.');
  }
  const payload = Buffer.from(JSON.stringify({ schema: 1, package: packageName, versionCode, expiresAt,
    apk: apk.href, sha256, bytes: size }));
  return { payload: payload.toString('base64'), signature: sign('sha256', payload, privateKey).toString('base64') };
}

function capture(binary, args) {
  const result = spawnSync(binary, args, { encoding: 'utf8', windowsHide: true, timeout: 30_000, maxBuffer: 1024 * 1024 });
  if (result.status !== 0) throw Error('Android imzalama veya paket doğrulaması başarısız.');
  return result.stdout;
}

export async function writeRelease(artifactFile, artifact, channel, output, platform = 'phone') {
  if (!artifactFile || !artifact || !channel || !output) throw Error('APK dosyası, APK URL’si, kanal URL’si ve çıktı yolu gerekli.');
  const env = process.env;
  const packageName = Object.hasOwn(packages, platform) ? packages[platform] : null;
  if (!packageName) throw Error('Android platformu geçersiz.');
  const maxBytes = (platform === 'tv' ? 256 : 125) * 1024 * 1024;
  const certificate = env[platform === 'tv' ? 'NUVIOTRLNS_TV_CERT_SHA256' : 'NUVIOTRLNS_PHONE_CERT_SHA256'];
  if (!/^[a-f0-9]{64}$/.test(certificate ?? '') || !env.NUVIOTRLNS_APKSIGNER_JAR || !env.NUVIOTRLNS_AAPT2 ||
      !env.NUVIOTRLNS_UPDATE_SIGNING_KEY_FILE) throw Error('İmzalama ve Android doğrulama ayarları eksik.');
  const signatures = capture('java', ['-jar', env.NUVIOTRLNS_APKSIGNER_JAR, 'verify', '--min-sdk-version', platform === 'tv' ? '24' : '26',
    '--print-certs', artifactFile]);
  const signers = [...signatures.matchAll(/^Signer #\d+ certificate SHA-256 digest: ([a-f0-9]{64})\r?$/gm)];
  if (signers.length !== 1 || signers[0][1] !== certificate) throw Error('APK sürüm sertifikası eşleşmiyor.');
  const packageLine = /^package: name='([^']+)' versionCode='(\d+)'/m.exec(
    capture(env.NUVIOTRLNS_AAPT2, ['dump', 'badging', artifactFile]));
  if (packageLine?.[1] !== packageName) throw Error('Telefon paket kimliği eşleşmiyor.');
  const info = statSync(artifactFile);
  if (!info.isFile() || info.size < 1 || info.size > maxBytes) throw Error('APK boyutu sınır dışında.');
  const digest = createHash('sha256');
  let size = 0;
  for await (const chunk of createReadStream(artifactFile)) {
    size += chunk.length;
    if (size > info.size) throw Error('APK hazırlanırken değişti.');
    digest.update(chunk);
  }
  if (size !== info.size) throw Error('APK hazırlanırken değişti.');
  const key = createPrivateKey({ key: readFileSync(env.NUVIOTRLNS_UPDATE_SIGNING_KEY_FILE),
    passphrase: env.NUVIOTRLNS_UPDATE_SIGNING_KEY_PASSWORD });
  const pin = createPublicKey(key).export({ type: 'spki', format: 'der' }).toString('base64');
  if (pin !== env.NUVIOTRLNS_UPDATE_PUBLIC_KEY) throw Error('Sürüm bildirim anahtarı uygulamadaki açık anahtarla eşleşmiyor.');
  const data = signedRelease({ artifact, channel, size, sha256: digest.digest('hex'), platform,
    versionCode: Number(packageLine[2]), expiresAt: Math.floor(Date.now() / 1000) + 30 * 86400 }, key);
  writeFileSync(output, JSON.stringify(data) + '\n', { mode: 0o644, flag: 'wx' });
  console.log('İmzalı sürüm bildirimi yazıldı.');
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  writeRelease(...process.argv.slice(2)).catch(error => {
    console.error(error.message ?? 'Sürüm bildirimi hazırlanamadı.');
    process.exitCode = 1;
  });
}
