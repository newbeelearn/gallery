package com.newbeelearn.gallery.bridge

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Records speech in the format the models read: 16 kHz, mono, 16-bit WAV. */
class VoiceRecorder {
  @Volatile private var recording = false

  fun stop() {
    recording = false
  }

  /**
   * Records until [stop] or the models' limit of 30 seconds. Returns null if nothing was recorded.
   * The caller must hold the microphone permission.
   */
  @SuppressLint("MissingPermission")
  suspend fun record(onSeconds: (Int) -> Unit): ByteArray? =
    withContext(Dispatchers.IO) {
      val minimum =
        AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
      val recorder =
        AudioRecord(
          MediaRecorder.AudioSource.MIC,
          RATE,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          maxOf(minimum, RATE),
        )
      if (recorder.state != AudioRecord.STATE_INITIALIZED) {
        recorder.release()
        return@withContext null
      }
      val pcm = ByteArrayOutputStream()
      recording = true
      try {
        recorder.startRecording()
        val buffer = ByteArray(RATE / 5)
        while (recording && currentCoroutineContext().isActive && pcm.size() < MAX_BYTES) {
          val count = recorder.read(buffer, 0, buffer.size)
          if (count <= 0) break
          pcm.write(buffer, 0, count)
          onSeconds(pcm.size() / BYTES_PER_SECOND)
        }
        recorder.stop()
      } finally {
        recording = false
        recorder.release()
      }
      pcm.toByteArray().takeIf { it.size > BYTES_PER_SECOND / 4 }?.let(::wav)
    }

  private fun wav(pcm: ByteArray): ByteArray =
    ByteBuffer.allocate(44 + pcm.size)
      .order(ByteOrder.LITTLE_ENDIAN)
      .put("RIFF".toByteArray())
      .putInt(36 + pcm.size)
      .put("WAVEfmt ".toByteArray())
      .putInt(16)
      .putShort(1)
      .putShort(1)
      .putInt(RATE)
      .putInt(BYTES_PER_SECOND)
      .putShort(2)
      .putShort(16)
      .put("data".toByteArray())
      .putInt(pcm.size)
      .put(pcm)
      .array()

  private companion object {
    const val RATE = 16_000
    const val BYTES_PER_SECOND = RATE * 2
    const val MAX_BYTES = BYTES_PER_SECOND * 30
  }
}
