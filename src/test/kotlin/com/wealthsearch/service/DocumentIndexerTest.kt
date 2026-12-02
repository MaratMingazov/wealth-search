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
import org.springframework.ai.document.Document as AiDocument
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.ResourceAccessException
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Background indexing on a real Postgres with real transactions, so "searchable with all chunks or still pending"
 * and the row locking are observable. Starts from an empty table: the indexer takes any pending document.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class DocumentIndexerTest {

	@Autowired lateinit var indexer: DocumentIndexer
	@Autowired lateinit var model: FakeEmbeddingModel
	@Autowired lateinit var service: DocumentService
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
		jdbc.sql("DELETE FROM document").update()
		clientId = clients.insert(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
		model.received.clear()
	}

	private class State(val status: String, val attempts: Int, val lastError: String?)

	private fun state(documentId: UUID) =
		jdbc.sql("SELECT status, attempts, last_error FROM document WHERE id = :id").param("id", documentId)
			.query { rs, _ -> State(rs.getString("status"), rs.getInt("attempts"), rs.getString("last_error")) }
			.single()

	private fun chunks(documentId: UUID): List<String> =
		jdbc.sql("SELECT content FROM document_chunk WHERE document_id = :id ORDER BY chunk_index")
			.param("id", documentId)
			.query { rs, _ -> rs.getString("content") }
			.list()

	/** An indexer with another model, sharing the real database and transactions. */
	private fun indexerWith(model: EmbeddingModel) =
		DocumentIndexer(documents, chunker, Embedder(model, documentPrefix = "", queryPrefix = ""), transaction, maxAttempts = 3)

	@Test
	fun `a pending document gets one chunk per piece of content and becomes indexed`() {
		val stored = service.create(clientId, contract)

		assertTrue(indexer.indexNext())

		val expected = chunker.split(contract.content)
		assertTrue(expected.size > 1)
		assertEquals(expected, chunks(stored.id))
		assertEquals("indexed", state(stored.id).status)
		// The model gets each chunk with the title, in one call.
		assertEquals(expected.map { "Employment contract\n$it" }, model.received)
		assertFalse(indexer.indexNext())
	}

	@Test
	fun `the oldest pending document goes first`() {
		val first = service.create(clientId, bill)
		val second = service.create(clientId, contract)

		indexer.indexNext()

		assertEquals("indexed", state(first.id).status)
		assertEquals("pending", state(second.id).status)
	}

	@Test
	fun `while the model is unavailable a document stays pending, and the attempt is not counted`() {
		val stored = service.create(clientId, bill)

		assertFalse(indexerWith(FailingModel(ResourceAccessException("Connection refused"))).indexNext())

		assertEquals("pending", state(stored.id).status)
		assertEquals(0, state(stored.id).attempts)
		assertEquals(emptyList(), chunks(stored.id))
	}

	@Test
	fun `other failures are counted, and at the limit the document is failed and no longer taken`() {
		val stored = service.create(clientId, bill)
		val failing = indexerWith(FailingModel(IllegalStateException("model returned garbage")))

		assertTrue(failing.indexNext())
		assertEquals("pending", state(stored.id).status)
		assertEquals(1, state(stored.id).attempts)

		failing.indexPending()

		val failed = state(stored.id)
		assertEquals("failed", failed.status)
		assertEquals(3, failed.attempts)
		assertNotNull(failed.lastError)
		assertFalse(indexer.indexNext())
		assertEquals(emptyList(), chunks(stored.id))
	}

	@Test
	fun `no chunk is kept when storing one fails`() {
		// Vectors of the wrong dimension: the first chunk insert fails, the whole indexing transaction rolls back.
		val stored = service.create(clientId, contract)

		indexerWith(WrongDimensionModel()).indexNext()

		assertEquals(emptyList(), chunks(stored.id))
		assertEquals("pending", state(stored.id).status)
		assertEquals(1, state(stored.id).attempts)
	}

	@Test
	fun `concurrent workers take different documents`() {
		val first = service.create(clientId, bill)
		val second = service.create(clientId, contract)
		// The model lets the workers through only together: each holds its document's row lock by then. Without
		// SKIP LOCKED the second worker would wait for the first's row and the barrier would time out.
		val barrier = CyclicBarrier(2)
		val racing = indexerWith(object : EmbeddingModel {
			private val fake = FakeEmbeddingModel()
			override fun call(request: EmbeddingRequest): EmbeddingResponse {
				barrier.await(10, TimeUnit.SECONDS)
				return fake.call(request)
			}
			override fun embed(document: AiDocument): FloatArray = fake.embed(document)
		})

		val pool = Executors.newFixedThreadPool(2)
		val taken = try {
			List(2) { pool.submit<Boolean> { racing.indexNext() } }.map { it.get(30, TimeUnit.SECONDS) }
		} finally {
			pool.shutdown()
		}

		assertEquals(listOf(true, true), taken)
		assertEquals(chunker.split(bill.content), chunks(first.id))
		assertEquals(chunker.split(contract.content), chunks(second.id))
		assertNull(transaction.execute { documents.lockNextPending() }) // nothing left pending
	}

	private class FailingModel(private val error: RuntimeException) : EmbeddingModel {
		override fun call(request: EmbeddingRequest): EmbeddingResponse = throw error
		override fun embed(document: AiDocument): FloatArray = throw error
	}

	private class WrongDimensionModel : EmbeddingModel {
		override fun call(request: EmbeddingRequest) =
			EmbeddingResponse(request.instructions.mapIndexed { i, _ -> Embedding(floatArrayOf(1f, 0f, 0f), i) })
		override fun embed(document: AiDocument) = floatArrayOf(1f, 0f, 0f)
	}
}
