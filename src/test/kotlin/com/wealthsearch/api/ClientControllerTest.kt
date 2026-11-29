package com.wealthsearch.api

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.NewClient
import com.wealthsearch.service.ClientService
import com.wealthsearch.service.EmailAlreadyExistsException
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import java.util.UUID
import kotlin.test.assertEquals

@WebMvcTest(ClientController::class)
class ClientControllerTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@MockitoBean
	lateinit var clients: ClientService

	private val id = UUID.fromString("7f1c2a4e-8a8b-4c43-9a0e-2a5d3c1b9e10")

	/** Stubs the service to echo the client back with [id]; returns what the service received. */
	private fun echoService(): MutableList<NewClient> {
		val received = mutableListOf<NewClient>()
		whenever(clients.create(any())).thenAnswer {
			val c = it.getArgument<NewClient>(0).also(received::add)
			Client(id, c.firstName, c.lastName, c.email, c.description, c.socialLinks)
		}
		return received
	}

	private fun postClient(body: String): ResultActionsDsl =
		mockMvc.post("/clients") {
			contentType = MediaType.APPLICATION_JSON
			content = body
		}

	private fun ResultActionsDsl.andExpectViolations(vararg fields: String) = andExpect {
		status { isBadRequest() }
		content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		// No "type" member means "about:blank" (RFC 9457, 3.1.1); Spring 7 leaves it unset.
		jsonPath("$.type") { doesNotExist() }
		jsonPath("$.title") { value("Bad Request") }
		jsonPath("$.status") { value(400) }
		jsonPath("$.detail") { value("Request validation failed") }
		jsonPath("$.errors[*].field") { value(contains(*fields)) }
	}

	@Test
	fun `creates a client and returns it in snake_case`() {
		echoService()

		postClient(
			"""
			{"first_name": "John", "last_name": "Doe", "email": "john.doe@example.com",
			 "description": "Retired surgeon", "social_links": ["https://linkedin.com/in/johndoe"]}
			""",
		).andExpect {
			status { isCreated() }
			jsonPath("$.id") { value(id.toString()) }
			jsonPath("$.first_name") { value("John") }
			jsonPath("$.last_name") { value("Doe") }
			jsonPath("$.email") { value("john.doe@example.com") }
			jsonPath("$.description") { value("Retired surgeon") }
			jsonPath("$.social_links[0]") { value("https://linkedin.com/in/johndoe") }
		}
	}

	@Test
	fun `normalizes input before passing it on`() {
		val received = echoService()

		postClient(
			"""{"first_name": "  John ", "last_name": " Doe", "email": " John.Doe@Example.COM ",
			    "description": " Retired ", "social_links": [" https://x.com/jd "]}""",
		).andExpect {
			status { isCreated() }
			jsonPath("$.email") { value("john.doe@example.com") }
		}

		assertEquals(
			NewClient("John", "Doe", "john.doe@example.com", "Retired", listOf("https://x.com/jd")),
			received.single(),
		)
	}

	@Test
	fun `optional fields may be omitted`() {
		val received = echoService()

		postClient("""{"first_name": "John", "last_name": "Doe", "email": "john.doe@example.com"}""")
			.andExpect {
				status { isCreated() }
				jsonPath("$.social_links") { isEmpty() }
			}

		assertEquals(NewClient("John", "Doe", "john.doe@example.com", null, emptyList()), received.single())
	}

	@Test
	fun `reports every missing required field at once`() {
		postClient("{}").andExpectViolations("email", "first_name", "last_name")
	}

	@Test
	fun `rejects blank values`() {
		postClient("""{"first_name": "   ", "last_name": "", "email": "  "}""")
			.andExpectViolations("email", "first_name", "last_name")
	}

	@Test
	fun `rejects a malformed email`() {
		postClient("""{"first_name": "John", "last_name": "Doe", "email": "john.doe.example.com"}""")
			.andExpectViolations("email")
	}

	@Test
	fun `enforces length limits`() {
		echoService()
		val ok = """{"first_name": "${"a".repeat(100)}", "last_name": "Doe", "email": "j@example.com",
		             "description": "${"d".repeat(2000)}"}"""
		postClient(ok).andExpect { status { isCreated() } }

		// Well-formed but 255 characters long, so only the length limit is violated.
		val longEmail = "j@" + "${"a".repeat(63)}.".repeat(3) + "b".repeat(57) + ".com"
		assertEquals(255, longEmail.length)
		postClient(
			"""{"first_name": "${"a".repeat(101)}", "last_name": "${"b".repeat(101)}",
			    "email": "$longEmail", "description": "${"d".repeat(2001)}"}""",
		).andExpectViolations("description", "email", "first_name", "last_name")
	}

	@Test
	fun `limits social links and rejects blank ones`() {
		val links = (1..21).joinToString { "\"https://example.com/$it\"" }
		postClient("""{"first_name": "John", "last_name": "Doe", "email": "j@example.com", "social_links": [$links]}""")
			.andExpectViolations("social_links")

		postClient(
			"""{"first_name": "John", "last_name": "Doe", "email": "j@example.com",
			    "social_links": ["https://x.com/jd", " ", null]}""",
		).andExpectViolations("social_links[1]", "social_links[2]")
	}

	@Test
	fun `rejects malformed JSON`() {
		postClient("""{"first_name": """).andExpect {
			status { isBadRequest() }
			content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
		}
	}

	@Test
	fun `returns 409 when the email is taken`() {
		whenever(clients.create(any())).thenThrow(EmailAlreadyExistsException("john.doe@example.com"))

		postClient("""{"first_name": "John", "last_name": "Doe", "email": "john.doe@example.com"}""")
			.andExpect {
				status { isConflict() }
				content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
				jsonPath("$.status") { value(409) }
				jsonPath("$.detail") { value("Client with email john.doe@example.com already exists") }
			}
	}

	@Test
	fun `hides internal details on unexpected errors`() {
		whenever(clients.create(any())).thenThrow(IllegalStateException("connection refused to db-host:5432"))

		postClient("""{"first_name": "John", "last_name": "Doe", "email": "john.doe@example.com"}""")
			.andExpect {
				status { isInternalServerError() }
				content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
				jsonPath("$.detail") { value("Internal error") }
			}
	}
}
