import { copyFileSync, mkdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { writeRelease } from '../android-phone/sign-update.mjs';

const [tag, phone, tv, folder] = process.argv.slice(2);
if (!/^android-[1-9]\d{0,11}$/.test(tag ?? '') || !phone || !tv || !folder) {
  console.error('android-SAYI etiketi, telefon APK, TV APK ve yeni çıktı dizini gerekli.');
  process.exitCode = 1;
} else {
  const output = resolve(folder);
  const releases = 'https://github.com/lonesnkh/NuvioTRlns/releases/';
  try {
    mkdirSync(output);
    for (const [platform, source] of [['phone', phone], ['tv', tv]]) {
      const apk = resolve(output, platform + '.apk');
      copyFileSync(source, apk);
      await writeRelease(apk, releases + 'download/' + tag + '/' + platform + '.apk',
        releases + 'latest/download/' + platform + '.json', resolve(output, platform + '.json'), platform);
    }
    console.log('İki APK ve imzalı bildirimler taslak GitHub sürümüne hazır.');
  } catch {
    console.error('Sürüm paketi tamamlanamadı. Kısmi dizini yayımlamayın.');
    process.exitCode = 1;
  }
}
