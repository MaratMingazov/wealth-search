package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.UUID

/** The whole chain against a real Postgres: validation → service → SQL → unique index → `409`. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ClientApiIntegrationTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	private fun postClient(email: String) =
		mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = """{"first_name": "John", "last_name": "Doe", "email": "$email"}"""
		}

	@Test
	fun `stores the email lower-cased and rejects a duplicate differing only in case`() {
		val local = "john.doe.${UUID.randomUUID()}"

		postClient("$local@Example.COM").andExpect {
			status { isCreated() }
			jsonPath("$.email") { value("$local@example.com") }
		}

		postClient("${local.uppercase()}@example.com").andExpect {
			status { isConflict() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
	}
}
