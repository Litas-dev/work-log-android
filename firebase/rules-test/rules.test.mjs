// Firestore security rules tests for Work Log team sharing (Phase 1).
//
// Run with the Firestore emulator from the firebase/ folder:
//   npm --prefix rules-test install
//   npx firebase-tools emulators:exec --only firestore --project demo-worklog "node --test rules-test/rules.test.mjs"
//
// The tests mirror the app protocol in FirebaseTeamApi.kt.

import { after, before, beforeEach, describe, it } from 'node:test'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from '@firebase/rules-unit-testing'
import {
  collection,
  deleteField,
  doc,
  getDoc,
  getDocs,
  increment,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
  writeBatch,
} from 'firebase/firestore'

const here = dirname(fileURLToPath(import.meta.url))
const rules = readFileSync(join(here, '..', 'firestore.rules'), 'utf8')

const OWNER = 'owner-anna'
const WORKER = 'worker-ben'
const OUTSIDER = 'outsider-chris'
const TEAM = 'team-1'
const CODE = 'ABCD2345'

let testEnv

function db(uid) {
  return testEnv.authenticatedContext(uid).firestore()
}

function anonymousDb() {
  return testEnv.unauthenticatedContext().firestore()
}

const deadline = Date.now() + 120_000

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: 'demo-worklog-rules',
    firestore: {
      rules,
      host: process.env.FIRESTORE_EMULATOR_HOST?.split(':')[0] ?? '127.0.0.1',
      port: Number(process.env.FIRESTORE_EMULATOR_HOST?.split(':')[1] ?? 8080),
    },
  })
})

after(async () => {
  if (testEnv) await testEnv.cleanup()
})

beforeEach(async () => {
  await testEnv.clearFirestore()
})

// --- document shapes (same as FirebaseTeamApi.kt) -------------------------

const teamFields = (ownerUid, name = 'Team') => ({
  name,
  ownerUid,
  seq: 0,
  memberCount: 1,
  createdAt: 1,
})

const ownerMember = (uid, name = 'Owner') => ({
  name,
  role: 'owner',
  joinedAt: 1,
  uid,
  jobsRev: 0,
})

// Active member from before join approval existed: no status field.
const workerMember = (uid, code, name = 'Worker') => ({
  name,
  role: 'member',
  joinedAt: 1,
  uid,
  inviteCode: code,
  jobsRev: 0,
})

// A join request: the member document stays pending until the owner accepts it.
const pendingWorker = (uid, code, name = 'Worker') => ({
  ...workerMember(uid, code, name),
  status: 'pending',
})

const jobFields = (id, createdBy, serverSeq = 1, title = 'Office clean', extra = {}) => ({
  id,
  title,
  description: '',
  address: '1 Main Street',
  workDate: 20000,
  currency: 'GBP',
  createdBy,
  createdByName: 'Anna',
  updatedAt: 1000 + serverSeq,
  deleted: false,
  serverSeq,
  assignedUids: [],
  startMinute: -1,
  endMinute: -1,
  contactName: '',
  contactPhone: '',
  amountToCollectMinor: 0,
  status: 'planned',
  ...extra,
})

const entryFields = (id, jobId, memberId, memberName, serverSeq = 1, minutes = 60) => ({
  id,
  jobId,
  memberId,
  memberName,
  workDate: 20000,
  minutes,
  expenseMinor: 0,
  note: '',
  updatedAt: 1000 + serverSeq,
  deleted: false,
  serverSeq,
})

// --- seed helpers (rules disabled: state that the app creates in earlier steps) ---

async function seedTeam({ inviteCode = CODE, owner = OWNER } = {}) {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const admin = context.firestore()
    await setDoc(doc(admin, 'teams', TEAM), teamFields(owner))
    await setDoc(doc(admin, 'teams', TEAM, 'members', owner), ownerMember(owner))
    if (inviteCode) {
      await setDoc(doc(admin, 'inviteCodes', inviteCode), { teamId: TEAM, ownerUid: owner })
      await setDoc(doc(admin, 'teams', TEAM, 'private', 'invite'), { code: inviteCode })
    }
  })
}

async function seedMember(uid, name, inviteCode = CODE) {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const admin = context.firestore()
    await setDoc(doc(admin, 'teams', TEAM, 'members', uid), workerMember(uid, inviteCode, name))
    await updateDoc(doc(admin, 'teams', TEAM), { memberCount: increment(1) })
  })
}

async function seedJob(id, createdBy = OWNER, title = 'Office clean', extra = {}) {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const admin = context.firestore()
    await setDoc(doc(admin, 'teams', TEAM, 'jobs', id), jobFields(id, createdBy, 1, title, extra))
    await updateDoc(doc(admin, 'teams', TEAM), { seq: increment(1) })
  })
}

// --- creating a team (two steps, like the app) -----------------------------

