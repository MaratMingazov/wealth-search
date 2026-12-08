package com.wealthsearch.persistence

import com.wealthsearch.TestVectors.vector
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.ClientSummary
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.domain.SummaryStatus
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration::class, DocumentRepository::class, ClientRepository::class)
class DocumentRepositoryTest {

	@Autowired
	lateinit var documents: DocumentRepository

	@Autowired
	lateinit var clients: ClientRepository

	@Autowired
	lateinit var jdbc: JdbcClient

	private lateinit var clientId: UUID

	private val bill = NewDocument("Electricity bill", "Account holder: John Doe. Supply address: 12 High Street.")

	@BeforeEach
	fun createClient() {
		clientId = clients.insert(NewClient("John", "Doe", "john@example.com", null, emptyList())).id
	}

	@Test
	fun `insert returns the stored document, pending, with a generated id and creation time`() {
		val stored = documents.insert(clientId, bill)

		assertEquals(clientId, stored.clientId)
		assertEquals(bill.title, stored.title)
		assertEquals(bill.content, stored.content)
		assertNotNull(stored.createdAt)
		assertEquals(DocumentStatus.PENDING, stored.status)
	}

	@Test
	fun `document of a missing client is rejected`() {
		assertFailsWith<DataIntegrityViolationException> { documents.insert(UUID.randomUUID(), bill) }
	}

	@Test
	fun `chunks are stored in list order with their embeddings`() {
		val document = documents.insert(clientId, bill)

		documents.insertChunks(
			document.id,
			listOf(EmbeddedChunk("Account holder: John Doe.", vector(0)), EmbeddedChunk("Supply address: 12 High Street.", vector(1, 2))),
		)

		val rows = jdbc.sql(
			"""
			SELECT chunk_index, content, embedding <=> CAST(:probe AS vector) AS distance
			FROM document_chunk WHERE document_id = :id ORDER BY chunk_index
			""".trimIndent(),
		)
			.param("id", document.id)
			.param("probe", DocumentRepository.toVectorLiteral(vector(0)))
			.query { rs, _ -> Triple(rs.getInt("chunk_index"), rs.getString("content"), rs.getDouble("distance")) }
			.list()

		assertEquals(listOf(0, 1), rows.map { it.first })
		assertEquals(listOf("Account holder: John Doe.", "Supply address: 12 High Street."), rows.map { it.second })
		// The stored vectors are the ones sent: chunk 0 is the probe itself, chunk 1 is orthogonal to it.
		assertEquals(0.0, rows[0].third, 1e-6)
		assertEquals(1.0, rows[1].third, 1e-6)
	}

	/** Stores a document of [client] (by default the current one) with one chunk per (text, vector) pair. */
	private fun store(title: String, vararg chunks: Pair<String, FloatArray>, client: UUID = clientId): UUID {
		val document = documents.insert(client, NewDocument(title, chunks.joinToString(" ") { it.first }))
		documents.insertChunks(document.id, chunks.map { EmbeddedChunk(it.first, it.second) })
		return document.id
	}

	// Cosine similarity to the query vector(0): vector(0) → 1.0, vector(0, 1) → 1/√2 ≈ 0.707, vector(2) → 0.0.
	private val query = vector(0)

	@Test
	fun `search returns documents best first, scored by their closest chunk`() {
		val partly = store("Partly", "half" to vector(0, 1))
		val exact = store("Exact", "far" to vector(1), "close" to vector(0))
		val unrelated = store("Unrelated", "other" to vector(2))

		val hits = documents.search(query, minScore = -1.0, limit = 10)

		assertEquals(listOf(exact, partly, unrelated), hits.map { it.document.id })
		assertEquals(listOf(1.0, 0.707, 0.0), hits.map { it.score }, 1e-3)
		// One hit per document; the snippet is the chunk that scored, not the document's first chunk.
		assertEquals(listOf("close", "half", "other"), hits.map { it.snippet })
	}

	@Test
	fun `search leaves out documents below the threshold`() {
		val exact = store("Exact", "close" to vector(0))
		store("Partly", "half" to vector(0, 1))

		assertEquals(listOf(exact), documents.search(query, minScore = 0.8, limit = 10).map { it.document.id })
	}

