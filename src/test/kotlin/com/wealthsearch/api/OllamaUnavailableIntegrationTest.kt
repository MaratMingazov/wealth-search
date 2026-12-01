package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.net.ServerSocket
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime
import kotlin.time.Duration.Companion.seconds

/**
 * The real Ollama client against a model server that hangs: it accepts connections and never answers.
 * Checks the whole chain: the configured read timeout reaches Spring AI's client, and the timeout becomes `503`.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class OllamaUnavailableIntegrationTest {

	@Autowired lateinit var mockMvc: MockMvc
	@Autowired lateinit var mapper: JsonMapper
	@Autowired lateinit var jdbc: JdbcClient

	companion object {
		// The OS completes the TCP handshake for a listening socket even if nobody calls accept(): requests hang.
		private val hungServer = ServerSocket(0)

		@JvmStatic
		@DynamicPropertySource
		fun ollama(registry: DynamicPropertyRegistry) {
			registry.add("spring.ai.ollama.base-url") { "http://localhost:${hungServer.localPort}" }
			registry.add("spring.http.clients.read-timeout") { "1s" }
		}

		@JvmStatic
		@AfterAll
		fun close() = hungServer.close()
	}

	private fun createClient(): String {
		val body = mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"first_name": "John", "last_name": "Doe", "email": "john.${UUID.randomUUID()}@example.com"}"""
		}.andExpect { status { isCreated() } }.andReturn().response.contentAsString
		return mapper.readTree(body).get("id").asString()
	}

	@Test
	fun `a document is not stored and the client gets 503 within the timeout`() {
		val clientId = createClient()

		val elapsed = measureTime {
			mockMvc.post("/clients/$clientId/documents") {
				contentType = MediaType.APPLICATION_JSON
				content = """{"title": "Electricity bill", "content": "Account holder: John Doe."}"""
			}.andExpect {
				status { isServiceUnavailable() }
				content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			}
		}

		assertTrue(elapsed < 10.seconds, "took $elapsed")
		val stored = jdbc.sql("SELECT count(*) FROM document WHERE client_id = CAST(:id AS uuid)")
			.param("id", clientId).query(Int::class.java).single()
		assertEquals(0, stored)
	}

	@Test
	fun `search gives 503 instead of clients only`() {
		mockMvc.get("/search") { param("q", "address proof") }.andExpect {
			status { isServiceUnavailable() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
	}
}