describe('team creation and invite code privacy', () => {
  it('owner creates a team, joins are by code, and only the owner reads the code', async () => {
    const owner = db(OWNER)
    // Step 1: team document without the invite code.
    await assertSucceeds(setDoc(doc(owner, 'teams', TEAM), teamFields(OWNER, 'Clean Team')))
    // Step 2: owner member + invite code documents in one batch.
    const batch = writeBatch(owner)
    batch.set(doc(owner, 'teams', TEAM, 'members', OWNER), ownerMember(OWNER))
    batch.set(doc(owner, 'inviteCodes', CODE), { teamId: TEAM, ownerUid: OWNER })
    batch.set(doc(owner, 'teams', TEAM, 'private', 'invite'), { code: CODE })
    await assertSucceeds(batch.commit())

    // Creating a team with an inviteCode field is rejected (the code is owner-only).
    await assertFails(
      setDoc(doc(owner, 'teams', 'team-bad'), { ...teamFields(OWNER), inviteCode: CODE }),
    )

    // Owner reads the code; the team document does not contain it.
    await assertSucceeds(getDoc(doc(owner, 'teams', TEAM, 'private', 'invite')))
    const teamSnap = await assertSucceeds(getDoc(doc(owner, 'teams', TEAM)))
    if ('inviteCode' in teamSnap.data()) throw new Error('team document must not hold the invite code')

    // A worker asks to join: pending member document + pendingCount + 1 in one batch.
    const worker = db(WORKER)
    const request = writeBatch(worker)
    request.set(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, CODE, 'Ben'))
    request.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertSucceeds(request.commit())

    // A pending requester reads only the team document and own member document.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM)))
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'members', WORKER)))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'members')))

    // The owner accepts: member status active, invite code cleared + both counts.
    const accept = writeBatch(owner)
    accept.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() })
    accept.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertSucceeds(accept.commit())

    // Member can read the team and members, but not the invite code: no member document keeps it.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM)))
    const memberList = await assertSucceeds(getDocs(collection(worker, 'teams', TEAM, 'members')))
    for (const member of memberList.docs) {
      if ('inviteCode' in member.data()) throw new Error('member documents must not keep the invite code')
    }
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'private', 'invite')))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'private', 'invite'), { code: 'ZZZZ2345' }))
    // Invite codes can be resolved by key, never listed.
    await assertSucceeds(getDoc(doc(worker, 'inviteCodes', CODE)))
    await assertFails(getDocs(collection(worker, 'inviteCodes')))

    // Outsiders cannot read the team, its members, its jobs or write anything.
    const outsider = db(OUTSIDER)
    await assertFails(getDoc(doc(outsider, 'teams', TEAM)))
    await assertFails(getDocs(collection(outsider, 'teams')))
    await assertFails(getDoc(doc(outsider, 'teams', TEAM, 'members', WORKER)))
    await assertFails(getDocs(collection(outsider, 'teams', TEAM, 'members')))
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM), { memberCount: increment(1) }))
    // Without the invite code an outsider cannot add a member document or join.
    await assertFails(
      setDoc(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), workerMember(OUTSIDER, 'WRONG234', 'Chris')),
    )
    const noCodeJoin = writeBatch(outsider)
    noCodeJoin.set(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), pendingWorker(OUTSIDER, 'WRONG234', 'Chris'))
    noCodeJoin.update(doc(outsider, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(noCodeJoin.commit())
    // Signed-out users cannot do anything.
    await assertFails(getDoc(doc(anonymousDb(), 'inviteCodes', CODE)))
  })

  it('asking to join needs a valid code and only creates a pending request', async () => {
    await seedTeam()
    const worker = db(WORKER)

    // Wrong code: the member document create is rejected.
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, 'WRONG234', 'Ben')),
    )
    // A pending member document without the pendingCount change is rejected.
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, CODE, 'Ben')),
    )
    // The pendingCount + 1 alone is rejected.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { pendingCount: increment(1) }))
    // A request cannot be created for another user.
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'members', OUTSIDER), pendingWorker(OUTSIDER, CODE, 'Ben')),
    )
    // A joiner cannot choose the owner role.
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'members', WORKER), ownerMember(WORKER, 'Ben')))

    // A joiner can never skip approval: no status (the old join shape) and status active are both refused.
    const oldJoin = writeBatch(worker)
    oldJoin.set(doc(worker, 'teams', TEAM, 'members', WORKER), workerMember(WORKER, CODE, 'Ben'))
    oldJoin.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(oldJoin.commit())
    const activeJoin = writeBatch(worker)
    activeJoin.set(doc(worker, 'teams', TEAM, 'members', WORKER), { ...pendingWorker(WORKER, CODE, 'Ben'), status: 'active' })
    activeJoin.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(activeJoin.commit())
    // A joiner cannot raise memberCount instead of pendingCount.
    const asMember = writeBatch(worker)
    asMember.set(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, CODE, 'Ben'))
    asMember.update(doc(worker, 'teams', TEAM), { memberCount: increment(1) })
    await assertFails(asMember.commit())

    // Correct code as a pending request in one batch: allowed.
    const join = writeBatch(worker)
    join.set(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, CODE, 'Ben'))
    join.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertSucceeds(join.commit())

    // The joiner clears the invite code from the pending document at once. The status stays
    // pending, and the code cannot be added again.
    await assertSucceeds(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { inviteCode: deleteField() }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { inviteCode: CODE }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { status: 'active' }))
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const pending = await getDoc(doc(admin, 'teams', TEAM, 'members', WORKER))
      if ('inviteCode' in pending.data()) throw new Error('the pending member document must not keep the invite code')
    })
  })

  it('rejects a join request when the team already has 50 members or requests', async () => {
    await seedTeam()
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await updateDoc(doc(admin, 'teams', TEAM), { memberCount: 50 })
    })
    const worker = db(WORKER)
    const join = writeBatch(worker)
    join.set(doc(worker, 'teams', TEAM, 'members', WORKER), pendingWorker(WORKER, CODE, 'Ben'))
    join.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(join.commit())

    // 49 active members and one open request already make 50.
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await updateDoc(doc(admin, 'teams', TEAM), { memberCount: 49, pendingCount: 1 })
    })
    const outsider = db(OUTSIDER)
    const second = writeBatch(outsider)
    second.set(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), pendingWorker(OUTSIDER, CODE, 'Chris'))
    second.update(doc(outsider, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(second.commit())
  })
})

// --- memberCount and leaving ------------------------------------------------

describe('memberCount changes', () => {
  it('only a member who is leaving or the owner removing a member lowers the count', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // Outsider, member alone and an outsider who never was a member are all rejected.
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM), { memberCount: increment(-1) }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: increment(-1) }))
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM), { memberCount: 1 }))
    // An outsider cannot pretend to leave by touching another document either.
    const fakeLeave = writeBatch(outsider)
    fakeLeave.update(doc(outsider, 'teams', TEAM), { memberCount: increment(-1) })
    fakeLeave.set(doc(outsider, 'teams', TEAM, 'entries', 'e-fake'), entryFields('e-fake', 'job-1', OUTSIDER, 'Chris'))
    await assertFails(fakeLeave.commit())
    // Changing other fields while lowering the count is rejected.
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM), { memberCount: increment(-1), seq: 5 }))
    // A member cannot change the count by a larger amount.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: 0 }))

    // The own member document cannot be deleted without lowering the count in the same batch.
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'members', WORKER))
    // The member leaves: own member document deleted + count - 1 in the same batch.
    const leave = writeBatch(worker)
    leave.delete(doc(worker, 'teams', TEAM, 'members', WORKER))
    leave.update(doc(worker, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(leave.commit())

    // The old member cannot touch the team any more.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: increment(-1) }))
    await assertFails(getDoc(doc(worker, 'teams', TEAM)))

    // The owner cannot delete their own member document (cannot leave the team).
    await assertFails(deleteDocSimple(owner, 'teams', TEAM, 'members', OWNER))

    // The owner removes a member: delete the member document + count - 1.
    await seedMember(WORKER, 'Ben')
    await assertFails(deleteDocSimple(owner, 'teams', TEAM, 'members', WORKER))
    const remove = writeBatch(owner)
    remove.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    remove.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(remove.commit())

    // A member cannot delete another member.
    await seedMember(WORKER, 'Ben')
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'members', OWNER))
  })

  it('an existing member cannot raise the count', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const worker = db(WORKER)
    // The member already has a member document with a valid inviteCode field.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: increment(1) }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: 3 }))
  })

  it('keeps the count at one or more', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const owner = db(OWNER)
    // A jump to 0 is rejected even for the owner.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM), { memberCount: 0 }))
    // Owner lowering the count by 1 is allowed on their own team (rules cannot see which
    // member was deleted in the same commit; this is the documented limit).
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM), { memberCount: increment(-1) }))
    // At one member the count cannot go lower.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM), { memberCount: increment(-1) }))
  })

  it('only the owner changes a member document, and only jobsRev', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const owner = db(OWNER)
    const worker = db(WORKER)
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { jobsRev: increment(1) }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { jobsRev: increment(1) }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { role: 'owner' }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { name: 'Other' }))
    await assertFails(
      updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { jobsRev: increment(1), name: 'Other' }),
    )
    // An active member cannot be sent back to pending or activated again.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'pending' }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active' }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { status: 'pending' }))
  })
})

// --- join approval ----------------------------------------------------------

