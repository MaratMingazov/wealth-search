package com.wealthsearch.quality

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.service.ClientService
import com.wealthsearch.service.DocumentIndexer
import com.wealthsearch.service.DocumentService
import com.wealthsearch.service.SearchService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.util.UUID
import kotlin.test.assertTrue

/**
 * Semantic search on the real embedding model, with the application's settings (model, query prefix, threshold):
 * the guarantees the search makes, and nothing more.
 *
 * - A query on a topic finds every relevant document of [QualityDataset]: above the threshold, within the limit.
 * - An off-topic query finds no documents.
 *
 * The order of the found documents is not checked: on mxbai-embed-large irrelevant documents on neighbouring topics
 * may rank above relevant ones (NOTES.md, "Замеры"). Needs Ollama: `./gradlew qualityTest`.
 */
@Tag("quality")
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SearchQualityTest {

	@Autowired lateinit var clients: ClientService
	@Autowired lateinit var documents: DocumentService
	@Autowired lateinit var indexer: DocumentIndexer
	@Autowired lateinit var jdbc: JdbcClient
	@Autowired lateinit var mockMvc: MockMvc

	private lateinit var ids: Map<String, UUID>

	@BeforeAll
	fun load() {
		QualityDataset.reset(jdbc)
		ids = QualityDataset.load(clients, documents, indexer)
	}

	fun onTopic() = QualityDataset.queries.filter { it.relevant.isNotEmpty() }.map { it.text }
	fun offTopic() = QualityDataset.queries.filter { it.relevant.isEmpty() }.map { it.text }

	private fun query(text: String) = QualityDataset.queries.single { it.text == text }

	/** What was found, for failure messages: `key (score)`, best first. */
	private fun describe(hits: List<DocumentHit>): String {
		val keyById = ids.entries.associate { (key, id) -> id to key }
		return hits.joinToString { "${keyById[it.document.id]} (%.3f)".format(it.score) }
	}

	@ParameterizedTest
	@MethodSource("onTopic")
	fun `a query finds every relevant document`(text: String) {
		val hits = documents.search(text, SearchService.DOCUMENT_LIMIT)
		val found = hits.map { it.document.id }.toSet()

		val missing = query(text).relevant.filter { ids.getValue(it) !in found }
		assertTrue(missing.isEmpty(), "'$text' missed $missing; found: ${describe(hits)}")
	}

	@ParameterizedTest
	@MethodSource("offTopic")
	fun `an off-topic query finds no documents`(text: String) {
		val hits = documents.search(text, SearchService.DOCUMENT_LIMIT)

		assertTrue(hits.isEmpty(), "'$text' found: ${describe(hits)}")
	}

	/** The example from the assignment, through the HTTP API. */
	@Test
	fun `address proof finds the utility bill`() {
		val bill = ids.getValue("electricity_bill").toString()

		mockMvc.get("/search") { param("q", "address proof") }.andExpect {
			status { isOk() }
			jsonPath("$[?(@.type == 'document' && @.document.id == '$bill')].document.content") {
				value(hasItem(containsString("Utility bill")))
			}
		}
	}
}
