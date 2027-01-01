const test = require('node:test');
const assert = require('node:assert/strict');
const {holdFunds, adjustHeldFunds, refundHeldFunds, releaseHeldFunds, calculateDriverPayout} = require('./accounting');

test('wallet payment holds the fare and shopper total, then credits only on completion', () => {
  const afterAccept = holdFunds(10000, 0, 1500);
  assert.deepEqual(afterAccept, {balanceSen: 8500, heldSen: 1500, jobHeldSen: 1500});
  const afterShopperPrice = adjustHeldFunds(afterAccept.balanceSen, afterAccept.heldSen, 1500, 2400);
  assert.deepEqual(afterShopperPrice, {balanceSen: 6100, heldSen: 3900, jobHeldSen: 3900});
  const transfer = releaseHeldFunds(afterShopperPrice.balanceSen, afterShopperPrice.heldSen, 0, 0, afterShopperPrice.jobHeldSen);
  assert.deepEqual(transfer, {owner: {balanceSen: 6100, heldSen: 0}, driver: {balanceSen: 3900, heldSen: 0}});
});

test('canceling an accepted job returns its held amount to the customer', () => {
  const held = holdFunds(10000, 0, 1500);
  const refunded = refundHeldFunds(held.balanceSen, held.heldSen, 1500);
  assert.deepEqual(refunded, {balanceSen: 10000, heldSen: 0});
});

test('each accepted job stores its own hold, not the customer aggregate', () => {
  const secondJob = holdFunds(8500, 4000, 1200);
  assert.deepEqual(secondJob, {balanceSen: 7300, heldSen: 5200, jobHeldSen: 1200});
});

test('escrow helpers reject spending or releasing funds that are not available or held', () => {
  assert.throws(() => holdFunds(100, 0, 101), /insufficient/);
  assert.throws(() => adjustHeldFunds(100, 200, 200, 101), /insufficient/);
  assert.throws(() => refundHeldFunds(100, 50, 51), /refund/);
  assert.throws(() => releaseHeldFunds(100, 50, 0, 0, 51), /release/);
});

test('driver payout deducts five percent from the fare and leaves shopper items untouched', () => {
  const held = 1000 + 2500;
  const payout = calculateDriverPayout(1000, 2500, held);
  assert.deepEqual(payout, {commissionSen: 50, payoutSen: 3450});
  assert.deepEqual(releaseHeldFunds(0, held, 0, 0, held, payout.payoutSen), {
    owner: {balanceSen: 0, heldSen: 0}, driver: {balanceSen: 3450, heldSen: 0}
  });
});

test('driver fee commission rounds to the nearest sen and never exceeds the held amount', () => {
  assert.deepEqual(calculateDriverPayout(110, 0, 1000), {commissionSen: 6, payoutSen: 994});
  assert.deepEqual(calculateDriverPayout(1000, 0, 20), {commissionSen: 20, payoutSen: 0});
  assert.deepEqual(calculateDriverPayout(1000, 2500, 2000), {commissionSen: 0, payoutSen: 2000});
  assert.throws(() => calculateDriverPayout(-1, 0, 100), /payout/);
});
