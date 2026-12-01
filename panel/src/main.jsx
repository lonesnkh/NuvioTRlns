import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';

const emptySource = { id: '', name: '', kind: 'video', url: '', enabled: true, rightsConfirmed: false };
const statusLabels = { ok: 'Çalışıyor', failed: 'Erişilemiyor', disabled: 'Devre dışı' };
const serviceLabels = { planned: 'Planlandı', configured: 'Anahtar tanımlı', 'needs-key': 'Anahtar gerekli' };

async function api(path, method = 'GET', body) {
  const response = await fetch('/api/' + path, {
    method, headers: { 'X-NuvioTRlns-Admin': '1', ...(body && { 'Content-Type': 'application/json' }) },
    ...(body && { body: JSON.stringify(body) })
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || 'İşlem tamamlanamadı.');
  return data;
}

function SourceForm({ source, editing, locked, onChange, onSave, onCancel }) {
  const field = (name, value) => onChange({ ...source, [name]: value });
  return <form onSubmit={onSave}>
    <fieldset disabled={locked}>
      <label>Kaynak adı<input required maxLength="80" value={source.name} onChange={e => field('name', e.target.value)} /></label>
      <label>Kimlik<input required readOnly={editing} pattern="[a-z0-9][a-z0-9\-]{0,63}" maxLength="64" placeholder="arsiv-video" value={source.id} onChange={e => field('id', e.target.value)} /></label>
      <label>Kaynak türü<select value={source.kind} onChange={e => field('kind', e.target.value)}>
        <option value="video">Video</option><option value="subtitle">Harici altyazı</option>
      </select></label>
      <label>JSON adresi<input type="url" required maxLength="2048" placeholder="https://arsiv.example.org/video.json" value={source.url} onChange={e => field('url', e.target.value)} /></label>
      <label className="check"><input type="checkbox" checked={source.enabled} onChange={e => field('enabled', e.target.checked)} /> Kaynak etkin</label>
      <label className="check"><input type="checkbox" required checked={source.rightsConfirmed} onChange={e => field('rightsConfirmed', e.target.checked)} /> Bu kaynağı kullanma iznim var</label>
      <div className="actions">
        <button className="primary">{editing ? 'Kaydet' : 'Kaynak ekle'}</button>
        {editing && <button type="button" onClick={onCancel}>Vazgeç</button>}
      </div>
    </fieldset>
  </form>;
}

function SubtitleServices({ services, locked, run }) {
  const [form, setForm] = useState({ type: 'movie', tmdbId: '', season: '', episode: '' });
  const [results, setResults] = useState(null);
  const field = (name, value) => setForm({ ...form, [name]: value });
  const subdl = services.find(service => service.id === 'subdl');
  return <section className="card services" aria-labelledby="services-title">
    <h2 id="services-title">Altyazı servisleri</h2>
    <ul className="service-list">{services.map(service =>
      <li key={service.id}><strong>{service.name}</strong><span>{serviceLabels[service.status]}</span></li>
    )}</ul>
    {subdl?.status === 'configured' && <form onSubmit={e => {
      e.preventDefault();
      setResults(null);
      run(async () => {
        const data = await api('subtitle-search/subdl?' + new URLSearchParams(form), 'POST');
        setResults(data.results);
      });
    }}>
      <fieldset disabled={locked}>
        <legend>SubDL üzerinde Türkçe altyazı ara</legend>
        <div className="search-fields">
          <label>Tür<select value={form.type} onChange={e => field('type', e.target.value)}><option value="movie">Film</option><option value="tv">Dizi</option></select></label>
          <label>TMDB kimliği<input type="number" required min="1" value={form.tmdbId} onChange={e => field('tmdbId', e.target.value)} /></label>
          {form.type === 'tv' && <>
            <label>Sezon<input type="number" required min="0" value={form.season} onChange={e => field('season', e.target.value)} /></label>
            <label>Bölüm<input type="number" required min="1" value={form.episode} onChange={e => field('episode', e.target.value)} /></label>
          </>}
        </div>
        <button>Ara</button>
      </fieldset>
      {results && <p role="status">{results.length ? results.map(result => result.id).join(', ') : 'Sonuç bulunamadı.'}</p>}
    </form>}
  </section>;
}

function App() {
  const [state, setState] = useState(null);
  const [form, setForm] = useState(emptySource);
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState(null);
  useEffect(() => {
    api('state').then(setState).catch(error => setNotice({ text: error.message, error: true }));
  }, []);

  function resetForm() { setForm(emptySource); setEditing(false); }

  async function run(action) {
    setBusy(true);
    setNotice(null);
    try { await action(); }
    catch (error) { setNotice({ text: error.message, error: true }); }
    finally { setBusy(false); }
  }

  function apply(next, text, error = false) {
    setState(next);
    setNotice({ text, error });
  }

  return <>
    <header><div className="shell brand">Nuvio<span>TR</span>lns</div></header>
    <main className="shell">
      <div className="intro">
        <div><h1>Kaynak yönetimi</h1><p>Türkçe dublaj ve altyazı kataloğunuzu yönetin.</p></div>
        <button className="primary" disabled={!state || busy} onClick={() => run(async () => {
          const next = await api('refresh', 'POST');
          apply(next, next.ok ? 'Katalog güncellendi.' : 'Kontrol başarısız. Önceki katalog korunuyor.', !next.ok);
        })}>Kataloğu güncelle</button>
      </div>
      <div className="feedback" aria-live="polite">
        {notice ? <p className={notice.error ? 'error' : 'success'}>{notice.text}</p> : busy ? <p>İşlem sürüyor…</p> : null}
      </div>
      {!state ? <p>{notice ? 'Panel verisi alınamadı.' : 'Yükleniyor…'}</p> : <>
        <div className="stats">
          <div><span>Kaynaklar</span><strong>{state.sources.length}</strong></div>
          <div><span>Yayındaki videolar</span><strong>{state.videos}</strong></div>
          <div><span>Yayındaki altyazılar</span><strong>{state.subtitles}</strong></div>
        </div>
        <div className="workspace">
          <section className="card" aria-labelledby="sources-title">
            <div className="section-head"><h2 id="sources-title">Kaynaklar</h2><a href="/api/export" download>JSON dışa aktar</a></div>
            {state.refreshedAt && <p className="muted">Son başarılı güncelleme <time dateTime={state.refreshedAt}>{new Date(state.refreshedAt).toLocaleString('tr-TR')}</time></p>}
            {state.sources.length === 0 && <p className="empty">Henüz kaynak eklenmedi.</p>}
            <ul className="sources">{state.sources.map(source => {
              const health = Object.hasOwn(state.health, source.id) ? state.health[source.id] : null;
              const status = !source.enabled ? 'disabled' : health?.status;
              return <li key={source.id}>
                <div className="source-title"><strong>{source.name}</strong><span className={'status ' + (status || '')}>{statusLabels[status] || 'Kontrol bekliyor'}</span></div>
                <small>{source.kind === 'video' ? 'Video' : 'Harici altyazı'} · {source.url}</small>
                {health && <p className="muted">{health.detail}</p>}
                <div className="actions">
                  <button disabled={busy} onClick={() => run(async () => {
                    const next = await api('sources/' + source.id + '/test', 'POST');
                    apply(next, next.result.detail, next.result.status !== 'ok');
                  })}>Test et</button>
                  <button disabled={busy} onClick={() => { setForm(source); setEditing(true); document.getElementById('form-title').focus(); }}>Düzenle</button>
                  <button className="delete" disabled={busy} onClick={() => {
                    if (window.confirm(source.name + ' silinsin mi?')) run(async () => {
                      apply(await api('sources/' + source.id, 'DELETE'), 'Kaynak silindi. Yayına uygulamak için kataloğu güncelleyin.');
                      if (form.id === source.id) resetForm();
                    });
                  }}>Sil</button>
                </div>
              </li>;
            })}</ul>
          </section>
          <section className="card" aria-labelledby="form-title">
            <h2 id="form-title" tabIndex="-1">{editing ? 'Kaynağı düzenle' : 'Yeni kaynak'}</h2>
            <SourceForm source={form} editing={editing} locked={busy} onChange={setForm} onCancel={resetForm} onSave={e => {
              e.preventDefault();
              run(async () => {
                const next = await api(editing ? 'sources/' + form.id : 'sources', editing ? 'PUT' : 'POST', form);
                apply(next, 'Kaynak kaydedildi. Yayına uygulamak için kataloğu güncelleyin.');
                resetForm();
              });
            }} />
          </section>
        </div>
        <SubtitleServices services={state.services} locked={busy} run={run} />
      </>}
    </main>
  </>;
}

createRoot(document.getElementById('root')).render(<App />);
