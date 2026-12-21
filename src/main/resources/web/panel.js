'use strict';
const player = document.querySelector('#player');
const submit = document.querySelector('#submit');
const refresh = document.querySelector('#refresh');
const resetPlayer = document.querySelector('#reset-player');
const resetAll = document.querySelector('#reset-all');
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
  resetPlayer.disabled = player.disabled;
  resetAll.disabled = value;
  refresh.disabled = value;
}

async function request(path, options) {
  const response = await fetch(path, options);
  const result = await response.json();
  if (!response.ok) throw new Error(result.error);
  return result;
}

async function load(announcement = '') {
  setBusy(true);
  try {
    const { players } = await request('api/players');
    const chosen = player.value;
    player.replaceChildren(...players.map(({ id, name, points }) =>
      new Option(name + ' · ' + points, id)));
    if (players.some(({ id }) => id === chosen)) player.value = chosen;
    message(announcement || (players.length ? '' : 'Сейчас на сервере никого нет.'));
  } catch (error) {
    player.replaceChildren();
    message(error.message, true);
  } finally {
    setBusy(false);
  }
}

function post(path, body) {
  return request(path, {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain', 'X-Mystery-Points': 'update' },
    body
  });
}

async function act(change) {
  setBusy(true);
  try {
    await change();
  } catch (error) {
    message(error.message, true);
  } finally {
    setBusy(false);
  }
}

async function updatePlayer(path, announce) {
  const { name, points } = await post(path, player.value);
  player.selectedOptions[0].textContent = name + ' · ' + points;
  message(announce(name, points));
}

refresh.addEventListener('click', () => load());
document.querySelector('#award').addEventListener('submit', event => {
  event.preventDefault();
  if (busy || !player.value) return;
  act(() => updatePlayer('api/award', (name, points) => name + ' получает +1. Всего ' + points + '.'));
});
resetPlayer.addEventListener('click', () => {
  if (busy || !player.value || !confirm('Сбросить баллы выбранного игрока?')) return;
  act(() => updatePlayer('api/reset', name => 'Баллы игрока ' + name + ' сброшены.'));
});
resetAll.addEventListener('click', () => {
  if (busy || !confirm('Сбросить баллы всех игроков, включая тех, кто сейчас офлайн?')) return;
  act(async () => {
    await post('api/reset-all', '');
    await load('Баллы всех игроков сброшены.');
  });
});
load();
