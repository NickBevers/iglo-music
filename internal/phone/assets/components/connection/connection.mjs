import { el, field } from '../../lib/dom.mjs';

export function connection(root, connect) {
  const input = el('input', { id: 'player-token', type: 'password', autocomplete: 'off', 'aria-describedby': 'token-help' });
  const form = el('form', { id: 'token-form', onsubmit: event => { event.preventDefault(); const value = input.value; input.value = ''; connect(value); } }, field('Player token (optional)', input), el('button', { type: 'submit' }, 'Connect'));
  root.append(el('details', {}, el('summary', {}, 'Player connection'), el('p', { id: 'token-help', class: 'muted' }, 'If your player needs a token, enter it here. It stays in memory until this page is closed or reloaded.'), form));
}
