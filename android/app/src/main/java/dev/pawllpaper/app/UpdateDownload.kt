package dev.pawllpaper.app

import androidx.compose.runtime.*
import dev.pawllpaper.core.storage.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class UpdateDownload(private val scope: CoroutineScope, private val history: TransferHistory) {
    var available by mutableStateOf<GitHubUpdate?>(null)
    var progress by mutableStateOf<Float?>(null)
        private set
    var file by mutableStateOf<File?>(null)
        private set
    var message by mutableIntStateOf(0)
        private set
    private var job: Job? = null

    fun start(updater: GitHubUpdates, update: GitHubUpdate) = runDownload(updater, update)

    fun retry(updater: GitHubUpdates) = runDownload(updater, null)

    private fun runDownload(updater: GitHubUpdates, update: GitHubUpdate?) {
        if (progress != null) return
        progress = 0f
        message = 0
        file = null
        val activity = history.start(TransferKind.Update, detail = update?.version.orEmpty())
        job = scope.launch {
            try {
                val target = update ?: (updater.check() as? UpdateCheck.Available)?.update
                    ?: error("No compatible update is available")
                available = target
                file = updater.download(target) { progress = it }
                message = R.string.activity_download_complete
                history.finish(activity, TransferResult.Complete, target.version)
            } catch (cancelled: CancellationException) {
                history.finish(activity, TransferResult.Cancelled)
                message = R.string.activity_cancelled
                throw cancelled
            } catch (_: IncompatibleUpdate) {
                history.finish(activity, TransferResult.Failed)
                message = R.string.updates_incompatible
            } catch (_: Exception) {
                history.finish(activity, TransferResult.Failed)
                message = R.string.updates_download_failed
            } finally {
                progress = null
            }
        }
    }

    fun cancel() { job?.cancel() }
}
