export const page = `<!doctype html>
<html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>NuvioTRlns Aile</title><main>
<h1>NuvioTRlns Aile</h1>
<p>Aile hesabınızla giriş yapıp Nuvio için kişisel altyazı bağlantınızı oluşturun.</p>
<form id="login" method="post" action="/family">
  <p><label>E-posta <input name="email" type="email" autocomplete="username" required></label></p>
  <p><label>Parola <input name="password" type="password" autocomplete="current-password" required></label></p>
  <button>Giriş yap</button>
</form>
<form id="password" method="post" action="/family" hidden>
  <p><label>Yeni parola <input name="password" type="password" minlength="12" autocomplete="new-password" required></label></p>
  <button>Parolayı kaydet</button>
</form>
<section id="links" hidden>
  <p><button type="button" id="issue">Kişisel eklenti bağlantısı oluştur</button>
  <button type="button" id="revoke">Bağlantılarımı iptal et</button>
  <button type="button" id="logout">Oturumu kapat</button></p>
  <p id="result" hidden><label>Bağlantıyı Nuvio Addons bölümüne yapıştırın
  <textarea id="url" readonly rows="3" cols="36" spellcheck="false"></textarea></label></p>
</section>
<p id="status" role="status" aria-live="polite"></p>
</main><script src="/family-client.js" type="module"></script></html>`;

export const client = `
const get = id => document.getElementById(id);
const login = get('login'), password = get('password'), links = get('links'), notice = get('status');
let token;
const fragment = new URLSearchParams(location.hash.slice(1));
if (location.hash) history.replaceState(null, '', location.pathname);
if (['invite', 'recovery'].includes(fragment.get('type')) && fragment.get('access_token')) {
  token = fragment.get('access_token');
  login.hidden = true;
  password.hidden = false;
}
async function api(path, method, body) {
  const response = await fetch('/family/' + path, {
    method, headers: { ...(token ? { Authorization: 'Bearer ' + token } : {}), 'Content-Type': 'application/json' },
    body: body ? JSON.stringify(body) : undefined
  });
  if (!response.ok) throw Error('İşlem tamamlanamadı. Davetinizi, parolanızı veya kullanım sınırını kontrol edin.');
  return response.json();
}
async function run(button, action) {
  button.disabled = true;
  notice.textContent = '';
  try { await action(); }
  catch (error) { notice.textContent = error instanceof TypeError ? 'Bağlantı kurulamadı.' : error.message; }
  finally { button.disabled = false; }
}
login.addEventListener('submit', event => {
  event.preventDefault();
  const fields = Object.fromEntries(new FormData(login));
  login.reset();
  run(event.submitter, async () => {
    token = (await api('session', 'POST', fields)).token;
    login.hidden = true;
    links.hidden = false;
  });
});
password.addEventListener('submit', event => {
  event.preventDefault();
  const fields = Object.fromEntries(new FormData(password));
  password.reset();
  run(event.submitter, async () => {
    await api('password', 'POST', fields);
    token = undefined;
    login.hidden = false;
    password.hidden = true;
    notice.textContent = 'Parola kaydedildi. Giriş yapabilirsiniz.';
  });
});
get('issue').addEventListener('click', event => run(event.currentTarget, async () => {
  const { url, expiry } = await api('addon-link', 'POST');
  get('url').value = url;
  get('result').hidden = false;
  notice.textContent = 'Kişisel bağlantı ' + new Date(expiry).toLocaleDateString('tr-TR') + ' tarihine kadar geçerli.';
}));
get('revoke').addEventListener('click', event => {
  if (!window.confirm('Bu hesaptaki bütün kişisel eklenti bağlantıları iptal edilsin mi?')) return;
  run(event.currentTarget, async () => {
    await api('addon-link', 'DELETE');
    get('url').value = '';
    get('result').hidden = true;
    notice.textContent = 'Kişisel bağlantılar iptal edildi.';
  });
});
get('logout').addEventListener('click', () => {
  token = undefined;
  get('url').value = '';
  get('result').hidden = true;
  links.hidden = true;
  login.hidden = false;
  notice.textContent = 'Oturum bu sekmede kapatıldı.';
});`;
