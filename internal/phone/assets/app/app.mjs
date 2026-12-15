import { request, setToken } from '../lib/api.mjs';
import { connectEvents } from '../lib/events.mjs';
import { stateReader } from '../lib/state.mjs';
import { nativeShell } from '../lib/native-shell.mjs';
import { coverLoader } from '../lib/covers.mjs';
import { layerHistory, keepBelow, hasLayer, drawerSize, drawerSteps, libraryLayer } from '../lib/layers.mjs';
import { connection } from '../components/connection/connection.mjs';
import { setDialogLayer } from '../components/dialog/dialog.mjs';
import { nowPlaying } from '../components/now-playing/now-playing.mjs';
import { queueDrawer } from '../components/queue/queue.mjs';
import { libraryView } from '../components/library/library.mjs';
import { miniPlayer } from '../components/mini-player/mini-player.mjs';
import { steadyFocusScroll } from '../lib/focus-scroll.mjs';

const $ = selector => document.querySelector(selector);
const message = $('#message');
const dismiss = $('#message-dismiss');
const status = $('#connection-status');
const content = $('#content');
const topbar = $('#topbar');
const libraryRoot = $('#library');
const miniRoot = $('#mini-player');
const playingRoot = $('#playing');
const queueRoot = $('#queue');
const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

steadyFocusScroll(() => [miniRoot, $('#message-box'), ...document.querySelectorAll('.up-next-host')]);

const shell = nativeShell({ navigateLibrary: () => goLibrary() });
function showStatus(text, code = text.toLowerCase()) {
  status.textContent = text;
  status.dataset.state = code;
  shell.status(code);
}

let actionMessage = '';
let playbackError = '';
let connectionError = '';
let dismissed = '';
function showMessage() {
  const text = [...new Set([connectionError, playbackError, actionMessage].filter(Boolean))].join(' ');
  message.textContent = text === dismissed ? '' : text;
  if (text !== dismissed) dismissed = '';
  dismiss.hidden = !message.textContent;
}
dismiss.addEventListener('click', () => {
  dismissed = message.textContent;
  message.textContent = '';
  dismiss.hidden = true;
});
const notify = text => { actionMessage = text; showMessage(); };

let stateEpoch = 0;
let stopEvents;
let disposed = false;
let needsToken = false;
let submittedToken = false;
let musicVisible = false;
let libraryStarted = false;
let lastState = null;

async function run(action) {
  notify('');
  try { await action(); await refresh(); }
  catch (error) { notify(error.message || 'That action could not be completed.'); }
}

// History layers. Menus and dialogs register a close function, so Back can
// close them, and they step back themselves when closed another way.
const transient = new Map();
let nextTransient = 1;
function transientLayer(kind) {
  return {
    open(close) {
      const id = nextTransient++;
      transient.set(id, close);
      layers.push({ kind, id });
      return id;
    },
    async close(id) {
      transient.delete(id);
      await layers.settled();
      if (layers.stack.at(-1)?.id === id) layers.back();
    },
  };
}
setDialogLayer(transientLayer('dialog'));

const covers = coverLoader();
const layers = layerHistory(apply);

const playing = nowPlaying(playingRoot, {
  run,
  browse: () => goLibrary(),
  back: () => goLibrary(),
  openArtist: id => openFromPlaying('artists', id),
  openAlbum: id => openFromPlaying('albums', id),
});
const upNextHost = document.createElement('div');
upNextHost.className = 'up-next-host';
playingRoot.append(upNextHost);
const drawer = queueDrawer({
  root: queueRoot, scrim: $('#queue-scrim'), stripHost: upNextHost, run, covers,
  request: size => {
    const steps = drawerSteps(layers.stack, size);
    if (steps.back) layers.back(steps.back);
    else if (steps.push.length) layers.push(...steps.push);
  },
  menuLayer: transientLayer('menu'),
});
const browse = libraryView(libraryRoot, {
  run, notify, covers,
  navigate: layer => { layers.saveScroll(window.scrollY); return layers.push(layer); },
  replace: layer => layers.replaceTop(layer),
  back: () => layers.back(),
  toList: () => layers.unwindTo(0),
});
const mini = miniPlayer(miniRoot, { run, covers, open: () => openPlaying() });

function openPlaying() {
  if (hasLayer(layers.stack, 'playing')) return;
  layers.saveScroll(window.scrollY);
  layers.push({ kind: 'playing' });
}
function goLibrary() {
  return layers.unwindTo(keepBelow(layers.stack, 'playing'));
}
async function openFromPlaying(type, id) {
  await goLibrary();
  layers.saveScroll(window.scrollY);
  await layers.push({ kind: 'library', type, id: String(id) });
}

