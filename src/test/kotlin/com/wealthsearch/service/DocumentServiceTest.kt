package com.wealthsearch.service

import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.FakeEmbeddingModel
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.ai.document.Document as AiDocument
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Real Postgres and real transactions (not a test transaction rolled back after each test), so the
 * "fully searchable or not stored" guarantee is observable. The model is the fake.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class DocumentServiceTest {

	@Autowired lateinit var service: DocumentService
	@Autowired lateinit var model: FakeEmbeddingModel
	@Autowired lateinit var clients: ClientRepository
	@Autowired lateinit var documents: DocumentRepository
	@Autowired lateinit var chunker: Chunker
	@Autowired lateinit var transaction: TransactionTemplate
	@Autowired lateinit var jdbc: JdbcClient

	private lateinit var clientId: UUID

	private val bill = NewDocument("Electricity bill", "Account holder: John Doe. Supply address: 12 High Street, London.")

	/** About 900 tokens: several chunks. */
	private val contract = NewDocument(
		"Employment contract",
		(1..60).joinToString(" ") { "Clause $it sets out the obligations of the parties regarding item $it." },
	)

	@BeforeEach
	fun setUp() {
		clientId = clients.insert(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
		model.received.clear()
	}

	private fun documentCount() =
		jdbc.sql("SELECT count(*) FROM document WHERE client_id = :id").param("id", clientId).query(Int::class.java).single()

	private fun chunks(documentId: UUID): List<String> =
		jdbc.sql("SELECT content FROM document_chunk WHERE document_id = :id ORDER BY chunk_index")
			.param("id", documentId)
			.query { rs, _ -> rs.getString("content") }
			.list()

	/** The service with another model, sharing the real database and transactions. */
	private fun serviceWith(model: EmbeddingModel) =
		DocumentService(clients, documents, chunker, Embedder(model, documentPrefix = ""), transaction)

	@Test
	fun `stores the document and one chunk per piece of content`() {
		val stored = service.create(clientId, contract)

		assertEquals(clientId, stored.clientId)
		assertEquals(contract.title, stored.title)
		assertEquals(contract.content, stored.content)
		val expected = chunker.split(contract.content)
		assertTrue(expected.size > 1)
		assertEquals(expected, chunks(stored.id))
	}

	@Test
	fun `the model gets each chunk with the title, in one call`() {
		service.create(clientId, bill)

		assertEquals(listOf("Electricity bill\n${bill.content}"), model.received)
	}

	@Test
	fun `a missing client is rejected before the model is called`() {
		assertFailsWith<ClientNotFoundException> { service.create(UUID.randomUUID(), bill) }

		assertEquals(emptyList(), model.received)
	}

	@Test
	fun `nothing is stored when the model fails`() {
		val failing = serviceWith(FailingModel())

		assertFailsWith<IllegalStateException> { failing.create(clientId, bill) }

		assertEquals(0, documentCount())
	}

	@Test
	fun `nothing is stored when saving a chunk fails`() {
		// Vectors of the wrong dimension: the document row is inserted, then the chunk insert fails.
		val wrongDimension = serviceWith(WrongDimensionModel())

		assertFailsWith<DataIntegrityViolationException> { wrongDimension.create(clientId, bill) }

		assertEquals(0, documentCount())
	}

	private class FailingModel : EmbeddingModel {
		override fun call(request: EmbeddingRequest): EmbeddingResponse = throw IllegalStateException("Ollama is down")
		override fun embed(document: AiDocument): FloatArray = throw IllegalStateException("Ollama is down")
	}

	private class WrongDimensionModel : EmbeddingModel {
		override fun call(request: EmbeddingRequest) =
			EmbeddingResponse(request.instructions.mapIndexed { i, _ -> Embedding(floatArrayOf(1f, 0f, 0f), i) })
		override fun embed(document: AiDocument) = floatArrayOf(1f, 0f, 0f)
	}
}
