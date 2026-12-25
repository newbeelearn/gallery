// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
package com.google.mlkit.genai.common

object FeatureStatus {
  const val UNAVAILABLE = 0
  const val DOWNLOADABLE = 1
  const val DOWNLOADING = 2
  const val AVAILABLE = 3
}

sealed class DownloadStatus {
  data class DownloadStarted(val bytesToDownload: Long) : DownloadStatus()

  data class DownloadProgress(val totalBytesDownloaded: Long) : DownloadStatus()

  data class DownloadFailed(val e: GenAiException) : DownloadStatus()

  data object DownloadCompleted : DownloadStatus()
}

class GenAiException(message: String, val errorCode: Int = ErrorCode.NOT_AVAILABLE) :
  Exception(message) {
  object ErrorCode {
    const val NOT_AVAILABLE = 8
    const val BUSY = 9
    const val NOT_SUPPORTED = 10
    const val AICORE_INCOMPATIBLE = 11
    const val NEEDS_SYSTEM_UPDATE = 12
    const val PER_APP_BATTERY_USE_QUOTA_EXCEEDED = 13
    const val BACKGROUND_USE_BLOCKED = 14
    const val AUDIO_BUFFER_OVERFLOW = 15
  }
}

internal fun removed(): Nothing =
  throw GenAiException("Google's ML Kit is removed from this app.")
