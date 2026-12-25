package com.newbeelearn.gallery.bridge

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.google.ai.edge.gallery.BuildConfig
import com.google.ai.edge.gallery.common.getModelStorageDir
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.ModelDownloadStatusType
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerUiState
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import java.io.File
import java.io.IOException

private const val TAG = "ForkModelCatalog"

/**
 * Makes upstream's model manager use the model list that ships with the app. It only asks the
 * internet for a newer list when the user wants that.
 */
object ModelCatalog {
  // The names upstream uses; see ModelManagerViewModel.
  private const val LIST_FILE = "model_allowlist.json"

  /** Loads the list on this phone. Call on the main thread. */
  fun load(viewModel: ModelManagerViewModel, context: Context) {
    seedBundledList(context)
    val online = viewModel.allowlistFetcher
    viewModel.allowlistFetcher = { null }
    onlineFetcher = onlineFetcher ?: online
    viewModel.loadModelAllowlist()
  }

  /** Fetches the newest list for this version from upstream's GitHub repository. */
  fun refresh(viewModel: ModelManagerViewModel) {
    onlineFetcher?.let { viewModel.allowlistFetcher = it }
    viewModel.loadModelAllowlist()
  }

  private var onlineFetcher:
    ((String) -> com.google.ai.edge.gallery.common.JsonObjAndTextContent<
        com.google.ai.edge.gallery.data.ModelAllowlist
      >?)? =
    null

  /** Copies the bundled list to where upstream looks for its saved one, once per app version. */
  private fun seedBundledList(context: Context) {
    val prefs = context.getSharedPreferences("fork_catalog", Context.MODE_PRIVATE)
    val version = "${BuildConfig.VERSION_NAME}-${BuildConfig.FORK_VERSION}"
    val target = File(getModelStorageDir(context), LIST_FILE)
    if (target.exists() && prefs.getString("seeded", null) == version) return
    try {
      val wanted = BuildConfig.VERSION_NAME.replace('.', '_') + ".json"
      val lists = context.assets.list("").orEmpty().filter { LIST_NAME.matches(it) }
      val name =
        wanted.takeIf { it in lists }
          ?: lists.maxByOrNull { file ->
            file.removeSuffix(".json").split('_').fold(0) { total, part -> total * 1000 + part.toInt() }
          }
          ?: return
      val json = context.assets.open(name).bufferedReader().use { it.readText() }
      // Upstream's lists sometimes have trailing commas, which would read as empty entries.
      target.writeText(json.replace(TRAILING_COMMA, "$1"))
      prefs.edit { putString("seeded", version) }
    } catch (e: IOException) {
      Log.w(TAG, "Could not copy the bundled model list", e)
    }
  }

  // Leaves out models that are only trained for one of upstream's demos.
  private val CHAT_TASKS =
    setOf(
      BuiltInTaskId.LLM_CHAT,
      BuiltInTaskId.LLM_TEST,
      BuiltInTaskId.LLM_AGENT_CHAT,
      BuiltInTaskId.LLM_ASK_IMAGE,
      BuiltInTaskId.LLM_ASK_AUDIO,
    )

  private val LIST_NAME = Regex("""\d+_\d+_\d+\.json""")
  private val TRAILING_COMMA = Regex(""",(\s*[\]}])""")

  /** The language models that this app can chat with, whether or not they are on the phone. */
  fun languageModels(state: ModelManagerUiState): List<Model> =
    state.tasks
      .filter { it.id in CHAT_TASKS }
      .flatMap { it.models }
      .distinctBy { it.name }
      .filter { it.isLlm && it.isLiteRtLm && !it.isAiCore }

  fun onPhone(state: ModelManagerUiState): List<Model> =
    languageModels(state).filter {
      state.modelDownloadStatus[it.name]?.status == ModelDownloadStatusType.SUCCEEDED
    }
}