	@Test
	fun `search returns at most limit documents`() {
		val exact = store("Exact", "close" to vector(0))
		store("Partly", "half" to vector(0, 1))

		assertEquals(listOf(exact), documents.search(query, minScore = -1.0, limit = 1).map { it.document.id })
	}

	@Test
	fun `search returns the whole document and its client`() {
		val id = store("Electricity bill", "Account holder: John Doe." to vector(0), "Supply address: 12 High Street." to vector(1))

		val hit = documents.search(query, minScore = -1.0, limit = 10).single()

		assertEquals(id, hit.document.id)
		assertEquals("Electricity bill", hit.document.title)
		assertEquals("Account holder: John Doe. Supply address: 12 High Street.", hit.document.content)
		assertEquals(ClientSummary(clientId, "John", "Doe"), hit.client)
	}

	@Test
	fun `search with a client id returns only that client's documents`() {
		val johns = store("John's bill", "close" to vector(0))
		val maria = clients.insert(NewClient("Maria", "Garcia", "maria@example.com", null, emptyList())).id
		store("Maria's bill", "close" to vector(0), client = maria)

		val hits = documents.search(query, minScore = -1.0, limit = 10, clientId = clientId)

		assertEquals(listOf(johns), hits.map { it.document.id })
	}

	@Test
	fun `search without a client id returns documents of all clients`() {
		val johns = store("John's bill", "close" to vector(0))
		val maria = clients.insert(NewClient("Maria", "Garcia", "maria@example.com", null, emptyList())).id
		val marias = store("Maria's bill", "close" to vector(0), client = maria)

		val hits = documents.search(query, minScore = -1.0, limit = 10)

		assertEquals(setOf(johns, marias), hits.map { it.document.id }.toSet())
	}

	@Test
	fun `search with a client id of a client without documents finds nothing`() {
		store("John's bill", "close" to vector(0))

		assertEquals(emptyList(), documents.search(query, minScore = -1.0, limit = 10, clientId = UUID.randomUUID()))
	}

	@Test
	fun `search finds nothing when there are no documents`() {
		assertEquals(emptyList(), documents.search(query, minScore = -1.0, limit = 10))
	}

