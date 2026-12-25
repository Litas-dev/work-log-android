# Work Log team server

Small sync server for shared team jobs and work entries. It uses only Node.js built-in modules.

## Run locally

```bash
node server/src/server.mjs --host 0.0.0.0 --port 8787 --data server/data/state.json
```

- Health check: `GET /health`.
- The Android emulator reaches the host computer at `http://10.0.2.2:8787`.
- A real phone needs a server address it can reach. Use an HTTPS address for release builds.

## Put it online

Run the server on any small host that gives it a public HTTPS address. For example:

1. Put the `server/` folder on a host with Node.js 20 or newer.
2. Start `node src/server.mjs --port 8787 --data /var/lib/worklog/state.json`.
3. Put an HTTPS proxy (for example Caddy or nginx) in front of it.
4. Set `TEAM_SERVER_URL=https://teams.example.com` when you build the app, or type that address in the Team screen.

Back up the data file. It holds all team records.

## Security model

- Every team has its own data. Tokens point to one team and one member.
- The server takes the team from the token. It never trusts a team ID sent by the app.
- Only team members can read or write team records.
- Only the job author or the team owner can edit or delete a job.
- Only the entry author or the team owner can edit or delete a work entry.
- Removing a member deletes that member's tokens at once.
- Invite codes can be rotated by the owner. Old codes then stop working.
- Traffic must use HTTPS on a real host. The server does not store plain-text passwords.
