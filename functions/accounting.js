function holdFunds(balanceSen, heldSen, amountSen) {
  if (!Number.isSafeInteger(amountSen) || amountSen <= 0 || amountSen > balanceSen) {
    throw new Error('insufficient available wallet funds');
  }
  return {balanceSen: balanceSen - amountSen, heldSen: heldSen + amountSen, jobHeldSen: amountSen};
}

function adjustHeldFunds(balanceSen, walletHeldSen, jobHeldSen, deltaSen) {
  const jobAfter = jobHeldSen + deltaSen;
  const balanceAfter = balanceSen - deltaSen;
  const heldAfter = walletHeldSen + deltaSen;
  if (![jobAfter, balanceAfter, heldAfter].every(Number.isSafeInteger) || jobAfter < 0 || balanceAfter < 0 || heldAfter < 0) {
    throw new Error('insufficient available wallet funds');
  }
  return {balanceSen: balanceAfter, heldSen: heldAfter, jobHeldSen: jobAfter};
}

function refundHeldFunds(balanceSen, heldSen, amountSen) {
  if (!Number.isSafeInteger(amountSen) || amountSen < 0 || amountSen > heldSen) throw new Error('invalid wallet refund');
  return {balanceSen: balanceSen + amountSen, heldSen: heldSen - amountSen};
}

function releaseHeldFunds(ownerBalanceSen, ownerHeldSen, driverBalanceSen, driverHeldSen, heldAmountSen, driverPayoutSen = heldAmountSen) {
  if (!Number.isSafeInteger(heldAmountSen) || heldAmountSen < 0 || heldAmountSen > ownerHeldSen
    || !Number.isSafeInteger(driverPayoutSen) || driverPayoutSen < 0 || driverPayoutSen > heldAmountSen)
    throw new Error('invalid wallet release');
  return {
    owner: {balanceSen: ownerBalanceSen, heldSen: ownerHeldSen - heldAmountSen},
    driver: {balanceSen: driverBalanceSen + driverPayoutSen, heldSen: driverHeldSen}
  };
}

function calculateDriverPayout(driverFeeSen, itemsTotalSen, heldAmountSen) {
  if (![driverFeeSen, itemsTotalSen, heldAmountSen].every(Number.isSafeInteger)
    || driverFeeSen < 0 || itemsTotalSen < 0 || heldAmountSen < 0) {
    throw new Error('invalid driver payout');
  }
  const availableDriverFeeSen = Math.max(0, heldAmountSen - itemsTotalSen);
  const commissionSen = Math.min(Math.round(driverFeeSen * 0.05), availableDriverFeeSen);
  return {commissionSen, payoutSen: heldAmountSen - commissionSen};
}

module.exports = {holdFunds, adjustHeldFunds, refundHeldFunds, releaseHeldFunds, calculateDriverPayout};
