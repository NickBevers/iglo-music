import { el, button, ids } from '../../lib/dom.mjs';
import { ask, confirmAction } from '../dialog/dialog.mjs';
import { library, request } from '../../lib/api.mjs';

const path = name => `/library/api/playlists/${encodeURIComponent(name)}`;

export function playlists({ run, showTracks, browse, open, notify }) {
  async function create(tracks = []) {
    const name = await ask('Create playlist', 'Playlist name');
    if (!name) return;
    await request('/library/api/playlists', 'POST', { name });
    if (tracks.length) await request(path(name), 'PUT', { tracks: ids(tracks) });
    notify(`Created ${name}.`);
    await open('playlists', name);
  }
  async function add(tracks) {
    const all = await library('playlists');
    if (!all?.length) { await create(tracks); return; }
    const name = await ask('Add to playlist', 'Playlist', '', all.map(item => item.name));
    if (!name) return;
    const latest = await library(`playlists/${encodeURIComponent(name)}`);
    await request(path(name), 'PUT', { tracks: [...ids(latest.tracks || []), ...ids(tracks)] });
    notify(`Added to ${name}.`);
  }
  function detail(root, data) {
    const tracks = data.tracks || [];
    root.append(el('div', { class: 'section-heading playlist-tools' }, el('h2', {}, data.name), el('div', { class: 'actions' }, button('Rename', () => run(async () => {
      const name = await ask('Rename playlist', 'Playlist name', data.name);
      if (!name || name === data.name) return;
      await request(`${path(data.name)}/rename`, 'POST', { name });
      await open('playlists', name);
    })), button('Delete playlist', () => run(async () => {
      if (!await confirmAction('Delete playlist?', `Delete “${data.name}”? The songs stay in your library.`)) return;
      await request(path(data.name), 'DELETE');
      notify('Playlist deleted.');
      await open('playlists');
    }), { class: 'danger' }))));
    if (data.missing) root.append(el('p', { class: 'muted' }, `${data.missing} unavailable ${data.missing === 1 ? 'track is' : 'tracks are'} kept in this playlist.`));
    root.append(button('Add music', browse));
    showTracks(root, tracks, {
      extra: (track, index) => {
        async function edit(action) {
          const next = [...tracks];
          action(next);
          await request(path(data.name), 'PUT', { tracks: ids(next) });
          await open('playlists', data.name);
          const buttons = document.querySelectorAll(`[data-playlist-action="remove"]`);
          buttons[Math.min(index, buttons.length - 1)]?.focus();
        }
        return [
          button('Up', () => run(() => edit(list => { [list[index - 1], list[index]] = [list[index], list[index - 1]]; })), { disabled: index === 0, 'aria-label': `Move ${track.title} up` }),
          button('Down', () => run(() => edit(list => { [list[index], list[index + 1]] = [list[index + 1], list[index]]; })), { disabled: index === tracks.length - 1, 'aria-label': `Move ${track.title} down` }),
          button('Remove', () => run(() => edit(list => list.splice(index, 1))), { 'aria-label': `Remove ${track.title} from playlist`, 'data-playlist-action': 'remove' })
        ];
      }
    });
  }
  return { create, add, detail };
}
