import test from 'node:test';
import assert from 'node:assert/strict';
import {estimate, usd} from './docs/budget.mjs';

const app = {watches:500, dates:7, checks:4, days:30, percent:20, bookings:300, other:0, free:0, budget:150};

test('A watchlist shares the account’s bands', () => {
  const {selected, maxChecks} = estimate(app);
  assert.equal(selected.requests, 72300);
  assert.equal(usd(selected.extra), '$144.60');
  assert.equal(maxChecks, 4);
  const shared = estimate({...app, other:80000});
  assert.deepEqual(shared.selected.added, [20000,52300,0]);
  assert.equal(usd(shared.selected.extra), '$118.45');
  assert.equal(usd(shared.selected.total), '$278.45');
  assert.equal(shared.maxChecks, 0);
});

test('Credits reduce the paid count before crossing both tiers', () => {
  const {selected} = estimate({...app, watches:10000, free:1000, other:250});
  assert.equal(selected.covered, 750);
  assert.deepEqual(selected.added, [100000,900000,439550]);
  assert.equal(usd(selected.total), '$1,989.55');
  const tiny = estimate({...app, watches:1, checks:1, days:1, bookings:0, other:100000});
  assert.equal(usd(tiny.selected.extra), '$0.0015');
});

test('A second calendar starts at date 32 and each policy prices different coverage', () => {
  const one = estimate({...app, dates:31});
  const two = estimate({...app, dates:32});
  assert.equal(one.selected.calendar, 60000);
  assert.equal(two.selected.calendar, 120000);
  assert.equal(two.everyWindow.requests, 240300);
  assert.equal(two.everyDate.calendar, 0);
  assert.equal(two.everyDate.requests, 1920300);
});

test('One-time credits and rounding determine how many daily checks fit', () => {
  const result = estimate({...app, watches:1, checks:1, days:1, percent:50, bookings:0, free:1000, other:997, budget:0});
  assert.equal(result.selected.exact, 1);
  assert.equal(result.selected.extra, 0);
  assert.equal(result.maxChecks, 2);
});
