package com.worklog.app.team

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.WorkLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.time.LocalDate
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Runs the real [FirebaseTeamApi] (REST calls, sign-in, sync) against the Firebase Auth and
 * Firestore emulators with the real firebase/firestore.rules. No Google account or key is needed:
 *
 *   cd firebase
 *   npx firebase-tools@14 emulators:exec --only auth,firestore --project demo-worklog \
 *     "cd .. && ./gradlew :app:testDebugUnitTest --tests '*FirebaseEmulatorTest*'"
 *
 * The test is skipped when the emulators are not running.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseEmulatorTest {

    private class Phone(val db: WorkLogDatabase, val repo: TeamRepository, val store: EmulatorSessionStore) {
        val dao get() = db.workLogDao()
    }

    private class EmulatorSessionStore : TeamSessionStore {
        private val state = MutableStateFlow<TeamSession?>(null)
        override val session: Flow<TeamSession?> = state
        override suspend fun load(): TeamSession? = state.value
        override suspend fun save(session: TeamSession) { state.value = session }
        override suspend fun updateLastSeq(teamId: String, seq: Long) {
            val current = state.value ?: return
            if (current.teamId == teamId && seq > current.lastSeq) state.value = current.copy(lastSeq = seq)
        }
        override suspend fun clear() { state.value = null }
    }

    private val phones = mutableListOf<Phone>()
    private val day = LocalDate.of(2026, 12, 24).toEpochDay()
    private lateinit var endpoints: FirebaseEndpoints

    @Before
    fun setUp() {
        val firestore = System.getenv("FIRESTORE_EMULATOR_HOST")
        val auth = System.getenv("FIREBASE_AUTH_EMULATOR_HOST")
        assumeTrue("Start the Firebase emulators to run this test", !firestore.isNullOrBlank() && !auth.isNullOrBlank())
        endpoints = FirebaseEndpoints(
            firestore = "http://$firestore",
            identity = "http://$auth/identitytoolkit.googleapis.com",
            token = "http://$auth/securetoken.googleapis.com",
        )
        TeamBackends.override = { session -> FirebaseTeamApi(PROJECT, "fake-key", session, endpoints) }
    }

    @After
    fun tearDown() {
        TeamBackends.override = null
        phones.forEach { it.db.close() }
    }

    private suspend fun phone(): Phone {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        WorkLogRepository(db).initialize()
        val store = EmulatorSessionStore()
        return Phone(db, TeamRepository(db, store, PROJECT, "fake-key"), store).also { phones += it }
    }

    private suspend fun expect(error: TeamError, block: suspend () -> Unit) {
        try {
            block()
        } catch (thrown: TeamException) {
            assertEquals(error, thrown.error)
            return
        }
        fail("Expected $error")
    }

    private suspend fun TeamRepository.job(vararg workers: String, title: String = "Job", amount: Long = 10_000): String =
        saveJob(null, title, "", "", day, "GBP", assignedUids = workers.toList(), amountToCollectMinor = amount)

    /** Joins with a code, then the owner accepts and the worker syncs as an active member. */
    private suspend fun joinApproved(ownerPhone: Phone, workerPhone: Phone, inviteCode: String, name: String): TeamSession {
        val request = workerPhone.repo.joinTeam(inviteCode, name)
        assertTrue("A new member must wait for the owner", request.pending)
        ownerPhone.repo.acceptMember(request.memberId)
        workerPhone.repo.sync()
        val active = workerPhone.store.load()!!
        assertFalse("The member is active after the owner accepts", active.pending)
        return active
    }

    @Test
    fun teamLifecycle() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Team", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        assertEquals(owner.teamId, worker.teamId)

        // Several jobs for one worker in the same sync.
        val first = anna.repo.job(worker.memberId, title = "First")
        anna.repo.job(worker.memberId, title = "Second")
        anna.repo.job(title = "Not for Ben")
        anna.repo.sync()
        ben.repo.sync()
        assertEquals(setOf("First", "Second"), ben.repo.observeJobs(owner.teamId).first().map { it.title }.toSet())

        ben.repo.startJob(first)
        ben.repo.finishJob(first)
        ben.repo.saveEntry(null, first, day, 90, 500, "Kitchen")
        ben.repo.sync()
        anna.repo.sync()
        assertEquals(TeamJobStatus.DONE, anna.dao.getTeamJob(first, owner.teamId)!!.status)
        assertEquals(90, anna.dao.getAllTeamEntries(owner.teamId).single().minutes)

        val newCode = anna.repo.rotateInvite()
        val late = phone()
        expect(TeamError.INVITE_INVALID) { late.repo.joinTeam(owner.inviteCode, "Late") }
        // A pending requester can cancel the request.
        val lateRequest = late.repo.joinTeam(newCode, "Late")
        assertTrue(lateRequest.pending)
        late.repo.leaveTeam()
        assertNull(late.store.load())

        anna.repo.removeMember(worker.memberId)
        expect(TeamError.UNAUTHORIZED) { ben.repo.sync() }
        assertNull(ben.store.load())
        assertEquals(listOf("Anna"), anna.repo.refreshOverview().map { it.name })
    }

    @Test
    fun paymentOnlySyncAndOfflineCorrectionReachTheOwner() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Cash", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val job = anna.repo.job(worker.memberId)
        anna.repo.sync()
        ben.repo.sync()

        // Only a payment is waiting: no job or entry changes the team sequence.
        val single = ben.repo.recordPayment(job, 3_000)
        ben.repo.sync()
        assertFalse(ben.dao.getTeamPayment(single, owner.teamId)!!.dirty)

        // A payment and its correction, both made without a connection.
        val payment = ben.repo.recordPayment(job, 10_000)
        ben.repo.correctPayment(payment, -2_000, "Counted again")
        ben.repo.sync()
        assertEquals(0, ben.repo.unsyncedCount())
        anna.repo.sync()
        assertEquals(11_000L, netPaidForJob(anna.dao.getAllTeamPayments(owner.teamId), job))

        anna.repo.markPaymentHandedOver(payment)
        ben.repo.sync()
        assertTrue(ben.dao.getTeamPayment(payment, owner.teamId)!!.cashHandedOverAt > 0)
    }

    @Test
    fun manyOfflineRecordsSyncAtOnce() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Many", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val jobs = (1..25).map { anna.repo.job(worker.memberId, title = "Job $it") }
        anna.repo.sync()
        ben.repo.sync()
        for (job in jobs) {
            ben.repo.startJob(job)
            ben.repo.saveEntry(null, job, day, 60, 0, "")
            ben.repo.correctPayment(ben.repo.recordPayment(job, 1_000), -100)
        }
        ben.repo.sync()
        assertEquals(0, ben.repo.unsyncedCount())
        anna.repo.sync()
        assertEquals(50, anna.dao.getAllTeamPayments(owner.teamId).size)
        assertEquals(25, anna.dao.getAllTeamEntries(owner.teamId).size)
    }

    @Test
    fun aJobTakenAwayWhileOfflineDoesNotBlockSyncOrLoseWorkAndMoney() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Unassign", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val taken = anna.repo.job(worker.memberId, title = "Taken away")
        val cancelled = anna.repo.job(worker.memberId, title = "Cancelled")
        anna.repo.sync()
        ben.repo.sync()

        // Ben works offline while Anna changes both jobs.
        ben.repo.startJob(taken)
        ben.repo.startJob(cancelled)
        val entry = ben.repo.saveEntry(null, taken, day, 60, 0, "Done before the change")
        val payment = ben.repo.recordPayment(taken, 5_000)
        anna.repo.saveJob(taken, "Taken away", "", "", day, "GBP", assignedUids = emptyList())
        anna.repo.saveJob(
            cancelled, "Cancelled", "", "", day, "GBP",
            assignedUids = listOf(worker.memberId), status = TeamJobStatus.CANCELLED,
        )
        anna.repo.sync()
        // Ben's clock is ahead, so his change is newer than the owner's.
        val late = ben.dao.getTeamJob(cancelled, owner.teamId)!!
        ben.dao.upsertTeamJobs(listOf(late.copy(updatedAt = late.updatedAt + 600_000)))

        ben.repo.sync()
        assertEquals(0, ben.repo.unsyncedCount())
        val left = ben.repo.observeJobs(owner.teamId).first()
        assertEquals(listOf("Cancelled"), left.map { it.title })
        assertEquals(TeamJobStatus.CANCELLED, left.single().status)

        anna.repo.sync()
        val savedEntry = anna.dao.getTeamEntry(entry, owner.teamId)!!
        assertFalse(savedEntry.deleted)
        assertEquals(60, savedEntry.minutes)
        assertEquals(5_000L, anna.dao.getTeamPayment(payment, owner.teamId)!!.amountMinor)
        ben.repo.sync()
    }

    @Test
    fun emailSignInOnANewPhoneAndANewTeamAfterLeaving() = runBlocking<Unit> {
        val mail = "ben-${UUID.randomUUID()}@example.test"
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Mail", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        assertEquals(mail, ben.repo.linkEmail(mail, "secret-1"))
        assertEquals(worker.memberId, ben.store.load()!!.memberId)
        ben.repo.sync()
        expect(TeamError.EMAIL_IN_USE) { anna.repo.linkEmail(mail, "secret-2") }
        anna.repo.sync()

        val newPhone = phone()
        expect(TeamError.BAD_CREDENTIALS) { newPhone.repo.signInWithEmail(mail, "wrong-password") }
        val restored = newPhone.repo.signInWithEmail(mail, "secret-1")
        assertEquals(worker.memberId, restored.memberId)
        assertEquals("Ben", restored.memberName)
        newPhone.repo.sync()

        // Ben leaves, then signs in again: there is no team, but the same account joins a new one.
        newPhone.repo.leaveTeam()
        val otherPhone = phone()
        val other = otherPhone.repo.createTeam("Other", "Olga")
        expect(TeamError.NO_TEAM) { newPhone.repo.signInWithEmail(mail, "secret-1") }
        val joined = newPhone.repo.joinTeam(other.inviteCode, "Ben")
        assertTrue(joined.pending)
        assertEquals(other.teamId, joined.teamId)
        assertEquals(worker.memberId, joined.memberId)
        assertEquals(mail, joined.email)
        otherPhone.repo.acceptMember(joined.memberId)
        newPhone.repo.sync()
        assertFalse(newPhone.store.load()!!.pending)
        assertEquals(other.teamId, phone().repo.signInWithEmail(mail, "secret-1").teamId)
    }

    @Test
    fun inviteCodeNeverStaysInMemberDocuments() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Invite privacy", "Anna")
        val request = ben.repo.joinTeam(owner.inviteCode, "Ben")
        // The joiner clears the code at once: the pending member document has no inviteCode.
        assertFalse(
            "A pending member document must not keep the invite code",
            adminFields(owner.teamId, request.memberId).has("inviteCode"),
        )
        // An older app kept the code in the pending document. Accepting clears an existing code.
        adminSetInviteCode(owner.teamId, request.memberId, owner.inviteCode)
        assertTrue(
            "The emulator admin write must set the invite code",
            adminFields(owner.teamId, request.memberId).has("inviteCode"),
        )
        anna.repo.acceptMember(request.memberId)
        assertFalse(
            "An accepted member document must not keep the invite code",
            adminFields(owner.teamId, request.memberId).has("inviteCode"),
        )
        ben.repo.sync()

        // App 1.4.2 to 1.4.4 kept the code in member documents. The owner clears every member
        // document on refresh and on sync; a member clears the own document on refresh and sync.
        val legacyClears: List<Pair<String, suspend () -> Unit>> = listOf(
            "The owner refresh clears the stored invite code" to { anna.repo.refreshOverview() },
            "The owner sync clears the stored invite code" to { anna.repo.sync() },
            "A member refresh clears the own invite code" to { ben.repo.refreshOverview() },
            "A member sync clears the own invite code" to { ben.repo.sync() },
        )
        for ((label, action) in legacyClears) {
            adminSetInviteCode(owner.teamId, request.memberId, owner.inviteCode)
            assertTrue(
                "The emulator admin write must set the invite code",
                adminFields(owner.teamId, request.memberId).has("inviteCode"),
            )
            action()
            assertFalse(label, adminFields(owner.teamId, request.memberId).has("inviteCode"))
        }
    }

    @Test
    fun joinRequestNeedsOwnerApproval() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Approval", "Anna")
        val request = ben.repo.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)
        val mail = "pending-${UUID.randomUUID()}@example.test"
        assertEquals(mail, ben.repo.linkEmail(mail, "secret-1"))

        // Waiting: the requester gets no members or jobs, and the owner sees the request.
        assertTrue(ben.repo.sync().members.isEmpty())
        assertTrue(ben.repo.observeJobs(owner.teamId).first().isEmpty())
        val pendingRow = anna.repo.refreshOverview().single { it.id == request.memberId }
        assertEquals(TeamMemberStatus.PENDING, pendingRow.status)

        // Declined: the waiting phone clears the request and reports REQUEST_DECLINED.
        anna.repo.declineMember(request.memberId)
        expect(TeamError.REQUEST_DECLINED) { ben.repo.sync() }
        assertNull(ben.store.load())

        // The declined account keeps its email. Asking again uses the same user id, and a new
        // phone can sign in while the new request waits.
        val again = ben.repo.joinTeam(owner.inviteCode, "Ben")
        assertTrue(again.pending)
        assertEquals(request.memberId, again.memberId)
        assertEquals(mail, again.email)
        val newPhone = phone()
        val restoredPending = newPhone.repo.signInWithEmail(mail, "secret-1")
        assertTrue(restoredPending.pending)

        // The owner accepts: both phones become normal members.
        anna.repo.acceptMember(again.memberId)
        assertEquals(TeamMemberStatus.ACTIVE, anna.repo.refreshOverview().single { it.id == again.memberId }.status)
        ben.repo.sync()
        newPhone.repo.sync()
        assertFalse(ben.store.load()!!.pending)
        assertFalse(newPhone.store.load()!!.pending)
        assertEquals(setOf("Anna", "Ben"), ben.repo.refreshOverview().map { it.name }.toSet())

        // The accepted member gets an assigned job; the old unassigned job stays on the owner phone.
        anna.repo.job(title = "Owner only")
        val assigned = anna.repo.job(again.memberId, title = "After approval")
        anna.repo.sync()
        ben.repo.sync()
        assertEquals(listOf("After approval"), ben.repo.observeJobs(owner.teamId).first().map { it.title })
        assertNotNull(assigned)
    }

    @Test
    fun workerDaysOffReachTheOwnerAndRemovalLeavesBothPhones() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Days off", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val secondDay = day + 1

        // Ben marks two days off offline; marking the same day again adds no row.
        ben.repo.markDayOff(day)
        ben.repo.markDayOff(secondDay)
        ben.repo.markDayOff(day)
        assertEquals(2, ben.repo.unsyncedCount())
        ben.repo.sync()
        assertEquals(0, ben.repo.unsyncedCount())
        anna.repo.sync()
        assertEquals(setOf(day, secondDay), anna.repo.observeDaysOff(owner.teamId).first().map { it.workDate }.toSet())

        // Ben removes one day off; the removal reaches the owner and stays on Ben's phone.
        ben.repo.unmarkDayOff(day)
        ben.repo.sync()
        anna.repo.sync()
        assertEquals(listOf(secondDay), anna.repo.observeDaysOff(owner.teamId).first().map { it.workDate })
        assertEquals(listOf(secondDay), ben.repo.observeDaysOff(owner.teamId).first().map { it.workDate })
        assertEquals(worker.memberId, anna.repo.observeDaysOff(owner.teamId).first().single().memberId)
        assertNotNull(ben.dao.getTeamDayOff(dayOffId(worker.memberId, day), owner.teamId))

        // The owner cannot mark a day off (workers only).
        expect(TeamError.FORBIDDEN) { anna.repo.markDayOff(secondDay + 1) }
    }

    @Test
    fun ownerDeletesTeamData_andEveryPhoneClearsTheSharedCopy() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Erase", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val mail = "anna-${UUID.randomUUID()}@example.test"
        assertEquals(mail, anna.repo.linkEmail(mail, "secret-1"))

        // Shared records, including a job the owner removes (a tombstone with a client phone).
        val removed = anna.repo.saveJob(
            null, "Removed job", "", "1 Main Street", day, "GBP",
            assignedUids = listOf(worker.memberId), contactName = "Jane", contactPhone = "+441234",
        )
        val live = anna.repo.job(worker.memberId, title = "Live job")
        anna.repo.sync()
        ben.repo.sync()
        anna.repo.deleteJob(removed)
        anna.repo.sync()
        ben.repo.sync()
        ben.repo.saveEntry(null, live, day, 60, 0, "Done")
        ben.repo.recordPayment(live, 5_000)
        ben.repo.markDayOff(day)
        ben.repo.sync()
        anna.repo.sync()
        assertEquals(1, anna.dao.getAllTeamJobs(owner.teamId).count { it.deleted })

        // A worker cannot delete the team.
        expect(TeamError.FORBIDDEN) { ben.repo.deleteTeam() }
        assertNotNull(ben.store.load())

        // The owner deletes the team and all its data in Firestore; the owner phone clears too.
        anna.repo.deleteTeam()
        assertNull(anna.store.load())
        assertTrue(anna.dao.getAllTeamJobs(owner.teamId).isEmpty())
        assertTrue(anna.dao.getAllTeamEntries(owner.teamId).isEmpty())
        assertTrue(anna.dao.getAllTeamPayments(owner.teamId).isEmpty())
        assertTrue(anna.dao.getAllTeamDaysOff(owner.teamId).isEmpty())

        // The worker's next sync finds no team and clears the shared copy on the worker phone.
        expect(TeamError.UNAUTHORIZED) { ben.repo.sync() }
        assertNull(ben.store.load())
        assertTrue(ben.dao.getAllTeamJobs(worker.teamId).isEmpty())
        assertTrue(ben.dao.getAllTeamEntries(worker.teamId).isEmpty())
        assertTrue(ben.dao.getAllTeamPayments(worker.teamId).isEmpty())
        assertTrue(ben.dao.getAllTeamDaysOff(worker.teamId).isEmpty())

        // The old invite code no longer resolves the team, and the removed team pointer gives
        // NO_TEAM on email sign-in. The owner's linked account still creates a new team.
        expect(TeamError.INVITE_INVALID) { phone().repo.joinTeam(owner.inviteCode, "Late") }
        expect(TeamError.NO_TEAM) { phone().repo.signInWithEmail(mail, "secret-1") }
        val next = anna.repo.createTeam("Next", "Anna")
        assertEquals(mail, next.email)
        assertTrue(next.teamId != owner.teamId)
        anna.repo.sync()
        assertEquals(listOf("Anna"), anna.repo.refreshOverview().map { it.name })
    }

    @Test
    fun accountDeletionRemovesTeamOrMembershipAndSignIn() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Erase Account", "Anna")
        val worker = joinApproved(anna, ben, owner.inviteCode, "Ben")
        val ownerMail = "anna-${UUID.randomUUID()}@example.test"
        val workerMail = "ben-${UUID.randomUUID()}@example.test"
        assertEquals(ownerMail, anna.repo.linkEmail(ownerMail, "secret-1"))
        assertEquals(workerMail, ben.repo.linkEmail(workerMail, "secret-2"))
        val job = anna.repo.job(worker.memberId, title = "Shared job")
        anna.repo.sync()
        ben.repo.sync()
        ben.repo.saveEntry(null, job, day, 60, 0, "Done")
        ben.repo.recordPayment(job, 5_000)
        ben.repo.sync()
        anna.repo.sync()

        // A wrong password changes nothing on the server or on the phone.
        expect(TeamError.BAD_CREDENTIALS) { ben.repo.deleteAccount("wrong") }
        assertNotNull(ben.store.load())
        anna.repo.sync()
        assertEquals(listOf("Anna", "Ben"), anna.repo.refreshOverview().map { it.name }.sorted())

        // The worker's account, membership and sign-in go; the team and its data stay.
        ben.repo.deleteAccount("secret-2")
        assertNull(ben.store.load())
        assertTrue(ben.dao.getAllTeamJobs(worker.teamId).isEmpty())
        anna.repo.sync()
        assertEquals(listOf("Anna"), anna.repo.refreshOverview().map { it.name })
        expect(TeamError.BAD_CREDENTIALS) { phone().repo.signInWithEmail(workerMail, "secret-2") }

        // The owner's account and the whole team go, including the invite code and sign-in.
        expect(TeamError.BAD_CREDENTIALS) { anna.repo.deleteAccount("wrong") }
        assertNotNull(anna.store.load())
        anna.repo.deleteAccount("secret-1")
        assertNull(anna.store.load())
        assertTrue(anna.dao.getAllTeamJobs(owner.teamId).isEmpty())
        expect(TeamError.INVITE_INVALID) { phone().repo.joinTeam(owner.inviteCode, "Late") }
        expect(TeamError.BAD_CREDENTIALS) { phone().repo.signInWithEmail(ownerMail, "secret-1") }

        // An anonymous account (no linked email) deletes the same way, without a password.
        val cara = phone()
        val anonTeam = cara.repo.createTeam("Solo", "Cara")
        cara.repo.deleteAccount(null)
        assertNull(cara.store.load())
        expect(TeamError.INVITE_INVALID) { phone().repo.joinTeam(anonTeam.inviteCode, "Late") }
    }

    @Test
    fun pendingAndTeamlessAccountDeletion() = runBlocking<Unit> {
        val anna = phone()
        val ben = phone()
        val owner = anna.repo.createTeam("Teamless", "Anna")
        val ownerMail = "anna-${UUID.randomUUID()}@example.test"
        assertEquals(ownerMail, anna.repo.linkEmail(ownerMail, "secret-1"))
        val request = ben.repo.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)

        // A pending requester deletes the account: the request and sign-in go, the team stays.
        ben.repo.deleteAccount(null)
        assertNull(ben.store.load())
        anna.repo.sync()
        assertEquals(listOf("Anna"), anna.repo.refreshOverview().map { it.name })
        val cara = phone()
        val second = cara.repo.joinTeam(owner.inviteCode, "Cara")
        assertTrue(second.pending)
        anna.repo.acceptMember(second.memberId)
        cara.repo.sync()
        assertEquals(listOf("Anna", "Cara"), anna.repo.refreshOverview().map { it.name }.sorted())

        // The owner deletes the team; the email account has no team now and can delete itself.
        anna.repo.deleteTeam()
        assertNull(anna.store.load())
        assertEquals(ownerMail, anna.repo.teamlessEmail.value)
        expect(TeamError.BAD_CREDENTIALS) { anna.repo.deleteAccount("wrong") }
        assertEquals(ownerMail, anna.repo.teamlessEmail.value)
        anna.repo.deleteAccount("secret-1")
        assertNull(anna.repo.teamlessEmail.value)
        expect(TeamError.BAD_CREDENTIALS) { phone().repo.signInWithEmail(ownerMail, "secret-1") }

        // An email sign-in that finds no team remembers the account, so it can delete itself.
        val dora = phone()
        val doraMail = "dora-${UUID.randomUUID()}@example.test"
        dora.repo.createTeam("Dora team", "Dora")
        assertEquals(doraMail, dora.repo.linkEmail(doraMail, "secret-4"))
        dora.repo.deleteTeam()
        val newPhone = phone()
        expect(TeamError.NO_TEAM) { newPhone.repo.signInWithEmail(doraMail, "secret-4") }
        assertEquals(doraMail, newPhone.repo.teamlessEmail.value)
        newPhone.repo.deleteAccount("secret-4")
        assertNull(newPhone.repo.teamlessEmail.value)
        expect(TeamError.BAD_CREDENTIALS) { phone().repo.signInWithEmail(doraMail, "secret-4") }
    }

    @Test
    fun aRejectedKeyOrClosedRulesNeverDeleteTeamDataOnThePhone() = runBlocking<Unit> {
        val anna = phone()
        val owner = anna.repo.createTeam("Safe", "Anna")
        val job = anna.repo.job(title = "Not synced yet")

        // Google rejects the API key (wrong, deleted or restricted key).
        var status = 400
        var body = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toInt()
                        }
                        repeat(length) { input.read() }
                        val head = "HTTP/1.1 $status Error\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply { write((head + body).toByteArray()); flush() }
                    }
                }
            }
        }
        try {
            val broken = "http://127.0.0.1:${server.localPort}"
            TeamBackends.override = { FirebaseTeamApi(PROJECT, "bad", it, endpoints.copy(token = broken)) }
            expect(TeamError.SERVER) { anna.repo.sync() }
            assertNotNull(anna.store.load())

            status = 403
            body = """{"error":{"code":403,"message":"Requests from this Android client application are blocked.","status":"PERMISSION_DENIED"}}"""
            expect(TeamError.SERVER) { anna.repo.sync() }
            assertNotNull(anna.store.load())

            // Rules that are missing or closed answer 403 to every request, also to the own member document.
            body = """{"error":{"code":403,"message":"Missing or insufficient permissions.","status":"PERMISSION_DENIED"}}"""
            TeamBackends.override = { FirebaseTeamApi(PROJECT, "fake-key", it, endpoints.copy(firestore = broken)) }
            expect(TeamError.FORBIDDEN) { anna.repo.sync() }
            assertNotNull(anna.store.load())
            assertTrue(anna.dao.getTeamJob(job, owner.teamId)!!.dirty)
        } finally {
            server.close()
        }
    }

    /** Reads the fields of a document through the emulator admin token (rules bypassed). */
    private fun adminFields(teamId: String, memberId: String): JSONObject {
        val host = System.getenv("FIRESTORE_EMULATOR_HOST")
        val url = URL("http://$host/v1/projects/$PROJECT/databases/(default)/documents/teams/$teamId/members/$memberId")
        val connection = url.openConnection() as HttpURLConnection
        connection.setRequestProperty("Authorization", "Bearer owner")
        val text = connection.inputStream.bufferedReader().readText()
        return JSONObject(text).optJSONObject("fields") ?: JSONObject()
    }

    /** Writes inviteCode to a member document, as an older app version did (rules bypassed). */
    private fun adminSetInviteCode(teamId: String, memberId: String, code: String) {
        val host = System.getenv("FIRESTORE_EMULATOR_HOST")
        val url = URL("http://$host/v1/projects/$PROJECT/databases/(default)/documents:commit")
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        val name = "projects/$PROJECT/databases/(default)/documents/teams/$teamId/members/$memberId"
        val body = "{\"writes\":[{\"update\":{\"name\":\"$name\",\"fields\":{\"inviteCode\":{\"stringValue\":\"$code\"}}},\"updateMask\":{\"fieldPaths\":[\"inviteCode\"]}}]}"
        connection.outputStream.use { it.write(body.toByteArray()) }
        val status = connection.responseCode
        if (status != 200) throw AssertionError("Emulator admin write failed: HTTP $status")
    }

    private companion object {
        const val PROJECT = "demo-worklog"
    }
}
