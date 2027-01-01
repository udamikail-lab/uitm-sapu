function eligibleForJob(profile, job) {
  const vehicle = profile.vehicleType || 'car';
  const required = job.requiredVehicle || 'car';
  return profile.online === true
    && typeof profile.campus === 'string' && profile.campus === job.ownerCampus
    && vehicle === required
    && !(vehicle === 'motorcycle' && job.type !== 'shopper');
}

function shouldNotifyStatusChange(previous, current) {
  return typeof previous === 'string' && typeof current === 'string' && previous !== current;
}

function isVerifiedStudent(claims) {
  return claims?.email_verified === true
    && typeof claims.email === 'string'
    && /.+@student\.uitm\.edu\.my$/i.test(claims.email);
}

function isValidTopUp(amountSen, method) {
  return Number.isSafeInteger(amountSen) && amountSen >= 100 && amountSen <= 500000
    && ['EWALLET', 'CARD', 'ONLINE_BANKING'].includes(method);
}

module.exports = {eligibleForJob, shouldNotifyStatusChange, isVerifiedStudent, isValidTopUp};
