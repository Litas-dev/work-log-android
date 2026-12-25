import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'
import { fileURLToPath, pathToFileURL } from 'node:url'

const MAX_BODY_BYTES = 1024 * 1024
const MAX_BATCH = 500
const CURRENCIES = new Set(['GBP', 'EUR', 'NOK'])
const INVITE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'

function now() {
  return Date.now()
}

function newId() {
  return crypto.randomUUID()
}

function newToken() {
  return crypto.randomBytes(32).toString('hex')
}

function newInviteCode(teams) {
  for (let attempt = 0; attempt < 20; attempt += 1) {
    let code = ''
    for (const byte of crypto.randomBytes(8)) code += INVITE_ALPHABET[byte % INVITE_ALPHABET.length]
    if (!Object.values(teams).some((team) => team.inviteCode === code)) return code
  }
  throw new Error('Could not make a unique invite code')
}

function cleanText(value, max) {
  if (typeof value !== 'string') return null
  const text = value.trim()
  if (text.length > max) return null
  return text
}

function cleanInt(value, min, max) {
  if (!Number.isInteger(value)) return null
  if (value < min || value > max) return null
  return value
}

function emptyState() {
  return { teams: {}, tokens: {} }
}

export function createTeamServer({ dataFile = null } = {}) {
  let state = emptyState()
  if (dataFile && fs.existsSync(dataFile)) {
    const loaded = JSON.parse(fs.readFileSync(dataFile, 'utf8'))
    if (loaded && typeof loaded === 'object' && loaded.teams && loaded.tokens) state = loaded
  }

  function save() {
    if (!dataFile) return
    fs.mkdirSync(path.dirname(dataFile), { recursive: true })
    const temp = `${dataFile}.tmp`
    fs.writeFileSync(temp, JSON.stringify(state))
    fs.renameSync(temp, dataFile)
  }

  function send(res, status, body) {
    if (body === null) {
      res.writeHead(status)
      res.end()
      return
    }
    const data = JSON.stringify(body)
    res.writeHead(status, {
      'Content-Type': 'application/json; charset=utf-8',
      'Content-Length': Buffer.byteLength(data),
      'Cache-Control': 'no-store',
    })
    res.end(data)
  }

  function fail(res, status, code) {
    send(res, status, { error: code })
  }

  async function readJson(req) {
    const chunks = []
    let size = 0
    for await (const chunk of req) {
      size += chunk.length
      if (size > MAX_BODY_BYTES) throw new Error('TOO_LARGE')
      chunks.push(chunk)
    }
    if (size === 0) return {}
    try {
      const value = JSON.parse(Buffer.concat(chunks).toString('utf8'))
      return value && typeof value === 'object' && !Array.isArray(value) ? value : null
    } catch {
      return null
    }
  }

  function authenticate(req) {
    const header = req.headers.authorization || ''
    const match = /^Bearer ([a-f0-9]{64})$/.exec(header)
    if (!match) return null
    const entry = state.tokens[match[1]]
    if (!entry) return null
    const team = state.teams[entry.teamId]
    if (!team) return null
    const member = team.members.find((item) => item.id === entry.memberId)
    if (!member) return null
    return { team, member }
  }

  function publicMember(member) {
    return { id: member.id, name: member.name, role: member.role, joinedAt: member.joinedAt }
  }

  function publicJob(job) {
    return {
      id: job.id,
      title: job.title,
      description: job.description,
      address: job.address,
      workDate: job.workDate,
      currency: job.currency,
      createdBy: job.createdBy,
      createdByName: job.createdByName,
      updatedAt: job.updatedAt,
      deleted: job.deleted,
    }
  }

  function publicEntry(entry) {
    return {
      id: entry.id,
      jobId: entry.jobId,
      memberId: entry.memberId,
      memberName: entry.memberName,
      workDate: entry.workDate,
      minutes: entry.minutes,
      expenseMinor: entry.expenseMinor,
      note: entry.note,
      updatedAt: entry.updatedAt,
      deleted: entry.deleted,
    }
  }

  function sessionFor(team, member) {
    return {
      teamId: team.id,
      teamName: team.name,
      memberId: member.id,
      memberName: member.name,
      role: member.role,
      inviteCode: team.inviteCode,
    }
  }

  function revokeMember(team, memberId) {
    team.members = team.members.filter((item) => item.id !== memberId)
    for (const [token, entry] of Object.entries(state.tokens)) {
      if (entry.teamId === team.id && entry.memberId === memberId) delete state.tokens[token]
    }
  }

  function touch(team, record) {
    team.seq += 1
    record.serverSeq = team.seq
  }

  function cleanJob(input, existing, member) {
    if (typeof input.id !== 'string' || !input.id || input.id.length > 100) return null
    const updatedAt = cleanInt(input.updatedAt, 0, Number.MAX_SAFE_INTEGER)
    if (updatedAt === null) return null
    const deleted = input.deleted === true
    const title = cleanText(input.title, 200)
    if (title === null) return null
    if (!deleted && !title) return null
    const description = cleanText(input.description ?? '', 4000)
    const address = cleanText(input.address ?? '', 500)
    if (description === null || address === null) return null
    const workDate = cleanInt(input.workDate, 0, 3_000_000)
    if (workDate === null) return null
    const currency = typeof input.currency === 'string' && CURRENCIES.has(input.currency) ? input.currency : 'GBP'
    return {
      id: input.id,
      title,
      description,
      address,
      workDate,
      currency,
      createdBy: existing ? existing.createdBy : member.id,
      createdByName: existing ? existing.createdByName : member.name,
      updatedAt,
      deleted,
    }
  }

  function cleanEntry(input, existing, member) {
    if (typeof input.id !== 'string' || !input.id || input.id.length > 100) return null
    if (typeof input.jobId !== 'string' || !input.jobId || input.jobId.length > 100) return null
    if (existing && input.jobId !== existing.jobId) return null
    const updatedAt = cleanInt(input.updatedAt, 0, Number.MAX_SAFE_INTEGER)
    const workDate = cleanInt(input.workDate, 0, 3_000_000)
    const minutes = cleanInt(input.minutes, 0, 24 * 60)
    const expenseMinor = cleanInt(input.expenseMinor ?? 0, 0, Number.MAX_SAFE_INTEGER)
    const note = cleanText(input.note ?? '', 2000)
    if (updatedAt === null || workDate === null || minutes === null || expenseMinor === null || note === null) return null
    if (input.deleted !== true && minutes === 0 && expenseMinor === 0) return null
    return {
      id: input.id,
      jobId: input.jobId,
      memberId: existing ? existing.memberId : member.id,
      memberName: existing ? existing.memberName : member.name,
      workDate,
      minutes,
      expenseMinor,
      note,
      updatedAt,
      deleted: input.deleted === true,
    }
  }

  function handleSync(req, res, auth) {
    return readJson(req).then((body) => {
      if (!body) return fail(res, 400, 'INVALID_INPUT')
      const { team, member } = auth
      const since = body.since === undefined ? 0 : cleanInt(body.since, 0, Number.MAX_SAFE_INTEGER)
      if (since === null) return fail(res, 400, 'INVALID_INPUT')
      const incomingJobs = body.jobs ?? []
      const incomingEntries = body.entries ?? []
      if (!Array.isArray(incomingJobs) || !Array.isArray(incomingEntries)) return fail(res, 400, 'INVALID_INPUT')
      if (incomingJobs.length > MAX_BATCH || incomingEntries.length > MAX_BATCH) return fail(res, 413, 'BATCH_TOO_LARGE')

      const finalJobIds = new Set()
      const finalEntryIds = new Set()

      // Apply jobs first so a new work entry can point to a job in the same sync.
      for (const input of incomingJobs) {
        if (!input || typeof input !== 'object') return fail(res, 400, 'INVALID_INPUT')
        const existing = team.jobs[input.id]
        if (existing && member.role !== 'owner' && existing.createdBy !== member.id) {
          return fail(res, 403, 'FORBIDDEN')
        }
        const candidate = cleanJob(input, existing, member)
        if (!candidate) return fail(res, 400, 'INVALID_INPUT')
        finalJobIds.add(candidate.id)
        if (existing && existing.updatedAt >= candidate.updatedAt) continue
        touch(team, candidate)
        team.jobs[candidate.id] = candidate
      }

      for (const input of incomingEntries) {
        if (!input || typeof input !== 'object') return fail(res, 400, 'INVALID_INPUT')
        const existing = team.entries[input.id]
        if (existing && member.role !== 'owner' && existing.memberId !== member.id) {
          return fail(res, 403, 'FORBIDDEN')
        }
        const job = team.jobs[input.jobId]
        if (!existing && !job) return fail(res, 404, 'JOB_NOT_FOUND')
        const candidate = cleanEntry(input, existing, member)
        if (!candidate) return fail(res, 400, 'INVALID_INPUT')
        // A colleague may have added work offline before they learned the job was deleted.
        // Store it as a tombstone so their sync succeeds and does not stay stuck forever.
        if (!existing && job.deleted) candidate.deleted = true
        finalEntryIds.add(candidate.id)
        if (existing && existing.updatedAt >= candidate.updatedAt) continue
        touch(team, candidate)
        team.entries[candidate.id] = candidate
      }

      save()

      const jobs = new Map()
      const entries = new Map()
      for (const job of Object.values(team.jobs)) {
        if (job.serverSeq > since || finalJobIds.has(job.id)) jobs.set(job.id, publicJob(job))
      }
      for (const entry of Object.values(team.entries)) {
        if (entry.serverSeq > since || finalEntryIds.has(entry.id)) entries.set(entry.id, publicEntry(entry))
      }
      return send(res, 200, {
        seq: team.seq,
        jobs: [...jobs.values()],
        entries: [...entries.values()],
        members: team.members.map(publicMember),
      })
    })
  }

  async function handle(req, res) {
    const url = new URL(req.url, 'http://localhost')
    const route = `${req.method} ${url.pathname}`

    if (route === 'GET /health') return send(res, 200, { ok: true })

    if (route === 'POST /api/teams') {
      const body = await readJson(req)
      if (!body) return fail(res, 400, 'INVALID_INPUT')
      const name = cleanText(body.name, 80)
      const ownerName = cleanText(body.ownerName, 80)
      if (!name || !ownerName) return fail(res, 400, 'INVALID_INPUT')
      const teamId = newId()
      const owner = { id: newId(), name: ownerName, role: 'owner', joinedAt: now() }
      const team = {
        id: teamId,
        name,
        ownerMemberId: owner.id,
        inviteCode: newInviteCode(state.teams),
        createdAt: now(),
        seq: 0,
        members: [owner],
        jobs: {},
        entries: {},
      }
      state.teams[team.id] = team
      const token = newToken()
      state.tokens[token] = { teamId: team.id, memberId: owner.id }
      save()
      return send(res, 201, {
        token,
        session: sessionFor(team, owner),
        members: [publicMember(owner)],
        seq: 0,
      })
    }

    if (route === 'POST /api/teams/join') {
      const body = await readJson(req)
      if (!body) return fail(res, 400, 'INVALID_INPUT')
      const code = cleanText(body.inviteCode, 20)?.toUpperCase()
      const name = cleanText(body.name, 80)
      if (!code || !name) return fail(res, 400, 'INVALID_INPUT')
      const team = Object.values(state.teams).find((item) => item.inviteCode === code)
      if (!team) return fail(res, 404, 'INVITE_INVALID')
      if (team.members.length >= 50) return fail(res, 409, 'TEAM_FULL')
      const member = { id: newId(), name, role: 'member', joinedAt: now() }
      team.members.push(member)
      const token = newToken()
      state.tokens[token] = { teamId: team.id, memberId: member.id }
      save()
      return send(res, 201, {
        token,
        session: sessionFor(team, member),
        members: team.members.map(publicMember),
        seq: team.seq,
      })
    }

    if (route === 'POST /api/sync') {
      const auth = authenticate(req)
      if (!auth) return fail(res, 401, 'UNAUTHORIZED')
      return handleSync(req, res, auth)
    }

    if (route === 'GET /api/team') {
      const auth = authenticate(req)
      if (!auth) return fail(res, 401, 'UNAUTHORIZED')
      return send(res, 200, {
        session: sessionFor(auth.team, auth.member),
        members: auth.team.members.map(publicMember),
        seq: auth.team.seq,
      })
    }

    if (route === 'POST /api/teams/invite/rotate') {
      const auth = authenticate(req)
      if (!auth) return fail(res, 401, 'UNAUTHORIZED')
      if (auth.member.role !== 'owner') return fail(res, 403, 'FORBIDDEN')
      auth.team.inviteCode = newInviteCode(state.teams)
      save()
      return send(res, 200, { inviteCode: auth.team.inviteCode })
    }

    if (route === 'POST /api/team/leave') {
      const auth = authenticate(req)
      if (!auth) return fail(res, 401, 'UNAUTHORIZED')
      if (auth.member.role === 'owner') return fail(res, 409, 'OWNER_CANNOT_LEAVE')
      revokeMember(auth.team, auth.member.id)
      save()
      return send(res, 204, null)
    }

    const removeMatch = /^\/api\/team\/members\/([A-Za-z0-9-]+)$/.exec(url.pathname)
    if (req.method === 'DELETE' && removeMatch) {
      const auth = authenticate(req)
      if (!auth) return fail(res, 401, 'UNAUTHORIZED')
      if (auth.member.role !== 'owner') return fail(res, 403, 'FORBIDDEN')
      const targetId = removeMatch[1]
      if (targetId === auth.team.ownerMemberId) return fail(res, 409, 'OWNER_CANNOT_LEAVE')
      const target = auth.team.members.find((item) => item.id === targetId)
      if (!target) return fail(res, 404, 'MEMBER_NOT_FOUND')
      revokeMember(auth.team, targetId)
      save()
      return send(res, 204, null)
    }

    return fail(res, 404, 'NOT_FOUND')
  }

  const server = http.createServer((req, res) => {
    handle(req, res).catch((error) => {
      if (error && error.message === 'TOO_LARGE') {
        fail(res, 413, 'TOO_LARGE')
        return
      }
      fail(res, 500, 'INTERNAL_ERROR')
    })
  })
  return server
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href
if (isMain) {
  const arg = (name, fallback) => {
    const index = process.argv.indexOf(name)
    return index >= 0 && process.argv[index + 1] ? process.argv[index + 1] : fallback
  }
  const port = Number(arg('--port', process.env.PORT || 8787))
  const host = arg('--host', process.env.HOST || '0.0.0.0')
  const dataFile = arg('--data', process.env.DATA_FILE || path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'data', 'state.json'))
  const server = createTeamServer({ dataFile })
  server.listen(port, host, () => {
    console.log(`Work Log team server listens on http://${host}:${port}`)
    console.log(`Data file: ${dataFile}`)
  })
}
