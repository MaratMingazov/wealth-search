package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertEquals

/** The generated OpenAPI document must describe the contract from the assignment, in its snake_case names. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class OpenApiSpecTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@Autowired
	lateinit var mapper: JsonMapper

	private val spec: JsonNode by lazy {
		mapper.readTree(mockMvc.get("/v3/api-docs").andReturn().response.contentAsString)
	}

	private fun at(pointer: String): JsonNode = spec.at(pointer)
	private fun keys(pointer: String): Set<String> = at(pointer).properties().map { it.key }.toSet()
	private fun strings(pointer: String): Set<String> = at(pointer).let { a -> (0 until a.size()).map { a[it].asString() } }.toSet()
	private fun ref(pointer: String): String = at("$pointer/\$ref").asString()

	private val clientFields = setOf("id", "first_name", "last_name", "email", "description", "social_links")
	private val createClient = "/paths/~1clients/post"

	@Test
	fun `POST clients request matches the contract`() {
		assertEquals("Wealth Search API", at("/info/title").asString())
		assertEquals(
			"#/components/schemas/CreateClientRequest",
			ref("$createClient/requestBody/content/application~1json/schema"),
		)
		assertEquals(clientFields - "id", keys("/components/schemas/CreateClientRequest/properties"))
		assertEquals(setOf("first_name", "last_name", "email"), strings("/components/schemas/CreateClientRequest/required"))
		assertEquals("email", at("/components/schemas/CreateClientRequest/properties/email/format").asString())
	}

	@Test
	fun `POST clients responses match the contract`() {
		assertEquals(setOf("201", "400", "409"), keys("$createClient/responses"))
		assertEquals(
			"#/components/schemas/ClientResponse",
			ref("$createClient/responses/201/content/application~1json/schema"),
		)
		assertEquals(clientFields, keys("/components/schemas/ClientResponse/properties"))
		for (code in listOf("400", "409")) {
			assertEquals(
				"#/components/schemas/Problem",
				ref("$createClient/responses/$code/content/application~1problem+json/schema"),
			)
		}
		assertEquals(setOf("title", "status", "detail", "errors"), keys("/components/schemas/Problem/properties"))
	}

	@Test
	fun `Swagger UI is served`() {
		mockMvc.get("/swagger-ui/index.html").andExpect { status { isOk() } }
	}
}
