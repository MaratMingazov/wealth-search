package com.wealthsearch.api

import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals

/** The whole chain against a real Postgres, with the fake model: HTTP → service → document and chunks in SQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class DocumentApiIntegrationTest {

	@Autowired lateinit var mockMvc: MockMvc
	@Autowired lateinit var mapper: JsonMapper
	@Autowired lateinit var jdbc: JdbcClient

	private fun createClient(): UUID {
		val body = mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"first_name": "John", "last_name": "Doe", "email": "john.${UUID.randomUUID()}@example.com"}"""
		}.andReturn().response.contentAsString
		return UUID.fromString(mapper.readTree(body).get("id").asString())
	}

	private fun postDocument(clientId: UUID) =
		mockMvc.post("/clients/$clientId/documents") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"title": "Electricity bill", "content": "Account holder: John Doe. Supply address: 12 High Street."}"""
		}

	private fun count(sql: String, id: UUID) = jdbc.sql(sql).param("id", id).query(Int::class.java).single()

	@Test
	fun `stores the document with its chunks`() {
		val clientId = createClient()

		val body = postDocument(clientId).andExpect {
			status { isCreated() }
			jsonPath("$.client_id") { value(clientId.toString()) }
			jsonPath("$.title") { value("Electricity bill") }
			jsonPath("$.created_at") { exists() }
		}.andReturn().response.contentAsString

		val documentId = UUID.fromString(mapper.readTree(body).get("id").asString())
		assertEquals(1, count("SELECT count(*) FROM document_chunk WHERE document_id = :id", documentId))
	}

	@Test
	fun `uploading the same content again gives 409`() {
		val clientId = createClient()
		postDocument(clientId).andExpect { status { isCreated() } }

		postDocument(clientId).andExpect {
			status { isConflict() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}

		assertEquals(1, count("SELECT count(*) FROM document WHERE client_id = :id", clientId))
	}

	@Test
	fun `a missing client gives 404 and stores nothing`() {
		val clientId = UUID.randomUUID()

		postDocument(clientId).andExpect {
			status { isNotFound() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}

		assertEquals(0, count("SELECT count(*) FROM document WHERE client_id = :id", clientId))
	}
}
