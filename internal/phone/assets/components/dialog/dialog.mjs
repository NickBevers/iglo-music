import { el, button, field } from '../../lib/dom.mjs';

// Native dialogs keep focus within the choice and return it to the caller.
export function ask(title, label, initial = '', choices = null) {
  return new Promise(resolve => {
    const input = choices ? el('select', { required: true }, choices.map(name => el('option', { value: name }, name))) : el('input', { value: initial, required: true, maxlength: 100, autocomplete: 'off' });
    const dialog = el('dialog', { 'aria-label': title });
    let result = null;
    const form = el('form', { method: 'dialog', onsubmit: event => { event.preventDefault(); if (!form.reportValidity()) return; result = input.value.trim(); if (result) dialog.close(); } }, el('h2', {}, title), field(label, input), el('div', { class: 'actions' }, el('button', { class: 'primary', type: 'submit' }, 'Save'), button('Cancel', () => dialog.close())));
    dialog.append(form);
    dialog.addEventListener('close', () => { dialog.remove(); resolve(result); }, { once: true });
    document.body.append(dialog); dialog.showModal(); input.focus();
  });
}

export function confirmAction(title, detail) {
  return new Promise(resolve => {
    const dialog = el('dialog', { 'aria-label': title });
    let confirmed = false;
    dialog.append(el('h2', {}, title), el('p', {}, detail), el('div', { class: 'actions' }, button('Cancel', () => dialog.close()), button('Delete', () => { confirmed = true; dialog.close(); }, { class: 'danger' })));
    dialog.addEventListener('close', () => { dialog.remove(); resolve(confirmed); }, { once: true });
    document.body.append(dialog); dialog.showModal();
  });
}