describe('join requests need owner approval', () => {
  async function requestToJoin(uid, name) {
    const worker = db(uid)
    const batch = writeBatch(worker)
    batch.set(doc(worker, 'teams', TEAM, 'members', uid), pendingWorker(uid, CODE, name))
    batch.update(doc(worker, 'teams', TEAM), { pendingCount: increment(1) })
    await assertSucceeds(batch.commit())
  }

  it('a pending requester sees no team data until the owner accepts', async () => {
    await seedTeam()
    await seedJob('job-1', OWNER, 'Office clean', { assignedUids: [WORKER] })
    await requestToJoin(WORKER, 'Ben')
    const worker = db(WORKER)
    const owner = db(OWNER)

    const team = await assertSucceeds(getDoc(doc(worker, 'teams', TEAM)))
    if (team.data().memberCount !== 1 || team.data().pendingCount !== 1) {
      throw new Error('a join request must not raise memberCount')
    }
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'members', WORKER)))
    // No team data for a pending requester, also for a job that already names them.
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'members')))
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1')))
    await assertFails(
      getDocs(query(collection(worker, 'teams', TEAM, 'jobs'), where('assignedUids', 'array-contains', WORKER))),
    )
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'entries')))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'payments')))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { seq: 1 }))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), entryFields('e-1', 'job-1', WORKER, 'Ben')))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1'), paymentFields('p-1', 'job-1', WORKER)))
    // A pending requester cannot accept themselves or move the counts.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { status: 'active' }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { pendingCount: increment(1) }))
    // The owner sees the request in the member list.
    const members = await assertSucceeds(getDocs(collection(owner, 'teams', TEAM, 'members')))
    const request = members.docs.find((d) => d.id === WORKER)?.data()
    if (!request || request.status !== 'pending') throw new Error('the owner must see the pending request')

    // The owner accepts: member status, cleared invite code + both counts in one commit.
    const accept = writeBatch(owner)
    accept.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() })
    accept.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertSucceeds(accept.commit())

    const after = await assertSucceeds(getDoc(doc(owner, 'teams', TEAM)))
    if (after.data().memberCount !== 2 || after.data().pendingCount !== 0) {
      throw new Error('accepting must move memberCount and pendingCount')
    }
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM)))
    await assertSucceeds(getDocs(collection(worker, 'teams', TEAM, 'members')))
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1')))
    await assertSucceeds(setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), entryFields('e-1', 'job-1', WORKER, 'Ben')))
  })

  it('accepting needs both the member change and the count change', async () => {
    await seedTeam()
    await requestToJoin(WORKER, 'Ben')
    const owner = db(OWNER)
    // Activating the member and clearing the code alone is rejected.
    await assertFails(
      updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() }),
    )
    // The counts alone do not activate the member.
    const countsOnly = writeBatch(owner)
    countsOnly.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertSucceeds(countsOnly.commit())
    await assertFails(
      updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() }),
    )

    // A second request on a fresh team: the counts must move with the member.
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await updateDoc(doc(admin, 'teams', TEAM), { memberCount: 1, pendingCount: 1 })
    })
    const wrong = writeBatch(owner)
    wrong.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() })
    wrong.update(doc(owner, 'teams', TEAM), { memberCount: increment(1) })
    await assertFails(wrong.commit())
    const other = writeBatch(owner)
    other.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() })
    other.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertSucceeds(other.commit())

    // An active member cannot be changed back to pending or edited with the status.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'pending' }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', name: 'Other' }))
  })

  it('accepting a request must clear the invite code from the member document', async () => {
    await seedTeam()
    await requestToJoin(WORKER, 'Ben')
    const owner = db(OWNER)

    // Accepting while the code stays in the member document is refused.
    const keepCode = writeBatch(owner)
    keepCode.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active' })
    keepCode.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertFails(keepCode.commit())

    // Accepting and clearing the code in the same commit works.
    const accept = writeBatch(owner)
    accept.update(doc(owner, 'teams', TEAM, 'members', WORKER), { status: 'active', inviteCode: deleteField() })
    accept.update(doc(owner, 'teams', TEAM), { memberCount: increment(1), pendingCount: increment(-1) })
    await assertSucceeds(accept.commit())
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const member = await getDoc(doc(admin, 'teams', TEAM, 'members', WORKER))
      if ('inviteCode' in member.data()) throw new Error('an accepted member document must not keep the invite code')
    })
  })

  it('members clear the invite code from older member documents; nobody else can', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedMember('worker-dan', 'Dan')
    await seedMember('worker-eve', 'Eve')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // A member clears the code from the own member document.
    await assertSucceeds(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { inviteCode: deleteField() }))
    // The code cannot be put back, and only the code field can change.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { inviteCode: CODE }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', WORKER), { inviteCode: CODE, name: 'Other' }))
    // Another member and an outsider cannot clear someone else's member document.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', 'worker-dan'), { inviteCode: deleteField() }))
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM, 'members', 'worker-dan'), { inviteCode: deleteField() }))
    // The owner clears an older member document.
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'members', 'worker-dan'), { inviteCode: deleteField() }))
    // The owner cannot change any other field or add the code back.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', 'worker-eve'), { inviteCode: deleteField(), role: 'owner' }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', 'worker-eve'), { inviteCode: deleteField(), name: 'Other' }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'members', 'worker-eve'), { inviteCode: CODE }))
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'members', 'worker-eve'), { inviteCode: deleteField() }))

    // A pending requester clears the code from the own pending document; the status stays pending.
    await requestToJoin(OUTSIDER, 'Chris')
    await assertSucceeds(updateDoc(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), { inviteCode: deleteField() }))
    const pending = await assertSucceeds(getDoc(doc(outsider, 'teams', TEAM, 'members', OUTSIDER)))
    if (pending.data().status !== 'pending') throw new Error('clearing the invite code must not activate a request')
    // Nobody else can clear the pending code, and it cannot be added again.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'members', OUTSIDER), { inviteCode: deleteField() }))
    await assertFails(updateDoc(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), { inviteCode: CODE }))
  })

  it('the owner declines a request and the requester can cancel one', async () => {
    await seedTeam()
    await requestToJoin(WORKER, 'Ben')
    await requestToJoin(OUTSIDER, 'Chris')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // Another signed-in user cannot decline or cancel the request.
    const other = db('other-dan')
    const steal = writeBatch(other)
    steal.delete(doc(other, 'teams', TEAM, 'members', WORKER))
    steal.update(doc(other, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertFails(steal.commit())
    // A delete without the count change, and a count change without the delete, are rejected.
    await assertFails(deleteDocSimple(owner, 'teams', TEAM, 'members', WORKER))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { pendingCount: increment(-1) }))

    // The owner declines: delete the pending member + pendingCount - 1.
    const decline = writeBatch(owner)
    decline.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    decline.update(doc(owner, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertSucceeds(decline.commit())
    await assertFails(getDoc(doc(worker, 'teams', TEAM)))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'members')))

    // A declined person can ask again with the same valid code; the owner can remove that request too.
    await requestToJoin(WORKER, 'Ben')
    const removeRequest = writeBatch(owner)
    removeRequest.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    removeRequest.update(doc(owner, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertSucceeds(removeRequest.commit())

    // The requester cancels: own member document deleted + pendingCount - 1.
    const cancel = writeBatch(outsider)
    cancel.delete(doc(outsider, 'teams', TEAM, 'members', OUTSIDER))
    cancel.update(doc(outsider, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertSucceeds(cancel.commit())
    await assertFails(getDoc(doc(outsider, 'teams', TEAM)))
    const team = await assertSucceeds(getDoc(doc(owner, 'teams', TEAM)))
    if (team.data().pendingCount !== 0 || team.data().memberCount !== 1) {
      throw new Error('counts after decline and cancel')
    }
  })

  it('pending and active removals use the right counter', async () => {
    await seedTeam()
    await seedMember('worker-dan', 'Dan')
    await requestToJoin(WORKER, 'Ben')
    const owner = db(OWNER)

    // Deleting the pending request with memberCount - 1 is rejected.
    const wrongPending = writeBatch(owner)
    wrongPending.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    wrongPending.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertFails(wrongPending.commit())
    // Deleting the active member with pendingCount - 1 is rejected.
    const wrongActive = writeBatch(owner)
    wrongActive.delete(doc(owner, 'teams', TEAM, 'members', 'worker-dan'))
    wrongActive.update(doc(owner, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertFails(wrongActive.commit())

    // Correct: decline the pending request, then remove the active member.
    const decline = writeBatch(owner)
    decline.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    decline.update(doc(owner, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertSucceeds(decline.commit())
    const remove = writeBatch(owner)
    remove.delete(doc(owner, 'teams', TEAM, 'members', 'worker-dan'))
    remove.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(remove.commit())
    const team = await assertSucceeds(getDoc(doc(owner, 'teams', TEAM)))
    if (team.data().memberCount !== 1 || team.data().pendingCount !== 0) {
      throw new Error('counts after removing one pending and one active member')
    }
  })

  it('a pending requester can store the account pointer for email sign-in', async () => {
    await seedTeam()
    await requestToJoin(WORKER, 'Ben')
    const worker = db(WORKER)
    await assertSucceeds(setDoc(doc(worker, 'users', WORKER), { teamId: TEAM }))
    await assertSucceeds(getDoc(doc(worker, 'users', WORKER)))
    await assertFails(getDoc(doc(db(OUTSIDER), 'users', WORKER)))
  })
})

async function deleteDocSimple(database, ...path) {
  const { deleteDoc } = await import('firebase/firestore')
  return deleteDoc(doc(database, ...path))
}

// --- invite code rotation and removed members ------------------------------

describe('invite code rotation', () => {
  it('only the owner rotates the code; the old code stops working', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const NEW_CODE = 'WXYZ6789'

    // Members cannot create, delete or replace codes, or write the owner-only document.
    await assertFails(setDoc(doc(worker, 'inviteCodes', NEW_CODE), { teamId: TEAM, ownerUid: WORKER }))
    await assertFails(deleteDocSimple(worker, 'inviteCodes', CODE))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'private', 'invite'), { code: NEW_CODE }))
    // Outsiders cannot create a code for a team that is not theirs.
    await assertFails(setDoc(doc(db(OUTSIDER), 'inviteCodes', NEW_CODE), { teamId: TEAM, ownerUid: OUTSIDER }))
    // An owner cannot create a code for a team they do not own.
    await seedTeam()
    await assertFails(setDoc(doc(db(OWNER), 'inviteCodes', NEW_CODE), { teamId: 'other-team', ownerUid: OWNER }))

    // The private copy cannot point to a code that does not exist for this team.
    await assertFails(setDoc(doc(owner, 'teams', TEAM, 'private', 'invite'), { code: 'UNKNOWN9' }))

    // Owner rotates: new code, private copy, delete the old code.
    await assertSucceeds(setDoc(doc(owner, 'inviteCodes', NEW_CODE), { teamId: TEAM, ownerUid: OWNER }))
    await assertSucceeds(setDoc(doc(owner, 'teams', TEAM, 'private', 'invite'), { code: NEW_CODE }))
    await assertSucceeds(deleteDocSimple(owner, 'inviteCodes', CODE))

    // The old code no longer resolves, so a removed member cannot join with it.
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const old = await getDoc(doc(admin, 'inviteCodes', CODE))
      if (old.exists()) throw new Error('old code must be deleted')
    })
    const removed = db('removed-dan')
    const staleJoin = writeBatch(removed)
    staleJoin.set(doc(removed, 'teams', TEAM, 'members', 'removed-dan'), pendingWorker('removed-dan', CODE, 'Dan'))
    staleJoin.update(doc(removed, 'teams', TEAM), { pendingCount: increment(1) })
    await assertFails(staleJoin.commit())
  })

  it('a removed member cannot read the team, its data or the invite code', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedJob('job-1')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const remove = writeBatch(owner)
    remove.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    remove.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(remove.commit())

    await assertFails(getDoc(doc(worker, 'teams', TEAM)))
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'private', 'invite')))
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1')))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'jobs')))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'entries')))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { seq: 9 }))
  })
})

