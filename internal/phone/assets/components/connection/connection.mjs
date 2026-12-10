import { el, field } from '../../lib/dom.mjs';

export function connection(root, connect) {
  const input = el('input', {
    id: 'player-token',
    type: 'password',
    autocomplete: 'off',
    required: true,
  });
  const form = el('form', {
    id: 'token-form',
    onsubmit: event => {
      event.preventDefault();
      const value = input.value;
      input.value = '';
      connect(value);
    },
  }, field('Player token', input), el('button', { class: 'primary', type: 'submit' }, 'Connect'));
  root.append(el('h1', {}, 'Sign in to your player'), form);
  return required => { root.hidden = !required; };
}
