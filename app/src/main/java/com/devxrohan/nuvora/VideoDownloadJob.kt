package com.devxrohan.nuvora

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VideoDownloadJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = mutableMapOf<JobParameters, Job>()
    private val queue by lazy { DownloadQueue.get(this) }

    override fun onStartJob(params: JobParameters): Boolean {
        jobs[params] = scope.launch {
            val retry = try {
                queue.withSlot {
                    val network = if (Build.VERSION.SDK_INT >= 28) params.network else null
                    queue.transfer(params.jobId, network)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("Nuvora", "Download job could not update its state", error)
                true
            }
            jobs.remove(params)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