// --- jobs -------------------------------------------------------------------

describe('shared jobs', () => {
  it('only the owner creates and updates jobs; workers read only assigned jobs', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedMember('worker-dan', 'Dan')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // Owner creates and updates a job, including the Phase 2 fields.
    await assertSucceeds(setDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), jobFields('job-1', OWNER)))
    await assertSucceeds(
      updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), {
        title: 'Office deep clean',
        startMinute: 540,
        endMinute: 660,
        contactName: 'Jane',
        contactPhone: '+441234',
        amountToCollectMinor: 12500,
        assignedUids: [WORKER],
        updatedAt: 9999,
        serverSeq: 2,
      }),
    )
    // The update must increase updatedAt and serverSeq and keep the author.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { serverSeq: 2 }))
    await assertFails(
      updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { createdBy: OWNER, updatedAt: 20000, serverSeq: 3, title: 'x', createdByName: 'Other' }),
    )
    // New field limits are enforced for the owner too.
    const badUpdate = (data) => updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { ...data, updatedAt: 30000, serverSeq: 4 })
    await assertFails(badUpdate({ status: 'unknown' }))
    await assertFails(badUpdate({ startMinute: 700, endMinute: 600 }))
    await assertFails(badUpdate({ startMinute: -2 }))
    await assertFails(badUpdate({ amountToCollectMinor: -1 }))
    await assertFails(badUpdate({ amountToCollectMinor: 100000000001 }))
    await assertFails(badUpdate({ contactName: 'x'.repeat(81) }))
    await assertFails(badUpdate({ contactPhone: 'x'.repeat(41) }))
    await assertFails(badUpdate({ assignedUids: 'not-a-list' }))
    // The owner can set every status, including cancelled.
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { status: 'cancelled', updatedAt: 40000, serverSeq: 5 }))
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { status: 'planned', updatedAt: 41000, serverSeq: 6 }))

    // The assigned worker reads the job directly and through the array-contains list query.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1')))
    await assertSucceeds(getDocs(query(collection(worker, 'teams', TEAM, 'jobs'), where('assignedUids', 'array-contains', WORKER))))
    // A member who is not assigned cannot read the job or the whole collection.
    const dan = db('worker-dan')
    await assertFails(getDoc(doc(dan, 'teams', TEAM, 'jobs', 'job-1')))
    // A list must use the array-contains filter: the plain collection list is refused.
    await assertFails(getDocs(collection(dan, 'teams', TEAM, 'jobs')))
    const danJobs = await assertSucceeds(
      getDocs(query(collection(dan, 'teams', TEAM, 'jobs'), where('assignedUids', 'array-contains', 'worker-dan'))),
    )
    if (danJobs.size !== 0) throw new Error('Dan must see only jobs assigned to Dan, and has none')
    // The owner lists every job.
    await assertSucceeds(getDocs(collection(owner, 'teams', TEAM, 'jobs')))

    // A member cannot create, edit or delete jobs (even when assigned).
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-2'), jobFields('job-2', WORKER)))
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { title: 'Changed', updatedAt: 30000, serverSeq: 7 }),
    )
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'jobs', 'job-1'))
    // The owner can hard-delete a job; the app does this only for the full team data delete
    // (normal removal is a tombstone update so other phones see the change).
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'jobs', 'job-1'))

    // A member cannot create a job with a different author id either.
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-3'), jobFields('job-3', OWNER)))
    // Outsiders cannot read or write jobs.
    await assertFails(getDoc(doc(outsider, 'teams', TEAM, 'jobs', 'job-1')))
    await assertFails(setDoc(doc(outsider, 'teams', TEAM, 'jobs', 'job-4'), jobFields('job-4', OUTSIDER)))
  })

  it('an assigned worker changes only the status and the counters', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedMember('worker-dan', 'Dan')
    await seedJob('job-1', OWNER, 'Assigned job', { assignedUids: [WORKER], startMinute: 540, endMinute: 660 })
    await seedJob('job-2', OWNER, 'Other job', { assignedUids: ['worker-dan'] })
    const worker = db(WORKER)
    const owner = db(OWNER)
    const unassigned = db('worker-dan')

    // Start: planned -> started.
    await assertSucceeds(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'started', updatedAt: 20000, serverSeq: 2 }))
    // The worker cannot change any other field, also not together with the status.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { title: 'Hacked', status: 'done', updatedAt: 20001, serverSeq: 3 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { assignedUids: [WORKER, 'worker-dan'], status: 'done', updatedAt: 20002, serverSeq: 4 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { amountToCollectMinor: 1, updatedAt: 20003, serverSeq: 5 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { startMinute: -1, updatedAt: 20004, serverSeq: 6 }))
    // Counters must grow.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'done', updatedAt: 20000, serverSeq: 7 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'done', updatedAt: 20005, serverSeq: 2 }))
    // Status only moves forward.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'planned', updatedAt: 20006, serverSeq: 8 }))
    // Finish: started -> done.
    await assertSucceeds(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'done', updatedAt: 20007, serverSeq: 9 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'started', updatedAt: 20008, serverSeq: 10 }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'jobs', 'job-1'), { status: 'cancelled', updatedAt: 20009, serverSeq: 11 }))

    // A member who is not assigned to the job cannot change its status.
    await assertFails(updateDoc(doc(unassigned, 'teams', TEAM, 'jobs', 'job-2'), { assignedUids: [WORKER], updatedAt: 20000, serverSeq: 12 }))
    await assertFails(updateDoc(doc(unassigned, 'teams', TEAM, 'jobs', 'job-1'), { status: 'planned', updatedAt: 20010, serverSeq: 13 }))

    // The owner can still edit the whole job after the worker finish, including a reset.
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'jobs', 'job-1'), { status: 'planned', updatedAt: 30000, serverSeq: 14 }))
  })

  it('a member cannot change the team sequence without being a member', async () => {
    await seedTeam()
    const owner = db(OWNER)
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM), { seq: 1 }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM), { seq: 1 }))
    await assertFails(updateDoc(doc(db(OUTSIDER), 'teams', TEAM), { seq: 2 }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM), { name: 'Renamed' }))
    // A jump to the end of the number range would stop the sync of the whole team.
    await seedMember(WORKER, 'Ben')
    const worker = db(WORKER)
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { seq: 9000000000000000 }))
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-far'), entryFields('e-far', 'job-1', WORKER, 'Ben', 9000000000000)),
    )
    await assertSucceeds(updateDoc(doc(worker, 'teams', TEAM), { seq: 2 }))
  })
})

