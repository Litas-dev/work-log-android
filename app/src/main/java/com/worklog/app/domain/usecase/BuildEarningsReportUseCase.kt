package com.worklog.app.domain.usecase

import com.worklog.app.domain.model.ClientEarningTotal
import com.worklog.app.domain.model.DateRange
import com.worklog.app.domain.model.EarningsReport
import com.worklog.app.domain.model.JobEarningTotal
import com.worklog.app.domain.model.MonthEarningTotal
import com.worklog.app.domain.model.WorkerEarningTotal
import java.time.LocalDate

/**
 * Pure report builder. Only completed jobs inside the selected date range enter the report.
 * Worker shares come from immutable per-job snapshots, never from current default percentages.
 */
object BuildEarningsReportUseCase {

    fun build(
        range: DateRange,
        jobs: List<com.worklog.app.domain.model.JobItem>,
        currency: String,
        mileageRateMinor: Long = 0L,
        distanceUnit: String = "MI",
    ): EarningsReport {
        val included = jobs.filter { it.job.status == com.worklog.app.domain.model.JobStatus.COMPLETED.name && it.job.jobDate in range }
            .sortedByDescending { it.job.jobDate }

        val workerMap = LinkedHashMap<String, MutableWorker>()
        val clientMap = LinkedHashMap<String, Long>()
        val monthMap = LinkedHashMap<Int, Long>()

        var myTotal = 0L
        var colleagueTotal = 0L
        var generated = 0L

        for (item in included) {
            generated += item.job.totalMinor
            val clientKey = item.job.clientId?.toString() ?: "none"
            clientMap[clientKey] = (clientMap[clientKey] ?: 0L) + item.job.totalMinor
            val date = LocalDate.ofEpochDay(item.job.jobDate)
            val monthKey = date.year * 100 + date.monthValue
            monthMap[monthKey] = (monthMap[monthKey] ?: 0L) + item.job.totalMinor

            for (w in item.workers) {
                val key = if (w.workerId != null) "w:${w.workerId}" else if (w.isOwner) "owner" else "n:${w.workerName.lowercase()}"
                val entry = workerMap.getOrPut(key) {
                    MutableWorker(key, w.workerName, w.isOwner, 0L, 0)
                }
                // Jobs are newest first, so the first snapshot name is the most recent one.
                entry.totalMinor += w.earningsMinor
                entry.jobCount += 1
                if (w.isOwner) myTotal += w.earningsMinor else colleagueTotal += w.earningsMinor
            }
        }

        val workers = workerMap.values
            .sortedWith(compareByDescending<MutableWorker> { it.isOwner }.thenByDescending { it.totalMinor }.thenBy { it.name.lowercase() })
            .map { WorkerEarningTotal(it.key, it.name, it.isOwner, it.totalMinor, it.jobCount) }

        val byClient = clientMap.map { (key, value) ->
            val clientId = key.toLongOrNull()
            val name = included.firstOrNull { it.job.clientId?.toString() == key }?.client?.name?.takeIf { it.isNotBlank() }
                ?: "--"
            ClientEarningTotal(clientId, name, value)
        }.sortedByDescending { it.totalMinor }

        val byMonth = monthMap.map { (key, value) -> MonthEarningTotal(key / 100, key % 100, value) }
            .sortedWith(compareByDescending<MonthEarningTotal> { it.year }.thenByDescending { it.month })

        val byJob = included.map { item ->
            JobEarningTotal(
                jobId = item.job.id,
                jobDateEpochDay = item.job.jobDate,
                clientName = item.client?.name ?: "--",
                description = item.job.description,
                totalMinor = item.job.totalMinor,
                myEarningsMinor = item.workers.filter { it.isOwner }.sumOf { it.earningsMinor },
            )
        }

        // Rounded to 0.1 so adding up many small trips does not show long decimals.
        val distance = Math.round(included.sumOf { it.job.distance.coerceAtLeast(0.0) } * 10.0) / 10.0
        return EarningsReport(
            range = range,
            currency = currency,
            jobsCount = included.size,
            totalGeneratedMinor = generated,
            myEarningsMinor = myTotal,
            colleagueEarningsMinor = colleagueTotal,
            workers = workers,
            byClient = byClient,
            byMonth = byMonth,
            byJob = byJob,
            vatMinor = included.sumOf { it.job.vatMinor },
            distance = distance,
            distanceUnit = distanceUnit,
            mileageAllowanceMinor = com.worklog.app.domain.calculator.FinancialCalculator.mileageAllowanceMinor(distance, mileageRateMinor),
        )
    }

    private data class MutableWorker(
        val key: String,
        val name: String,
        val isOwner: Boolean,
        var totalMinor: Long,
        var jobCount: Int,
    )
}
