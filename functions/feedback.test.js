const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const {createRequire} = require('node:module');

function fixture(initial) {
  const docs = new Map(Object.entries(initial).map(([key, value]) => [key, {...value}]));
  const ref = p => ({
    path: p, id: p.split('/').at(-1),
    collection: name => collection(p + '/' + name)
  });
  const collection = p => ({
    doc: id => ref(p + '/' + (id || 'auto-' + docs.size))
  });
  const snapshot = r => ({
    exists: docs.has(r.path), id: r.id,
    get: key => docs.get(r.path)?.[key]
  });
  const db = {
    collection: name => collection(name),
    async runTransaction(callback) {
      const writes = [];
      const tx = {
        get: async r => snapshot(r),
        set: (r, data, options) => writes.push(() => docs.set(r.path, options?.merge
          ? {...docs.get(r.path), ...data} : {...data})),
        update: (r, data) => writes.push(() => docs.set(r.path, {...docs.get(r.path), ...data})),
        delete: r => writes.push(() => docs.delete(r.path))
      };
      const result = await callback(tx);
      writes.forEach(write => write());
      return result;
    }
  };
  const admin = {
    initializeApp() {},
    firestore: Object.assign(() => db, {FieldValue: {serverTimestamp: () => 'server-time'}})
  };
  const localRequire = createRequire(path.join(__dirname, 'index.js'));
  const context = {
    require: name => name === 'firebase-admin' ? admin
      : name === '@google-cloud/functions-framework' ? {http() {}, cloudEvent() {}} : localRequire(name)
  };
  const source = fs.readFileSync(path.join(__dirname, 'index.js'), 'utf8');
  vm.runInNewContext(source + '\n;globalThis.hooks = {jobFeedback, saveProof, changeStatus, withdraw, acceptJob};', context);
  return {docs, ...context.hooks};
}

const shopper = {ownerId: 'customer', driverId: 'driver', type: 'shopper', status: 'COMPLETED'};

test('job acceptance requires a private licence and sticker with unexpired licence', async () => {
  const initial = {
    'jobs/j': {status: 'OPEN', ownerId: 'customer', ownerCampus: 'Tapah', type: 'ride', fare: 500},
    'users/driver': {online: true, campus: 'Tapah', faculty: 'Computing', vehicle: 'Car', plate: 'ABC', photo: 'photo'}
  };
  const f = fixture(initial);
  await assert.rejects(f.acceptJob('driver', {jobId: 'j'}), e => e.httpStatus === 403);
  f.docs.set('users/driver/private/driver', {licenseNumber: 'L1', stickerPhoto: 'image', licenseExpiry: {toMillis: () => Date.now() - 1000}});
  await assert.rejects(f.acceptJob('driver', {jobId: 'j'}), e => e.httpStatus === 403);
  f.docs.set('users/driver/private/driver', {licenseNumber: 'L1', stickerPhoto: 'image', licenseExpiry: {toMillis: () => Date.now() + 60000}});
  await f.acceptJob('driver', {jobId: 'j'});
  assert.equal(f.docs.get('jobs/j').driverId, 'driver');
});

test('withdraw deducts only the selected balance and records activity', async () => {
  const f = fixture({'wallets/u': {balanceSen: 800, earningsSen: 1000, heldSen: 200}});
  await f.withdraw('u', {amountSen: 300, source: 'EARNINGS'});
  assert.equal(f.docs.get('wallets/u').earningsSen, 700);
  assert.equal(f.docs.get('wallets/u').balanceSen, 800);
  assert.equal(f.docs.get('wallets/u').heldSen, 200);
  const record = [...f.docs.entries()].find(([key]) => key.startsWith('wallets/u/transactions/'))[1];
  assert.equal(record.type, 'WITHDRAW'); assert.equal(record.amountSen, 300); assert.equal(record.source, 'EARNINGS');
  await assert.rejects(f.withdraw('u', {amountSen: 701, source: 'EARNINGS'}), e => e.httpStatus === 400);
  await assert.rejects(f.withdraw('u', {amountSen: 100, source: 'heldSen'}), e => e.httpStatus === 400);
  await assert.rejects(f.withdraw('u', {amountSen: 100.5, source: 'CUSTOMER'}), e => e.httpStatus === 400);
  assert.equal(f.docs.get('wallets/u').earningsSen, 700);
});

