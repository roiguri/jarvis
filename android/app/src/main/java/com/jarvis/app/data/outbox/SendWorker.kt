package com.jarvis.app.data.outbox

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters

/**
 * The WorkManager shell around [MessageSender]. Thin by design: the logic — and the tests —
 * live in the sender; this only maps a [SendOutcome] to a WorkManager [Result].
 */
class SendWorker(
    context: Context,
    params: WorkerParameters,
    private val sender: MessageSender,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val clientMsgId = inputData.getString(KEY_CLIENT_MSG_ID) ?: return Result.failure()
        val clientTs = inputData.getString(KEY_CLIENT_TS) ?: return Result.failure()
        val text = inputData.getString(KEY_TEXT) ?: return Result.failure()

        return when (sender.send(clientMsgId, clientTs, text)) {
            // The outcome is on the row now (SENT or FAILED); the work is done either way.
            SendOutcome.Sent, SendOutcome.Rejected -> Result.success()
            // No answer yet — WorkManager backs off and retries; the row stays QUEUED.
            SendOutcome.Deferred -> Result.retry()
        }
    }

    companion object {
        const val KEY_CLIENT_MSG_ID = "client_msg_id"
        const val KEY_CLIENT_TS = "client_ts"
        const val KEY_TEXT = "text"
    }
}

/**
 * Hands [SendWorker] its [MessageSender], which the framework's default factory cannot —
 * the worker takes a constructor dependency. Registered on the WorkManager configuration
 * in [com.jarvis.app.JarvisApplication].
 */
class SendWorkerFactory(private val sender: MessageSender) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        SendWorker::class.java.name -> SendWorker(appContext, workerParameters, sender)
        else -> null // let the default factory handle anything else
    }
}
