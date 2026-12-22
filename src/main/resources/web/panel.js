'use strict';
const byId = id => document.querySelector('#' + id);
const player = byId('player');
const labelEditor = byId('label-editor');
const playerLabel = byId('player-label');
const labelCount = byId('label-count');
const saveLabel = byId('save-label');
const actor = byId('actor');
const submit = byId('submit');
const refresh = byId('refresh');
const resetPlayer = byId('reset-player');
const resetAll = byId('reset-all');
const status = byId('status');
const binding = byId('binding');
const inventory = byId('inventory');
let busy = false;
let supported = false;
let sequence = 0;
let state = { online: [], directors: [] };
let lastInventory = '';
let labelOwner = '';
let view = sessionStorage.getItem('points-recipient') || '';
let holder = sessionStorage.getItem('points-director') || '';

function message(text, error = false) {
  status.textContent = text;
  status.classList.toggle('error', error);
}

function setBusy(value) {
  busy = value;
  actor.disabled = value || !supported;
  player.disabled = value || !supported || !state.online.length;
  submit.disabled = player.disabled || !player.value;
  resetPlayer.disabled = submit.disabled;
  playerLabel.disabled = submit.disabled;
  saveLabel.disabled = submit.disabled || playerLabel.value.trim() === playerLabel.defaultValue;
  labelCount.textContent = playerLabel.value.length + ' / ' + playerLabel.maxLength;
  resetAll.disabled = value || !supported;
  refresh.disabled = value;
}

function showLabelEditor() {
  const selected = state.online.find(entry => entry.id === player.value);
  labelEditor.hidden = !selected;
  const saved = selected?.label ?? '';
  if (labelOwner !== player.value || playerLabel.value === playerLabel.defaultValue) {
    playerLabel.value = saved;
  }
  playerLabel.defaultValue = saved;
  labelOwner = player.value;
}

async function request(path, options) {
  const response = await fetch(path, options);
  const result = await response.json();
  if (!response.ok) throw new Error(result.error);
  return result;
}

function options(select, choices, placeholder, value) {
  if (select.options.length !== choices.length + 1 ||
      choices.some((entry, index) => select.options[index + 1].value !== entry.id)) {
    select.replaceChildren(new Option(placeholder, ''),
      ...choices.map(entry => new Option(entry.label, entry.id)));
  } else {
    select.options[0].textContent = placeholder;
    choices.forEach((entry, index) => { select.options[index + 1].textContent = entry.label; });
  }
  select.value = choices.some(entry => entry.id === value) ? value : '';
}

function showBinding() {
  const director = state.directors.find(entry => entry.id === holder);
  const target = state.directors.find(entry => entry.id === director?.target);
  const online = state.online.some(entry => entry.id === director?.target);
  binding.textContent = target
    ? 'Стержень: ' + director.name + ' → ' + target.name + (online ? '' : ' (вышел)')
    : holder ? 'Выбери получателя, чтобы назначить цель стержня.' : 'Выбери свой игровой ник для привязки стержня.';
}

function meter(parent, value, max, symbol, color) {
  const filled = max > 0 ? Math.min(10, Math.max(0, 10 * value / max)) : 0;
  parent.replaceChildren(...Array.from({ length: 10 }, (_, index) => {
    const pip = document.createElement('span');
    pip.className = 'pip';
    pip.dataset.symbol = symbol;
    pip.textContent = symbol;
    pip.style.setProperty('--pip-color', color);
    pip.style.setProperty('--fill', Math.round(Math.min(1, Math.max(0, filled - index)) * 100) + '%');
    return pip;
  }));
}

function drawSlots(container, items, names = []) {
  container.replaceChildren(...items.map((item, index) => {
    const label = names[index] || 'Слот ' + (index + 1);
    const slot = document.createElement(item ? 'button' : 'span');
    slot.className = 'slot';
    if (!item) {
      slot.classList.add('empty');
      slot.textContent = names[index] || '';
      slot.title = label;
      return slot;
    }
    const detail = label + ' · ' + item.name + (item.count > 1 ? ' × ' + item.count : '');
    slot.type = 'button';
    slot.title = detail;
    slot.setAttribute('aria-label', detail);
    slot.addEventListener('focus', () => { byId('slot-detail').textContent = detail; });
    slot.addEventListener('click', () => { byId('slot-detail').textContent = detail; });

    const fallback = document.createElement('span');
    fallback.className = 'fallback';
    fallback.textContent = item.name.slice(0, 2).toUpperCase();
    fallback.setAttribute('aria-hidden', 'true');
    const id = /^minecraft:([a-z0-9_.-]+)$/.exec(item.item);
    if (id) {
      const icon = document.createElement('img');
      icon.alt = '';
      fallback.hidden = true;
      icon.addEventListener('error', () => { icon.remove(); fallback.hidden = false; });
      icon.src = 'items/' + id[1];
      slot.append(icon);
    }
    slot.append(fallback);
    if (item.count > 1) {
      const count = document.createElement('strong');
      count.textContent = item.count;
      slot.append(count);
    }
    return slot;
  }));
}

