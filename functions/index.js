const functions = require('@google-cloud/functions-framework');
const admin = require('firebase-admin');
const {eligibleForJob, shouldNotifyStatusChange, isVerifiedStudent, isValidTopUp} = require('./logic');
const {holdFunds, adjustHeldFunds, refundHeldFunds, releaseHeldFunds, calculateDriverPayout} = require('./accounting');
admin.initializeApp();
const db = admin.firestore();
const FieldValue = admin.firestore.FieldValue;

async function notify(uid, title, body, extra = {}) {
  if (!uid) return;
  await db.collection('users').doc(uid).collection('notifications').add({
    title, body, ...extra, createdAt: FieldValue.serverTimestamp()
  });
  const devices = await db.collection('users').doc(uid).collection('devices').get();
  const registered = devices.docs.filter(d => {
    const token = d.get('token');
    return typeof token === 'string' && token.length > 0;
  });
  const tokens = registered.map(d => d.get('token'));
  if (!tokens.length) {
    console.warn('FCM skipped: recipient has no registered device token.', {type: extra.type || 'unknown'});
    return;
  }
  const data = Object.fromEntries(Object.entries({title, body, ...extra}).map(([key, value]) => [key, String(value)]));
  for (let i = 0; i < registered.length; i += 500) {
    const batch = registered.slice(i, i + 500);
    const result = await admin.messaging().sendEachForMulticast({
      tokens: batch.map(d => d.get('token')), data,
      android: {priority: 'high'}
    });
    const stale = [];
    result.responses.forEach((response, index) => {
      const code = response.error && response.error.code;
      if (code === 'messaging/registration-token-not-registered' || code === 'messaging/invalid-registration-token') {
        stale.push(batch[index].ref.delete());
      }
    });
    if (stale.length) await Promise.all(stale);
    console.info('FCM delivery result.', {
      type: extra.type || 'unknown', recipients: batch.length,
      delivered: result.successCount, failed: result.failureCount
    });
  }
}

