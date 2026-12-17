package com.example

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

import kotlinx.coroutines.launch

/**
 * Manifest-registered BroadcastReceiver for ACTION_DOWNLOAD_COMPLETE.
 *
 * Ensures that if the application was backgrounded or killed while downloading
 * a larger APK release, the completion event is still received by the OS,
 * verifying the downloaded APK asynchronously and triggering the FileProvider installation intent.
 */
class DownloadCompleteReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return

        if (intent.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
            val appContext = context.applicationContext ?: context
            val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (!ApkDownloader.isExpectedDownloadId(appContext, downloadId)) {
                Log.d("DownloadCompleteReceiver", "Ignoring unrequested ACTION_DOWNLOAD_COMPLETE for download ID: $downloadId")
                return
            }
            Log.i("DownloadCompleteReceiver", "Verified ACTION_DOWNLOAD_COMPLETE for download ID: $downloadId")
            val pendingResult = goAsync()
            ApkDownloader.downloaderScope.launch {
                try {
                    ApkDownloader.handleExternalDownloadComplete(appContext, downloadId)
                } finally {
                    try {
                        pendingResult.finish()
                    } catch (e: Exception) {
                        Log.w("DownloadCompleteReceiver", "Error finishing pending result", e)
                    }
                }
            }
        }
    }
}