let playingOpener = null;
function setPlaying(open) {
  const isOpen = !playingRoot.hidden;
  document.documentElement.classList.toggle('playing-open', open);
  for (const node of [content, topbar, miniRoot]) node.inert = open;
  if (open === isOpen) return;
  if (open) {
    playingOpener = document.activeElement;
    playingRoot.hidden = false;
    if (!reducedMotion()) playingRoot.animate([{ transform: 'translateY(24px)', opacity: 0 }, { transform: 'none', opacity: 1 }], { duration: 240, easing: 'cubic-bezier(.2,0,0,1)' });
    playing.focus();
  } else {
    playingRoot.hidden = true;
    const target = playingOpener?.isConnected && !playingOpener.closest('[hidden]') ? playingOpener : (miniRoot.hidden ? content : mini.body);
    target.focus({ preventScroll: true });
  }
}

// Draw the page from the history stack. Every change comes through here,
// including Back from the browser or the Android app.
function apply(stack, scroll = 0, how = 'push') {
  for (const [id, close] of transient) {
    if (!stack.some(layer => layer.id === id)) { transient.delete(id); close(); }
  }
  const top = stack.at(-1);
  // Forward never reopens a menu or a dialog that was closed.
  if ((top?.kind === 'menu' || top?.kind === 'dialog') && !transient.has(top.id)) { layers.back(); return; }
  const playingOpen = musicVisible && hasLayer(stack, 'playing');
  const size = playingOpen ? drawerSize(stack) : 'closed';
  setPlaying(playingOpen);
  playingRoot.inert = size !== 'closed';
  drawer.show(size);
  if (musicVisible) browse.show(libraryLayer(stack), scroll, !playingOpen).catch(error => notify(error.message));
  shell.view(playingOpen ? 'now-playing' : 'library', how === 'pop');
}

// Escape closes the top layer that has no handler of its own: the drawer
// first, then Now Playing. Menus and dialogs handle Escape themselves.
document.addEventListener('keydown', event => {
  if (event.key !== 'Escape' || event.defaultPrevented || document.querySelector('dialog[open]')) return;
  const stack = layers.stack;
  if (['menu', 'dialog'].includes(stack.at(-1)?.kind)) return;
  if (drawerSize(stack) !== 'closed') { event.preventDefault(); layers.back(stack.length - keepBelow(stack, 'partial')); }
  else if (hasLayer(stack, 'playing')) { event.preventDefault(); goLibrary(); }
});

const showSignIn = connection($('#connection'), connect);
function showMusic(visible) {
  if (musicVisible === visible) return;
  musicVisible = visible;
  libraryRoot.hidden = !visible;
  if (!visible) goLibrary();
  apply(layers.stack, 0, 'replace');
}

const reader = stateReader(
  () => request('/api/state'),
  state => {
    if (disposed) return;
    needsToken = false;
    lastState = state;
    showSignIn(false);
    showMusic(true);
    if (!libraryStarted) { libraryStarted = true; run(() => browse.load()); }
    playing.update(state);
    drawer.update(state);
    mini.update(state, true);
    playbackError = state.error || '';
    connectionError = '';
    showMessage();
  },
  error => {
    if (disposed) return;
    if (error.status === 401) {
      needsToken = true;
      stopEvents?.();
      stopEvents = null;
      showStatus('Sign in', 'sign-in');
      showSignIn(true);
      showMusic(false);
      mini.update(lastState, false);
      playbackError = '';
      connectionError = submittedToken ? error.message : '';
    } else {
      showStatus('Disconnected');
      connectionError = error.status ? error.message : 'The player is not reachable. Trying again.';
    }
    showMessage();
  }
);
const refresh = reader.refresh;

addEventListener('contextmenu', event => {
  if (!event.target.closest('input, textarea, [contenteditable]')) event.preventDefault();
});

async function connect(value) {
  stopEvents?.();
  stopEvents = null;
  ++stateEpoch;
  reader.invalidate();
  submittedToken = Boolean(value.trim());
  setToken(value);
  covers.reset();
  playing.resetCover();
  playbackError = ''; connectionError = ''; notify('');
  showStatus('Connecting');
  const epoch = stateEpoch;
  // Read before opening the stream so its first event cannot race the state.
  await refresh();
  if (epoch !== stateEpoch || disposed || needsToken) return;
  stopEvents = connectEvents(refresh, showStatus);
  if (libraryStarted && submittedToken) run(() => browse.reload());
}
connect('');
addEventListener('pagehide', () => { disposed = true; reader.invalidate(); stopEvents?.(); playing.destroy(); mini.destroy(); covers.reset(); setToken(''); });
addEventListener('pageshow', event => { if (event.persisted) location.reload(); });
addEventListener('online', () => refresh());
document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });
