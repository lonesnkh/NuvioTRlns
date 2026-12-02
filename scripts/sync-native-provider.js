import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const file = name => new URL('../plugins/v1/' + name, import.meta.url);
const script = readFileSync(file('dynamic.js'), 'utf8').replace(/\r\n/g, '\n');
const release = JSON.parse(readFileSync(file('release.json'), 'utf8'));
const sha256 = createHash('sha256').update(script).digest('hex');
if (sha256 !== release.sha256) throw Error('Native sağlayıcı sürüm özeti uyuşmuyor.');
writeFileSync(new URL('../worker/native-provider-source.json', import.meta.url), JSON.stringify(script.split('\n'), null, 2) + '\n');
