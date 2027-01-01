const test = require('node:test');
const assert = require('node:assert/strict');
const {eligibleForJob, shouldNotifyStatusChange, isVerifiedStudent, isValidTopUp} = require('./logic');

test('new job notifications require online same-campus vehicle match', () => {
  const job = {type: 'ride', ownerCampus: 'Tapah', requiredVehicle: 'car'};
  assert.equal(eligibleForJob({online: true, campus: 'Tapah', vehicleType: 'car'}, job), true);
  assert.equal(eligibleForJob({online: false, campus: 'Tapah', vehicleType: 'car'}, job), false);
  assert.equal(eligibleForJob({online: true, campus: 'Shah Alam', vehicleType: 'car'}, job), false);
  assert.equal(eligibleForJob({online: true, campus: 'Tapah', vehicleType: 'motorcycle'}, job), false);
});

test('motorcycle notifications are limited to shopper jobs', () => {
  const driver = {online: true, campus: 'Tapah', vehicleType: 'motorcycle'};
  assert.equal(eligibleForJob(driver, {type: 'shopper', ownerCampus: 'Tapah', requiredVehicle: 'motorcycle'}), true);
  assert.equal(eligibleForJob(driver, {type: 'ride', ownerCampus: 'Tapah', requiredVehicle: 'motorcycle'}), false);
});

test('progress notifications require an actual status transition', () => {
  assert.equal(shouldNotifyStatusChange('ACCEPTED', 'EN_ROUTE'), true);
  assert.equal(shouldNotifyStatusChange('EN_ROUTE', 'EN_ROUTE'), false);
  assert.equal(shouldNotifyStatusChange(undefined, 'EN_ROUTE'), false);
});

test('wallet API accepts only verified UiTM student claims', () => {
  assert.equal(isVerifiedStudent({email_verified: true, email: 'a@student.uitm.edu.my'}), true);
  assert.equal(isVerifiedStudent({email_verified: false, email: 'a@student.uitm.edu.my'}), false);
  assert.equal(isVerifiedStudent({email_verified: true, email: 'a@example.com'}), false);
});

test('wallet top-ups enforce a bounded amount and supported channel', () => {
  assert.equal(isValidTopUp(100, 'EWALLET'), true);
  assert.equal(isValidTopUp(500000, 'CARD'), true);
  assert.equal(isValidTopUp(99, 'CARD'), false);
  assert.equal(isValidTopUp(500001, 'ONLINE_BANKING'), false);
  assert.equal(isValidTopUp(100, 'CRYPTO'), false);
});
