package com.newbeelearn.gallery.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.WebView
import com.google.ai.edge.gallery.customtasks.agentchat.ChatWebViewClient
import com.google.ai.edge.gallery.customtasks.agentchat.ChatWebViewJavascriptInterface
import com.google.ai.edge.gallery.tools.CallJsToolAction
import com.google.ai.edge.gallery.ui.common.WebViewUrlPolicy
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private const val TAG = "ForkSkillRunner"
private const val BRIDGE = "AiEdgeGallery"

/**
 * Runs the scripts of skills in a hidden web view that the chat screen provides, with the same
 * rules as upstream's agent chat: only the skill's own https origin, and a one-time token.
 */
internal class SkillRunner(context: Context) {
  val client = ChatWebViewClient(context)
  private val bridge = ChatWebViewJavascriptInterface()
  var webView: WebView? = null

  @SuppressLint("JavascriptInterface", "AddJavascriptInterface")
  suspend fun run(action: CallJsToolAction) =
    withContext(Dispatchers.Main) {
      val view = webView
      val origin = WebViewUrlPolicy.extractHttpsOrigin(action.url)
      if (view == null || origin == null) {
        action.result.complete(error(if (view == null) "The chat is not open." else "Invalid skill address."))
        return@withContext
      }
      try {
        client.allowedOrigin = origin
        view.addJavascriptInterface(bridge, BRIDGE)
        withTimeoutOrNull(60_000) {
          suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { client.setPageLoadListener(null) }
            client.setPageLoadListener {
              client.setPageLoadListener(null)
              if (continuation.isActive) continuation.resume(Unit)
            }
            view.loadUrl(action.url)
          }
          if (WebViewUrlPolicy.extractHttpsOrigin(view.url) != origin) {
            action.result.complete(error("The skill left its own address."))
          } else {
            val token = UUID.randomUUID().toString()
            bridge.bindInvocation(token) { action.result.complete(it) }
            view.evaluateJavascript(script(token, action), null)
            action.result.join()
          }
        }
        // Does nothing when the skill already answered.
        action.result.complete(error("The skill took too long."))
      } finally {
        Log.d(TAG, "Skill script finished")
        client.setPageLoadListener(null)
        bridge.clearInvocation()
        client.allowedOrigin = null
        view.removeJavascriptInterface(BRIDGE)
        view.loadUrl("about:blank")
        action.result.complete(error("Stopped."))
      }
    }

  private fun error(message: String) = JSONObject().put("error", message).toString()

  private fun script(token: String, action: CallJsToolAction): String {
    val quotedToken = JSONObject.quote(token)
    val data = JSONObject.quote(action.data)
    val secret = JSONObject.quote(action.secret)
    return """
      (async function() {
        const start = Date.now();
        while (typeof ai_edge_gallery_get_result !== 'function' && Date.now() - start < 10000) {
          await new Promise(resolve => setTimeout(resolve, 100));
        }
        try {
          const result = await ai_edge_gallery_get_result($data, $secret);
          $BRIDGE.onResultReady($quotedToken, String(result ?? ""));
        } catch (e) {
          $BRIDGE.onResultReady($quotedToken, JSON.stringify({error: String(e && e.message ? e.message : e)}));
        }
      })()
      """
      .trimIndent()
  }
}
