const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const assert = require('node:assert/strict');
const { initializeTestEnvironment, assertSucceeds, assertFails } = require('@firebase/rules-unit-testing');
const { doc, setDoc, getDoc, writeBatch, serverTimestamp } = require('firebase/firestore');

if (process.env.GCLOUD_PROJECT !== 'demo-aidhunt-v16' ||
    process.env.FIRESTORE_EMULATOR_HOST !== '127.0.0.1:18180' ||
    process.env.GOOGLE_APPLICATION_CREDENTIALS) {
  throw Error('Local synthetic emulator only');
}

let env;
let dbCache = new Map();
const ws = 'ws_proposed_v25';
const otherWs = 'ws_other_business';
const now = Date.now() - 5000;

const db = uid => {
  if (!dbCache.has(uid)) dbCache.set(uid, env.authenticatedContext(uid).firestore());
  return dbCache.get(uid);
};

const envelope = (actor, opId, type = 'UPSERT') => ({
  workspaceId: ws,
  protocolVersion: 2,
  operationType: type,
  dependencies: [],
  operationId: opId,
  actorUid: actor,
  actionTime: now,
  isDeleted: false
});

async function seedWorkspace(confirmedCash = 10000.0) {
  dbCache.clear();
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async ctx => {
    const d = ctx.firestore();
    await setDoc(doc(d, `workspaces/${ws}`), {
      workspaceId: ws,
      ownerUid: 'owner',
      syncCapabilities: { atomicCashControlV1: true }
    });
    await setDoc(doc(d, `workspaces/${ws}/members/owner`), { uid: 'owner', workspaceId: ws, role: 'OWNER', status: 'ACTIVE', displayName: 'Muniyappan' });
    await setDoc(doc(d, `workspaces/${ws}/members/partnerA`), { uid: 'partnerA', workspaceId: ws, role: 'PARTNER', status: 'ACTIVE', displayName: 'Kumar' });
    await setDoc(doc(d, `workspaces/${ws}/members/partnerB`), { uid: 'partnerB', workspaceId: ws, role: 'PARTNER', status: 'ACTIVE', displayName: 'Sriram' });
    await setDoc(doc(d, `workspaces/${ws}/members/operator1`), { uid: 'operator1', workspaceId: ws, role: 'OPERATOR', status: 'ACTIVE', displayName: 'Ravi' });
    await setDoc(doc(d, `workspaces/${ws}/financialState/current`), {
      workspaceId: ws,
      version: 1,
      confirmedCash,
      reservedCash: 0,
      confirmedBank: 0,
      baselineSource: 'SERVER_COMPUTED',
      lastOperationId: 'seed-v1',
      lastEntityType: 'BASELINE',
      lastEntityId: 'current',
      lastActorUid: 'owner',
      actionTime: now - 1000
    });
    await setDoc(doc(d, `workspaces/${otherWs}`), { workspaceId: otherWs, ownerUid: 'outsider' });
    await setDoc(doc(d, `workspaces/${otherWs}/members/outsider`), { uid: 'outsider', workspaceId: otherWs, role: 'OWNER', status: 'ACTIVE' });
  });
}

test.before(async () => {
  const [host, port] = process.env.FIRESTORE_EMULATOR_HOST.split(':');
  env = await initializeTestEnvironment({
    projectId: 'demo-aidhunt-v16',
    firestore: {
      host,
      port: Number(port),
      rules: fs.readFileSync(path.resolve(__dirname, 'firestore.proposed-v25.rules'), 'utf8')
    }
  });
});

test.after(async () => {
  if (env) await env.cleanup();
});

