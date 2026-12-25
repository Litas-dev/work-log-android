import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { createTeamServer } from '../src/server.mjs'

async function start() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'worklog-team-'))
  const server = createTeamServer({ dataFile: path.join(dir, 'state.json') })
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  const { port } = server.address()
  const base = `http://127.0.0.1:${port}`
  const call = async (method, route, token, body) => {
    const response = await fetch(base + route, {
      method,
      headers: {
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    const text = await response.text()
    return { status: response.status, body: text ? JSON.parse(text) : null }
  }
  return { server, call, base, close: () => new Promise((resolve) => server.close(resolve)) }
}

const job = (id, updatedAt, extra = {}) => ({
  id,
  title: `Job ${id}`,
  description: '',
  address: '',
  workDate: 20800,
  currency: 'GBP',
  updatedAt,
  deleted: false,
  ...extra,
})

const entry = (id, jobId, updatedAt, extra = {}) => ({
  id,
  jobId,
  workDate: 20800,
  minutes: 120,
  expenseMinor: 0,
  note: '',
  updatedAt,
  deleted: false,
  ...extra,
})

test('teams are isolated, members join by code and tokens are revoked on removal', async () => {
  const app = await start()
  try {
    const a = await app.call('POST', '/api/teams', null, { name: 'Team A', ownerName: 'Anna' })
    assert.equal(a.status, 201)
    assert.equal(a.body.session.role, 'owner')
    const b = await app.call('POST', '/api/teams', null, { name: 'Team B', ownerName: 'Ben' })
    assert.equal(b.status, 201)

    const joined = await app.call('POST', '/api/teams/join', null, {
      inviteCode: a.body.session.inviteCode.toLowerCase(),
      name: 'Colleague',
    })
    assert.equal(joined.status, 201)
    assert.equal(joined.body.session.teamId, a.body.session.teamId)
    const colleague = joined.body

    // A colleague's job is visible to the owner and the colleague, but never to Team B.
    const push = await app.call('POST', '/api/sync', colleague.token, {
      since: 0,
      jobs: [job('j1', 10)],
      entries: [entry('e1', 'j1', 11)],
    })
    assert.equal(push.status, 200)
    assert.equal(push.body.jobs.length, 1)

    const ownerPull = await app.call('POST', '/api/sync', a.body.token, { since: 0, jobs: [], entries: [] })
    assert.equal(ownerPull.body.jobs[0].id, 'j1')
    assert.equal(ownerPull.body.jobs[0].createdBy, colleague.session.memberId)
    assert.equal(ownerPull.body.entries[0].memberName, 'Colleague')

    const otherTeam = await app.call('POST', '/api/sync', b.body.token, { since: 0, jobs: [], entries: [] })
    assert.equal(otherTeam.status, 200)
    assert.equal(otherTeam.body.jobs.length, 0)
    assert.equal(otherTeam.body.entries.length, 0)

    // Team B cannot use Team A's record IDs to read or change Team A data.
    await app.call('POST', '/api/sync', b.body.token, { since: 0, jobs: [job('j1', 99)], entries: [] })
    const afterForeignWrite = await app.call('POST', '/api/sync', a.body.token, { since: 0, jobs: [], entries: [] })
    assert.equal(afterForeignWrite.body.jobs.length, 1)
    assert.equal(afterForeignWrite.body.jobs[0].title, 'Job j1')
    assert.equal(afterForeignWrite.body.jobs[0].updatedAt, 10)

    // A colleague cannot edit the owner's job.
    const ownerJob = await app.call('POST', '/api/sync', a.body.token, { since: 0, jobs: [job('j2', 20)], entries: [] })
    assert.equal(ownerJob.status, 200)
    const forbidden = await app.call('POST', '/api/sync', colleague.token, {
      since: 0,
      jobs: [job('j2', 21, { title: 'Changed' })],
      entries: [],
    })
    assert.equal(forbidden.status, 403)

    // A colleague cannot edit another member's entry, but the owner can.
    const secondJoin = await app.call('POST', '/api/teams/join', null, {
      inviteCode: a.body.session.inviteCode,
      name: 'Second',
    })
    const second = secondJoin.body
    const steal = await app.call('POST', '/api/sync', second.token, {
      since: 0,
      jobs: [],
      entries: [entry('e1', 'j1', 30, { minutes: 60 })],
    })
    assert.equal(steal.status, 403)
    const ownerEdit = await app.call('POST', '/api/sync', a.body.token, {
      since: 0,
      jobs: [],
      entries: [entry('e1', 'j1', 31, { minutes: 90 })],
    })
    assert.equal(ownerEdit.status, 200)
    assert.equal(ownerEdit.body.entries.find((item) => item.id === 'e1').minutes, 90)
    assert.equal(ownerEdit.body.entries.find((item) => item.id === 'e1').memberId, colleague.session.memberId)

    // Newer change wins; older change cannot overwrite it.
    await app.call('POST', '/api/sync', a.body.token, {
      since: 0,
      jobs: [],
      entries: [entry('e1', 'j1', 50, { minutes: 300 })],
    })
    const stale = await app.call('POST', '/api/sync', colleague.token, {
      since: 0,
      jobs: [],
      entries: [entry('e1', 'j1', 40, { minutes: 10 })],
    })
    assert.equal(stale.status, 200)
    assert.equal(stale.body.entries.find((item) => item.id === 'e1').minutes, 300)

    // An existing entry cannot be moved to another job.
    const moved = await app.call('POST', '/api/sync', a.body.token, {
      since: 0,
      jobs: [],
      entries: [entry('e1', 'j2', 60, { minutes: 1 })],
    })
    assert.equal(moved.status, 400)

    // Work added offline for a job that was deleted meanwhile becomes a tombstone,
    // so the colleague's sync does not fail forever.
    const deleteJob = await app.call('POST', '/api/sync', a.body.token, {
      since: 0,
      jobs: [job('j2', 70, { deleted: true })],
      entries: [],
    })
    assert.equal(deleteJob.status, 200)
    const lateEntry = await app.call('POST', '/api/sync', colleague.token, {
      since: 0,
      jobs: [],
      entries: [entry('e2', 'j2', 71)],
    })
    assert.equal(lateEntry.status, 200)
    assert.equal(lateEntry.body.entries.find((item) => item.id === 'e2').deleted, true)

    // Owner rotates the invite code; the old code stops working.
    const rotate = await app.call('POST', '/api/teams/invite/rotate', a.body.token, {})
    assert.equal(rotate.status, 200)
    assert.notEqual(rotate.body.inviteCode, a.body.session.inviteCode)
    const oldCode = await app.call('POST', '/api/teams/join', null, {
      inviteCode: a.body.session.inviteCode,
      name: 'Late',
    })
    assert.equal(oldCode.status, 404)

    // Owner removes a member; that member's token stops working at once.
    const removed = await app.call('DELETE', `/api/team/members/${second.session.memberId}`, a.body.token)
    assert.equal(removed.status, 204)
    const blocked = await app.call('POST', '/api/sync', second.token, { since: 0, jobs: [], entries: [] })
    assert.equal(blocked.status, 401)
    const removedAgain = await app.call('DELETE', `/api/team/members/${second.session.memberId}`, a.body.token)
    assert.equal(removedAgain.status, 404)
  } finally {
    await app.close()
  }
})

test('state survives a server restart and joining needs a valid invite code', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'worklog-team-restart-'))
  const dataFile = path.join(dir, 'state.json')
  const first = createTeamServer({ dataFile })
  await new Promise((resolve) => first.listen(0, '127.0.0.1', resolve))
  let base = `http://127.0.0.1:${first.address().port}`
  const create = await fetch(`${base}/api/teams`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Durable', ownerName: 'Owner' }),
  }).then((response) => response.json())
  await new Promise((resolve) => first.close(resolve))

  const second = createTeamServer({ dataFile })
  await new Promise((resolve) => second.listen(0, '127.0.0.1', resolve))
  base = `http://127.0.0.1:${second.address().port}`
  const info = await fetch(`${base}/api/team`, { headers: { Authorization: `Bearer ${create.token}` } })
  assert.equal(info.status, 200)
  assert.equal((await info.json()).session.teamName, 'Durable')
  const invalid = await fetch(`${base}/api/teams/join`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'No code', inviteCode: 'NOPE' }),
  })
  assert.equal(invalid.status, 404)
  await new Promise((resolve) => second.close(resolve))
})
