import { writeFileSync, mkdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { createInterface } from 'node:readline/promises';

const adminKey = process.env.SUPABASE_SECRET_KEY;
try {
  const project = new URL(process.env.SUPABASE_URL);
  if (project.protocol !== 'https:' || !/^[a-z0-9]+\.supabase\.co$/.test(project.hostname) ||
      project.username || project.password || project.port || !adminKey) throw Error('Supabase bağlantısı yapılandırılmamış.');
  const headers = { apikey: adminKey, ...(adminKey.startsWith('eyJ') ? { Authorization: 'Bearer ' + adminKey } : {}) };
  async function call(path, body) {
    const response = await fetch(project.origin + path, { method: body ? 'POST' : 'GET',
      redirect: 'error', signal: AbortSignal.timeout(12000), headers: { ...headers,
        ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body && JSON.stringify(body) });
    if (!response.ok) { await response.body?.cancel(); throw Error('Supabase HTTP ' + response.status + ' döndürdü.'); }
    return response.json();
  }

  const users = (await call('/auth/v1/admin/users?page=1&per_page=100')).users;
  if (!Array.isArray(users) || users.length === 0 || users.length >= 100) throw Error('Mevcut hesap listesi doğrulanamadı.');
  let selected;
  if (process.argv.includes('--single')) {
    if (users.length !== 1) throw Error('Birden fazla hesap var. Kodu hedef hesabı yerelde seçerek oluşturun.');
    selected = users[0];
  } else {
    const input = createInterface({ input: process.stdin, output: process.stdout });
    let email;
    try { email = (await input.question('Cihaz bağlanacak mevcut aile hesabının e-postası: ')).trim().toLowerCase(); }
    finally { input.close(); }
    selected = users.find(user => user.email?.toLowerCase() === email);
  }
  if (!selected?.email || !selected?.email_confirmed_at || !/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(selected.id)) {
    throw Error('Doğrulanmış mevcut aile hesabı bulunamadı.');
  }
  const record = await call('/auth/v1/admin/generate_link', { type: 'magiclink', email: selected.email });
  const returnedId = record.id ?? record.user?.id;
  if (returnedId !== selected.id) throw Error('Bağlantının hedef hesabı doğrulanamadı.');
  const code = record.hashed_token ?? record.properties?.hashed_token;
  if (!/^[a-f0-9]{64}$/i.test(code ?? '')) throw Error('Supabase geçerli bir bağlantı kodu döndürmedi.');
  const file = resolve(process.env.NUVIO_PAIR_OUTPUT || 'data/aile-baglanti-kodu.txt');
  mkdirSync(resolve(file, '..'), { recursive: true });
  writeFileSync(file, code + '\n', { mode: 0o600, flag: 'wx' });
  console.log('Tek kullanımlık kod yerel dosyaya kaydedildi.');
} catch (error) {
  console.error(/^(Supabase |Mevcut |Birden |Doğrulanmış |Bağlantının )/.test(error.message) ?
    error.message : 'Bağlantı kodu dosyası oluşturulamadı. Önceki kod dosyası varsa kaldırıp yeniden deneyin.');
  process.exitCode = 1;
}
