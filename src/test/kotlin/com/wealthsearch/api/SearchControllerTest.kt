package com.wealthsearch.api

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.ClientMatch
import com.wealthsearch.service.SearchService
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
