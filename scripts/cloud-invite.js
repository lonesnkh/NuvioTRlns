import { mkdirSync, writeFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline/promises';
import { stdin, stdout } from 'node:process';

const input = createInterface({ input: stdin, output: stdout });
try {
  const email = (await input.question('Davet edilecek kişinin e-posta adresi: ')).trim();
  input.close();
  if (email.length > 256 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) throw Error('Geçerli bir e-posta adresi kullanın.');
  const project = new URL(process.env.SUPABASE_URL);
  const host = process.env.CLOUDFLARE_WORKER_URL?.trim() ?? '';
  const worker = new URL(/^[a-z0-9.-]+\/?$/i.test(host) ? 'https://' + host : host);
  const key = process.env.SUPABASE_SECRET_KEY;
  if (!/^https:\/\/[a-z0-9]+\.supabase\.co(?:\/rest\/v1)?\/?$/.test(project.href) ||
      !/^https:\/\/[a-z0-9.-]+\.workers\.dev\/$/.test(worker.href) || !key) {
    throw Error('Yerel Supabase ve Worker ayarlarını kontrol edin.');
  }
  const callback = worker.origin + '/family';
  async function post(path, body) {
    return fetch(project.origin + path, { method: 'POST', redirect: 'error',
      signal: AbortSignal.timeout(15000),
      headers: { apikey: key, ...(key.startsWith('eyJ') ? { Authorization: 'Bearer ' + key } : {}),
        'Content-Type': 'application/json' },
      body: JSON.stringify(body) });
  }

  // Generate the link locally without sending an email.
  const result = await post('/auth/v1/admin/generate_link?redirect_to=' + encodeURIComponent(callback),
    { type: 'invite', email, redirect_to: callback });
  if (!result.ok) throw Error('Davet oluşturulamadı (HTTP ' + result.status + ').');
  const record = await result.json();
  const link = new URL(record.action_link ?? record.properties?.action_link);
  if (link.origin !== project.origin || link.pathname !== '/auth/v1/verify' ||
      link.searchParams.get('redirect_to') !== callback) throw Error('Davet dönüş adresi doğrulanamadı.');

  const active = await post('/rest/v1/rpc/nuviotrlns_activate_member', { member_email: email });
  if (!active.ok || await active.json() !== true) throw Error('Aile üyeliği etkinleştirilemedi.');
  mkdirSync('data', { recursive: true });
  const path = 'data/aile-daveti-' + randomUUID() + '.txt';
  writeFileSync(path, link.href + '\n', { mode: 0o600, flag: 'wx' });
  console.log('Kişiye özel davet dosyası hazır:', path);
} catch (error) {
  console.error(/^(Geçerli|Yerel|Davet |Aile )/.test(error.message) ? error.message : 'Davet oluşturulamadı.');
  process.exitCode = 1;
} finally {
  input.close();
}
