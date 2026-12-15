package com.nursestore.inventory

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.io.IOException
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object ExpiryReminderPrefs {
    private const val PREFS_NAME = "nursing_expiry_reminder_prefs"
    private const val KEY_ENABLED = "expiry_reminders_enabled"
    private const val KEY_WINDOW_DAYS = "expiry_reminders_window_days"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun windowDays(context: Context): Int {
        val saved = prefs(context).getInt(KEY_WINDOW_DAYS, DEFAULT_EXPIRY_WINDOW_DAYS)
        return if (saved in EXPIRY_REMINDER_WINDOWS) saved else DEFAULT_EXPIRY_WINDOW_DAYS
    }

    fun setWindowDays(context: Context, days: Int) {
        val valid = if (days in EXPIRY_REMINDER_WINDOWS) days else DEFAULT_EXPIRY_WINDOW_DAYS
        prefs(context).edit().putInt(KEY_WINDOW_DAYS, valid).apply()
    }
}

object ExpiryReminderScheduler {
    const val UNIQUE_WORK_NAME = "daily_expiry_reminder"

    fun scheduleDaily(context: Context) {
        val initialDelayMs = delayMillisUntilNext8Am(ZonedDateTime.now())
        val request = PeriodicWorkRequestBuilder<ExpiryReminderWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    fun syncSchedule(context: Context) {
        if (ExpiryReminderPrefs.isEnabled(context)) {
            scheduleDaily(context)
        } else {
            cancel(context)
        }
    }
}

class ExpiryReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) return Result.success()
        if (!ExpiryReminderPrefs.isEnabled(applicationContext)) return Result.success()
        if (!NotificationHelper.hasNotificationPermission(applicationContext)) return Result.success()

        val db = FirebaseFirestore.getInstance(
            applicationContext.getString(R.string.firestore_database_id)
        )
        val windowDays = ExpiryReminderPrefs.windowDays(applicationContext)
        val today = LocalDate.now()

        return try {
            val pointerSnap = db.collection("user_clinics")
                .document(uid)
                .collection("clinics")
                .get()
                .await()

            val clinicIds = pointerSnap.documents
                .mapNotNull { doc ->
                    (doc.getString("clinicId")?.takeIf { it.isNotBlank() } ?: doc.id)
                        .takeIf { it.isNotBlank() }
                }
                .distinct()

            for (clinicId in clinicIds) {
                val clinicSnap = try {
                    db.collection("clinics").document(clinicId).get().await()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        e.code == FirebaseFirestoreException.Code.NOT_FOUND
                    ) {
                        continue
                    }
                    throw e
                }
                if (!clinicSnap.exists()) continue

                val clinicName = clinicSnap.getString("name").orEmpty().trim()
                val batchSnap = try {
                    db.collection("clinics")
                        .document(clinicId)
                        .collection("inventory_batches")
                        .whereArrayContains("memberUids", uid)
                        .get()
                        .await()
                } catch (e: FirebaseFirestoreException) {
                    if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        e.code == FirebaseFirestoreException.Code.NOT_FOUND
                    ) {
                        continue
                    }
                    throw e
                }

                val batches = batchSnap.toObjects(
                    InventoryBatch::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
                val counts = countExpiringBatches(
                    batches = batches,
                    today = today,
                    windowDays = windowDays,
                )
                if (counts.total > 0) {
                    NotificationHelper.notifyExpiry(
                        context = applicationContext,
                        clinicName = clinicName,
                        soonCount = counts.soonCount,
                        expiredCount = counts.expiredCount,
                        windowDays = windowDays,
                    )
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // runAttemptCount is 0-indexed: attempts 0 and 1 retry, attempt 2 gives up (3 attempts max).
            if (isRetryableNetworkError(e) && runAttemptCount < MAX_ATTEMPTS - 1) {
                Result.retry()
            } else {
                Result.success()
            }
        }
    }

    private fun isRetryableNetworkError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is IOException || current is FirebaseNetworkException) return true
            if (current is FirebaseFirestoreException) {
                return current.code in setOf(
                    FirebaseFirestoreException.Code.UNAVAILABLE,
                    FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                    FirebaseFirestoreException.Code.ABORTED,
                    FirebaseFirestoreException.Code.INTERNAL,
                    FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                    FirebaseFirestoreException.Code.UNKNOWN,
                )
            }
            current = current.cause
        }
        return false
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
    }
}