test('withdraw accepts all available funds above the former limit and small balances', async () => {
  const f = fixture({'wallets/u': {balanceSen: 500001, earningsSen: 1, heldSen: 300}});
  await f.withdraw('u', {amountSen: 500001, source: 'CUSTOMER'});
  await f.withdraw('u', {amountSen: 1, source: 'EARNINGS'});
  assert.equal(f.docs.get('wallets/u').balanceSen, 0);
  assert.equal(f.docs.get('wallets/u').earningsSen, 0);
  assert.equal(f.docs.get('wallets/u').heldSen, 300);
});

test('customer can rate once and aggregate is kept for the driver', async () => {
  const f = fixture({'jobs/j': shopper});
  await f.jobFeedback('customer', {action: 'rate', jobId: 'j', stars: 4});
  assert.equal(f.docs.get('driverRatings/driver').sum, 4);
  assert.equal(f.docs.get('driverRatings/driver').count, 1);
  await assert.rejects(f.jobFeedback('customer', {action: 'rate', jobId: 'j', stars: 5}), e => e.httpStatus === 409);
  await assert.rejects(f.jobFeedback('other', {action: 'rate', jobId: 'j', stars: 5}), e => e.httpStatus === 403);
  await assert.rejects(f.jobFeedback('customer', {action: 'rate', jobId: 'j', stars: 0}), e => e.httpStatus === 400);
  assert.equal(f.docs.get('driverRatings/driver').count, 1);
});

test('reports require the assigned customer and a reason', async () => {
  const f = fixture({'jobs/j': shopper});
  await assert.rejects(f.jobFeedback('driver', {action: 'report', jobId: 'j', reason: 'Problem'}), e => e.httpStatus === 403);
  await assert.rejects(f.jobFeedback('customer', {action: 'report', jobId: 'j', reason: ' '}), e => e.httpStatus === 400);
  await f.jobFeedback('customer', {action: 'report', jobId: 'j', reason: 'Late delivery'});
  assert.equal(f.docs.get('reports/customer_j').reason, 'Late delivery');
  assert.equal(f.docs.get('reports/customer_j').status, 'OPEN');
});

test('only the assigned shopper can upload a proof after completion', async () => {
  const f = fixture({'jobs/j': shopper, 'jobs/active': {...shopper, status: 'PICKED_UP'}});
  const image = '/9j/AAAA';
  await assert.rejects(f.saveProof('customer', {jobId: 'j', image}), e => e.httpStatus === 403);
  await assert.rejects(f.saveProof('driver', {jobId: 'active', image}), e => e.httpStatus === 403);
  await assert.rejects(f.saveProof('driver', {jobId: 'j', image: 'invalid'}), e => e.httpStatus === 400);
  await f.saveProof('driver', {jobId: 'j', image});
  assert.equal(f.docs.get('jobs/j/proof/delivery').image, image);
});

test('completion keeps customer spending and driver earnings separate', async () => {
  const f = fixture({
    'jobs/j': {...shopper, status: 'ARRIVED_DESTINATION', paymentMethod: 'WALLET',
      fare: 1000, itemsTotalSen: 2000, walletHeldSen: 3000},
    'wallets/customer': {balanceSen: 500, heldSen: 3000},
    'wallets/driver': {balanceSen: 700, heldSen: 0, earningsSen: 100}
  });
  await f.changeStatus('driver', {jobId: 'j', next: 'COMPLETED'});
  assert.equal(f.docs.get('wallets/customer').balanceSen, 500);
  assert.equal(f.docs.get('wallets/customer').heldSen, 0);
  assert.equal(f.docs.get('wallets/driver').balanceSen, 700);
  assert.equal(f.docs.get('wallets/driver').earningsSen, 3050);
  assert.equal(f.docs.get('platformFees/j').commissionSen, 50);
});

