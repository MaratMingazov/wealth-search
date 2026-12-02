package com.wealthsearch.api

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.ClientMatch
import com.wealthsearch.domain.ClientSummary
import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.embedding.EmbeddingUnavailableException
import com.wealthsearch.service.SearchService
import org.springframework.web.client.ResourceAccessException
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@WebMvcTest(SearchController::class)
class SearchControllerTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@MockitoBean
	lateinit var search: SearchService

	private val john = Client(
		id = UUID.fromString("7f1c2a4e-8a8b-4c43-9a0e-2a5d3c1b9e10"),
		firstName = "John",
		lastName = "Doe",
		email = "john.doe@neviswealth.com",
		description = "Retired surgeon",
		socialLinks = listOf("https://linkedin.com/in/johndoe"),
	)

	private fun ResultActionsDsl.andExpectBadQuery(detail: String) = andExpect {
		status { isBadRequest() }
		content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		jsonPath("$.detail") { value(detail) }
	}

	@Test
	fun `returns client hits with type, match and the client in snake_case`() {
		whenever(search.search("NevisWealth")).thenReturn(listOf(ClientHit(john, ClientMatch.EMAIL_SUBSTRING)))

		mockMvc.get("/search") { param("q", "NevisWealth") }.andExpect {
			status { isOk() }
			content { contentType(MediaType.APPLICATION_JSON) }
			jsonPath("$.length()") { value(1) }
			jsonPath("$[0].type") { value("client") }
			jsonPath("$[0].match") { value("email_substring") }
			jsonPath("$[0].client.id") { value(john.id.toString()) }
			jsonPath("$[0].client.first_name") { value("John") }
			jsonPath("$[0].client.email") { value("john.doe@neviswealth.com") }
			jsonPath("$[0].client.social_links[0]") { value("https://linkedin.com/in/johndoe") }
			jsonPath("$[0].score") { doesNotExist() }
		}
	}

	@Test
	fun `returns document hits with type, score, the document, a client summary and the snippet`() {
		val document = Document(
			id = UUID.fromString("0b6f3e2d-1c4a-4f7e-9d2b-5a8c7e6f1d30"),
			clientId = john.id,
			title = "Electricity bill",
			content = "Account holder: John Doe. Supply address: 12 High Street.",
			createdAt = OffsetDateTime.of(2026, 12, 1, 10, 15, 30, 0, ZoneOffset.UTC),
			status = DocumentStatus.INDEXED,
		)
		whenever(search.search("address proof")).thenReturn(
			listOf(DocumentHit(document, ClientSummary(john.id, "John", "Doe"), 0.71, "Supply address: 12 High Street.")),
		)

		mockMvc.get("/search") { param("q", "address proof") }.andExpect {
			status { isOk() }
			jsonPath("$.length()") { value(1) }
			jsonPath("$[0].type") { value("document") }
			jsonPath("$[0].score") { value(0.71) }
			jsonPath("$[0].document.id") { value(document.id.toString()) }
			jsonPath("$[0].document.client_id") { value(john.id.toString()) }
			jsonPath("$[0].document.title") { value("Electricity bill") }
			jsonPath("$[0].document.content") { value(document.content) }
			jsonPath("$[0].document.created_at") { value("2026-12-01T10:15:30Z") }
			jsonPath("$[0].client.id") { value(john.id.toString()) }
			jsonPath("$[0].client.first_name") { value("John") }
			jsonPath("$[0].client.last_name") { value("Doe") }
			// A summary: whose document it is, not the client's full record.
			jsonPath("$[0].client.email") { doesNotExist() }
			jsonPath("$[0].snippet") { value("Supply address: 12 High Street.") }
			jsonPath("$[0].match") { doesNotExist() }
		}
	}

	@Test
	fun `returns 503 when the embedding model is unavailable`() {
		whenever(search.search(any())).thenThrow(EmbeddingUnavailableException(ResourceAccessException("Read timed out")))

		mockMvc.get("/search") { param("q", "address proof") }.andExpect {
			status { isServiceUnavailable() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
			jsonPath("$.detail") { value("Document search is temporarily unavailable, try again later") }
		}
	}

	@Test
	fun `passes the trimmed query on`() {
		whenever(search.search(any())).thenReturn(emptyList())

		mockMvc.get("/search") { param("q", "  john doe ") }.andExpect { status { isOk() } }

		verify(search).search("john doe")
	}

	@Test
	fun `nothing found is an empty array, not an error`() {
		whenever(search.search(any())).thenReturn(emptyList())

		mockMvc.get("/search") { param("q", "nobody") }.andExpect {
			status { isOk() }
			content { json("[]") }
		}
	}

	@Test
	fun `two characters are enough`() {
		whenever(search.search(any())).thenReturn(emptyList())

		mockMvc.get("/search") { param("q", " li ") }.andExpect { status { isOk() } }

		verify(search).search("li")
	}

	@Test
	fun `rejects a missing q`() {
		mockMvc.get("/search").andExpect {
			status { isBadRequest() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
		verify(search, never()).search(any())
	}

	@Test
	fun `rejects a blank or one-character q`() {
		for (q in listOf("", "   ", "a", " a ")) {
			mockMvc.get("/search") { param("q", q) }
				.andExpectBadQuery("Query parameter 'q' must be at least 2 characters")
		}
		verify(search, never()).search(any())
	}
}