// --- work entries -----------------------------------------------------------

describe('shared work entries', () => {
  it('a worker writes only their own entries; the owner can edit every entry', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedJob('job-1')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // Worker creates own entry.
    await assertSucceeds(
      setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), entryFields('e-1', 'job-1', WORKER, 'Ben')),
    )
    // Worker cannot create an entry for someone else or with another author id.
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-2'), entryFields('e-2', 'job-1', OWNER, 'Anna')),
    )
    // The owner also has a member document, but an entry must carry the author's own id.
    await assertFails(
      setDoc(doc(owner, 'teams', TEAM, 'entries', 'e-3'), entryFields('e-3', 'job-1', WORKER, 'Ben')),
    )

    // Worker updates own entry (serverSeq and updatedAt grow).
    await assertSucceeds(
      updateDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), { minutes: 90, updatedAt: 5000, serverSeq: 2 }),
    )
    // Author fields cannot change, and the counters must grow.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), { memberId: OWNER }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), { serverSeq: 2 }))

    // Owner edits the worker's entry; the author stays Ben.
    await assertSucceeds(
      updateDoc(doc(owner, 'teams', TEAM, 'entries', 'e-1'), { minutes: 120, updatedAt: 6000, serverSeq: 3 }),
    )
    // A member cannot edit another member's entry.
    await seedMember('worker-dan', 'Dan')
    const dan = db('worker-dan')
    await assertSucceeds(
      setDoc(doc(dan, 'teams', TEAM, 'entries', 'e-dan'), entryFields('e-dan', 'job-1', 'worker-dan', 'Dan')),
    )
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'entries', 'e-dan'), { minutes: 10, updatedAt: 7000, serverSeq: 4 }),
    )

    // Workers cannot delete entries; a tombstone is an update with deleted = true. The owner
    // can hard-delete; the app does this only for the full team data delete.
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'entries', 'e-1'))
    await assertSucceeds(
      setDoc(doc(worker, 'teams', TEAM, 'entries', 'e-tomb'), entryFields('e-tomb', 'job-1', WORKER, 'Ben')),
    )
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'entries', 'e-tomb'))
    await assertSucceeds(
      updateDoc(doc(worker, 'teams', TEAM, 'entries', 'e-1'), {
        minutes: 0,
        expenseMinor: 0,
        deleted: true,
        updatedAt: 8000,
        serverSeq: 4,
      }),
    )

    // Outsiders cannot read or write entries.
    await assertFails(getDoc(doc(outsider, 'teams', TEAM, 'entries', 'e-1')))
    await assertFails(getDocs(collection(outsider, 'teams', TEAM, 'entries')))
    await assertFails(
      setDoc(doc(outsider, 'teams', TEAM, 'entries', 'e-x'), entryFields('e-x', 'job-1', OUTSIDER, 'Chris')),
    )
  })
})

// --- teams created by app 1.3.0 --------------------------------------------

describe('migration of a 1.3.0 team document', () => {
  async function seedLegacyTeam() {
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await setDoc(doc(admin, 'teams', TEAM), { ...teamFields(OWNER), inviteCode: CODE })
      await setDoc(doc(admin, 'teams', TEAM, 'members', OWNER), ownerMember(OWNER))
      await setDoc(doc(admin, 'teams', TEAM, 'members', WORKER), {
        name: 'Ben',
        role: 'member',
        joinedAt: 1,
        uid: WORKER,
        inviteCode: CODE,
      })
      await setDoc(doc(admin, 'inviteCodes', CODE), { teamId: TEAM, ownerUid: OWNER })
      await updateDoc(doc(admin, 'teams', TEAM), { memberCount: 2 })
    })
  }

  it('the owner moves the code out of the team document; members cannot', async () => {
    await seedLegacyTeam()
    const owner = db(OWNER)
    const worker = db(WORKER)

    // Members can read the team document (they are members), owner-only data stays closed.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM)))
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'private', 'invite')))

    // Owner migration: create private/invite and rewrite the team without the legacy field
    // in one commit (same write as FirebaseTeamApi.ownerInviteCode: the kept fields keep
    // their values, so only inviteCode is affected).
    const migrate = writeBatch(owner)
    migrate.set(doc(owner, 'teams', TEAM, 'private', 'invite'), { code: CODE })
    migrate.set(doc(owner, 'teams', TEAM), {
      name: 'Team',
      ownerUid: OWNER,
      seq: 0,
      memberCount: 2,
      createdAt: 1,
    })
    await assertSucceeds(migrate.commit())

    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const team = await getDoc(doc(admin, 'teams', TEAM))
      if ('inviteCode' in team.data()) throw new Error('legacy field must be removed')
      const secret = await getDoc(doc(admin, 'teams', TEAM, 'private', 'invite'))
      if (secret.data().code !== CODE) throw new Error('code must be moved, not changed')
    })
    await assertFails(getDoc(doc(worker, 'teams', TEAM, 'private', 'invite')))

    // Members still cannot remove fields or add the legacy shape.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { inviteCode: deleteField() }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM), { inviteCode: CODE }))
    // Other private documents stay closed even to the owner.
    await assertFails(getDoc(doc(owner, 'teams', TEAM, 'private', 'other')))
    await assertFails(setDoc(doc(owner, 'teams', TEAM, 'private', 'other'), { code: CODE }))
    // The legacy member document (no jobsRev) can still be updated by the owner.
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'members', WORKER), { jobsRev: increment(1) }))
  })
})

