import {estimate, usd, rates, units} from './budget.mjs';

const $ = id => document.getElementById(id);
const count = value => value.toLocaleString('en-US');
const presets = [
  [10, 14, 2, 30, 15, 25, 0, 1000, 0],
  [500, 7, 4, 30, 20, 300, 0, 0, 150],
  [500, 7, 4, 30, 20, 300, 80000, 0, 300],
  [2500, 45, 8, 30, 35, 7000, 35000, 0, 2500]
];
const fields = [...document.querySelectorAll('.fields input')];
const examples = [...document.querySelectorAll('[data-id]')];
const names = fields.map(field => field.name);
const get = () => Object.fromEntries(fields.map(f => [f.name, f.valueAsNumber]));
const plural = (n, noun) => count(n) + ' ' + noun + (n === 1 ? '' : 's');
const scenarios = r => [r.selected, r.everyWindow, r.everyDate];

function showBands(s) {
  const items = [[s.covered, 0], ...s.added.map((n, i) => [n, rates[i]])];
  $('bands').replaceChildren();
  for (const [n, rate] of items) {
    if (!n) continue;
    const row = document.createElement('div');
    const term = document.createElement('dt');
    const cost = document.createElement('dd');
    term.textContent = rate ? count(n) + ' at ' + usd(rate * 1000) + ' per 1,000' : plural(n, 'free request');
    cost.textContent = usd(rate * n);
    row.append(term, cost);
    $('bands').append(row);
  }
}

function draw(clearHash = true) {
  if (clearHash && location.hash) history.replaceState(null, '', location.pathname);
  $('status').textContent = '';
  $('copyText').hidden = true;
  const bad = fields.find(f => !f.validity.valid);
  $('comparison').hidden = $('result').hidden = Boolean(bad);
  fields.forEach(f => f.setAttribute('aria-invalid', String(!f.validity.valid)));
  $('problem').textContent = bad ? 'Enter a whole number from ' + count(+bad.min) + ' to ' + count(+bad.max) + ' for ' + bad.labels[0].textContent.toLowerCase() + '.' : '';
  $('windows').textContent = '';
  examples.forEach((button, i) => button.setAttribute('aria-pressed',
    String(fields.every((f, j) => f.valueAsNumber === presets[i][j]))));
  $('jump').hidden = Boolean(bad);
  if (bad) return;
  const args = get();
  const result = estimate(args);
  const {base, selected: s, maxChecks, windows} = result;
  $('windows').textContent = plural(windows, 'window') + ' per watch per check.';
  $('extra').textContent = usd(s.extra);
  $('jump').textContent = usd(s.extra) + ' added ↓';
  $('requests').textContent = count(s.requests);
  $('total').textContent = usd(s.total);
  let start = 0;
  for (const [id, n] of [['cal', s.calendar], ['exact', s.exact], ['book', args.bookings]]) {
    $(id).textContent = count(n);
    const width = 100 * n / s.requests;
    $(id + 'Bar').setAttribute('x', start);
    $(id + 'Bar').setAttribute('width', width);
    start += width;
  }
  const left = args.budget * units - s.total;
  $('fit').textContent = left === 0 ? 'Exactly on target' : usd(Math.abs(left)) + (left < 0 ? ' over target' : ' below target');
  $('allow').textContent = maxChecks ?
    'At ' + usd(args.budget * units) + ', plan for up to ' + plural(maxChecks, 'check') + ' per watch per day' + (maxChecks === 96 ? ' within this tool’s range (1–96).' : ' at this verification rate.') :
    'Even one check per watch per day would exceed ' + usd(args.budget * units) + '.';
  $('chosen').textContent = 'Check one date in ' + args.percent + '% of calendar windows.';
  scenarios(result).forEach((scenario, i) => {
    $('q' + i).textContent = count(scenario.requests);
    $('cost' + i).textContent = usd(scenario.extra);
  });
  $('baseline').textContent = 'The account bill before adding this watchlist is ' + usd(base) + '. Rates apply to the whole account. Displayed values round separately.';
  showBands(s);
}

function load(values, clearHash = true) {
  fields.forEach((f, j) => f.value = values[j]);
  draw(clearHash);
}

function restore() {
  const query = new URLSearchParams(location.hash.slice(1));
  const values = fields.map(f => query.get(f.name));
  const valid = fields.every((f, i) => /^\d{1,10}$/.test(values[i]) && +values[i] >= +f.min && +values[i] <= +f.max);
  load(valid ? values : presets[1], false);
  if (location.hash && !valid) $('status').textContent = 'Incomplete scenario link. Showing the travel app example.';
}

$('jump').onclick = () => $('receipt').focus();
$('share').onclick = async () => {
  const url = new URL(location.href);
  url.search = '';
  url.hash = new URLSearchParams(get());
  try {
    await navigator.clipboard.writeText(url.href);
    $('status').textContent = 'Scenario link copied.';
  } catch {
    const box = $('copyText');
    box.value = url.href;
    box.hidden = false;
    box.select();
    $('status').textContent = 'Copy the selected link.';
  }
};

$('csv').onclick = () => {
  const args = get();
  const result = estimate(args);
  const title = ['shortlist', 'verify_each_window', 'search_each_date'];
  const rows = [
    ['scenario', ...names, 'calendar', 'exact', 'requests', 'free_applied_to_watchlist', 'tier1', 'tier2', 'tier3', 'before_usd', 'added_usd', 'total_usd'],
    ...scenarios(result).map((s, i) => [title[i], ...Object.values(args), s.calendar, s.exact, s.requests,
      s.covered, ...s.added, ...[result.base, s.extra, s.total].map(n => (n / units).toFixed(4))])
  ];
  const file = new Blob([rows.map(row => row.join(',') + '\r\n').join('')], {type:'text/csv;charset=utf-8'});
  const link = document.createElement('a');
  link.href = URL.createObjectURL(file);
  link.download = 'ignav-watchlist.csv';
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
};

fields.forEach(f => {
  f.type = 'number';
  f.required = true;
  f.inputMode = 'numeric';
  f.oninput = () => draw();
});
examples.forEach((button, i) => button.onclick = () => load(presets[i]));
window.addEventListener('hashchange', restore);
restore();
$('tool').hidden = false;