test('Partner atomic withdrawal + advance succeeds without co-partner approval, Operator & outsider denied', async () => {
  await seedWorkspace(10000.0);

  // PartnerA takes ₹8,000 (₹5,000 normal profit + ₹3,000 advance) atomically
  const batch = writeBatch(db('partnerA'));
  batch.set(doc(db('partnerA'), `workspaces/${ws}/withdrawals/601`), {
    ...envelope('partnerA', 'op-adv-601'),
    id: 601,
    partnerName: 'Kumar',
    targetPartnerUid: 'partnerA',
    amount: 8000.0,
    category: 'Share & Advance',
    advanceId: 'adv_601',
    note: 'Atomic split withdrawal + advance',
    timestamp: now,
    createdByUid: 'partnerA',
    createdByRole: 'PARTNER',
    createdAt: now,
    authorizationCreatedAt: new Date(now),
    serverReceivedAt: serverTimestamp(),
    authorizationTimeStatus: 'CLIENT_ORIGINAL_V2',
    updatedAt: now
  });
  batch.set(doc(db('partnerA'), `workspaces/${ws}/partnerAdvances/adv_601`), {
    id: 'adv_601',
    workspaceId: ws,
    partnerUid: 'partnerA',
    partnerName: 'Kumar',
    withdrawalId: 601,
    principalPaise: 300000,
    totalCashOutflowPaise: 800000,
    remainingPaise: 300000,
    status: 'OPEN',
    operationId: 'op-adv-601',
    createdByUid: 'partnerA',
    createdAt: serverTimestamp()
  });
  batch.set(doc(db('partnerA'), `workspaces/${ws}/cashOperations/op-adv-601`), {
    workspaceId: ws,
    operationId: 'op-adv-601',
    entityType: 'PARTNER_ADVANCE',
    entityId: 'adv_601',
    mutationType: 'UPSERT',
    actorUid: 'partnerA',
    actionTime: now,
    cashDelta: -8000.0,
    reservedDelta: 0.0,
    expectedVersion: 1,
    newVersion: 2,
    confirmedCashAfter: 2000.0,
    createdAt: serverTimestamp()
  });
  batch.update(doc(db('partnerA'), `workspaces/${ws}/financialState/current`), {
    version: 2,
    confirmedCash: 2000.0,
    lastOperationId: 'op-adv-601',
    lastEntityType: 'PARTNER_ADVANCE',
    lastEntityId: 'adv_601',
    lastActorUid: 'partnerA',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertSucceeds(batch.commit());

  // Verify updated server state
  const fsDoc = await getDoc(doc(db('owner'), `workspaces/${ws}/financialState/current`));
  assert.equal(fsDoc.data().confirmedCash, 2000.0);
  assert.equal(fsDoc.data().version, 2);

  // Operator denied read/write on partnerAdvances
  await assertFails(getDoc(doc(db('operator1'), `workspaces/${ws}/partnerAdvances/adv_601`)));
  // Cross-workspace outsider denied
  await assertFails(getDoc(doc(db('outsider'), `workspaces/${ws}/partnerAdvances/adv_601`)));
});

test('Concurrent second withdrawal exceeding updated cash & duplicate operationId are blocked by rules', async () => {
  await seedWorkspace(2000.0);

  // Overdraft attempt (-500 remaining cash) fails
  const overdraft = writeBatch(db('partnerB'));
  overdraft.set(doc(db('partnerB'), `workspaces/${ws}/partnerAdvances/adv_overdraft`), {
    id: 'adv_overdraft',
    workspaceId: ws,
    partnerUid: 'partnerB',
    partnerName: 'Sriram',
    principalPaise: 250000,
    totalCashOutflowPaise: 250000,
    remainingPaise: 250000,
    status: 'OPEN',
    operationId: 'op-overdraft',
    createdByUid: 'partnerB',
    createdAt: serverTimestamp()
  });
  overdraft.set(doc(db('partnerB'), `workspaces/${ws}/cashOperations/op-overdraft`), {
    workspaceId: ws,
    operationId: 'op-overdraft',
    entityType: 'PARTNER_ADVANCE',
    entityId: 'adv_overdraft',
    mutationType: 'UPSERT',
    actorUid: 'partnerB',
    actionTime: now,
    cashDelta: -2500.0,
    reservedDelta: 0.0,
    expectedVersion: 1,
    newVersion: 2,
    confirmedCashAfter: -500.0,
    createdAt: serverTimestamp()
  });
  overdraft.update(doc(db('partnerB'), `workspaces/${ws}/financialState/current`), {
    version: 2,
    confirmedCash: -500.0,
    lastOperationId: 'op-overdraft',
    lastEntityType: 'PARTNER_ADVANCE',
    lastEntityId: 'adv_overdraft',
    lastActorUid: 'partnerB',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertFails(overdraft.commit());

  // Valid ₹1,500 withdrawal consumes v1 -> v2
  const valid = writeBatch(db('partnerB'));
  valid.set(doc(db('partnerB'), `workspaces/${ws}/partnerAdvances/adv_ok`), {
    id: 'adv_ok',
    workspaceId: ws,
    partnerUid: 'partnerB',
    partnerName: 'Sriram',
    principalPaise: 150000,
    totalCashOutflowPaise: 150000,
    remainingPaise: 150000,
    status: 'OPEN',
    operationId: 'op-ok-1',
    createdByUid: 'partnerB',
    createdAt: serverTimestamp()
  });
  valid.set(doc(db('partnerB'), `workspaces/${ws}/cashOperations/op-ok-1`), {
    workspaceId: ws,
    operationId: 'op-ok-1',
    entityType: 'PARTNER_ADVANCE',
    entityId: 'adv_ok',
    mutationType: 'UPSERT',
    actorUid: 'partnerB',
    actionTime: now,
    cashDelta: -1500.0,
    reservedDelta: 0.0,
    expectedVersion: 1,
    newVersion: 2,
    confirmedCashAfter: 500.0,
    createdAt: serverTimestamp()
  });
  valid.update(doc(db('partnerB'), `workspaces/${ws}/financialState/current`), {
    version: 2,
    confirmedCash: 500.0,
    lastOperationId: 'op-ok-1',
    lastEntityType: 'PARTNER_ADVANCE',
    lastEntityId: 'adv_ok',
    lastActorUid: 'partnerB',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertSucceeds(valid.commit());

  // Replaying op-ok-1 against v2 fails
  const replay = writeBatch(db('partnerB'));
  replay.set(doc(db('partnerB'), `workspaces/${ws}/partnerAdvances/adv_replay`), {
    id: 'adv_replay',
    workspaceId: ws,
    partnerUid: 'partnerB',
    partnerName: 'Sriram',
    principalPaise: 10000,
    totalCashOutflowPaise: 10000,
    remainingPaise: 10000,
    status: 'OPEN',
    operationId: 'op-ok-1',
    createdByUid: 'partnerB',
    createdAt: serverTimestamp()
  });
  replay.set(doc(db('partnerB'), `workspaces/${ws}/cashOperations/op-ok-1`), {
    workspaceId: ws,
    operationId: 'op-ok-1',
    entityType: 'PARTNER_ADVANCE',
    entityId: 'adv_replay',
    mutationType: 'UPSERT',
    actorUid: 'partnerB',
    actionTime: now,
    cashDelta: -100.0,
    reservedDelta: 0.0,
    expectedVersion: 2,
    newVersion: 3,
    confirmedCashAfter: 400.0,
    createdAt: serverTimestamp()
  });
  replay.update(doc(db('partnerB'), `workspaces/${ws}/financialState/current`), {
    version: 3,
    confirmedCash: 400.0,
    lastOperationId: 'op-ok-1',
    lastEntityType: 'PARTNER_ADVANCE',
    lastEntityId: 'adv_replay',
    lastActorUid: 'partnerB',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertFails(replay.commit());
});

test('Cash return increments business cash atomically; Profit recovery is idempotent with zero cash change', async () => {
  await seedWorkspace(2000.0);

  // Seed an open advance of ₹3,000.00 (300000 paise)
  await env.withSecurityRulesDisabled(async ctx => {
    const d = ctx.firestore();
    await setDoc(doc(d, `workspaces/${ws}/partnerAdvances/adv_700`), {
      id: 'adv_700',
      workspaceId: ws,
      partnerUid: 'partnerA',
      partnerName: 'Kumar',
      principalPaise: 300000,
      totalCashOutflowPaise: 300000,
      remainingPaise: 300000,
      status: 'OPEN',
      operationId: 'seed-adv',
      createdByUid: 'partnerA',
      createdAt: serverTimestamp()
    });
  });

  // 1. Cash Return of ₹1,000.00 increases confirmedCash 2000 -> 3000 and drops remainingPaise 300000 -> 200000
  const repayBatch = writeBatch(db('partnerA'));
  repayBatch.set(doc(db('partnerA'), `workspaces/${ws}/advanceSettlements/set_cash_1`), {
    id: 'set_cash_1',
    workspaceId: ws,
    advanceId: 'adv_700',
    partnerUid: 'partnerA',
    settlementType: 'CASH_RETURN',
    amountPaise: 100000,
    recoveryKey: '',
    operationId: 'op-repay-1',
    actorUid: 'partnerA',
    settledAt: serverTimestamp()
  });
  repayBatch.update(doc(db('partnerA'), `workspaces/${ws}/partnerAdvances/adv_700`), {
    remainingPaise: 200000,
    status: 'OPEN',
    settlementId: 'set_cash_1'
  });
  repayBatch.set(doc(db('partnerA'), `workspaces/${ws}/cashOperations/op-repay-1`), {
    workspaceId: ws,
    operationId: 'op-repay-1',
    entityType: 'ADVANCE_SETTLEMENT',
    entityId: 'set_cash_1',
    mutationType: 'CONFIRM',
    actorUid: 'partnerA',
    actionTime: now,
    cashDelta: 1000.0,
    reservedDelta: 0.0,
    expectedVersion: 1,
    newVersion: 2,
    confirmedCashAfter: 3000.0,
    createdAt: serverTimestamp()
  });
  repayBatch.update(doc(db('partnerA'), `workspaces/${ws}/financialState/current`), {
    version: 2,
    confirmedCash: 3000.0,
    lastOperationId: 'op-repay-1',
    lastEntityType: 'ADVANCE_SETTLEMENT',
    lastEntityId: 'set_cash_1',
    lastActorUid: 'partnerA',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertSucceeds(repayBatch.commit());

  // 2. Non-cash Profit Recovery of remaining ₹2,000.00 sets status -> SETTLED cleanly
  const recKey = 'muni_2026_12_r1';
  const recId = `recovery_${recKey}`;
  const recBatch = writeBatch(db('owner'));
  recBatch.set(doc(db('owner'), `workspaces/${ws}/advanceSettlements/${recId}`), {
    id: recId,
    workspaceId: ws,
    advanceId: 'adv_700',
    partnerUid: 'partnerA',
    settlementType: 'PROFIT_RECOVERY',
    amountPaise: 200000,
    recoveryKey: recKey,
    operationId: 'op-rec-1',
    actorUid: 'owner',
    settledAt: serverTimestamp()
  });
  recBatch.update(doc(db('owner'), `workspaces/${ws}/partnerAdvances/adv_700`), {
    remainingPaise: 0,
    status: 'SETTLED',
    settlementId: recId
  });
  await assertSucceeds(recBatch.commit());

  // Duplicate recovery with same recoveryKey is blocked!
  const dupBatch = writeBatch(db('owner'));
  dupBatch.set(doc(db('owner'), `workspaces/${ws}/advanceSettlements/${recId}`), {
    id: recId,
    workspaceId: ws,
    advanceId: 'adv_700',
    partnerUid: 'partnerA',
    settlementType: 'PROFIT_RECOVERY',
    amountPaise: 100,
    recoveryKey: recKey,
    operationId: 'op-rec-dup',
    actorUid: 'owner',
    settledAt: serverTimestamp()
  });
  dupBatch.update(doc(db('owner'), `workspaces/${ws}/partnerAdvances/adv_700`), {
    remainingPaise: 0,
    status: 'SETTLED',
    settlementId: recId
  });
  await assertFails(dupBatch.commit());
});

test('Cash confirmation audit and monotonic receipt counters enforce integrity & backward compat', async () => {
  await seedWorkspace(500.0);

  // Zero-delta physical drawer confirmation allowed for Owner/Partner, denied for Operator
  await assertSucceeds(setDoc(doc(db('partnerA'), `workspaces/${ws}/cashConfirmations/conf_1`), {
    id: 'conf_1',
    workspaceId: ws,
    confirmedAmountPaise: 50000,
    actorUid: 'partnerA',
    actorName: 'Kumar',
    note: 'Cash matches ₹500 drawer count',
    confirmedAt: serverTimestamp()
  }));
  await assertFails(setDoc(doc(db('operator1'), `workspaces/${ws}/cashConfirmations/conf_op`), {
    id: 'conf_op',
    workspaceId: ws,
    confirmedAmountPaise: 50000,
    actorUid: 'operator1',
    actorName: 'Ravi',
    note: 'Unauthorized',
    confirmedAt: serverTimestamp()
  }));

  // Receipt sequence counter monotonic create (1) -> update (2); skip (4) denied!
  await assertSucceeds(setDoc(doc(db('operator1'), `workspaces/${ws}/receiptCounters/WORK_BILL`), {
    workspaceId: ws,
    docType: 'WORK_BILL',
    nextSeq: 1,
    updatedByUid: 'operator1',
    updatedAt: serverTimestamp()
  }));
  await assertSucceeds(writeBatch(db('partnerA')).update(doc(db('partnerA'), `workspaces/${ws}/receiptCounters/WORK_BILL`), {
    nextSeq: 2,
    updatedByUid: 'partnerA',
    updatedAt: serverTimestamp()
  }).commit());
  await assertFails(writeBatch(db('partnerA')).update(doc(db('partnerA'), `workspaces/${ws}/receiptCounters/WORK_BILL`), {
    nextSeq: 4,
    updatedByUid: 'partnerA',
    updatedAt: serverTimestamp()
  }).commit());
});

test('Section 6.1 & 6.2: Simultaneous Partner A & Partner B ₹500 race against ₹500 cash allows strictly one, final cash ₹0', async () => {
  await seedWorkspace(500.0);

  const attemptAdvance = (uid, advId, opId) => {
    const b = writeBatch(db(uid));
    b.set(doc(db(uid), `workspaces/${ws}/partnerAdvances/${advId}`), {
      id: advId,
      workspaceId: ws,
      partnerUid: uid,
      partnerName: uid === 'partnerA' ? 'Kumar' : 'Sriram',
      principalPaise: 50000,
      totalCashOutflowPaise: 50000,
      remainingPaise: 50000,
      status: 'OPEN',
      operationId: opId,
      createdByUid: uid,
      createdAt: serverTimestamp()
    });
    b.set(doc(db(uid), `workspaces/${ws}/cashOperations/${opId}`), {
      workspaceId: ws,
      operationId: opId,
      entityType: 'PARTNER_ADVANCE',
      entityId: advId,
      mutationType: 'UPSERT',
      actorUid: uid,
      actionTime: now,
      cashDelta: -500.0,
      reservedDelta: 0.0,
      expectedVersion: 1,
      newVersion: 2,
      confirmedCashAfter: 0.0,
      createdAt: serverTimestamp()
    });
    b.update(doc(db(uid), `workspaces/${ws}/financialState/current`), {
      version: 2,
      confirmedCash: 0.0,
      lastOperationId: opId,
      lastEntityType: 'PARTNER_ADVANCE',
      lastEntityId: advId,
      lastActorUid: uid,
      actionTime: now,
      updatedAt: serverTimestamp()
    });
    return b.commit();
  };

  // Fire both concurrently targeting version 1 -> 2
  const [resA, resB] = await Promise.allSettled([
    attemptAdvance('partnerA', 'adv_race_a', 'op-race-a'),
    attemptAdvance('partnerB', 'adv_race_b', 'op-race-b')
  ]);
  const succeeded = [resA, resB].filter(r => r.status === 'fulfilled');
  const failed = [resA, resB].filter(r => r.status === 'rejected');
  assert.equal(succeeded.length, 1, 'Exactly one concurrent ₹500 withdrawal must succeed');
  assert.equal(failed.length, 1, 'The losing concurrent ₹500 withdrawal must be rejected');

  const fsDoc = await getDoc(doc(db('owner'), `workspaces/${ws}/financialState/current`));
  assert.equal(fsDoc.data().confirmedCash, 0.0);
  assert.equal(fsDoc.data().version, 2);

  // Even if loser retries against v2 (cash=0), rules must reject negative cash
  const retryLoser = writeBatch(db('partnerB'));
  retryLoser.set(doc(db('partnerB'), `workspaces/${ws}/partnerAdvances/adv_race_retry`), {
    id: 'adv_race_retry',
    workspaceId: ws,
    partnerUid: 'partnerB',
    partnerName: 'Sriram',
    principalPaise: 50000,
    totalCashOutflowPaise: 50000,
    remainingPaise: 50000,
    status: 'OPEN',
    operationId: 'op-race-retry',
    createdByUid: 'partnerB',
    createdAt: serverTimestamp()
  });
  retryLoser.set(doc(db('partnerB'), `workspaces/${ws}/cashOperations/op-race-retry`), {
    workspaceId: ws,
    operationId: 'op-race-retry',
    entityType: 'PARTNER_ADVANCE',
    entityId: 'adv_race_retry',
    mutationType: 'UPSERT',
    actorUid: 'partnerB',
    actionTime: now,
    cashDelta: -500.0,
    reservedDelta: 0.0,
    expectedVersion: 2,
    newVersion: 3,
    confirmedCashAfter: -500.0,
    createdAt: serverTimestamp()
  });
  retryLoser.update(doc(db('partnerB'), `workspaces/${ws}/financialState/current`), {
    version: 3,
    confirmedCash: -500.0,
    lastOperationId: 'op-race-retry',
    lastEntityType: 'PARTNER_ADVANCE',
    lastEntityId: 'adv_race_retry',
    lastActorUid: 'partnerB',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertFails(retryLoser.commit());
});

test('Section 6.2 & 6.3: Three-partner simultaneous race & settlement replay/spoofing/overpayment attacks blocked', async () => {
  await seedWorkspace(3000.0);

  // Three partners race for v1 -> v2 simultaneously
  const makeRace = (uid, advId, opId) => {
    const b = writeBatch(db(uid));
    b.set(doc(db(uid), `workspaces/${ws}/partnerAdvances/${advId}`), {
      id: advId,
      workspaceId: ws,
      partnerUid: uid,
      partnerName: uid,
      principalPaise: 200000,
      totalCashOutflowPaise: 200000,
      remainingPaise: 200000,
      status: 'OPEN',
      operationId: opId,
      createdByUid: uid,
      createdAt: serverTimestamp()
    });
    b.set(doc(db(uid), `workspaces/${ws}/cashOperations/${opId}`), {
      workspaceId: ws,
      operationId: opId,
      entityType: 'PARTNER_ADVANCE',
      entityId: advId,
      mutationType: 'UPSERT',
      actorUid: uid,
      actionTime: now,
      cashDelta: -2000.0,
      reservedDelta: 0.0,
      expectedVersion: 1,
      newVersion: 2,
      confirmedCashAfter: 1000.0,
      createdAt: serverTimestamp()
    });
    b.update(doc(db(uid), `workspaces/${ws}/financialState/current`), {
      version: 2,
      confirmedCash: 1000.0,
      lastOperationId: opId,
      lastEntityType: 'PARTNER_ADVANCE',
      lastEntityId: advId,
      lastActorUid: uid,
      actionTime: now,
      updatedAt: serverTimestamp()
    });
    return b.commit();
  };

  const results = await Promise.allSettled([
    makeRace('owner', 'adv_3way_1', 'op-3way-1'),
    makeRace('partnerA', 'adv_3way_2', 'op-3way-2'),
    makeRace('partnerB', 'adv_3way_3', 'op-3way-3')
  ]);
  assert.equal(results.filter(r => r.status === 'fulfilled').length, 1);
  assert.equal(results.filter(r => r.status === 'rejected').length, 2);

  // Seed an open ₹2,000 advance for partnerA and settle ₹1,000 once
  await env.withSecurityRulesDisabled(async ctx => {
    const d = ctx.firestore();
    await setDoc(doc(d, `workspaces/${ws}/partnerAdvances/adv_sec`), {
      id: 'adv_sec',
      workspaceId: ws,
      partnerUid: 'partnerA',
      partnerName: 'Kumar',
      principalPaise: 200000,
      totalCashOutflowPaise: 200000,
      remainingPaise: 200000,
      status: 'OPEN',
      operationId: 'seed-sec',
      createdByUid: 'partnerA',
      createdAt: serverTimestamp()
    });
  });

  // 1) Valid cash return ₹1,000 (v2 -> v3)
  const validRepay = writeBatch(db('partnerA'));
  validRepay.set(doc(db('partnerA'), `workspaces/${ws}/advanceSettlements/set_sec_1`), {
    id: 'set_sec_1',
    workspaceId: ws,
    advanceId: 'adv_sec',
    partnerUid: 'partnerA',
    settlementType: 'CASH_RETURN',
    amountPaise: 100000,
    recoveryKey: '',
    operationId: 'op-sec-repay-1',
    actorUid: 'partnerA',
    settledAt: serverTimestamp()
  });
  validRepay.update(doc(db('partnerA'), `workspaces/${ws}/partnerAdvances/adv_sec`), {
    remainingPaise: 100000,
    status: 'OPEN',
    settlementId: 'set_sec_1'
  });
  validRepay.set(doc(db('partnerA'), `workspaces/${ws}/cashOperations/op-sec-repay-1`), {
    workspaceId: ws,
    operationId: 'op-sec-repay-1',
    entityType: 'ADVANCE_SETTLEMENT',
    entityId: 'set_sec_1',
    mutationType: 'CONFIRM',
    actorUid: 'partnerA',
    actionTime: now,
    cashDelta: 1000.0,
    reservedDelta: 0.0,
    expectedVersion: 2,
    newVersion: 3,
    confirmedCashAfter: 2000.0,
    createdAt: serverTimestamp()
  });
  validRepay.update(doc(db('partnerA'), `workspaces/${ws}/financialState/current`), {
    version: 3,
    confirmedCash: 2000.0,
    lastOperationId: 'op-sec-repay-1',
    lastEntityType: 'ADVANCE_SETTLEMENT',
    lastEntityId: 'set_sec_1',
    lastActorUid: 'partnerA',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertSucceeds(validRepay.commit());

  // 2) REPLAY ATTACK: Attempt to drain remainingPaise from 100000 -> 0 by re-referencing already-committed set_sec_1!
  await assertFails(writeBatch(db('partnerA')).update(doc(db('partnerA'), `workspaces/${ws}/partnerAdvances/adv_sec`), {
    remainingPaise: 0,
    status: 'SETTLED',
    settlementId: 'set_sec_1'
  }).commit());

  // 3) SPOOF ATTACK: Attempt to attribute settlement to partnerB instead of partnerA
  const spoofBatch = writeBatch(db('owner'));
  spoofBatch.set(doc(db('owner'), `workspaces/${ws}/advanceSettlements/recovery_spoof1`), {
    id: 'recovery_spoof1',
    workspaceId: ws,
    advanceId: 'adv_sec',
    partnerUid: 'partnerB',
    settlementType: 'PROFIT_RECOVERY',
    amountPaise: 50000,
    recoveryKey: 'spoof1',
    operationId: 'op-spoof-1',
    actorUid: 'owner',
    settledAt: serverTimestamp()
  });
  spoofBatch.update(doc(db('owner'), `workspaces/${ws}/partnerAdvances/adv_sec`), {
    remainingPaise: 50000,
    status: 'OPEN',
    settlementId: 'recovery_spoof1'
  });
  await assertFails(spoofBatch.commit());

  // 4) OVERPAYMENT ATTACK: Attempt to settle 150000 when remainingPaise is only 100000
  const overBatch = writeBatch(db('owner'));
  overBatch.set(doc(db('owner'), `workspaces/${ws}/advanceSettlements/recovery_over1`), {
    id: 'recovery_over1',
    workspaceId: ws,
    advanceId: 'adv_sec',
    partnerUid: 'partnerA',
    settlementType: 'PROFIT_RECOVERY',
    amountPaise: 150000,
    recoveryKey: 'over1',
    operationId: 'op-over-1',
    actorUid: 'owner',
    settledAt: serverTimestamp()
  });
  overBatch.update(doc(db('owner'), `workspaces/${ws}/partnerAdvances/adv_sec`), {
    remainingPaise: 0,
    status: 'SETTLED',
    settlementId: 'recovery_over1'
  });
  await assertFails(overBatch.commit());
});

test('Section 9 & 11: Mixed-version legacy deletion of advance-linked withdrawal, direct financialState tampering, inactive/unauth access blocked', async () => {
  await seedWorkspace(5000.0);

  // Seed an advance-linked withdrawal and an inactive/removed member
  await env.withSecurityRulesDisabled(async ctx => {
    const d = ctx.firestore();
    await setDoc(doc(d, `workspaces/${ws}/members/inactivePartner`), { uid: 'inactivePartner', workspaceId: ws, role: 'PARTNER', status: 'REMOVED', displayName: 'Removed' });
    await setDoc(doc(d, `workspaces/${ws}/withdrawals/777`), {
      ...envelope('partnerA', 'op-w-adv-777'),
      id: 777,
      partnerName: 'Kumar',
      targetPartnerUid: 'partnerA',
      amount: 3000.0,
      category: 'Share & Advance',
      advanceId: 'adv_777',
      createdByUid: 'partnerA',
      createdByRole: 'PARTNER',
      createdAt: now,
      authorizationTimeStatus: 'CLIENT_ORIGINAL_V2',
      updatedAt: now
    });
  });

  // 1) Legacy client cannot delete an advance-linked withdrawal even with a cashDeleteProof
  const legacyDel = writeBatch(db('owner'));
  legacyDel.delete(doc(db('owner'), `workspaces/${ws}/withdrawals/777`));
  legacyDel.set(doc(db('owner'), `workspaces/${ws}/cashDeleteProofs/WITHDRAWAL_777`), {
    workspaceId: ws,
    kind: 'WITHDRAWAL',
    recordId: '777',
    actorUid: 'owner',
    operationId: 'op-legacy-del-777',
    actionTime: now,
    requiresCashOp: true,
    createdAt: serverTimestamp()
  });
  legacyDel.set(doc(db('owner'), `workspaces/${ws}/cashOperations/op-legacy-del-777`), {
    workspaceId: ws,
    operationId: 'op-legacy-del-777',
    entityType: 'WITHDRAWAL',
    entityId: '777',
    mutationType: 'DELETE',
    actorUid: 'owner',
    actionTime: now,
    cashDelta: 3000.0,
    reservedDelta: 0.0,
    expectedVersion: 1,
    newVersion: 2,
    confirmedCashAfter: 8000.0,
    createdAt: serverTimestamp()
  });
  legacyDel.update(doc(db('owner'), `workspaces/${ws}/financialState/current`), {
    version: 2,
    confirmedCash: 8000.0,
    lastOperationId: 'op-legacy-del-777',
    lastEntityType: 'WITHDRAWAL',
    lastEntityId: '777',
    lastActorUid: 'owner',
    actionTime: now,
    updatedAt: serverTimestamp()
  });
  await assertFails(legacyDel.commit());

  // 2) Direct tampering with financialState without cashOp fails
  await assertFails(writeBatch(db('owner')).update(doc(db('owner'), `workspaces/${ws}/financialState/current`), {
    confirmedCash: 999999.0,
    version: 2
  }).commit());

  // 3) Inactive/removed partner and unauthenticated client denied everywhere
  const unauthDb = env.unauthenticatedContext().firestore();
  await assertFails(getDoc(doc(unauthDb, `workspaces/${ws}/financialState/current`)));
  await assertFails(getDoc(doc(db('inactivePartner'), `workspaces/${ws}/financialState/current`)));
  await assertFails(setDoc(doc(db('inactivePartner'), `workspaces/${ws}/cashConfirmations/conf_removed`), {
    id: 'conf_removed',
    workspaceId: ws,
    confirmedAmountPaise: 500000,
    actorUid: 'inactivePartner',
    actorName: 'Removed',
    note: 'Denied',
    confirmedAt: serverTimestamp()
  }));

  // 4) Non-owner cannot alter profitShareAllocations
  await assertFails(setDoc(doc(db('partnerA'), `workspaces/${ws}/profitShareAllocations/partnerA`), {
    uid: 'partnerA',
    percentage: 90
  }));

  // 5) Concurrent receipt counter allocation race allows strictly one winner for nextSeq=2
  await assertSucceeds(setDoc(doc(db('owner'), `workspaces/${ws}/receiptCounters/PAYMENT_RECEIPT`), {
    workspaceId: ws,
    docType: 'PAYMENT_RECEIPT',
    nextSeq: 1,
    updatedByUid: 'owner',
    updatedAt: serverTimestamp()
  }));
  const [rcA, rcB] = await Promise.allSettled([
    writeBatch(db('partnerA')).update(doc(db('partnerA'), `workspaces/${ws}/receiptCounters/PAYMENT_RECEIPT`), {
      nextSeq: 2, updatedByUid: 'partnerA', updatedAt: serverTimestamp()
    }).commit(),
    writeBatch(db('partnerB')).update(doc(db('partnerB'), `workspaces/${ws}/receiptCounters/PAYMENT_RECEIPT`), {
      nextSeq: 2, updatedByUid: 'partnerB', updatedAt: serverTimestamp()
    }).commit()
  ]);
  // Note: Firestore rules check nextSeq == resource.data.nextSeq + 1, so only one can transition 1 -> 2!
  const rcWinners = [rcA, rcB].filter(r => r.status === 'fulfilled');
  assert.equal(rcWinners.length, 1, 'Only one device may allocate receipt sequence #2 concurrently');
});

