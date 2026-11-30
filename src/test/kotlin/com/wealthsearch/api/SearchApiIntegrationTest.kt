package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.util.UUID

/** `POST /clients` then `GET /search` against a real Postgres: the example from the assignment end to end. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class SearchApiIntegrationTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@Test
	fun `a client is found by part of the email domain`() {
		// A unique domain, so other tests' clients in the shared database do not interfere.
		val company = "Wealth${UUID.randomUUID().toString().take(8)}"
		mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"first_name": "John", "last_name": "Doe", "email": "john.doe@${company.lowercase()}.com"}"""
		}.andExpect { status { isCreated() } }

		mockMvc.get("/search") { param("q", company) }.andExpect {
			status { isOk() }
			jsonPath("$.length()") { value(1) }
			jsonPath("$[0].type") { value("client") }
			jsonPath("$[0].match") { value("email_substring") }
			jsonPath("$[0].client.email") { value("john.doe@${company.lowercase()}.com") }
		}
	}
}
