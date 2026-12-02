package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.service.DocumentIndexer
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
 * Checks the whole chain: the configured read timeout reaches Spring AI's client; an upload is still accepted and
 * waits as pending, search gives `503`.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class OllamaUnavailableIntegrationTest {

	@Autowired lateinit var mockMvc: MockMvc
	@Autowired lateinit var mapper: JsonMapper
	@Autowired lateinit var jdbc: JdbcClient
	@Autowired lateinit var indexer: DocumentIndexer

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
	fun `an upload is accepted and stays pending, indexing gives up within the timeout`() {
		val clientId = createClient()
		val body = mockMvc.post("/clients/$clientId/documents") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"title": "Electricity bill", "content": "Account holder: John Doe."}"""
		}.andExpect {
			status { isCreated() }
			jsonPath("$.status") { value("pending") }
		}.andReturn().response.contentAsString
		val documentId = mapper.readTree(body).get("id").asString()

		val elapsed = measureTime { indexer.indexPending() }

		assertTrue(elapsed < 10.seconds, "took $elapsed")
		val (status, attempts) = jdbc.sql("SELECT status, attempts FROM document WHERE id = CAST(:id AS uuid)")
			.param("id", documentId)
			.query { rs, _ -> rs.getString("status") to rs.getInt("attempts") }
			.single()
		assertEquals("pending", status) // an outage: retried later, not counted as a failed attempt
		assertEquals(0, attempts)
	}

	@Test
	fun `search gives 503 within the timeout instead of clients only`() {
		val elapsed = measureTime {
			mockMvc.get("/search") { param("q", "address proof") }.andExpect {
				status { isServiceUnavailable() }
				content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			}
		}

		assertTrue(elapsed < 10.seconds, "took $elapsed")
	}
}
