import { request, setToken } from '../lib/api.mjs';
import { connectEvents } from '../lib/events.mjs';
import { stateReader } from '../lib/state.mjs';
import { connection } from '../components/connection/connection.mjs';
import { nowPlaying } from '../components/now-playing/now-playing.mjs';
import { queue } from '../components/queue/queue.mjs';
import { libraryView } from '../components/library/library.mjs';

const message = document.querySelector('#message');
const status = document.querySelector('#connection-status');
let actionMessage = '';
let playbackError = '';
let connectionError = '';
function showMessage() {
  message.textContent = [...new Set([connectionError, playbackError, actionMessage].filter(Boolean))].join(' ');
}
const notify = text => { actionMessage = text; showMessage(); };
let stateEpoch = 0;
let stopEvents;
let disposed = false;

async function run(action) {
  notify('');
  try { await action(); await refresh(); }
  catch (error) { notify(error.message || 'That action could not be completed.'); }
}
const playing = nowPlaying(document.querySelector('#playing'), run);
const updateQueue = queue(document.querySelector('#queue'), run);
const browse = libraryView(document.querySelector('#library'), run, notify);
const reader = stateReader(
  () => request('/api/state'),
  state => {
    if (disposed) return;
    playing.update(state);
    updateQueue(state);
    playbackError = state.error || '';
    connectionError = '';
    showMessage();
  },
  error => {
    if (disposed) return;
    status.textContent = 'Disconnected';
    connectionError = error.message;
    showMessage();
  }
);
const refresh = reader.refresh;

for (const tab of document.querySelectorAll('[data-view]')) {
  tab.addEventListener('click', () => {
    const view = tab.dataset.view;
    for (const other of document.querySelectorAll('[data-view]')) {
      if (other === tab) other.setAttribute('aria-current', 'page'); else other.removeAttribute('aria-current');
      document.getElementById(other.dataset.view).hidden = other.dataset.view !== view;
    }
    if (view === 'library') run(() => browse.load());
  });
}

async function connect(value) {
  stopEvents?.();
  ++stateEpoch;
  reader.invalidate();
  setToken(value); playing.resetCover();
  playbackError = ''; connectionError = ''; notify('');
  status.textContent = 'Connecting';
  const epoch = stateEpoch;
  // Read before opening the stream so its first event cannot race the state.
  await refresh();
  if (epoch !== stateEpoch || disposed) return;
  stopEvents = connectEvents(refresh, text => { status.textContent = text; });
  if (!document.querySelector('#library').hidden) run(() => browse.reload());
}
connection(document.querySelector('#connection'), connect);
connect('');
addEventListener('pagehide', () => { disposed = true; reader.invalidate(); stopEvents?.(); playing.destroy(); setToken(''); });
addEventListener('pageshow', event => { if (event.persisted) location.reload(); });
addEventListener('online', () => refresh());
document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });
