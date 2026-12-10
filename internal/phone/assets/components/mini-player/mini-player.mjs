import { el, button } from '../../lib/dom.mjs';
import { post } from '../../lib/api.mjs';
import { icon, setIcon } from '../../lib/icons.mjs';
import { livePosition, progress } from '../../lib/playback.mjs';

// The mini player sits at the bottom of the Library while a track is loaded.
// Its body opens Now Playing, and its own button plays or pauses.
export function miniPlayer(root, { run, covers, open }) {
  let state = null;
  let received = performance.now();
  const bar = el('span', { class: 'mini-progress-bar' });
  const thumb = covers.artwork('', 'artwork-mini');
  const title = el('span', { class: 'mini-title' });
  const artist = el('span', { class: 'mini-artist' });
  const body = button([
    thumb,
    el('span', { class: 'mini-copy' }, el('span', { class: 'visually-hidden' }, 'Open player: '), title, artist),
  ], () => open(body), { class: 'mini-body', 'aria-haspopup': 'dialog' });
  const toggleIcon = icon('play', 26);
  const toggle = button(toggleIcon, () => run(() => post('toggle')), { class: 'mini-toggle', 'aria-label': 'Play' });
  root.append(el('div', { class: 'mini-card' },
    el('span', { class: 'mini-progress', 'aria-hidden': 'true' }, bar),
    el('div', { class: 'mini-row' }, body, toggle)));

  function paint() {
    const value = state?.track ? progress(livePosition(state, performance.now() - received), state.track.duration) : 0;
    bar.style.setProperty('--progress', String(value));
  }

  function update(value, visible) {
    state = value; received = performance.now();
    const track = state?.track;
    root.hidden = !track || !visible;
    document.body.classList.toggle('has-mini', !root.hidden);
    if (!track) return;
    title.textContent = track.title;
    artist.textContent = track.artist;
    covers.show(thumb, track.albumId || '');
    const active = state.state === 'playing' || state.state === 'loading';
    toggle.setAttribute('aria-label', active ? 'Pause' : 'Play');
    setIcon(toggleIcon, active ? 'pause' : 'play');
    paint();
  }
  const timer = setInterval(() => { if (!root.hidden && state?.state === 'playing') paint(); }, 1000);
  return { update, body, destroy: () => clearInterval(timer) };
}
