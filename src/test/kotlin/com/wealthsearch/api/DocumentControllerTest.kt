package com.wealthsearch.api

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.EmbeddingUnavailableException
import org.springframework.web.client.ResourceAccessException
import com.wealthsearch.service.ClientNotFoundException
import com.wealthsearch.service.DocumentAlreadyExistsException
import com.wealthsearch.service.DocumentService
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals

@WebMvcTest(DocumentController::class)
class DocumentControllerTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@MockitoBean
	lateinit var documents: DocumentService

	private val clientId = UUID.fromString("7f1c2a4e-8a8b-4c43-9a0e-2a5d3c1b9e10")
	private val documentId = UUID.fromString("0b6f3e2d-1c4a-4f7e-9d2b-5a8c7e6f1d30")
	private val createdAt = OffsetDateTime.of(2026, 12, 1, 10, 15, 30, 0, ZoneOffset.UTC)

	/** Stubs the service to echo the document back; returns what the service received. */
	private fun echoService(): MutableList<NewDocument> {
		val received = mutableListOf<NewDocument>()
		whenever(documents.create(eq(clientId), any())).thenAnswer {
			val d = it.getArgument<NewDocument>(1).also(received::add)
			Document(documentId, clientId, d.title, d.content, createdAt)
		}
		return received
	}

	private fun postDocument(body: String, client: String = clientId.toString()): ResultActionsDsl =
		mockMvc.post("/clients/$client/documents") {
			contentType = MediaType.APPLICATION_JSON
			content = body
		}

	private fun ResultActionsDsl.andExpectViolations(vararg fields: String) = andExpect {
		status { isBadRequest() }
		content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		jsonPath("$.detail") { value("Request validation failed") }
		jsonPath("$.errors[*].field") { value(contains(*fields)) }
	}

	@Test
	fun `creates a document and returns it in snake_case`() {
		echoService()

		postDocument("""{"title": "Electricity bill", "content": "Account holder: John Doe."}""").andExpect {
			status { isCreated() }
			jsonPath("$.id") { value(documentId.toString()) }
			jsonPath("$.client_id") { value(clientId.toString()) }
			jsonPath("$.title") { value("Electricity bill") }
			jsonPath("$.content") { value("Account holder: John Doe.") }
			jsonPath("$.created_at") { value("2026-12-01T10:15:30Z") }
		}
	}

	@Test
	fun `trims the ends but keeps line breaks inside the content`() {
		val received = echoService()

		postDocument("""{"title": "  Bank statement ", "content": "\n  Line one\n\nLine two  \n"}""")
			.andExpect { status { isCreated() } }

		assertEquals(NewDocument("Bank statement", "Line one\n\nLine two"), received.single())
	}

	@Test
	fun `reports every missing field at once`() {
		postDocument("{}").andExpectViolations("content", "title")
	}

	@Test
	fun `rejects blank values`() {
		postDocument("""{"title": "  ", "content": "\n\t "}""").andExpectViolations("content", "title")
	}

	@Test
	fun `enforces length limits`() {
		echoService()
		postDocument("""{"title": "${"t".repeat(200)}", "content": "${"c".repeat(10_000)}"}""")
			.andExpect { status { isCreated() } }

		postDocument("""{"title": "${"t".repeat(201)}", "content": "${"c".repeat(10_001)}"}""")
			.andExpectViolations("content", "title")
	}

	@Test
	fun `rejects a client id that is not a UUID`() {
		postDocument("""{"title": "Bill", "content": "Text"}""", client = "not-a-uuid").andExpect {
			status { isBadRequest() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
	}

	@Test
	fun `rejects malformed JSON`() {
		postDocument("""{"title": """).andExpect {
			status { isBadRequest() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
	}

	@Test
	fun `returns 503 when the embedding model is unavailable`() {
		whenever(documents.create(eq(clientId), any()))
			.thenThrow(EmbeddingUnavailableException(ResourceAccessException("Connection refused to ollama:11434")))

		postDocument("""{"title": "Bill", "content": "Text"}""").andExpect {
			status { isServiceUnavailable() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			jsonPath("$.detail") { value("Document indexing and search are temporarily unavailable, try again later") }
		}
	}

	@Test
	fun `returns 409 when the client already has this content`() {
		whenever(documents.create(eq(clientId), any())).thenThrow(DocumentAlreadyExistsException(clientId))

		postDocument("""{"title": "Bill", "content": "Text"}""").andExpect {
			status { isConflict() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			jsonPath("$.detail") { value("Client $clientId already has a document with the same content") }
		}
	}

	@Test
	fun `returns 404 when the client does not exist`() {
		whenever(documents.create(eq(clientId), any())).thenThrow(ClientNotFoundException(clientId))

		postDocument("""{"title": "Bill", "content": "Text"}""").andExpect {
			status { isNotFound() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			jsonPath("$.status") { value(404) }
			jsonPath("$.detail") { value("Client $clientId not found") }
		}
	}
}
