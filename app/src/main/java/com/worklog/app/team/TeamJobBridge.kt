package com.worklog.app.team

import androidx.room.withTransaction
import com.worklog.app.data.database.JobEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.domain.model.JobStatus
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/** What the worker needs to know on top of the owner's own job record. */
data class TeamJobDetails(
    /** Minutes from midnight, or -1 when not set. */
    val startMinute: Int = -1,
    val endMinute: Int = -1,
    val amountToCollectMinor: Long = 0,
)

/**
 * Connects the owner's own jobs with the shared team jobs. The owner works only in the normal
 * Jobs screens: a job with a team member on it is sent to that person's phone, and the worker's
 * Start and Finish change the status of the owner's job. Prices, notes, invoices and the split
 * of the money stay on the owner's phone.
 */
class TeamJobBridge(
    private val database: WorkLogDatabase,
    private val team: TeamRepository,
) {
    private val dao = database.workLogDao()

    private suspend fun ownerSession(): TeamSession? =
        if (team.hasSession()) team.session.first()?.takeIf { it.isOwner } else null

    /**
     * Keeps one colleague record for every team member with an account. A colleague with the same
     * name who was added by hand before is used again, so the earnings history stays together.
     */
    suspend fun linkMembers(members: List<TeamMemberDto>) {
        val session = ownerSession() ?: return
        // The owner is always in a complete list. Never unlink people because of a partial one.
        if (members.none { it.id == session.memberId }) return
        // People who only asked to join are not colleagues yet. They are linked after the owner accepts them.
        val others = members.filter { it.id != session.memberId && it.status != TeamMemberStatus.PENDING }
        database.withTransaction {
            val now = System.currentTimeMillis()
            val ids = others.map { it.id }.toSet()
            dao.getAllWorkers().filter { it.teamUid.isNotEmpty() && it.teamUid !in ids }.forEach {
                dao.updateWorker(it.copy(teamUid = "", updatedAt = now))
            }
            for (member in others) {
                val workers = dao.getAllWorkers()
                if (workers.any { it.teamUid == member.id }) continue
                val sameName = workers.firstOrNull {
                    !it.isOwner && !it.archived && it.teamUid.isEmpty() && it.name.trim().equals(member.name.trim(), ignoreCase = true)
                }
                if (sameName != null) {
                    dao.updateWorker(sameName.copy(teamUid = member.id, updatedAt = now))
                } else {
                    dao.insertWorker(WorkerEntity(name = member.name.trim(), teamUid = member.id, createdAt = now, updatedAt = now))
                }
            }
        }
    }

    /**
     * Sends one of the owner's jobs to the team, or updates it there. [details] is null when the
     * times and the amount to collect did not change. Returns true when something must be synced.
     */
    suspend fun publish(jobId: Long, details: TeamJobDetails? = null): Boolean {
        val session = ownerSession() ?: return false
        return database.withTransaction {
            val job = dao.getJob(jobId) ?: return@withTransaction false
            val shared = job.teamJobId?.let { dao.getTeamJob(it, session.teamId) }?.takeIf { !it.deleted }
            val people = dao.getJobWorkers(jobId).mapNotNull { row -> row.workerId?.let { dao.getWorker(it) } }
            val uids = people.map { it.teamUid }.filter { it.isNotEmpty() }
            if (shared == null && (uids.isEmpty() || !job.isOpen())) return@withTransaction false
            val client = job.clientId?.let { dao.getClient(it) }
            val title = job.description.trim().lineSequence().first().trim().take(MAX_TITLE)
            val id = team.saveJob(
                jobId = shared?.id,
                title = title,
                description = job.description.trim().takeIf { it != title }.orEmpty().take(MAX_DESCRIPTION),
                address = job.address.take(MAX_ADDRESS),
                workDate = job.jobDate,
                currency = job.currency,
                assignedUids = uids,
                startMinute = details?.startMinute ?: shared?.startMinute ?: -1,
                endMinute = details?.endMinute ?: shared?.endMinute ?: -1,
                contactName = client?.let { it.contactPerson.ifBlank { it.name } }.orEmpty().trim().take(MAX_CONTACT),
                contactPhone = client?.phone.orEmpty().trim().take(MAX_PHONE),
                amountToCollectMinor = details?.amountToCollectMinor ?: shared?.amountToCollectMinor ?: 0L,
                status = teamStatusOf(job.status),
            )
            if (job.teamJobId != id) dao.updateJob(job.copy(teamJobId = id))
            true
        }
    }

    /** Ids of the shared copies, to find the ones whose own job is deleted by the next change. */
    suspend fun linkedIds(): Set<String> = dao.getTeamLinkedJobs().mapNotNull { it.teamJobId }.toSet()

    /** Takes jobs back from the workers when the owner deleted them. */
    suspend fun removeOrphans(before: Set<String>): Boolean {
        val gone = before - linkedIds()
        if (gone.isEmpty()) return false
        val session = ownerSession() ?: return false
        gone.filter { dao.getTeamJob(it, session.teamId) != null }.forEach { team.deleteJob(it) }
        return true
    }

    /**
     * Runs after each sync of the owner's phone: new members, the status from the workers, and
     * jobs that are not sent yet (for example the next visit of a repeating job). Returns true
     * when there are new changes to sync.
     */
    suspend fun afterSync(members: List<TeamMemberDto>, today: Long = LocalDate.now().toEpochDay()): Boolean {
        val session = ownerSession() ?: return false
        linkMembers(members)
        for (job in dao.getTeamLinkedJobs()) {
            val shared = dao.getTeamJob(job.teamJobId ?: continue, session.teamId) ?: continue
            val next = when {
                shared.deleted || !job.isOpen() -> null
                shared.status == TeamJobStatus.DONE -> JobStatus.COMPLETED
                shared.status == TeamJobStatus.STARTED -> JobStatus.IN_PROGRESS
                else -> null
            }
            if (next != null && next.name != job.status) {
                dao.updateJob(job.copy(status = next.name, updatedAt = System.currentTimeMillis()))
            }
        }
        var changed = false
        for (job in dao.getOpenUnsharedJobs(today)) if (publish(job.id)) changed = true
        return changed
    }

    private fun JobEntity.isOpen() = status == JobStatus.SCHEDULED.name || status == JobStatus.IN_PROGRESS.name

    private fun teamStatusOf(status: String): String = when (status) {
        JobStatus.IN_PROGRESS.name -> TeamJobStatus.STARTED
        JobStatus.COMPLETED.name -> TeamJobStatus.DONE
        JobStatus.CANCELLED.name -> TeamJobStatus.CANCELLED
        else -> TeamJobStatus.PLANNED
    }

    private companion object {
        const val MAX_TITLE = 200
        const val MAX_DESCRIPTION = 4000
        const val MAX_ADDRESS = 500
        const val MAX_CONTACT = 80
        const val MAX_PHONE = 40
    }
}
