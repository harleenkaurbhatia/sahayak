package com.sahayak.app

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.messages.StopReason
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs the real SDK against a local stand-in for the Claude API. */
class ClaudeStreamTest {
    private val firstToolSeen = CountDownLatch(1)
    private var sawToolBeforeEnd = false
    private lateinit var request: JSONObject

    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).also { s ->
        thread {
            val x = s.accept()
            val input = x.getInputStream()
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            val length = Regex("content-length: (\\d+)", RegexOption.IGNORE_CASE).find(head)!!.groupValues[1].toInt()
            request = JSONObject(input.readNBytes(length).decodeToString())
            val out = x.getOutputStream()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
            fun send(type: String, data: String) { out.write("event: $type\ndata: {\"type\":\"$type\",$data}\n\n".toByteArray()); out.flush() }
            send("message_start", """"message":{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-5","content":[],"stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}""")
            send("content_block_start", """"index":0,"content_block":{"type":"tool_use","id":"t1","name":"type_text","input":{}}""")
            send("content_block_delta", """"index":0,"delta":{"type":"input_json_delta","partial_json":"{\"element_id\": 1, \"te"}""")
            send("content_block_delta", """"index":0,"delta":{"type":"input_json_delta","partial_json":"xt\": \"Raj\"}"}""")
            send("content_block_stop", """"index":0""")
            sawToolBeforeEnd = firstToolSeen.await(5, TimeUnit.SECONDS)
            send("content_block_start", """"index":1,"content_block":{"type":"tool_use","id":"t2","name":"phone_status","input":{}}""")
            send("content_block_delta", """"index":1,"delta":{"type":"input_json_delta","partial_json":""}""") // what the API sends for no arguments
            send("content_block_stop", """"index":1""")
            send("message_delta", """"delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":9}""")
            send("message_stop", """"x":0""")
            x.close()
        }
    }

    @After fun stop() = server.close()

    private fun run(): Pair<List<ToolCall>, com.anthropic.models.messages.Message> {
        val client = AnthropicOkHttpClient.builder().apiKey("test").baseUrl("http://127.0.0.1:${server.localPort}").maxRetries(0).build()
        val calls = mutableListOf<ToolCall>()
        val message = streamReply(client, Agent.params("system", listOf(Agent.userTurn(listOf(Agent.text("hi")))))) { calls += it; firstToolSeen.countDown() }
        return calls to message
    }

    @Test fun `acts on the first tool while the reply is still being written`() {
        val (calls, message) = run()
        assertTrue("first action waited for the whole reply", sawToolBeforeEnd)
        assertEquals("Raj", JSONObject(calls[0].input).getString("text"))
        assertEquals(ToolCall("t2", "phone_status", "{}"), calls[1])
        assertEquals(StopReason.TOOL_USE, message.stopReason().get())
        assertEquals(2, message.toParam().content().asBlockParams().size)
    }

    @Test fun `asks for caching, so old screens are not paid for again each step`() {
        run()
        assertEquals("ephemeral", request.getJSONObject("cache_control").getString("type"))
        assertTrue(request.getBoolean("stream"))
    }
}
