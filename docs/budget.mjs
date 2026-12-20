// Prices in units of $0.0005 so even the middle band is exact.
export const units = 2000;
export const rates = [4, 3, 2];

function bands(paid) {
  return [Math.min(paid, 100_000), Math.max(0, Math.min(paid, 1_000_000) - 100_000), Math.max(0, paid - 1_000_000)];
}

function bill(counts) {
  return counts.reduce((sum, count, i) => sum + count * rates[i], 0);
}

export function estimate({watches, dates, checks, days, percent, bookings, other, free, budget}) {
  const windows = Math.ceil(dates / 31);
  const rounds = watches * days;
  const before = bands(Math.max(other - free, 0));
  const base = bill(before);

  function scenario(calendar, exact) {
    const requests = calendar + exact + bookings;
    const paid = Math.max(0, other + requests - free);
    const after = bands(paid);
    const total = bill(after);
    const added = after.map((count, i) => count - before[i]);
    const covered = requests - added.reduce((a, b) => a + b);
    return {calendar, exact, requests, covered, added, total, extra: total - base};
  }

  function shortlist(frequency) {
    const count = rounds * frequency * windows;
    return scenario(count, Math.round(count * percent / 100));
  }

  const selected = shortlist(checks);
  const everyWindow = scenario(selected.calendar, selected.calendar);
  const everyDate = scenario(0, rounds * checks * dates);
  let maxChecks = 0;
  while (maxChecks < 96 && shortlist(maxChecks + 1).total <= budget * units) maxChecks++;
  return {windows, base, selected, everyWindow, everyDate, maxChecks};
}

export function usd(value) {
  // Round once, half up. Show the exact fraction when smaller than one cent.
  if (value > 0 && value < 20) return '$' + (value / units).toFixed(4);
  return (Math.floor((value + 10) / 20) / 100).toLocaleString('en-US', {style:'currency', currency:'USD'});
}