function documentPath(event) {
  const raw = event.document || event.subject || '';
  const marker = '/documents/';
  return raw.includes(marker) ? raw.split(marker).pop() : raw.replace(/^documents\//, '');
}

function protoString(value) {
  if (value && typeof value.stringValue === 'string') return value.stringValue;
  return typeof value === 'string' ? value : undefined;
}

function statusFrom(value) {
  return protoString(value?.fields?.status) || protoString(value?.status);
}

functions.cloudEvent('jobCreated', async event => {
  const path = documentPath(event);
  if (!/^jobs\/[^/]+$/.test(path)) throw new Error('Unexpected job path');
  const snapshot = await db.doc(path).get();
  if (!snapshot.exists || snapshot.get('status') !== 'OPEN') return;
  const job = snapshot.data();
  const campus = job.ownerCampus;
  if (!campus) return;
  const drivers = await db.collection('users').where('online', '==', true).where('campus', '==', campus).get();
  const eligible = drivers.docs.filter(profile => {
    if (profile.id === job.ownerId) return false;
    return eligibleForJob(profile.data(), job);
  });
  const label = job.type === 'shopper' ? 'shopper job' : 'ride request';
  await Promise.all(eligible.map(profile => notify(profile.id, 'New job available', `A ${label} is available at your campus.`, {
    type: 'new_job', jobId: snapshot.id
  })));
});

functions.cloudEvent('jobAccepted', async event => {
  const path = documentPath(event);
  if (!/^jobs\/[^/]+$/.test(path)) throw new Error('Unexpected job path');
  const change = event.data || {};
  const previous = statusFrom(change.oldValue || change.before);
  const current = statusFrom(change.value || change.after);
  if (!shouldNotifyStatusChange(previous, current)) return;
  const job = await db.doc(path).get();
  if (!job.exists || !current || current !== job.get('status')) return;
  const updates = {
    ACCEPTED: ['Driver accepted', 'Your request has been accepted.'],
    EN_ROUTE: ['Driver on the way', 'Your driver has started the trip.'],
    ARRIVED_PICKUP: ['Driver arrived', 'Your driver has arrived at the pickup or shop.'],
    PICKED_UP: ['Pickup confirmed', 'The passenger or items have been picked up.'],
    ARRIVED_DESTINATION: ['Driver arrived', 'Your driver has arrived at the destination.'],
    COMPLETED: ['Job completed', 'Your job has been marked complete.']
  };
  const message = updates[current];
  if (message) await notify(job.get('ownerId'), message[0], message[1], {type: 'job_status', jobId: job.id, status: current});
  if (current === 'COMPLETED' && job.get('paymentMethod') === 'WALLET')
    await notify(job.get('driverId'), 'Earnings updated', 'Your completed job payment is in your wallet.', {type: 'wallet', jobId: job.id});
  if (current === 'CANCELLED') await notify(job.get('driverId'), 'Booking cancelled', 'A customer cancelled their booking.', {type: 'job_status', jobId: job.id, status: current});
});

functions.cloudEvent('messageCreated', async event => {
  const path = documentPath(event);
  if (!/^jobs\/[^/]+\/messages\/[^/]+$/.test(path)) throw new Error('Unexpected message path');
  const msg = await db.doc(path).get();
  if (!msg.exists) return;
  const job = await msg.ref.parent.parent.get();
  if (!job.exists || !['ACCEPTED', 'EN_ROUTE', 'ARRIVED_PICKUP', 'PICKED_UP', 'ARRIVED_DESTINATION', 'COMPLETED'].includes(job.get('status'))) return;
  const sender = msg.get('senderId');
  const recipient = sender === job.get('ownerId') ? job.get('driverId') : job.get('ownerId');
  if (sender !== job.get('ownerId') && sender !== job.get('driverId')) return;
  await notify(recipient, 'New message', 'You have a new message about your request.', {type: 'chat', jobId: job.id});
});

function fail(status, message) {
  const error = new Error(message);
  error.httpStatus = status;
  throw error;
}

function integerAmount(value, minimum, maximum) {
  return Number.isSafeInteger(value) && value >= minimum && value <= maximum;
}

async function actorFromRequest(req) {
  const authorization = req.get('authorization') || '';
  const match = /^Bearer\s+(.+)$/i.exec(authorization);
  if (!match) fail(401, 'Sign in again to continue.');
  let decoded;
  try { decoded = await admin.auth().verifyIdToken(match[1]); }
  catch (_) { fail(401, 'Your sign-in expired. Sign in again.'); }
  if (!isVerifiedStudent(decoded))
    fail(403, 'A verified UiTM student account is required.');
  return decoded.uid;
}

function centsFrom(snapshot, field) {
  const value = snapshot.get(field);
  return Number.isSafeInteger(value) && value >= 0 ? value : 0;
}

function transactionRecord(type, amountSen, uid, extras = {}) {
  return {type, amountSen, ownerId: uid, simulation: true, createdAt: FieldValue.serverTimestamp(), ...extras};
}

async function topUp(uid, body) {
  const amountSen = body.amountSen;
  const method = body.method;
  if (!isValidTopUp(amountSen, method)) fail(400, 'Choose a supported payment method and enter an amount from RM1.00 to RM5,000.00.');
  const walletRef = db.collection('wallets').doc(uid);
  const entryRef = walletRef.collection('transactions').doc();
  await db.runTransaction(async tx => {
    const wallet = await tx.get(walletRef);
    const balance = centsFrom(wallet, 'balanceSen');
    const held = centsFrom(wallet, 'heldSen');
    tx.set(walletRef, {balanceSen: balance + amountSen, heldSen: held, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
    tx.set(entryRef, transactionRecord('TOP_UP', amountSen, uid, {method, jobId: ''}));
  });
  try { await notify(uid, 'Wallet updated', 'Your wallet balance has been updated.', {type: 'wallet'}); }
  catch (error) { console.error('Wallet notification failed', error); }
  return {approved: true};
}

async function withdraw(uid, body) {
  const {amountSen, source} = body;
  if (!integerAmount(amountSen, 1, 2147483647) || !['CUSTOMER', 'EARNINGS'].includes(source))
    fail(400, 'Choose a balance and enter a valid withdrawal amount.');
  const field = source === 'EARNINGS' ? 'earningsSen' : 'balanceSen';
  const walletRef = db.collection('wallets').doc(uid);
  const entryRef = walletRef.collection('transactions').doc();
  await db.runTransaction(async tx => {
    const wallet = await tx.get(walletRef);
    const balance = centsFrom(wallet, field);
    if (amountSen > balance) fail(400, 'Insufficient balance for this withdrawal.');
    tx.set(walletRef, {[field]: balance - amountSen, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
    tx.set(entryRef, transactionRecord('WITHDRAW', amountSen, uid, {source, jobId: ''}));
  });
  return {approved: true};
}

async function acceptJob(uid, body) {
  if (typeof body.jobId !== 'string' || !body.jobId) fail(400, 'Job is missing.');
  const jobRef = db.collection('jobs').doc(body.jobId);
  const driverRef = db.collection('users').doc(uid);
  await db.runTransaction(async tx => {
    const job = await tx.get(jobRef);
    const driver = await tx.get(driverRef);
    const documents = await tx.get(driverRef.collection('private').doc('driver'));
    if (!job.exists || job.get('status') !== 'OPEN' || uid === job.get('ownerId')) fail(409, 'Job unavailable.');
    if (driver.get('online') !== true) fail(403, 'Turn on Available for jobs first.');
    const expiry = documents.get('licenseExpiry');
    if (!documents.exists || typeof documents.get('licenseNumber') !== 'string' || !documents.get('licenseNumber').trim()
        || typeof documents.get('stickerPhoto') !== 'string' || !documents.get('stickerPhoto')
        || !expiry || typeof expiry.toMillis !== 'function' || expiry.toMillis() <= Date.now())
      fail(403, 'Add a valid driving licence and UiTM sticker photo in Profile.');
    for (const key of ['campus', 'faculty', 'vehicle', 'plate', 'photo']) {
      if (typeof driver.get(key) !== 'string' || !driver.get(key).trim()) fail(403, 'Complete your driver profile first.');
    }
    let ownerCampus = job.get('ownerCampus');
    if (!ownerCampus) {
      const owner = await tx.get(db.collection('users').doc(job.get('ownerId')));
      ownerCampus = owner.get('campus');
    }
    if (typeof ownerCampus !== 'string' || driver.get('campus') !== ownerCampus) fail(403, 'This job is for another campus.');
    const driverType = driver.get('vehicleType') || 'car';
    const required = job.get('requiredVehicle') || 'car';
    if (driverType !== required || (driverType === 'motorcycle' && job.get('type') !== 'shopper')) fail(403, 'Your vehicle does not match this job.');
    if (!integerAmount(job.get('fare'), 1, 1000000)) fail(400, 'This job has an invalid driver fee.');

    const isWallet = job.get('paymentMethod') === 'WALLET';
    tx.update(jobRef, {
      status: 'ACCEPTED', driverId: uid, driverName: driver.get('name') || '', driverVehicleType: driverType,
      participants: [job.get('ownerId'), uid],
      ...(isWallet ? {walletHeldSen: 0, walletStatus: 'PENDING'} : {})
    });
  });
  return {accepted: true};
}

async function setShopperTotal(uid, body) {
  if (typeof body.jobId !== 'string' || !body.jobId || !integerAmount(body.totalSen, 0, 10000000)) fail(400, 'Enter a valid item total.');
  const jobRef = db.collection('jobs').doc(body.jobId);
  await db.runTransaction(async tx => {
    const job = await tx.get(jobRef);
    if (!job.exists || job.get('type') !== 'shopper' || job.get('driverId') !== uid
      || !['ACCEPTED', 'EN_ROUTE', 'ARRIVED_PICKUP', 'PICKED_UP', 'ARRIVED_DESTINATION'].includes(job.get('status')))
      fail(403, 'Only the assigned driver can update an active shopper job.');
    if (job.get('paymentMethod') !== 'WALLET') {
      tx.update(jobRef, {itemsTotalSen: body.totalSen});
      return;
    }
    const currentTotal = Math.max(0, centsFrom(job, 'itemsTotalSen'));
    const delta = body.totalSen - currentTotal;
    const heldBefore = centsFrom(job, 'walletHeldSen');
    if (job.get('status') === 'ACCEPTED' && heldBefore === 0) {
      tx.update(jobRef, {itemsTotalSen: body.totalSen});
      return;
    }
    const ownerId = job.get('ownerId');
    const walletRef = db.collection('wallets').doc(ownerId);
    const wallet = await tx.get(walletRef);
    let adjusted;
    try { adjusted = adjustHeldFunds(centsFrom(wallet, 'balanceSen'), centsFrom(wallet, 'heldSen'), heldBefore, delta); }
    catch (_) { fail(402, 'The customer needs more available wallet balance for this item total.'); }
    tx.update(jobRef, {itemsTotalSen: body.totalSen, walletHeldSen: adjusted.jobHeldSen});
    if (delta !== 0) {
      tx.set(walletRef, {balanceSen: adjusted.balanceSen, heldSen: adjusted.heldSen, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
      const entry = walletRef.collection('transactions').doc();
      tx.set(entry, transactionRecord('HOLD_ADJUST', delta, ownerId, {jobId: job.id, method: 'WALLET'}));
    }
  });
  return {saved: true};
}

async function changeStatus(uid, body) {
  if (typeof body.jobId !== 'string' || !body.jobId || typeof body.next !== 'string') fail(400, 'Job status is missing.');
  const jobRef = db.collection('jobs').doc(body.jobId);
  await db.runTransaction(async tx => {
    const job = await tx.get(jobRef);
    if (!job.exists) fail(404, 'Job not found.');
    const status = job.get('status');
    const owner = job.get('ownerId') === uid;
    const driver = job.get('driverId') === uid;
    const next = body.next;
    const allowedProgress = {ACCEPTED: 'EN_ROUTE', EN_ROUTE: 'ARRIVED_PICKUP', ARRIVED_PICKUP: 'PICKED_UP', PICKED_UP: 'ARRIVED_DESTINATION'};
    const cancelling = next === 'CANCELLED' && owner && ['OPEN', 'ACCEPTED'].includes(status);
    const completing = next === 'COMPLETED' && driver && status === 'ARRIVED_DESTINATION';
    const progressing = driver && allowedProgress[status] === next;
    if (!(cancelling || completing || progressing)) fail(403, 'This job status change is not allowed.');
    const isWallet = job.get('paymentMethod') === 'WALLET';
    let ownerWalletRef, driverWalletRef, ownerWallet, driverWallet, walletAfterStart;
    let amount = centsFrom(job, 'walletHeldSen');
    if (isWallet && progressing && next === 'EN_ROUTE' && amount === 0) {
      const fare = job.get('fare');
      const itemsTotal = Math.max(0, centsFrom(job, 'itemsTotalSen'));
      if (!integerAmount(fare, 1, 1000000) || !Number.isSafeInteger(fare + itemsTotal))
        fail(400, 'This job has an invalid payment amount.');
      ownerWalletRef = db.collection('wallets').doc(job.get('ownerId'));
      ownerWallet = await tx.get(ownerWalletRef);
      try {
        walletAfterStart = holdFunds(centsFrom(ownerWallet, 'balanceSen'), centsFrom(ownerWallet, 'heldSen'), fare + itemsTotal);
      } catch (_) {
        fail(402, 'The customer needs enough available wallet balance before the job can start.');
      }
      amount = walletAfterStart.jobHeldSen;
    }
    if (isWallet && amount > 0 && (cancelling || completing)) {
      ownerWalletRef = db.collection('wallets').doc(job.get('ownerId'));
      ownerWallet = await tx.get(ownerWalletRef);
      if (completing) {
        driverWalletRef = db.collection('wallets').doc(job.get('driverId'));
        driverWallet = await tx.get(driverWalletRef);
      }
    }
    const update = {status: next};
    if (cancelling || completing) update.closedAt = FieldValue.serverTimestamp();
    if (walletAfterStart) {
      update.walletHeldSen = amount;
      update.walletStatus = 'HELD';
    }
    if (isWallet && (cancelling || completing)) {
      update.walletHeldSen = 0;
      update.walletStatus = completing ? 'RELEASED' : (amount > 0 ? 'REFUNDED' : 'NO_CHARGE');
    }
    if (walletAfterStart) {
      tx.set(ownerWalletRef, {balanceSen: walletAfterStart.balanceSen, heldSen: walletAfterStart.heldSen,
        updatedAt: FieldValue.serverTimestamp()}, {merge: true});
      const entry = ownerWalletRef.collection('transactions').doc();
      tx.set(entry, transactionRecord('HOLD', amount, job.get('ownerId'), {jobId: job.id, method: 'WALLET'}));
    }
    tx.update(jobRef, update);
    if (isWallet && amount > 0 && cancelling) {
      const refund = refundHeldFunds(centsFrom(ownerWallet, 'balanceSen'), centsFrom(ownerWallet, 'heldSen'), amount);
      tx.set(ownerWalletRef, {...refund, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
      const entry = ownerWalletRef.collection('transactions').doc();
      tx.set(entry, transactionRecord('REFUND', amount, job.get('ownerId'), {jobId: job.id, method: 'WALLET'}));
    }
    if (isWallet && amount > 0 && completing) {
      const payout = calculateDriverPayout(centsFrom(job, 'fare'), Math.max(0, centsFrom(job, 'itemsTotalSen')), amount);
      const released = releaseHeldFunds(centsFrom(ownerWallet, 'balanceSen'), centsFrom(ownerWallet, 'heldSen'),
        centsFrom(driverWallet, 'earningsSen'), centsFrom(driverWallet, 'heldSen'), amount, payout.payoutSen);
      tx.set(ownerWalletRef, {...released.owner, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
      tx.set(driverWalletRef, {earningsSen: released.driver.balanceSen, updatedAt: FieldValue.serverTimestamp()}, {merge: true});
      const ownerEntry = ownerWalletRef.collection('transactions').doc();
      tx.set(ownerEntry, transactionRecord('RELEASE', amount, job.get('ownerId'), {jobId: job.id, method: 'WALLET'}));
      const driverEntry = driverWalletRef.collection('transactions').doc();
      tx.set(driverEntry, transactionRecord('EARN', payout.payoutSen, job.get('driverId'), {jobId: job.id, method: 'WALLET'}));
      if (payout.commissionSen > 0) {
        tx.set(db.collection('platformFees').doc(job.id), {
          jobId: job.id, ownerId: job.get('ownerId'), driverId: job.get('driverId'),
          driverFeeSen: centsFrom(job, 'fare'), itemsTotalSen: Math.max(0, centsFrom(job, 'itemsTotalSen')),
          commissionSen: payout.commissionSen, driverPayoutSen: payout.payoutSen,
          createdAt: FieldValue.serverTimestamp()
        });
      }
    }
    if (completing) tx.delete(jobRef.collection('tracking').doc('current'));
  });
  return {updated: true};
}

async function jobFeedback(uid, body) {
  if (typeof body.jobId !== 'string' || !body.jobId || body.jobId.includes('/')) fail(400, 'Invalid job.');
  const jobRef = db.collection('jobs').doc(body.jobId);
  const feedbackRef = jobRef.collection('ratings').doc('customer');
  await db.runTransaction(async tx => {
    const job = await tx.get(jobRef);
    if (!job.exists || job.get('ownerId') !== uid || !job.get('driverId')) fail(403, 'Only the customer of this job can submit feedback.');
    const driverId = job.get('driverId');
    if (body.action === 'rate') {
      if (job.get('status') !== 'COMPLETED' || !integerAmount(body.stars, 1, 5)) fail(400, 'Rate a completed job from 1 to 5 stars.');
      const summaryRef = db.collection('driverRatings').doc(driverId);
      const [existing, summary] = await Promise.all([tx.get(feedbackRef), tx.get(summaryRef)]);
      if (existing.exists) fail(409, 'This job has already been rated.');
      tx.set(feedbackRef, {jobId: body.jobId, driverId, ownerId: uid, stars: body.stars, createdAt: FieldValue.serverTimestamp()});
      tx.set(summaryRef, {sum: centsFrom(summary, 'sum') + body.stars, count: centsFrom(summary, 'count') + 1}, {merge: true});
    } else if (body.action === 'report') {
      if (typeof body.reason !== 'string' || !body.reason.trim() || body.reason.length > 1000) fail(400, 'Enter a report reason up to 1000 characters.');
      tx.set(db.collection('reports').doc(uid + '_' + body.jobId), {jobId: body.jobId, ownerId: uid, driverId,
        reason: body.reason.trim(), status: 'OPEN', createdAt: FieldValue.serverTimestamp()});
    }
  });
  return {saved: true};
}

async function saveProof(uid, body) {
  if (typeof body.jobId !== 'string' || !body.jobId || body.jobId.includes('/')) fail(400, 'Invalid job.');
  if (typeof body.image !== 'string' || body.image.length > 700000 || !/^\/9j\/[A-Za-z0-9+/]+={0,2}$/.test(body.image)) fail(400, 'Provide a JPEG under 500 KB.');
  const jobRef = db.collection('jobs').doc(body.jobId);
  await db.runTransaction(async tx => {
    const job = await tx.get(jobRef);
    if (!job.exists || job.get('driverId') !== uid || job.get('type') !== 'shopper' || job.get('status') !== 'COMPLETED')
      fail(403, 'Only the assigned shopper can upload proof after completion.');
    tx.set(jobRef.collection('proof').doc('delivery'), {image: body.image, uploaderId: uid, createdAt: FieldValue.serverTimestamp()});
  });
  return {saved: true};
}

functions.http('walletApi', async (req, res) => {
  if (req.method !== 'POST') return res.status(405).json({error: 'Use POST.'});
  try {
    const uid = await actorFromRequest(req);
    const body = typeof req.body === 'object' && req.body ? req.body : {};
    let result;
    if (body.action === 'topup') result = await topUp(uid, body);
    else if (body.action === 'withdraw') result = await withdraw(uid, body);
    else if (body.action === 'accept') result = await acceptJob(uid, body);
    else if (body.action === 'shopper-total') result = await setShopperTotal(uid, body);
    else if (body.action === 'status') result = await changeStatus(uid, body);
    else if (body.action === 'rate' || body.action === 'report') result = await jobFeedback(uid, body);
    else if (body.action === 'proof') result = await saveProof(uid, body);
    else fail(400, 'Unknown wallet action.');
    return res.status(200).json(result);
  } catch (error) {
    const status = Number.isInteger(error.httpStatus) ? error.httpStatus : 500;
    if (status >= 500) console.error('Wallet API error', error);
    return res.status(status).json({error: status >= 500 ? 'Wallet service failed. Please try again.' : (error.message || 'Wallet service failed.')});
  }
});
