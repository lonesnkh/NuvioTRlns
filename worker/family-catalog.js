export const familyCatalogId = 'nuviotrlns-approved';
const types = ['movie', 'series'];
export const familyCatalogs = types.map(type => ({
  type, id: familyCatalogId, name: 'NuvioTRlns · Oynatılabilir',
  extra: [{ name: 'search', isRequired: false }, { name: 'skip', isRequired: false }]
}));

function searchText(value) {
  return value.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase().replaceAll('ı', 'i').trim();
}

export function familyCatalogRequest(path) {
  const catalog = /^\/addon\/catalog\/(movie|series)\/nuviotrlns-approved(?:\/([^/]{1,768}))?\.json$/.exec(path);
  if (catalog) {
    const extra = new URLSearchParams(catalog[2]);
    const search = extra.get('search') ?? '';
    const skip = extra.get('skip') ?? '0';
    if (search.length > 128 || !/^\d{1,4}$/.test(skip)) return null;
    return { resource: 'catalog', type: catalog[1], search: searchText(search), skip: Number(skip) };
  }
  const meta = /^\/addon\/meta\/(movie|series)\/(tt\d{7,12})\.json$/.exec(path);
  return meta ? { resource: 'meta', type: meta[1], id: meta[2] } : null;
}

export function familyCatalogResponse(rows, route) {
  const groups = new Map();
  rows.forEach(row => {
    if (!/^tt\d{7,12}$/.test(row.imdbId ?? '') || (row.type === 'tv' ? 'series' : 'movie') !== route.type ||
        (route.id && row.imdbId !== route.id)) return;
    const name = row.catalogTitle || row.title.split(' · ', 1)[0];
    let group = groups.get(row.imdbId);
    if (!group) {
      group = { meta: { id: row.imdbId, type: route.type, name }, titles: new Set(), episodes: new Map() };
      groups.set(row.imdbId, group);
    }
    if (!group.meta.description && row.catalogDescription) group.meta.description = row.catalogDescription;
    [name, ...(row.catalogAliases ?? [])].forEach(title => group.titles.add(searchText(title)));
    if (route.type === 'series') {
      const id = row.imdbId + ':' + row.season + ':' + row.episode;
      if (!group.episodes.has(id)) group.episodes.set(id, {
        id, season: row.season, episode: row.episode, title: row.season + '. Sezon · ' + row.episode + '. Bölüm'
      });
    }
  });
  if (route.resource === 'meta') {
    const group = groups.get(route.id);
    if (!group) return { meta: null };
    const { meta, episodes } = group;
    if (route.type === 'series') {
      meta.videos = [...episodes.values()].sort((a, b) => a.season - b.season || a.episode - b.episode);
    }
    return { meta };
  }
  const page = [...groups.values()].filter(group => !route.search ||
    [...group.titles].some(title => title.includes(route.search)))
    .sort((a, b) => a.meta.name.localeCompare(b.meta.name, 'tr') || a.meta.id.localeCompare(b.meta.id));
  return { metas: page.slice(route.skip, route.skip + 24).map(group => group.meta) };
}
