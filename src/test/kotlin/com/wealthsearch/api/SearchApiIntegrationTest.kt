package com.wealthsearch.api

import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.service.DocumentIndexer
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * `POST` then `GET /search` against a real Postgres, with the fake model. Without the query prefix the fake model
 * compares only the words of the query, so the configured threshold keeps documents sharing them and drops the rest.
 */
@SpringBootTest(properties = ["wealth-search.embedding.query-prefix="])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class SearchApiIntegrationTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@Autowired
	lateinit var mapper: JsonMapper

	@Autowired
	lateinit var indexer: DocumentIndexer

	/** A word nothing else in the shared database contains, so other tests' data does not interfere. */
	private fun uniqueWord() = "w" + UUID.randomUUID().toString().take(8)

	private fun createClient(email: String): String {
		val body = mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"first_name": "John", "last_name": "Doe", "email": "$email"}"""
		}.andExpect { status { isCreated() } }.andReturn().response.contentAsString
		return mapper.readTree(body).get("id").asString()
	}

	@Test
	fun `a client is found by part of the email domain`() {
		val company = "Wealth${UUID.randomUUID().toString().take(8)}"
		createClient("john.doe@${company.lowercase()}.com")

		mockMvc.get("/search") { param("q", company) }.andExpect {
			status { isOk() }
			jsonPath("$.length()") { value(1) }
			jsonPath("$[0].type") { value("client") }
			jsonPath("$[0].match") { value("email_substring") }
			jsonPath("$[0].client.email") { value("john.doe@${company.lowercase()}.com") }
		}
	}

	@Test
	fun `a document is found with its client and snippet, after the clients`() {
		val word = uniqueWord()
		// The word is in the client's email and in the document, so the query finds both kinds.
		val clientId = createClient("$word@example.com")
		mockMvc.post("/clients/$clientId/documents") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"title": "$word", "content": "$word"}"""
		}.andExpect { status { isCreated() } }
		indexer.indexPending()

		mockMvc.get("/search") { param("q", word) }.andExpect {
			status { isOk() }
			jsonPath("$.length()") { value(2) }
			jsonPath("$[0].type") { value("client") }
			jsonPath("$[1].type") { value("document") }
			jsonPath("$[1].score") { value(1.0) }
			jsonPath("$[1].document.client_id") { value(clientId) }
			jsonPath("$[1].client.id") { value(clientId) }
			jsonPath("$[1].snippet") { value(word) }
		}
	}
}
