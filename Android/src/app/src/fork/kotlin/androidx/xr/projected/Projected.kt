// Fork stub: stands in for a removed Google library and does nothing. See fork.gradle.
@file:Suppress("UNUSED_PARAMETER")

package androidx.xr.projected

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Never finds any glasses. */
object ProjectedContext {
  fun createHostDeviceContext(context: Context): Context = context

  fun createProjectedDeviceContext(context: Context): Context =
    throw IllegalStateException("XR glasses support is removed from this app.")

  fun isProjectedDeviceConnected(context: Context, coroutineContext: CoroutineContext): Flow<Boolean> =
    flowOf(false)

  fun createProjectedActivityOptions(context: Context): ActivityOptions =
    ActivityOptions.makeBasic()
}

class ProjectedActivityCompat private constructor() {
  suspend fun setActivityAsInputReceiver(pendingIntent: PendingIntent) {}

  fun clearActivityAsInputReceiver() {}

  fun close() {}

  companion object {
    suspend fun create(activity: Activity): ProjectedActivityCompat = ProjectedActivityCompat()
  }
}
