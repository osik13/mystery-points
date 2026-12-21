'use strict';
const player = document.querySelector('#player');
const submit = document.querySelector('#submit');
const refresh = document.querySelector('#refresh');
const status = document.querySelector('#status');
let busy = false;

function message(text, error = false) {
  status.textContent = text;
  status.classList.toggle('error', error);
}

function setBusy(value) {
  busy = value;
  player.disabled = value || !player.options.length;
  submit.disabled = player.disabled;
  refresh.disabled = value;
}

async function request(path, options) {
  const response = await fetch(path, options);
  const result = await response.json();
  if (!response.ok) throw new Error(result.error);
  return result;
}

async function load() {
  setBusy(true);
  try {
    const { players } = await request('api/players');
    const chosen = player.value;
    player.replaceChildren(...players.map(({ id, name, points }) =>
      new Option(name + ' · ' + points, id)));
    if (players.some(({ id }) => id === chosen)) player.value = chosen;
    message(players.length ? '' : 'Сейчас на сервере никого нет.');
  } catch (error) {
    player.replaceChildren();
    message(error.message, true);
  } finally {
    setBusy(false);
  }
}

refresh.addEventListener('click', load);
document.querySelector('#award').addEventListener('submit', async event => {
  event.preventDefault();
  if (busy || !player.value) return;
  setBusy(true);
  try {
    const { name, points } = await request('api/award', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain', 'X-Mystery-Points': 'award' },
      body: player.value
    });
    player.selectedOptions[0].textContent = name + ' · ' + points;
    message(name + ' получает +1. Всего ' + points + '.');
  } catch (error) {
    message(error.message, true);
  } finally {
    setBusy(false);
  }
});
load();
