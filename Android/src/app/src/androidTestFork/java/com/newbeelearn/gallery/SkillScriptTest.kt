package com.newbeelearn.gallery

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.tools.CallJsToolAction
import com.newbeelearn.gallery.ui.ChatViewModel
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs a built-in skill's script in the app's own hidden web view, without a model. */
@RunWith(AndroidJUnit4::class)
class SkillScriptTest {
  @Test
  fun scriptsRunAndAnswer() {
    ActivityScenario.launch(ForkActivity::class.java).use { scenario ->
      lateinit var chat: ChatViewModel
      lateinit var skills: SkillManagerViewModel
      scenario.onActivity {
        val provider = ViewModelProvider(it)
        chat = provider[ChatViewModel::class.java]
        skills = provider[SkillManagerViewModel::class.java]
      }
      runBlocking {
        var url: String? = null
        withTimeout(60_000) {
          while (url == null || chat.skillRunner.webView == null) {
            url = skills.getJsSkillUrl("calculate-hash", "index.html")
            delay(200)
          }
        }
        // Twice: the web view is used again for every call.
        for (text in listOf("cat", "it's \"quoted\" ünï")) {
          val action = CallJsToolAction(url = url!!, data = JSONObject().put("text", text).toString())
          chat.skillRunner.run(action)
          assertEquals(sha1(text), JSONObject(action.result.await()).optString("result"))
        }
        val foreign = CallJsToolAction(url = "http://example.com/index.html", data = "")
        chat.skillRunner.run(foreign)
        assertTrue(JSONObject(foreign.result.await()).has("error"))
      }
    }
  }

  private fun sha1(text: String) =
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