function displayInventory(data) {
  const next = JSON.stringify([view, data]);
  if (next === lastInventory) return;
  lastInventory = next;
  inventory.hidden = !data;
  if (!data) return;
  const observed = state.online.find(entry => entry.id === view);
  byId('inventory-title').textContent = 'Инвентарь · ' + (observed?.name || '');
  const format = value => new Intl.NumberFormat('ru', { maximumFractionDigits: 1 }).format(value);
  byId('health-value').textContent = format(data.health) + ' / ' + format(data.maxHealth)
    + (data.absorption ? ' (+' + format(data.absorption) + ')' : '');
  byId('food-value').textContent = data.food + ' / 20';
  meter(byId('health'), data.health, data.maxHealth, '♥', '#ef6b61');
  meter(byId('food'), data.food, 20, '◆', '#ffb266');
  drawSlots(byId('equipment'), data.equipment, ['Голова', 'Нагрудник', 'Поножи', 'Ботинки', 'Вторая рука']);
  drawSlots(byId('backpack'), data.backpack);
  drawSlots(byId('hotbar'), data.hotbar);
  byId('slot-detail').textContent = '';
}

async function load(announce = '', showError = false) {
  const current = ++sequence;
  try {
    const received = await request('api/state' + (view ? '?view=' + encodeURIComponent(view) : ''));
    if (current !== sequence) return;
    state = received;
    supported = true;
    options(actor, state.directors.map(entry => ({id: entry.id, label: entry.name})),
      'Выбери свой ник', holder);
    options(player, state.online.map(entry => ({id: entry.id, label: entry.name + ' · ' + entry.points})),
      state.online.length ? 'Выбери получателя' : 'На сервере никого нет', view);
    showLabelEditor();
    showBinding();
    displayInventory(state.inventory);
    if (announce || showError) message(announce);
  } catch (error) {
    if (current === sequence && showError) message(error.message, true);
  } finally {
    if (current === sequence) setBusy(busy);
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
  if (busy) return;
  ++sequence;
  setBusy(true);
  try {
    message(await change());
  } catch (error) {
    message(error.message, true);
  } finally {
    setBusy(false);
    await load();
  }
}

function chooseTarget(value) {
  view = value;
  sessionStorage.setItem('points-recipient', view);
}

actor.addEventListener('change', () => {
  holder = actor.value;
  sessionStorage.setItem('points-director', holder);
  const director = state.directors.find(entry => entry.id === holder);
  if (director) chooseTarget(director.target || '');
  showBinding();
  load('', true);
});

player.addEventListener('change', () => {
  chooseTarget(player.value);
  showLabelEditor();
  setBusy(busy);
  if (!holder || !view) {
    load('', true);
    return;
  }
  act(async () => {
    await post('api/target', holder + ':' + view);
    return 'Получатель для стержня сохранён.';
  });
});

playerLabel.addEventListener('input', () => setBusy(busy));
playerLabel.addEventListener('keydown', event => {
  if (event.key === 'Enter' && !event.isComposing) {
    event.preventDefault();
    saveLabel.click();
  }
});
saveLabel.addEventListener('click', () => {
  if (!player.value || labelOwner !== player.value) return;
  act(async () => {
    const { label } = await post('api/label', player.value + ':' + playerLabel.value.trim());
    playerLabel.value = label;
    playerLabel.defaultValue = label;
    return label ? 'Текст над игроком сохранён.' : 'Ник над игроком восстановлен.';
  });
});

refresh.addEventListener('click', () => load('', true));
document.querySelector('#award').addEventListener('submit', event => {
  event.preventDefault();
  if (!player.value) return;
  act(async () => {
    const { name, points } = await post('api/award', player.value);
    return name + ' получает +1. Всего ' + points + '.';
  });
});
resetPlayer.addEventListener('click', () => {
  if (!player.value || !confirm('Сбросить баллы и вернуть игровой ник выбранному игроку?')) return;
  act(async () => {
    const { name } = await post('api/reset', player.value);
    playerLabel.value = playerLabel.defaultValue = '';
    return 'Баллы и подпись игрока ' + name + ' сброшены.';
  });
});
resetAll.addEventListener('click', () => {
  if (!confirm('Сбросить баллы и вернуть игровые ники всем, включая игроков офлайн?')) return;
  act(async () => {
    await post('api/reset-all', '');
    playerLabel.value = playerLabel.defaultValue = '';
    return 'Баллы и подписи всех игроков сброшены.';
  });
});
load('', true);
setInterval(() => { if (!busy && !document.hidden) load(); }, 1500);
