package com.jarvis.app.data.outbox

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * The durable send queue.
 *
 * An enqueued send survives the app being killed and runs when there is a network — which
 * is what makes an offline send *queue* rather than fail (architecture §4). The CONNECTED
 * constraint holds the work, and the cache row sits at QUEUED until it runs.
 *
 * Unique work per `client_msg_id`: enqueuing the same send twice does not double it (KEEP),
 * and a manual retry replaces the finished attempt with a fresh one (REPLACE). Either way
 * the id is the same, so the hub reconciles a replay onto one row.
 */
class Outbox(private val workManager: WorkManager) {

    /** Queue a send. [replace] on a manual retry, so the finished attempt is superseded. */
    fun enqueue(clientMsgId: String, clientTs: String, text: String, replace: Boolean = false) {
        workManager.enqueueUniqueWork(
            uniqueName(clientMsgId),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            buildRequest(clientMsgId, clientTs, text),
        )
    }

    companion object {
        private const val WORK_PREFIX = "send-"

        fun uniqueName(clientMsgId: String): String = WORK_PREFIX + clientMsgId

        /**
         * The send request, split out so its constraint and payload can be asserted without a
         * running WorkManager — the CONNECTED constraint is what defers an offline send.
         */
        fun buildRequest(clientMsgId: String, clientTs: String, text: String): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<SendWorker>()
                .setInputData(
                    workDataOf(
                        SendWorker.KEY_CLIENT_MSG_ID to clientMsgId,
                        SendWorker.KEY_CLIENT_TS to clientTs,
                        SendWorker.KEY_TEXT to text,
                    ),
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
                .build()
    }
}
