import { el, button, field, ids, clock } from '../../lib/dom.mjs';
import { library, post } from '../../lib/api.mjs';
import { playlists } from '../playlists/playlists.mjs';

export function libraryView(root, run, notify) {
  let generation = 0;
  let current = ['albums', null];
  let loaded = false;
  const content = el('div', { id: 'library-results', 'aria-live': 'polite' });
  const query = el('input', { type: 'search', placeholder: 'Artists, albums, songs', maxlength: 200, id: 'library-search' });
  const tabs = el('nav', { class: 'library-nav', 'aria-label': 'Browse library' });
  const search = el('form', { class: 'search-form', role: 'search', onsubmit: event => { event.preventDefault(); if (query.value.trim()) run(() => open('search', query.value.trim())); } }, field('Search the library', query), el('button', { type: 'submit' }, 'Search'));
  root.append(el('h1', {}, 'Library'), search, tabs, content);
  const editor = playlists({ run, showTracks, browse: () => run(() => open('albums')), open, notify });
  const tabButtons = {};
  for (const [type, name] of [['artists', 'Artists'], ['albums', 'Albums'], ['genres', 'Genres'], ['playlists', 'Playlists'], ['bpm', 'BPM']]) {
    const node = button(name, () => run(() => open(type)), { 'aria-pressed': 'false' });
    tabButtons[type] = node; tabs.append(node);
  }

  function showTracks(target, tracks, options = {}) {
    if (!tracks.length) { target.append(el('p', { class: 'empty' }, 'No tracks here yet.')); return; }
    target.append(el('div', { class: 'actions track-tools' }, button('Play all', () => run(() => post('play', { tracks: ids(tracks), index: 0, shuffle: false })), { class: 'primary' }), button('Shuffle play', () => run(() => post('play', { tracks: ids(tracks), index: 0, shuffle: true }))), button('Queue all', () => run(() => post('queue/add', { tracks: ids(tracks), next: false }))), button('Add all to playlist', () => run(() => editor.add(tracks)))));
    target.append(el('ol', { class: 'track-list' }, tracks.map((track, i) => el('li', { class: 'track-row' }, el('div', {}, el('p', { class: 'track-title' }, track.title), el('p', { class: 'track-meta' }, `${track.artist} · ${clock(track.duration)}${track.bpm ? ` · ${Math.round(track.bpm)} BPM` : ''}`)), el('div', { class: 'actions' }, button('Play', () => run(() => post('play', { tracks: ids(tracks), index: i, shuffle: false })), { 'aria-label': `Play ${track.title}` }), button('Next', () => run(() => post('queue/add', { tracks: [track.id], next: true })), { 'aria-label': `Play ${track.title} next` }), button('Queue', () => run(() => post('queue/add', { tracks: [track.id], next: false })), { 'aria-label': `Queue ${track.title}` }), button('Playlist', () => run(() => editor.add([track])), { 'aria-label': `Add ${track.title} to playlist` }), ...(options.extra?.(track, i) || []))))));
  }

  function cards(target, type, items) {
    if (!items?.length) { target.append(el('p', { class: 'empty' }, 'Nothing here yet.')); return; }
    target.append(el('ul', { class: 'browse-grid' }, items.map(item => el('li', {}, button('', () => run(() => open(type, type === 'playlists' ? item.name : item.id)), { class: 'browse-card' }), ))));
    const nodes = target.lastElementChild.querySelectorAll('button');
    items.forEach((item, i) => {
      const detail = type === 'albums' ? item.artist : `${type === 'playlists' ? item.count : item.tracks} tracks`;
      nodes[i].append(el('span', { class: 'browse-card-name' }, item.name), el('span', { class: 'muted' }, detail));
    });
  }

  async function bpm(target, ticket) {
    const lo = el('input', { id: 'bpm-low', type: 'range', min: 40, max: 240, value: 120, step: 1 });
    const hi = el('input', { id: 'bpm-high', type: 'range', min: 40, max: 240, value: 130, step: 1 });
    const lower = el('output', { for: 'bpm-low' }, '120');
    const upper = el('output', { for: 'bpm-high' }, '130');
    lo.addEventListener('input', () => { if (+lo.value > +hi.value) hi.value = lo.value; lower.value = lo.value; upper.value = hi.value; });
    hi.addEventListener('input', () => { if (+hi.value < +lo.value) lo.value = hi.value; lower.value = lo.value; upper.value = hi.value; });
    const genre = el('select', { id: 'bpm-genre' }, el('option', { value: '' }, 'All genres'));
    const results = el('div', { 'aria-live': 'polite' });
    let resultGeneration = 0;
    target.append(el('h2', {}, 'Find your tempo'), el('p', { class: 'muted' }, 'Choose a range. Matches include half and double tempo.'), el('form', { class: 'bpm-form', onsubmit: event => { event.preventDefault(); run(async () => {
      const requestID = ++resultGeneration;
      const range = `${lo.value}-${hi.value}`;
      const params = new URLSearchParams({ bpm: range });
      if (genre.value) params.set('genre', genre.value);
      const tracks = await library(`tracks?${params}`);
      if (ticket !== generation || requestID !== resultGeneration) return;
      results.replaceChildren(el('h3', {}, `${tracks.length} tracks · ${range} BPM`));
      if (tracks.length) results.append(button('Save as playlist', () => run(() => editor.create(tracks)), { class: 'primary' }));
      showTracks(results, tracks);
    }); } }, field(el('span', {}, 'Minimum BPM: ', lower), lo), field(el('span', {}, 'Maximum BPM: ', upper), hi), field('Genre', genre), el('button', { type: 'submit' }, 'Find tracks')), results);
    const genres = await library('genres');
    if (ticket === generation) genre.append(...(genres || []).map(item => el('option', { value: item.id }, item.name)));
  }

  async function open(type, id = null) {
    current = [type, id]; loaded = true;
    const ticket = ++generation;
    for (const [key, node] of Object.entries(tabButtons)) node.setAttribute('aria-pressed', String(key === type));
    content.setAttribute('aria-busy', 'true');
    content.replaceChildren(el('p', { class: 'muted' }, 'Loading library…'));
    try {
      const result = el('div');
      if (id && type !== 'search') result.append(button('Back to list', () => run(() => open(type)), { class: 'back-button' }));
      if (type === 'bpm') { content.replaceChildren(result); await bpm(result, ticket); }
      else if (type === 'search') {
        const data = await library(`search?${new URLSearchParams({ q: id })}`);
        result.append(el('h2', {}, `Results for “${id}”`), el('h3', {}, 'Artists')); cards(result, 'artists', data.artists);
        result.append(el('h3', {}, 'Albums')); cards(result, 'albums', data.albums);
        result.append(el('h3', {}, 'Songs')); showTracks(result, data.tracks || []);
      } else if (type === 'playlists' && id) {
        const data = await library(`playlists/${encodeURIComponent(id)}`); editor.detail(result, data);
      } else if (type === 'albums' && id) {
        const data = await library(`albums/${encodeURIComponent(id)}`);
        result.append(el('h2', {}, data.name), el('p', { class: 'muted' }, data.artist)); showTracks(result, data.trackList || []);
      } else if (id) {
        const [data, tracks] = await Promise.all([library(`${type}/${encodeURIComponent(id)}`), library(`${type}/${encodeURIComponent(id)}/tracks`)]);
        result.append(el('h2', {}, data.name)); showTracks(result, tracks || []);
        result.append(el('h3', { class: 'albums-heading' }, 'Albums')); cards(result, 'albums', data.albumList);
      } else {
        const data = await library(type);
        result.append(el('div', { class: 'section-heading' }, el('h2', {}, type[0].toUpperCase() + type.slice(1)), type === 'playlists' ? button('Create playlist', () => run(() => editor.create()), { class: 'primary' }) : null));
        cards(result, type, data);
      }
      if (ticket === generation && type !== 'bpm') content.replaceChildren(result);
    } catch (error) {
      if (ticket === generation) content.replaceChildren(el('p', { class: 'empty' }, 'The library could not be loaded.'), button('Try again', () => run(() => open(...current))));
      throw error;
    } finally { if (ticket === generation) content.removeAttribute('aria-busy'); }
  }
  return { load: () => loaded ? Promise.resolve() : open(...current), reload: () => open(...current) };
}
