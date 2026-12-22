package com.sahayak.app

import android.util.Log
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.MessageParam
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/**
 * Brain that calls the Claude API directly with an API key.
 * The see -> think -> act loop. Each turn Claude gets the current screen (element list + screenshot),
 * calls one or more phone tools, and we send back the results plus the new screen, until it calls finish.
 */
class Agent(
    apiKey: String,
    private val language: String,
    private val profile: String,
    private val screen: ScreenReader,
    private val steps: StepRunner,
) : Brain {

    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(apiKey).build()

    private val system = systemPrompt(language, profile)

    override suspend fun run(request: String): Outcome = coroutineScope {
        val messages = mutableListOf<MessageParam>()
        messages += userTurn(listOf(text("The person said: \"$request\"")) + observe())

        repeat(MAX_STEPS) { step ->
            steps.begin()
            Log.i(TAG, "Step $step: asking Claude")
            val t0 = now()
            var firstAt = 0L
            val results = mutableListOf<ContentBlockParam>()
            // Actions arrive while the reply is still being written, so the first tap doesn't wait for the last word.
            val calls = Channel<ToolCall>(Channel.UNLIMITED)
            val reply = async(Dispatchers.IO) {
                try { Result.success(streamReply(client, params(system, messages)) { calls.trySend(it) }) }
                catch (e: AnthropicException) { Result.failure(e) }
                finally { calls.close() }
            }
            for (call in calls) {
                if (firstAt == 0L) firstAt = now()
                val input = JSONObject(call.input)
                val notYet = if (call.name == "finish") steps.refuseFinish() else null
                if (call.name == "finish" && notYet == null) {
                    return@coroutineScope Outcome(input.optString("say_to_person"), input.optString("report_for_child"))
                }
                results += ContentBlockParam.ofToolResult(
                    ToolResultBlockParam.builder().toolUseId(call.id).content(notYet ?: steps.act(call.name, input)).build()
                )
            }
            val response = reply.await().getOrElse { e ->
                Log.e(TAG, "API error", e)
                val why = (e as? AnthropicServiceException)?.statusCode()?.toString() ?: "no connection"
                val changed = if (step == 0 && results.isEmpty()) "Nothing was changed." else "It stopped partway, so please check the phone."
                return@coroutineScope Outcome(sorry(language), "Sahayak could not reach the AI ($why). $changed")
            }
            messages += response.toParam()

            if (response.stopReason().orElse(null) == StopReason.REFUSAL) {
                return@coroutineScope Outcome(sorry(language), "The AI declined this request and stopped.")
            }
            if (results.isEmpty()) {
                val said = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString(" ")
                return@coroutineScope Outcome(said.ifBlank { sorry(language) }, "Session ended without a clear result. Last reply: $said")
            }
            val t2 = now()
            val hint = steps.end()
            Log.i(TAG, "TIMING step=$step think=${firstAt - t0} act=${t2 - firstAt} settle=${now() - t2} actions=${results.size}")
            messages += userTurn(results + listOfNotNull(hint?.let(::text)) + observe())
        }
        Outcome(sorry(language), "Sahayak tried $MAX_STEPS steps and could not finish. You may need to help over a call.")
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    private suspend fun observe(): List<ContentBlockParam> {
        val elements = screen.describe()
        val shot = screen.screenshotBase64()
        Log.d(TAG, "Observed ${screen.nodes.size} elements, screenshot=${shot?.length ?: "blocked"}\n$elements")
        val blocks = mutableListOf(
            text("Current screen elements:\n$elements" + if (shot == null) "\n(Screenshot blocked by this app.)" else "")
        )
        if (shot != null) {
            blocks += ContentBlockParam.ofImage(
                ImageBlockParam.builder().source(
                    Base64ImageSource.builder().data(shot).mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).build()
                ).build()
            )
        }
        return blocks
    }

    companion object {
        private const val TAG = "SahayakAgent"
        private const val MAX_STEPS = 60

        fun params(system: String, messages: List<MessageParam>): MessageCreateParams = MessageCreateParams.builder()
            .model("claude-opus-5-5")
            .maxTokens(16000L)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build()) // fast replies matter more than depth here
            // Each step resends every earlier screen; caching makes those cheap and quick to read again.
            .cacheControl(CacheControlEphemeral.builder().build())
            .system(system)
            .tools(TOOLS.map { com.anthropic.models.messages.ToolUnion.ofTool(it) })
            .messages(messages)
            // Route refused requests to a fallback model instead of just stopping.
            .putAdditionalHeader("anthropic-beta", "server-side-fallback-2026-07-01")
            .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            .build()

        fun text(s: String): ContentBlockParam = ContentBlockParam.ofText(TextBlockParam.builder().text(s).build())

        fun userTurn(blocks: List<ContentBlockParam>): MessageParam =
            MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(blocks).build()

        private fun tool(name: String, description: String, props: Map<String, Map<String, Any>> = emptyMap()) =
            Tool.builder()
                .name(name)
                .description(description)
                .inputSchema(
                    Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder().apply {
                            props.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
                        }.build())
                        .required(props.keys.toList())
                        .build()
                )
                .build()

        private val INT = mapOf("type" to "integer")
        private fun str(desc: String) = mapOf("type" to "string", "description" to desc)

        private val TOOLS = listOf(
            tool("tap", "Tap an on-screen element by its [id] from the latest element list.", mapOf("element_id" to INT)),
            tool("tap_at", "Tap at screen pixel coordinates. Use only when the element isn't in the list.", mapOf("x" to INT, "y" to INT)),
            tool("long_press", "Long-press an element by [id].", mapOf("element_id" to INT)),
            tool("type_text", "Replace the text in an editable field.", mapOf("element_id" to INT, "text" to str("Text to type"))),
            tool("scroll", "Scroll the screen to reveal more content.",
                mapOf("direction" to mapOf("type" to "string", "enum" to listOf("up", "down", "left", "right")))),
            tool("press", "Press a system button.",
                mapOf("key" to mapOf("type" to "string", "enum" to listOf("back", "home", "recents", "notifications")))),
            tool("open_app", "Open an installed app by its name, e.g. WhatsApp, PhonePe, Files.", mapOf("name" to str("App name"))),
            tool("phone_status", "Read battery, storage, memory, network, DNS, sound, screen and turned-off apps. Start here when the phone itself misbehaves."),
            tool("open_settings", "Open a settings page directly.",
                mapOf("page" to mapOf("type" to "string", "enum" to PhoneHealth.PAGES.keys.toList()))),
            tool("app_info", "Open the system page of one app: force stop, storage, permissions, enable.", mapOf("name" to str("App name"))),
            tool("volume", "Change ring and media volume.",
                mapOf("change" to mapOf("type" to "string", "enum" to listOf("up", "down", "max")))),
            tool("torch", "Switch the torch.", mapOf("state" to mapOf("type" to "string", "enum" to listOf("on", "off")))),
            tool("wait", "Wait for something to load.", mapOf("seconds" to INT)),
            tool("say", "Say something out loud to the person without waiting for a reply.", mapOf("text" to str("What to say"))),
            tool("ask_user", "Ask the person a question out loud and hear their spoken answer.", mapOf("question" to str("The question"))),
            tool("finish", "End the session.", mapOf(
                "say_to_person" to str("Final words to the person, in their language"),
                "report_for_child" to str("1-2 line English note for their child"),
            )),
        )
    }
}
