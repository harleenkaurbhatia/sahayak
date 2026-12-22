package com.sahayak.app

import com.anthropic.client.AnthropicClient
import com.anthropic.helpers.MessageAccumulator
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.ToolUseBlock

/** One action the model asked for. [input] is a JSON object. */
data class ToolCall(val id: String, val name: String, val input: String)

/** Streams one reply: [onTool] gets each action the moment it is fully written. Blocks until the reply ends. */
fun streamReply(client: AnthropicClient, params: MessageCreateParams, onTool: (ToolCall) -> Unit): Message {
    val whole = MessageAccumulator.create()
    client.messages().createStreaming(params).use { response ->
        var tool: ToolUseBlock? = null
        val input = StringBuilder()
        response.stream().forEach { event ->
            whole.accumulate(event)
            event.contentBlockStart().ifPresent { tool = it.contentBlock().toolUse().orElse(null); input.clear() }
            event.contentBlockDelta().ifPresent { d -> d.delta().inputJson().ifPresent { input.append(it.partialJson()) } }
            if (event.isContentBlockStop()) {
                tool?.let { onTool(ToolCall(it.id(), it.name(), input.toString().ifBlank { "{}" })) }
                tool = null
            }
        }
    }
    return whole.message()
}
