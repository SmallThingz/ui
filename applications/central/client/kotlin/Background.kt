package smallthingz.central.bridge

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.os.UserManager
import android.os.Handler
import android.os.Looper
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

/** Implement on the host Application. Resolve the current grant from durable
 * storage on every invocation. No foreground prompts or UI references. */
interface BackgroundMail {
    fun runBounded(grant: UUID, stopped: () -> Boolean): Outcome
}

class MailJob : JobService() {
    companion object {
        fun schedule(context: Context, reservedId: Int, grant: UUID): Boolean {
            val info = JobInfo.Builder(reservedId, ComponentName(context, MailJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(30 * 60 * 1000L)
                .setExtras(PersistableBundle().apply { putString("grant", grant.toString()) })
                .build()
            return checkNotNull(context.getSystemService(JobScheduler::class.java)).schedule(info) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(context: Context, reservedId: Int) =
            checkNotNull(context.getSystemService(JobScheduler::class.java)).cancel(reservedId)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val tasks = mutableMapOf<Int, FutureTask<Unit>>()

    override fun onStartJob(params: JobParameters): Boolean {
        val host = application as? BackgroundMail ?: return false
        val grant = runCatching { UUID.fromString(params.extras.getString("grant")) }.getOrNull()
            ?: return false
        val id = params.jobId
        lateinit var task: FutureTask<Unit>
        task = FutureTask<Unit> {
            var retry = false
            try {
                if (getSystemService(UserManager::class.java)?.isUserUnlocked == true) {
                    val outcome = host.runBounded(grant) { task.isCancelled || Thread.currentThread().isInterrupted }
                    retry = outcome == Outcome.RETRY || outcome == Outcome.MORE
                } else retry = true
            } catch (_: java.io.IOException) {
                retry = true
            } finally {
                main.post {
                    if (tasks[id] === task) {
                        tasks.remove(id)
                        jobFinished(params, retry)
                    }
                }
            }
            Unit
        }
        tasks.put(id, task)?.cancel(true)
        executor.execute(task)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.remove(params.jobId)?.cancel(true)
        return true
    }

    override fun onDestroy() {
        tasks.values.forEach { it.cancel(true) }
        tasks.clear()
        executor.shutdownNow()
        super.onDestroy()
    }
}