	private fun assertEquals(expected: List<Double>, actual: List<Double>, tolerance: Double) {
		assertEquals(expected.size, actual.size)
		expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, tolerance) }
	}

	@Test
	fun `finds a document only together with its client`() {
		val stored = documents.insert(clientId, bill)

		assertEquals(stored, documents.find(clientId, stored.id))
		assertNull(documents.find(UUID.randomUUID(), stored.id))
	}

	private fun setCreatedAt(documentId: UUID, at: String) =
		jdbc.sql("UPDATE document SET created_at = CAST(:at AS timestamptz) WHERE id = :id")
			.param("at", at).param("id", documentId).update()

	@Test
	fun `the queue gives the oldest pending document`() {
		// One test transaction gives every row the same now(), so the order is set explicitly.
		val newer = documents.insert(clientId, NewDocument("Payslip", "Net pay £3,412.75"))
		val older = documents.insert(clientId, bill)
		val indexed = documents.insert(clientId, NewDocument("Passport", "Number 533918274"))
		setCreatedAt(newer.id, "2026-12-02T10:00:00Z")
		setCreatedAt(older.id, "2026-12-02T09:00:00Z")
		setCreatedAt(indexed.id, "2026-12-02T08:00:00Z")
		documents.markIndexed(indexed.id)

		assertEquals(older.id, documents.lockNextPending()?.id)
	}

	@Test
	fun `marking indexed takes a document off the queue`() {
		val stored = documents.insert(clientId, bill)

		documents.markIndexed(stored.id)

		assertEquals(DocumentStatus.INDEXED, documents.find(clientId, stored.id)?.status)
		assertNull(documents.lockNextPending())
	}

	@Test
	fun `a failure keeps a document pending until the attempt limit, then fails it`() {
		val stored = documents.insert(clientId, bill)

		documents.recordFailure(stored.id, "boom", maxAttempts = 2)
		assertEquals(DocumentStatus.PENDING, documents.find(clientId, stored.id)?.status)

		documents.recordFailure(stored.id, "boom again", maxAttempts = 2)
		assertEquals(DocumentStatus.FAILED, documents.find(clientId, stored.id)?.status)
		assertNull(documents.lockNextPending())
		val (attempts, lastError) = jdbc.sql("SELECT attempts, last_error FROM document WHERE id = :id").param("id", stored.id)
			.query { rs, _ -> rs.getInt("attempts") to rs.getString("last_error") }.single()
		assertEquals(2, attempts)
		assertEquals("boom again", lastError)
	}

	// --- summary queue ---

	@Test
	fun `the summary queue gives the oldest document whose indexing is over`() {
		val newer = documents.insert(clientId, NewDocument("Payslip", "Net pay £3,412.75"))
		val older = documents.insert(clientId, bill)
		val failedIndexing = documents.insert(clientId, NewDocument("Statement", "Closing balance £12,000"))
		val stillIndexing = documents.insert(clientId, NewDocument("Passport", "Number 533918274"))
		setCreatedAt(newer.id, "2026-12-02T10:00:00Z")
		setCreatedAt(older.id, "2026-12-02T09:00:00Z")
		setCreatedAt(failedIndexing.id, "2026-12-02T08:30:00Z")
		setCreatedAt(stillIndexing.id, "2026-12-02T08:00:00Z")
		documents.markIndexed(newer.id)
		documents.markIndexed(older.id)
		documents.recordFailure(failedIndexing.id, "boom", maxAttempts = 1)

		// The oldest, stillIndexing, is skipped: indexing first. A failed indexing still gets a summary.
		assertEquals(failedIndexing.id, documents.lockNextPendingSummary()?.id)
	}

	@Test
	fun `a document waiting for indexing is not taken for a summary`() {
		documents.insert(clientId, bill)

		assertNull(documents.lockNextPendingSummary())
	}

	@Test
	fun `saving a summary marks it done and takes the document off the summary queue`() {
		val stored = documents.insert(clientId, bill)
		documents.markIndexed(stored.id)

		documents.saveSummary(stored.id, "An electricity bill for John Doe.")

		val found = documents.find(clientId, stored.id)
		assertEquals("An electricity bill for John Doe.", found?.summary)
		assertEquals(SummaryStatus.DONE, found?.summaryStatus)
		assertNull(documents.lockNextPendingSummary())
	}

	@Test
	fun `a summary failure keeps it pending until the attempt limit, then fails it`() {
		val stored = documents.insert(clientId, bill)
		documents.markIndexed(stored.id)

		documents.recordSummaryFailure(stored.id, "boom", maxAttempts = 2)
		assertEquals(SummaryStatus.PENDING, documents.find(clientId, stored.id)?.summaryStatus)

		documents.recordSummaryFailure(stored.id, "boom again", maxAttempts = 2)
		val found = documents.find(clientId, stored.id)
		assertEquals(SummaryStatus.FAILED, found?.summaryStatus)
		assertNull(found?.summary)
		// Indexing is not affected: the document is still searchable.
		assertEquals(DocumentStatus.INDEXED, found?.status)
		assertNull(documents.lockNextPendingSummary())
		val (attempts, error) = jdbc.sql("SELECT summary_attempts, summary_error FROM document WHERE id = :id").param("id", stored.id)
			.query { rs, _ -> rs.getInt("summary_attempts") to rs.getString("summary_error") }.single()
		assertEquals(2, attempts)
		assertEquals("boom again", error)
	}

	@Test
	fun `search returns the document with its summary`() {
		val id = store("Electricity bill", "Account holder: John Doe." to vector(0))
		documents.saveSummary(id, "An electricity bill for John Doe.")

		val hit = documents.search(query, minScore = -1.0, limit = 10).single()

		assertEquals("An electricity bill for John Doe.", hit.document.summary)
		assertEquals(SummaryStatus.DONE, hit.document.summaryStatus)
	}

	@Test
	fun `vector literal is pgvector's text form`() {
		assertEquals("[0.5,-1.0,0.0]", DocumentRepository.toVectorLiteral(floatArrayOf(0.5f, -1f, 0f)))
	}
}
