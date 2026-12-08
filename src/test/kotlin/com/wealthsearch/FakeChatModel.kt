package com.wealthsearch

import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.chat.model.ChatResponse
import org.springframework.ai.chat.model.Generation
import org.springframework.ai.chat.prompt.Prompt
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * Stand-in for the chat model: answers every prompt with [answer], or throws [failure] if set. Keeps the prompts it
 * got, so tests can check what the model receives. Summary quality cannot be checked with it, only the plumbing.
 */
class FakeChatModel(var answer: String = "A summary.", var failure: RuntimeException? = null) : ChatModel {

	val prompts = mutableListOf<Prompt>()

	override fun call(prompt: Prompt): ChatResponse {
		prompts += prompt
		failure?.let { throw it }
		return ChatResponse(listOf(Generation(AssistantMessage(answer))))
	}
}

/** Replaces the Ollama chat model in `@SpringBootTest`s, so they run without Ollama. */
@TestConfiguration(proxyBeanMethods = false)
class FakeChatConfiguration {

	@Bean
	@Primary
	fun fakeChatModel() = FakeChatModel()
}
