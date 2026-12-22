package com.sahayak.app

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Brain that asks Claude Code running on the child's computer (bridge/bridge.py), so no API key
 * lives on the phone. The phone reaches the computer through `adb reverse tcp:8765 tcp:8765`.
 */
class BridgeAgent(
    private val bridgeUrl: String,
    private val language: String,
    private val profile: String,
    private val screen: ScreenReader,
    private val steps: StepRunner,
) : Brain {

    private val prompt = systemPrompt(language, profile) + "\n\n" + TOOL_GUIDE

    override suspend fun warmUp() = quietly("/warm", JSONObject().put("system_prompt", prompt))

    /** For calls that only save time or tidy up: a failure is logged, never shown. */
    private suspend fun quietly(path: String, body: JSONObject) = withContext(Dispatchers.IO) {
        try { open(path, body).apply { responseCode; disconnect() } } catch (e: IOException) { Log.i(TAG, "$path: ${e.message}") }
        Unit
    }

    override suspend fun run(request: String): Outcome = coroutineScope {
        var session: String? = null
        var results = JSONArray()

        repeat(MAX_STEPS) { step ->
            val t0 = now()
            val shot = async { screen.screenshotBase64() }
            val body = JSONObject()
                .put("session", session ?: JSONObject.NULL)
                .put("system_prompt", prompt)
                .put("request", if (step == 0) request else JSONObject.NULL)
                .put("results", results)
                .put("elements", screen.describe())
                .put("screenshot", shot.await() ?: JSONObject.NULL)
            steps.begin()

            Log.i(TAG, "Step $step: asking Claude Code")
            val t1 = now()
            var firstAt = 0L
            var error: String? = null
            results = JSONArray()
            try {
                // Lines arrive while we act on the earlier ones, so the first tap doesn't wait for the full reply.
                val lines = Channel<JSONObject>(Channel.UNLIMITED)
                val reader = launch(Dispatchers.IO) { stream(body, lines) }
                for (line in lines) {
                    val action = line.optJSONObject("action")
                    if (action == null) {
                        session = line.optString("session").takeIf { it.isNotBlank() && it != "null" }
                        error = line.optString("error").takeIf { it.isNotBlank() && it != "null" }
                        continue
                    }
                    if (firstAt == 0L) firstAt = now()
                    session = line.optString("session")
                    val name = action.getString("tool")
                    val notYet = if (name == "finish") steps.refuseFinish() else null
                    if (notYet != null) { results.put("finish -> $notYet"); continue }
                    if (name == "finish") {
                        reader.cancel()
                        launch { quietly("/end", JSONObject().put("session", session)) }
                        return@coroutineScope Outcome(action.optString("say_to_person"), action.optString("report_for_child"))
                    }
                    results.put("$name -> ${steps.act(name, action)}")
                }
            } catch (e: IOException) {
                Log.e(TAG, "Bridge error", e)
                error = "couldn't reach Claude Code on your computer (${e.message})"
            }
            if (results.length() == 0) {
                val changed = if (step == 0) "Nothing was changed." else "It stopped partway, so please check the phone."
                return@coroutineScope Outcome(sorry(language), "Sahayak had a problem: ${error ?: "no reply"}. $changed")
            }
            val t2 = now()
            steps.end()?.let { results.put(it) }
            Log.i(TAG, "TIMING step=$step look=${t1 - t0} think=${firstAt - t1} act=${t2 - firstAt} settle=${now() - t2} actions=${results.length()}")
        }
        Outcome(sorry(language), "Sahayak tried $MAX_STEPS steps and could not finish. You may need to help over a call.")
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    private fun open(path: String, body: JSONObject) = (URL(bridgeUrl + path).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 5_000
        readTimeout = 130_000
        setRequestProperty("Content-Type", "application/json")
        outputStream.use { it.write(body.toString().toByteArray()) }
    }

    /** Sends each reply line to [lines]; closes it, with the error if there was one, at the end. */
    @OptIn(InternalCoroutinesApi::class)
    private suspend fun stream(body: JSONObject, lines: Channel<JSONObject>) {
        var conn: HttpURLConnection? = null
        // Hanging up is how the computer learns that the parent pressed stop.
        val hangUp = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true) { conn?.disconnect() }
        try {
            conn = open("/step", body)
            if (conn.responseCode >= 400) throw IOException("HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().forEachLine { lines.trySend(JSONObject(it)) }
            lines.close()
        } catch (e: IOException) {
            lines.close(e)
        } finally {
            hangUp?.dispose()
        }
    }

    private companion object {
        const val TAG = "SahayakAgent"
        const val MAX_STEPS = 60

        val TOOL_GUIDE = """
            Each turn, reply with {"actions": [...]}: every action you can already decide from this screen, in
            order, each an object with "tool" plus its arguments. Then you get the results and the new screen.
            Tools:
            - tap {element_id}            tap an element by [id] from the latest list
            - tap_at {x, y}               tap screen pixel coordinates (only if the element isn't listed)
            - long_press {element_id}
            - type_text {element_id, text}
            - scroll {direction}          up | down | left | right
            - press {key}                 back | home | recents | notifications
            - open_app {name}             e.g. WhatsApp, PhonePe, Files, YouTube
            - phone_status {}             battery, storage, memory, network, DNS, sound, screen, turned-off apps
            - open_settings {page}        ${PhoneHealth.PAGES.keys.joinToString(" | ")}
            - app_info {name}             system page of one app: force stop, storage, permissions, enable
            - volume {change}             up | down | max
            - torch {state}               on | off
            - wait {seconds}
            - say {text}                  speak while you keep working
            - ask_user {question}         speak a question and hear the answer
            - finish {say_to_person, report_for_child}
        """.trimIndent()
    }
}
