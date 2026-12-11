import { el, button, field, ids, clock } from '../../lib/dom.mjs';
import { library, post } from '../../lib/api.mjs';
import { icon } from '../../lib/icons.mjs';
import { playlists } from '../playlists/playlists.mjs';

const lists = [['albums', 'Albums'], ['artists', 'Artists'], ['genres', 'Genres'], ['playlists', 'Playlists'], ['bpm', 'BPM']];
const keyOf = layer => layer ? `${layer.type}\n${layer.id}` : '';

// The Library is the home screen. Its list level shows one of the chips.
// Details (an album, an artist, a genre, a playlist or search results) are
// history layers that the app asks it to show.
export function libraryView(root, { run, notify, covers, navigate, replace, back, toList }) {
  let listType = 'albums';
  let listLoaded = '';
  let listStale = false;
  let generation = 0;
  let shown = '';
  let shownLayer = null;
  const returnFocus = new Map();

  const query = el('input', { type: 'search', id: 'library-search', placeholder: 'Search your music', 'aria-label': 'Search your music',
    maxlength: 200, enterkeyhint: 'search', autocomplete: 'off', spellcheck: 'false' });
  const search = el('form', { class: 'search-form', role: 'search', onsubmit: event => {
    event.preventDefault();
    const text = query.value.trim();
    if (!text) return;
    query.blur();
    navigate({ kind: 'library', type: 'search', id: text });
  } }, el('span', { class: 'search-icon' }, icon('search', 20)), query);
  const chips = el('div', { class: 'chips', role: 'group', 'aria-label': 'Browse library' });
  const chipButtons = {};
  for (const [type, name] of lists) {
    const chip = button(name, () => run(() => setList(type)), { class: 'chip', 'aria-pressed': String(type === listType) });
    chipButtons[type] = chip; chips.append(chip);
  }
  const listBox = el('div', { class: 'library-list' });
  const detailBox = el('div', { class: 'library-detail', hidden: true });
  root.append(
    el('div', { class: 'library-head' }, el('h1', { id: 'library-title' }, 'Library'), search, chips),
    listBox, detailBox);

  const editor = playlists({ run, showTracks, notify,
    browse: () => run(async () => { await toList(); await setList('albums'); }),
    openPlaylist: name => navigate({ kind: 'library', type: 'playlists', id: name }),
    renamed: name => { listStale = true; return replace({ kind: 'library', type: 'playlists', id: name }); },
    deleted: () => { listStale = true; return back(); },
    changed: () => { listStale = true; },
    refresh: () => renderDetail(shownLayer) });

  // A round icon button for a track row. The label names the track, so a
  // screen reader hears "Play next, Song title" and not just "Play next".
  const trackIcon = (name, action, label, attrs = {}) =>
    button(icon(name, 20), action, { 'aria-label': label, ...attrs, class: `track-icon ${attrs.class || ''}`.trim() });

  function showTracks(target, tracks, options = {}) {
    if (!tracks.length) { target.append(el('p', { class: 'empty' }, 'No tracks here yet.')); return; }
    target.append(el('div', { class: 'track-tools' },
      button([icon('play', 20), 'Play all'], () => run(() => post('play', { tracks: ids(tracks), index: 0, shuffle: false })), { class: 'primary' }),
      button([icon('shuffle', 20), 'Shuffle'], () => run(() => post('play', { tracks: ids(tracks), index: 0, shuffle: true })), { 'aria-label': 'Shuffle play' }),
      el('span', { class: 'track-tools-gap' }),
      trackIcon('queueAdd', () => run(() => post('queue/add', { tracks: ids(tracks), next: false })), 'Add all to queue', { class: 'is-outlined' }),
      trackIcon('playlistAdd', () => run(() => editor.add(tracks)), 'Add all to playlist', { class: 'is-outlined' })));
    target.append(el('ol', { class: 'track-list' }, tracks.map((track, i) => {
      const extra = options.extra?.(track, i) || [];
      return el('li', { class: extra.length ? 'track-row has-extra' : 'track-row' },
        el('span', { class: 'track-number', 'aria-hidden': 'true' }, String(i + 1)),
        el('div', { class: 'track-copy' },
          el('p', { class: 'track-title' }, track.title),
          el('p', { class: 'track-meta' }, `${clock(track.duration)} · ${track.artist}${track.bpm ? ` · ${Math.round(track.bpm)} BPM` : ''}`)),
        el('div', { class: 'track-actions' },
          trackIcon('play', () => run(() => post('play', { tracks: ids(tracks), index: i, shuffle: false })), `Play ${track.title}`, { class: 'is-play' }),
          trackIcon('playNext', () => run(() => post('queue/add', { tracks: [track.id], next: true })), `Play ${track.title} next`),
          trackIcon('queueAdd', () => run(() => post('queue/add', { tracks: [track.id], next: false })), `Add ${track.title} to queue`),
          trackIcon('playlistAdd', () => run(() => editor.add([track])), `Add ${track.title} to playlist`),
          ...extra));
    })));
  }

  function open(type, id, from) {
    const layer = { kind: 'library', type, id: String(id) };
    if (from) returnFocus.set(keyOf(layer), from);
    navigate(layer);
  }

  function albumGrid(target, items) {
    if (!items?.length) { target.append(el('p', { class: 'empty' }, 'No albums here yet.')); return; }
    target.append(el('ul', { class: 'album-grid' }, items.map(item => {
      const card = button([
        covers.artwork(item.cover ? item.id : '', 'artwork-card'),
        el('span', { class: 'card-title' }, item.name),
        el('span', { class: 'card-meta' }, item.artist || ''),
      ], () => open('albums', item.id, card), { class: 'album-card' });
      return el('li', {}, card);
    })));
  }

  function rows(target, type, items) {
    if (!items?.length) { target.append(el('p', { class: 'empty' }, 'Nothing here yet.')); return; }
    target.append(el('ul', { class: 'browse-list' }, items.map(item => {
      const id = type === 'playlists' ? item.name : item.id;
      const detail = type === 'playlists' ? `${item.count} ${item.count === 1 ? 'track' : 'tracks'}`
        : `${item.tracks} ${item.tracks === 1 ? 'track' : 'tracks'}${item.albums ? ` · ${item.albums} ${item.albums === 1 ? 'album' : 'albums'}` : ''}`;
      const row = button([
        el('span', { class: 'browse-copy' }, el('span', { class: 'card-title' }, item.name), el('span', { class: 'card-meta' }, detail)),
        el('span', { class: 'browse-chevron' }, icon('back', 20)),
      ], () => open(type, id, row), { class: 'browse-row' });
      return el('li', {}, row);
    })));
  }

  async function bpm(target, ticket) {
    const lo = el('input', { id: 'bpm-low', type: 'range', min: 40, max: 240, value: 120, step: 1 });
    const hi = el('input', { id: 'bpm-high', type: 'range', min: 40, max: 240, value: 130, step: 1 });
    const lower = el('output', { for: 'bpm-low' }, '120');
    const upper = el('output', { for: 'bpm-high' }, '130');
    lo.addEventListener('input', () => { if (+lo.value > +hi.value) hi.value = lo.value; lower.value = lo.value; upper.value = hi.value; });
    hi.addEventListener('input', () => { if (+hi.value < +lo.value) lo.value = hi.value; lower.value = lo.value; upper.value = hi.value; });
    const genre = el('select', { id: 'bpm-genre' }, el('option', { value: '' }, 'All genres'));
    const results = el('div', { class: 'bpm-results' });
    let resultGeneration = 0;
    target.append(el('section', { class: 'card bpm-card' },
      el('h2', {}, 'Find your tempo'),
      el('p', { class: 'muted' }, 'Choose a range. Matches include half and double tempo.'),
      el('form', { class: 'bpm-form', onsubmit: event => { event.preventDefault(); run(async () => {
        const requestID = ++resultGeneration;
        const range = `${lo.value}-${hi.value}`;
        const params = new URLSearchParams({ bpm: range });
        if (genre.value) params.set('genre', genre.value);
        const tracks = await library(`tracks?${params}`);
        if (ticket !== generation || requestID !== resultGeneration) return;
        const heading = el('h3', { tabindex: '-1' }, `${tracks.length} ${tracks.length === 1 ? 'track' : 'tracks'} · ${range} BPM`);
        results.replaceChildren(heading);
        if (tracks.length) results.append(button('Save as playlist', () => run(() => editor.create(tracks)), { class: 'primary' }));
        showTracks(results, tracks);
        heading.focus();
      }); } },
      field(el('span', {}, 'Minimum BPM: ', lower), lo),
      field(el('span', {}, 'Maximum BPM: ', upper), hi),
      field('Genre', genre),
      el('button', { type: 'submit', class: 'primary' }, 'Find tracks'))),
    results);
    const genres = await library('genres');
    if (ticket === generation) genre.append(...(genres || []).map(item => el('option', { value: item.id }, item.name)));
  }

  const loading = () => el('p', { class: 'muted loading' }, 'Loading library…');
  function failed(box, retry) {
    box.replaceChildren(el('p', { class: 'empty' }, 'The library could not be loaded.'), button('Try again', () => run(retry)));
  }

  async function renderList() {
    const type = listType;
    const ticket = ++generation;
    listLoaded = type; listStale = false;
    listBox.setAttribute('aria-busy', 'true');
    listBox.replaceChildren(loading());
    try {
      const result = el('div');
      if (type === 'bpm') { listBox.replaceChildren(result); await bpm(result, ticket); return; }
      const data = await library(type);
      if (ticket !== generation) return;
      const name = lists.find(entry => entry[0] === type)[1];
      result.append(el('div', { class: 'section-heading' }, el('h2', { class: 'visually-hidden' }, name),
        type === 'playlists' ? button('Create playlist', () => run(() => editor.create()), { class: 'primary' }) : null));
      if (type === 'albums') albumGrid(result, data); else rows(result, type, data);
      listBox.replaceChildren(result);
    } catch (error) {
      if (ticket === generation) { listLoaded = ''; failed(listBox, renderList); }
      throw error;
    } finally { if (ticket === generation) listBox.removeAttribute('aria-busy'); }
  }

  async function setList(type) {
    listType = type;
    for (const [key, node] of Object.entries(chipButtons)) node.setAttribute('aria-pressed', String(key === type));
    chipButtons[type].scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    window.scrollTo(0, 0);
    await renderList();
  }

  function detailHeader(title, extra = []) {
    return el('div', { class: 'detail-head' },
      button(icon('back', 22), () => back(), { class: 'icon-button', 'aria-label': 'Back' }),
      el('h2', { class: 'detail-title', tabindex: '-1' }, title), ...extra);
  }

  async function renderDetail(layer) {
    if (!layer) return;
    const { type, id } = layer;
    const ticket = ++generation;
    detailBox.setAttribute('aria-busy', 'true');
    detailBox.replaceChildren(detailHeader(type === 'search' ? `Results for “${id}”` : ''), loading());
    try {
      const result = el('div');
      if (type === 'search') {
        const data = await library(`search?${new URLSearchParams({ q: id })}`);
        if (ticket !== generation) return;
        result.append(detailHeader(`Results for “${id}”`));
        const none = !data.artists?.length && !data.albums?.length && !data.tracks?.length;
        if (none) result.append(el('p', { class: 'empty' }, 'Nothing matches that search.'));
        else {
          if (data.artists?.length) { result.append(el('h3', {}, 'Artists')); rows(result, 'artists', data.artists); }
          if (data.albums?.length) { result.append(el('h3', {}, 'Albums')); albumGrid(result, data.albums); }
          if (data.tracks?.length) { result.append(el('h3', {}, 'Songs')); showTracks(result, data.tracks); }
        }
      } else if (type === 'playlists') {
        const data = await library(`playlists/${encodeURIComponent(id)}`);
        if (ticket !== generation) return;
        result.append(detailHeader(data.name));
        editor.detail(result, data);
      } else if (type === 'albums') {
        const data = await library(`albums/${encodeURIComponent(id)}`);
        if (ticket !== generation) return;
        result.append(detailHeader(data.name),
          el('div', { class: 'album-hero' },
            covers.artwork(data.cover ? data.id : '', 'artwork-hero'),
            el('div', { class: 'album-facts' },
              data.artistId
                ? button(data.artist, () => open('artists', data.artistId), { class: 'link-button', 'aria-label': `${data.artist}, open artist` })
                : el('p', { class: 'muted' }, data.artist),
              el('p', { class: 'muted' }, [data.year, `${data.tracks} ${data.tracks === 1 ? 'track' : 'tracks'}`].filter(Boolean).join(' · ')))));
        showTracks(result, data.trackList || []);
      } else {
        const [data, tracks] = await Promise.all([library(`${type}/${encodeURIComponent(id)}`), library(`${type}/${encodeURIComponent(id)}/tracks`)]);
        if (ticket !== generation) return;
        result.append(detailHeader(data.name));
        showTracks(result, tracks || []);
        if (data.albumList?.length) { result.append(el('h3', { class: 'albums-heading' }, 'Albums')); albumGrid(result, data.albumList); }
      }
      detailBox.replaceChildren(result);
    } catch (error) {
      if (ticket === generation) failed(detailBox, () => renderDetail(layer));
      throw error;
    } finally { if (ticket === generation) detailBox.removeAttribute('aria-busy'); }
  }

  // Show a layer, or the list level for null, and restore its scroll.
  async function show(layer, scroll = 0, focus = true) {
    const key = keyOf(layer);
    if (key === shown && (layer || listLoaded === listType) && !(listStale && !layer)) return;
    const leaving = shown;
    shown = key; shownLayer = layer;
    chips.hidden = Boolean(layer);
    listBox.hidden = Boolean(layer);
    detailBox.hidden = !layer;
    if (!layer) {
      detailBox.replaceChildren();
      if (listLoaded !== listType || listStale) await renderList();
      requestAnimationFrame(() => window.scrollTo(0, scroll));
      const opener = returnFocus.get(leaving);
      if (focus && opener?.isConnected) opener.focus({ preventScroll: true });
      return;
    }
    window.scrollTo(0, 0);
    await renderDetail(layer);
    if (shown !== key) return;
    if (scroll) requestAnimationFrame(() => window.scrollTo(0, scroll));
    if (focus) detailBox.querySelector('.detail-title')?.focus({ preventScroll: true });
  }

  return {
    show,
    reload: () => shownLayer ? renderDetail(shownLayer) : renderList(),
    load: () => listLoaded === listType ? Promise.resolve() : renderList(),
  };
}
