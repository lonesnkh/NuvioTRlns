import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';

const emptySource = { id: '', name: '', kind: 'video', url: '', enabled: true, rightsConfirmed: false };
const statusLabels = { ok: 'Çalışıyor', failed: 'Erişilemiyor', disabled: 'Devre dışı' };
const serviceLabels = { configured: 'Anahtar tanımlı', 'needs-key': 'Anahtar gerekli' };

async function api(path, method = 'GET', body) {
  const response = await fetch('/api/' + path, {
    method, headers: { 'X-NuvioTRlns-Admin': '1', ...(body && { 'Content-Type': 'application/json' }) },
    ...(body && { body: JSON.stringify(body) })
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || 'İşlem tamamlanamadı.');
  return data;
}

const mappingLabels = {
  tmdbId: 'TMDB kimliği', imdbId: 'IMDb kimliği', title: 'Başlık', url: 'Medya adresi',
  type: 'İçerik türü', season: 'Sezon', episode: 'Bölüm', audio: 'Ses dilleri',
  subtitles: 'Gömülü altyazı dilleri', language: 'Altyazı dili', quality: 'Kalite',
  release: 'Sürüm adı', filename: 'Video dosya adı', fps: 'Kare hızı',
  videoHash: 'OpenSubtitles dosya özeti', videoSize: 'Bayt cinsinden boyut'
};

function SourceForm({ source, editing, locked, onChange, onSave, onCancel, onPreview }) {
  const field = (name, value) => onChange({ ...source, [name]: value });
  const mapped = source.mode === 'api';
  const updateName = name => {
    const slug = name.toLowerCase().replace(/ı/g, 'i').normalize('NFKD')
      .replace(/[^a-z0-9\s-]/g, '').replace(/^[\s-]+/, '').trim().replace(/[\s-]+/g, '-').slice(0, 64);
    onChange({ ...source, name, id: editing || source.idManual ? source.id : slug });
  };
  return <form onSubmit={onSave}>
    <fieldset disabled={locked}>
      <label>Kaynak adı<input required maxLength="80" value={source.name} onChange={e => updateName(e.target.value)} /></label>
      <label>Kimlik<input required readOnly={editing} pattern="[a-z0-9][a-z0-9\-]{0,63}" maxLength="64" placeholder="arsiv-video" value={source.id} onChange={e => onChange({ ...source, id: e.target.value, idManual: true })} /></label>
      <label>Kaynak türü<select value={source.kind} onChange={e => field('kind', e.target.value)}>
        <option value="video">Video</option><option value="subtitle">Harici altyazı</option>
      </select></label>
      <label>Bağlantı biçimi<select value={source.mode || 'json'} onChange={e => field('mode', e.target.value)}>
        <option value="json">NuvioTRlns JSON şeması</option><option value="api">Alan eşleştirmeli JSON API</option>
      </select></label>
      <label>JSON adresi<input type="url" required maxLength="2048" placeholder="https://arsiv.example.org/video.json" value={source.url} onChange={e => field('url', e.target.value)} /></label>
      {mapped && <>
        <label>Liste yolu<input placeholder="data.videos" value={source.itemsPath || ''} onChange={e => field('itemsPath', e.target.value)} /></label>
        <label>Varsayılan içerik türü<select value={source.defaultType || 'movie'} onChange={e => field('defaultType', e.target.value)}>
          <option value="movie">Film</option><option value="tv">Dizi</option>
        </select></label>
        <label>Bearer anahtarının ortam adı<input placeholder="SOURCE_TOKEN_ARSIV" value={source.authEnv || ''} onChange={e => field('authEnv', e.target.value)} /></label>
        <p className="muted">Alan yollarını örneğin media.tmdb_id biçiminde girin. Üst düzey liste için liste yolunu boş bırakın.</p>
        <div className="search-fields">
          {Object.entries(mappingLabels).filter(([key]) => source.kind === 'subtitle'
            ? !['audio', 'subtitles', 'quality', 'videoHash', 'videoSize'].includes(key)
            : key !== 'language').map(([key, label]) => <label key={key}>{label}<input
              required={['tmdbId', 'title', 'url', 'language'].includes(key)}
              maxLength="120" value={source.mapping?.[key] || ''}
              onChange={e => field('mapping', { ...source.mapping, [key]: e.target.value })} /></label>)}
        </div>
      </>}
      <label className="check"><input type="checkbox" checked={source.enabled} onChange={e => field('enabled', e.target.checked)} /> Kaynak etkin</label>
      <label className="check"><input type="checkbox" required checked={source.rightsConfirmed} onChange={e => field('rightsConfirmed', e.target.checked)} /> Bu kaynağı kullanma iznim var</label>
      <div className="actions">
        <button className="primary">{editing ? 'Kaydet' : 'Kaynak ekle'}</button>
        <button type="button" onClick={e => { if (e.currentTarget.form.reportValidity()) onPreview(); }}>Bağlantıyı önizle</button>
        {editing && <button type="button" onClick={onCancel}>Vazgeç</button>}
      </div>
    </fieldset>
  </form>;
}

function SubtitleServices({ services, onlineHealth, lanSetup, locked, run }) {
  const [form, setForm] = useState({ type: 'movie', tmdbId: '', season: '', episode: '' });
  const [results, setResults] = useState(null);
  const field = (name, value) => setForm({ ...form, [name]: value });
  const [selected, setSelected] = useState('');
  const available = services.filter(service => service.status === 'configured');
  const serviceId = selected || available[0]?.id;
  return <section className="card services" aria-labelledby="services-title">
    <div className="section-head">
      <h2 id="services-title">Altyazı servisleri</h2>
      {lanSetup && <a href="/addon-kurulum">Kişisel eklenti bağlantısı</a>}
    </div>
    <ul className="service-list">{services.map(service =>
      <li key={service.id}><strong>{service.name}</strong><span>{serviceLabels[service.status]}</span>{onlineHealth?.[service.id] && <small>Son istek {onlineHealth[service.id].code === 'ok' ? 'başarılı' : onlineHealth[service.id].code}</small>}</li>
    )}</ul>
    {serviceId && <form onSubmit={e => {
      e.preventDefault();
      setResults(null);
      run(async () => {
        const data = await api('subtitle-search/' + serviceId + '?' + new URLSearchParams(form), 'POST');
        setResults(data.results);
      });
    }}>
      <fieldset disabled={locked}>
        <legend>Türkçe altyazı ara</legend>
        <label>Servis<select value={serviceId} onChange={e => { setSelected(e.target.value); setResults(null); }}>
          {available.map(service => <option key={service.id} value={service.id}>{service.name}</option>)}
        </select></label>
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
      {results && <p role="status">{results.length ? results.map(result => result.release || result.id).join(', ') : 'Sonuç bulunamadı.'}</p>}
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
                {health && <div className="muted">
                  <p>{health.detail}</p>
                  {health.audioVerified !== undefined && source.kind === 'video' &&
                    <p>HLS ile doğrulanan Türkçe ses {health.audioVerified} · Gömülü altyazı {health.subtitleVerified}</p>}
                  {health.consecutiveFailures > 0 && <p>Ardışık hata {health.consecutiveFailures} · {Object.entries(health.failures || {}).map(([code, count]) => code + ' (' + count + ')').join(', ')}</p>}
                </div>}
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
            <h2 id="form-title" tabIndex="-1">{editing ? 'Kaynağı düzenle' : 'Kaynak ekleme sihirbazı'}</h2>
            <SourceForm source={form} editing={editing} locked={busy} onChange={setForm} onCancel={resetForm} onPreview={() => run(async () => {
              const result = await api('sources/preview', 'POST', form);
              setNotice({ text: result.detail + (result.status === 'ok' ? ' ' + result.count + ' kayıt okundu.' : ''), error: result.status !== 'ok' });
            })} onSave={e => {
              e.preventDefault();
              run(async () => {
                const next = await api(editing ? 'sources/' + form.id : 'sources', editing ? 'PUT' : 'POST', form);
                apply(next, 'Kaynak kaydedildi. Yayına uygulamak için kataloğu güncelleyin.');
                resetForm();
              });
            }} />
          </section>
        </div>
        <SubtitleServices services={state.services} onlineHealth={state.onlineHealth} lanSetup={state.lanSetup} locked={busy} run={run} />
      </>}
    </main>
  </>;
}

createRoot(document.getElementById('root')).render(<App />);