// --- account pointer for email sign-in -------------------------------------

describe('account pointer (users/{uid})', () => {
  it('a member writes and reads only their own pointer', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    await assertSucceeds(setDoc(doc(owner, 'users', OWNER), { teamId: TEAM }))
    await assertSucceeds(setDoc(doc(worker, 'users', WORKER), { teamId: TEAM }))
    await assertSucceeds(getDoc(doc(worker, 'users', WORKER)))
    // Nobody reads another account's pointer or lists them.
    await assertFails(getDoc(doc(worker, 'users', OWNER)))
    await assertFails(getDocs(collection(worker, 'users')))
    await assertFails(getDoc(doc(outsider, 'users', WORKER)))
    await assertFails(setDoc(doc(worker, 'users', OUTSIDER), { teamId: TEAM }))
    // A pointer needs a team where the user is a member, and only the teamId field.
    await assertFails(setDoc(doc(outsider, 'users', OUTSIDER), { teamId: TEAM }))
    await assertFails(setDoc(doc(worker, 'users', WORKER), { teamId: TEAM, role: 'owner' }))
    await assertFails(updateDoc(doc(worker, 'users', WORKER), { teamId: 'missing-team' }))
    // Moving the pointer to another team is allowed only where the user is a member.
    await assertSucceeds(updateDoc(doc(worker, 'users', WORKER), { teamId: TEAM }))
    // A person can delete their own pointer (the owner does this when deleting the team).
    await assertFails(deleteDocSimple(worker, 'users', OWNER))
    await assertSucceeds(deleteDocSimple(worker, 'users', WORKER))
  })
})

// --- collected payments (Phase 3) ------------------------------------------

const paymentFields = (id, jobId, workerUid, amountMinor = 10000, extra = {}) => ({
  id,
  jobId,
  workerUid,
  workerName: 'Ben',
  amountMinor,
  currency: 'GBP',
  method: 'cash',
  paidAt: 5000,
  note: '',
  kind: 'payment',
  correctsId: '',
  cashHandedOverAt: 0,
  ownerConfirmed: false,
  ...extra,
})

describe('collected payments', () => {
  it('a worker records own cash payments and corrections; records are write-once', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedMember('worker-dan', 'Dan')
    await seedJob('job-1', OWNER, 'Cash job', { assignedUids: [WORKER], amountToCollectMinor: 12000 })
    await seedJob('job-2', OWNER, 'Other job', { assignedUids: ['worker-dan'] })
    const worker = db(WORKER)
    const owner = db(OWNER)
    const dan = db('worker-dan')

    // Assigned worker records a cash payment.
    await assertSucceeds(
      setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1'), paymentFields('p-1', 'job-1', WORKER, 10000)),
    )
    // Same document id cannot be written again (write-once, retry-safe).
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1'), paymentFields('p-1', 'job-1', WORKER, 99999)),
    )
    // Another worker cannot create a payment in Ben's name.
    await assertFails(
      setDoc(doc(dan, 'teams', TEAM, 'payments', 'p-x'), paymentFields('p-x', 'job-1', WORKER, 1000)),
    )
    // A record of a worker who no longer has the job is accepted (money collected before the
    // owner changed the assignment), but the job must exist.
    await assertSucceeds(
      setDoc(doc(dan, 'teams', TEAM, 'payments', 'p-y'), paymentFields('p-y', 'job-1', 'worker-dan', 1000)),
    )
    await assertFails(
      setDoc(doc(dan, 'teams', TEAM, 'payments', 'p-nojob'), paymentFields('p-nojob', 'job-404', 'worker-dan', 1000)),
    )
    // The app checks that a record does not exist yet before it writes it.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'payments', 'p-new')))
    await assertFails(getDoc(doc(db(OUTSIDER), 'teams', TEAM, 'payments', 'p-new')))
    // Bad amounts, methods, future hand-over values and zero values are refused.
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-zero'), paymentFields('p-zero', 'job-1', WORKER, 0)))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-neg'), paymentFields('p-neg', 'job-1', WORKER, -500)))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-method'), paymentFields('p-method', 'job-1', WORKER, 500, { method: 'cheque' })))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-handed'), paymentFields('p-handed', 'job-1', WORKER, 500, { cashHandedOverAt: 99 })))
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'payments', 'p-curr'), paymentFields('p-curr', 'job-1', WORKER, 500, { currency: 'USD' })))
    // A correction cannot take off more than the payment.
    await assertFails(
      setDoc(
        doc(worker, 'teams', TEAM, 'payments', 'p-big'),
        paymentFields('p-big', 'job-1', WORKER, -10001, { kind: 'correction', correctsId: 'p-1' }),
      ),
    )

    // Correction: negative, linked to the worker's original payment of the same job.
    await assertSucceeds(
      setDoc(
        doc(worker, 'teams', TEAM, 'payments', 'p-c1'),
        paymentFields('p-c1', 'job-1', WORKER, -2000, { kind: 'correction', correctsId: 'p-1' }),
      ),
    )
    await assertFails(
      setDoc(
        doc(worker, 'teams', TEAM, 'payments', 'p-c2'),
        paymentFields('p-c2', 'job-1', WORKER, 2000, { kind: 'correction', correctsId: 'p-1' }),
      ),
    )
    await assertFails(
      setDoc(
        doc(worker, 'teams', TEAM, 'payments', 'p-c3'),
        paymentFields('p-c3', 'job-1', WORKER, -100, { kind: 'correction', correctsId: 'missing' }),
      ),
    )
    await assertFails(
      setDoc(
        doc(dan, 'teams', TEAM, 'payments', 'p-c4'),
        paymentFields('p-c4', 'job-1', 'worker-dan', -100, { kind: 'correction', correctsId: 'p-1' }),
      ),
    )

    // Worker reads own payments; another worker cannot read or list them.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1')))
    await assertFails(getDoc(doc(dan, 'teams', TEAM, 'payments', 'p-1')))
    const danList = await assertSucceeds(
      getDocs(query(collection(dan, 'teams', TEAM, 'payments'), where('workerUid', '==', 'worker-dan'))),
    )
    if (danList.docs.some((d) => d.id !== 'p-y')) throw new Error('Dan must see only own payments')
    await assertFails(getDocs(collection(dan, 'teams', TEAM, 'payments')))
    // The owner reads every payment.
    await assertSucceeds(getDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1')))
    await assertSucceeds(getDocs(collection(owner, 'teams', TEAM, 'payments')))
    // A worker cannot update, confirm or delete a payment.
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 5000, ownerConfirmed: true }))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'payments', 'p-1'))
    // The owner can hard-delete a payment; the app does this only for the full team data delete.
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'payments', 'p-1'))
    // Nobody widens the correction amount after it is written.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-c1'), { amountMinor: -9000 }))

    // Outsiders cannot read or write payments.
    const outsider = db(OUTSIDER)
    await assertFails(getDoc(doc(outsider, 'teams', TEAM, 'payments', 'p-1')))
    await assertFails(getDocs(collection(outsider, 'teams', TEAM, 'payments')))
    await assertFails(setDoc(doc(outsider, 'teams', TEAM, 'payments', 'p-o'), paymentFields('p-o', 'job-1', OUTSIDER, 100)))
  })

  it('only the owner marks cash handed over, once, and nothing else changes', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedJob('job-1', OWNER, 'Cash job', { assignedUids: [WORKER] })
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await setDoc(doc(admin, 'teams', TEAM, 'payments', 'p-1'), paymentFields('p-1', 'job-1', WORKER, 5000))
    })
    const owner = db(OWNER)
    const worker = db(WORKER)

    // The owner cannot change the amount or method while marking handed over.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 9000, ownerConfirmed: true, amountMinor: 1 }))
    // Handed-over time must be positive and confirmation must be true.
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 0, ownerConfirmed: true }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 9000, ownerConfirmed: false }))
    await assertFails(updateDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 9000, ownerConfirmed: true }))
    // The owner marks it handed over; a second change is refused.
    await assertSucceeds(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 9000, ownerConfirmed: true }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'payments', 'p-1'), { cashHandedOverAt: 9500, ownerConfirmed: true }))
    // The worker sees the new status.
    const snap = await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'payments', 'p-1')))
    if (snap.data().cashHandedOverAt !== 9000) throw new Error('worker must see the handed-over time')
  })
})

