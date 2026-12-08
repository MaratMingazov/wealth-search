package com.wealthsearch.api

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.ClientMatch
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
	private fun elements(array: JsonNode): List<JsonNode> = (0 until array.size()).map { array[it] }
	private fun strings(pointer: String): Set<String> = elements(at(pointer)).map { it.asString() }.toSet()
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

	private val createDocument = "/paths/~1clients~1{id}~1documents/post"

	@Test
	fun `POST documents request matches the contract`() {
		assertEquals("id", at("$createDocument/parameters/0/name").asString())
		assertEquals("uuid", at("$createDocument/parameters/0/schema/format").asString())
		assertEquals(
			"#/components/schemas/CreateDocumentRequest",
			ref("$createDocument/requestBody/content/application~1json/schema"),
		)
		assertEquals(setOf("title", "content"), keys("/components/schemas/CreateDocumentRequest/properties"))
		assertEquals(setOf("title", "content"), strings("/components/schemas/CreateDocumentRequest/required"))
	}

	@Test
	fun `POST documents responses match the contract`() {
		assertEquals(setOf("201", "400", "404", "409"), keys("$createDocument/responses"))
		assertEquals(
			"#/components/schemas/DocumentResponse",
			ref("$createDocument/responses/201/content/application~1json/schema"),
		)
		// The contract's fields, plus the indexing and summary state (response models may be extended).
		assertEquals(
			setOf("id", "client_id", "title", "content", "created_at", "status", "summary", "summary_status"),
			keys("/components/schemas/DocumentResponse/properties"),
		)
		assertEquals(
			setOf("pending", "indexed", "failed"),
			strings("/components/schemas/DocumentResponse/properties/status/enum"),
		)
		for (code in listOf("400", "404", "409")) {
			assertEquals(
				"#/components/schemas/Problem",
				ref("$createDocument/responses/$code/content/application~1problem+json/schema"),
			)
		}
	}

	private val getDocument = "/paths/~1clients~1{id}~1documents~1{documentId}/get"

	@Test
	fun `GET a document shows its status`() {
		assertEquals(setOf("200", "400", "404"), keys("$getDocument/responses"))
		assertEquals(
			"#/components/schemas/DocumentResponse",
			ref("$getDocument/responses/200/content/application~1json/schema"),
		)
	}

	@Test
	fun `a document carries its summary and summary status`() {
		val properties = "/components/schemas/DocumentResponse/properties"
		assertEquals("string", at("$properties/summary/type").asString())
		assertEquals(listOf("pending", "done", "failed"), elements(at("$properties/summary_status/enum")).map { it.asString() })
	}

	private val search = "/paths/~1search/get"

	/** Own properties of a schema that springdoc renders as `allOf: [parent, {properties}]`. */
	private fun ownProperties(schema: String): JsonNode =
		elements(at("/components/schemas/$schema/allOf")).first { it.has("properties") }.get("properties")

	@Test
	fun `GET search documents q and its responses`() {
		assertEquals("q", at("$search/parameters/0/name").asString())
		assertEquals(true, at("$search/parameters/0/required").asBoolean())
		assertEquals(2, at("$search/parameters/0/schema/minLength").asInt())

		assertEquals(setOf("200", "400", "503"), keys("$search/responses"))
		for (code in listOf("400", "503")) {
			assertEquals("#/components/schemas/Problem", ref("$search/responses/$code/content/application~1problem+json/schema"))
		}
	}

	@Test
	fun `GET search items are typed results`() {
		val items = at("$search/responses/200/content/application~1json/schema/items")
		assertEquals("array", at("$search/responses/200/content/application~1json/schema/type").asString())
		assertEquals(
			listOf("#/components/schemas/ClientSearchHit", "#/components/schemas/DocumentSearchHit"),
			elements(items.get("oneOf")).map { it.get("\$ref").asString() },
		)
		for (type in listOf("client", "document")) {
			assertEquals(
				"#/components/schemas/${type.replaceFirstChar { it.uppercase() }}SearchHit",
				at("/components/schemas/SearchHitResponse/discriminator/mapping/$type").asString(),
			)
		}

		val client = ownProperties("ClientSearchHit")
		assertEquals(setOf("type", "match", "client"), client.properties().map { it.key }.toSet())
		assertEquals(listOf("client"), elements(client.get("type").get("enum")).map { it.asString() })
		assertEquals("#/components/schemas/ClientResponse", client.get("client").get("\$ref").asString())

		val document = ownProperties("DocumentSearchHit")
		assertEquals(setOf("type", "score", "document", "client", "snippet"), document.properties().map { it.key }.toSet())
		assertEquals(listOf("document"), elements(document.get("type").get("enum")).map { it.asString() })
		// The same Document schema as POST /clients/{id}/documents returns.
		assertEquals("#/components/schemas/DocumentResponse", document.get("document").get("\$ref").asString())
		assertEquals("#/components/schemas/ClientSummary", document.get("client").get("\$ref").asString())
		assertEquals(setOf("id", "first_name", "last_name"), keys("/components/schemas/ClientSummary/properties"))
	}

	@Test
	fun `documented match values are exactly ClientMatch, in its order`() {
		assertEquals(
			ClientMatch.entries.map { it.name.lowercase() },
			elements(ownProperties("ClientSearchHit").get("match").get("enum")).map { it.asString() },
		)
	}

	@Test
	fun `Swagger UI is served`() {
		mockMvc.get("/swagger-ui/index.html").andExpect { status { isOk() } }
	}
}