// --- days off (workers mark when they cannot work) --------------------------

const dayOffFields = (id, memberId, workDate = 20000, serverSeq = 1, extra = {}) => ({
  id,
  memberId,
  memberName: 'Ben',
  workDate,
  updatedAt: 1000 + serverSeq,
  deleted: false,
  serverSeq,
  ...extra,
})

describe('days off', () => {
  it('a worker marks and removes own days off; the owner reads all and others cannot write', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await seedMember('worker-dan', 'Dan')
    const worker = db(WORKER)
    const owner = db(OWNER)
    const dan = db('worker-dan')
    const outsider = db(OUTSIDER)
    const id = `${WORKER}_20000`

    // The app checks that no day-off document exists before the first write.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'daysOff', id)))
    await assertSucceeds(setDoc(doc(worker, 'teams', TEAM, 'daysOff', id), dayOffFields(id, WORKER)))
    // The document id must match the id field, and the author must be the worker (a bad shape is refused).
    await assertFails(setDoc(doc(worker, 'teams', TEAM, 'daysOff', 'other-id'), dayOffFields('different-id', WORKER, 20001)))
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20002`), dayOffFields(`${WORKER}_20002`, 'worker-dan', 20002)),
    )
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20003`), dayOffFields(`${WORKER}_20003`, WORKER, 20003, 1, { deleted: 'no' })),
    )
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20004`), dayOffFields(`${WORKER}_20004`, WORKER, -1)),
    )
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20005`), dayOffFields(`${WORKER}_20005`, WORKER, 20005, 1, { extra: true })),
    )
    // A sequence step beyond the window is refused.
    await assertFails(
      setDoc(doc(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20006`), dayOffFields(`${WORKER}_20006`, WORKER, 20006, 1001)),
    )

    // The owner reads every day off, but cannot mark one (workers only).
    await assertFails(
      setDoc(doc(owner, 'teams', TEAM, 'daysOff', `${OWNER}_20000`), dayOffFields(`${OWNER}_20000`, OWNER)),
    )
    await assertSucceeds(getDoc(doc(owner, 'teams', TEAM, 'daysOff', id)))
    await assertSucceeds(getDocs(collection(owner, 'teams', TEAM, 'daysOff')))

    // A worker reads only own days; the list query must filter by memberId.
    await assertSucceeds(getDoc(doc(worker, 'teams', TEAM, 'daysOff', id)))
    await assertFails(getDoc(doc(dan, 'teams', TEAM, 'daysOff', id)))
    await assertFails(getDocs(collection(worker, 'teams', TEAM, 'daysOff')))
    const ownList = await assertSucceeds(
      getDocs(query(collection(worker, 'teams', TEAM, 'daysOff'), where('memberId', '==', WORKER))),
    )
    if (ownList.docs.length !== 1 || ownList.docs[0].id !== id) throw new Error('worker must see own day off')
    await assertSucceeds(
      setDoc(doc(dan, 'teams', TEAM, 'daysOff', 'worker-dan_20000'), dayOffFields('worker-dan_20000', 'worker-dan', 20000)),
    )

    // Another worker and the owner cannot change Ben's day off.
    await assertFails(updateDoc(doc(dan, 'teams', TEAM, 'daysOff', id), { deleted: true, updatedAt: 5000, serverSeq: 3 }))
    await assertFails(updateDoc(doc(owner, 'teams', TEAM, 'daysOff', id), { deleted: true, updatedAt: 5000, serverSeq: 3 }))

    // Ben removes own day (soft delete). Member, day and name never change.
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: true, workDate: 20001, updatedAt: 5000, serverSeq: 3 }),
    )
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: true, memberName: 'Other', updatedAt: 5000, serverSeq: 3 }),
    )
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: true, updatedAt: 900, serverSeq: 3 }),
    )
    await assertFails(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: true, updatedAt: 5000, serverSeq: 1 }),
    )
    await assertSucceeds(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: true, updatedAt: 5000, serverSeq: 3 }),
    )
    // Plans changed back: the same day can be marked again with a newer timestamp.
    await assertSucceeds(
      updateDoc(doc(worker, 'teams', TEAM, 'daysOff', id), { deleted: false, updatedAt: 6000, serverSeq: 4 }),
    )

    // A worker cannot delete the document; the owner can hard-delete it (the app does this only
    // for the full team data delete).
    // Outsiders and signed-out users have no access.
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'daysOff', id))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'daysOff', id))
    await assertFails(getDoc(doc(outsider, 'teams', TEAM, 'daysOff', id)))
    await assertFails(getDocs(collection(outsider, 'teams', TEAM, 'daysOff')))
    await assertFails(
      setDoc(doc(outsider, 'teams', TEAM, 'daysOff', `${OUTSIDER}_20000`), dayOffFields(`${OUTSIDER}_20000`, OUTSIDER)),
    )
    await assertFails(getDoc(doc(anonymousDb(), 'teams', TEAM, 'daysOff', id)))
  })

  it('a pending requester cannot read or write days off', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await setDoc(doc(admin, 'teams', TEAM, 'members', 'worker-pending'), pendingWorker('worker-pending', CODE, 'Pat'))
      await setDoc(doc(admin, 'teams', TEAM, 'daysOff', `${WORKER}_20000`), dayOffFields(`${WORKER}_20000`, WORKER))
    })
    const pending = db('worker-pending')
    await assertFails(getDoc(doc(pending, 'teams', TEAM, 'daysOff', `${WORKER}_20000`)))
    await assertFails(getDocs(collection(pending, 'teams', TEAM, 'daysOff')))
    await assertFails(
      setDoc(doc(pending, 'teams', TEAM, 'daysOff', 'worker-pending_20000'), dayOffFields('worker-pending_20000', 'worker-pending')),
    )
  })
})

// --- owner delete of all team data ------------------------------------------

describe('owner deletes all team data', () => {
  it('the owner erases jobs, entries, payments, days off, the invite and the team; others cannot', async () => {
    await seedTeam()
    await seedMember(WORKER, 'Ben')
    // A removed job keeps the client phone number in Firestore; the live job is assigned to Ben.
    await seedJob('job-old', OWNER, 'Old job', {
      deleted: true,
      contactName: 'Jane',
      contactPhone: '+441234',
    })
    await seedJob('job-live', OWNER, 'Live job', { assignedUids: [WORKER] })
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await setDoc(doc(admin, 'teams', TEAM, 'entries', 'e-1'), entryFields('e-1', 'job-live', WORKER, 'Ben'))
      await setDoc(doc(admin, 'teams', TEAM, 'payments', 'p-1'), paymentFields('p-1', 'job-live', WORKER, 5000))
      await setDoc(doc(admin, 'teams', TEAM, 'daysOff', `${WORKER}_20000`), dayOffFields(`${WORKER}_20000`, WORKER))
      await setDoc(doc(admin, 'users', OWNER), { teamId: TEAM })
      await setDoc(doc(admin, 'users', WORKER), { teamId: TEAM })
    })
    const owner = db(OWNER)
    const worker = db(WORKER)
    const outsider = db(OUTSIDER)

    // Deleting a missing job document is allowed for the owner (a no-op that the app can use
    // as a rules check) and refused for a worker.
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'jobs', 'delete-check-missing'))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'jobs', 'delete-check-missing'))

    // Workers and outsiders cannot delete team data.
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'jobs', 'job-old'))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'jobs', 'job-live'))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'entries', 'e-1'))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'payments', 'p-1'))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'daysOff', `${WORKER}_20000`))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM, 'private', 'invite'))
    await assertFails(deleteDocSimple(worker, 'inviteCodes', CODE))
    await assertFails(deleteDocSimple(worker, 'teams', TEAM))
    await assertFails(deleteDocSimple(outsider, 'teams', TEAM, 'jobs', 'job-old'))
    await assertFails(deleteDocSimple(outsider, 'teams', TEAM))
    await assertFails(deleteDocSimple(outsider, 'users', WORKER))

    // Step 1: the invite code goes first, so no new join can resolve the team.
    await assertSucceeds(deleteDocSimple(owner, 'inviteCodes', CODE))
    await assertFails(
      setDoc(doc(outsider, 'teams', TEAM, 'members', OUTSIDER), pendingWorker(OUTSIDER, CODE, 'Chris')),
    )
    // The owner-only documents cannot be listed; the invite copy is deleted by exact path.
    await assertFails(deleteDocSimple(owner, 'teams', TEAM, 'private', 'other'))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'private', 'invite'))

    // Step 2: the owner removes the worker with the normal count protocol. A bare member
    // delete without the count change stays refused.
    await assertFails(deleteDocSimple(owner, 'teams', TEAM, 'members', WORKER))
    const remove = writeBatch(owner)
    remove.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    remove.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(remove.commit())

    // Step 3: the owner hard-deletes every team record (the app uses batches of 50).
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'jobs', 'job-old'))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'jobs', 'job-live'))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'entries', 'e-1'))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'payments', 'p-1'))
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'daysOff', `${WORKER}_20000`))

    // The team cannot be deleted while the owner membership stays behind.
    await assertFails(deleteDocSimple(owner, 'teams', TEAM))

    // The owner's account pointer is still there: it goes only in the final commit, so an
    // interrupted wipe keeps email sign-in working.
    const pointerMidWipe = await assertSucceeds(getDoc(doc(owner, 'users', OWNER)))
    if (!pointerMidWipe.exists()) throw new Error('the account pointer must stay until the final commit')

    // Step 4: owner membership, team document and the owner's account pointer in one commit.
    const finish = writeBatch(owner)
    finish.delete(doc(owner, 'teams', TEAM, 'members', OWNER))
    finish.delete(doc(owner, 'teams', TEAM))
    finish.delete(doc(owner, 'users', OWNER))
    await assertSucceeds(finish.commit())

    // Nothing is left in Firestore: the removed job and its client phone number are gone too.
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const team = await getDoc(doc(admin, 'teams', TEAM))
      if (team.exists()) throw new Error('team document must be deleted')
      for (const path of [
        ['teams', TEAM, 'jobs', 'job-old'],
        ['teams', TEAM, 'jobs', 'job-live'],
        ['teams', TEAM, 'entries', 'e-1'],
        ['teams', TEAM, 'payments', 'p-1'],
        ['teams', TEAM, 'daysOff', `${WORKER}_20000`],
        ['teams', TEAM, 'members', OWNER],
        ['teams', TEAM, 'members', WORKER],
        ['teams', TEAM, 'private', 'invite'],
        ['inviteCodes', CODE],
        ['users', OWNER],
      ]) {
        const snap = await getDoc(doc(admin, ...path))
        if (snap.exists()) throw new Error(`${path.join('/')} must be deleted`)
      }
    })
    // The removed worker can no longer read the team, and the old invite code is gone.
    await assertFails(getDoc(doc(worker, 'teams', TEAM)))
    const oldCode = await getDoc(doc(worker, 'inviteCodes', CODE))
    if (oldCode.exists()) throw new Error('the old invite code must be deleted')
  })

  it('needs one member and no open requests, and the owner membership must go with the team', async () => {
    await seedTeam()
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      await setDoc(doc(admin, 'teams', TEAM, 'members', 'worker-pending'), pendingWorker('worker-pending', CODE, 'Pat'))
      await updateDoc(doc(admin, 'teams', TEAM), { pendingCount: 1 })
    })
    const owner = db(OWNER)

    // The app's rules check before any change: deleting a missing job document succeeds under
    // these rules (it is a no-op) and is refused by the older v1.4.4 rules.
    await assertSucceeds(deleteDocSimple(owner, 'teams', TEAM, 'jobs', 'delete-check-missing'))

    // One open join request: the team cannot be deleted yet.
    const withRequest = writeBatch(owner)
    withRequest.delete(doc(owner, 'teams', TEAM, 'members', OWNER))
    withRequest.delete(doc(owner, 'teams', TEAM))
    await assertFails(withRequest.commit())

    // The owner declines the request (pendingCount - 1), then the final commit works.
    const decline = writeBatch(owner)
    decline.delete(doc(owner, 'teams', TEAM, 'members', 'worker-pending'))
    decline.update(doc(owner, 'teams', TEAM), { pendingCount: increment(-1) })
    await assertSucceeds(decline.commit())

    // With another active member the team cannot be deleted either.
    await seedMember(WORKER, 'Ben')
    const withMember = writeBatch(owner)
    withMember.delete(doc(owner, 'teams', TEAM, 'members', OWNER))
    withMember.delete(doc(owner, 'teams', TEAM))
    await assertFails(withMember.commit())
    const remove = writeBatch(owner)
    remove.delete(doc(owner, 'teams', TEAM, 'members', WORKER))
    remove.update(doc(owner, 'teams', TEAM), { memberCount: increment(-1) })
    await assertSucceeds(remove.commit())

    const done = writeBatch(owner)
    done.delete(doc(owner, 'teams', TEAM, 'members', OWNER))
    done.delete(doc(owner, 'teams', TEAM))
    await assertSucceeds(done.commit())
  })

  it('the owner deletes a full batch of job documents in one commit', async () => {
    await seedTeam()
    await testEnv.withSecurityRulesDisabled(async (context) => {
      const admin = context.firestore()
      const batch = writeBatch(admin)
      for (let i = 0; i < 50; i += 1) {
        batch.set(
          doc(admin, 'teams', TEAM, 'jobs', `job-${i}`),
          jobFields(`job-${i}`, OWNER, 1, `Job ${i}`, { contactPhone: '+441234' }),
        )
      }
      await batch.commit()
    })
    const owner = db(OWNER)
    const wipe = writeBatch(owner)
    for (let i = 0; i < 50; i += 1) wipe.delete(doc(owner, 'teams', TEAM, 'jobs', `job-${i}`))
    await assertSucceeds(wipe.commit())
    const left = await assertSucceeds(getDocs(collection(owner, 'teams', TEAM, 'jobs')))
    if (left.size !== 0) throw new Error('all jobs must be deleted')
  })
})
