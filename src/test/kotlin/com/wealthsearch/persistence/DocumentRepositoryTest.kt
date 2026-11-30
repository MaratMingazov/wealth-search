package com.wealthsearch.persistence

import com.wealthsearch.TestVectors.vector
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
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
	fun `insert returns the stored document with a generated id and creation time`() {
		val stored = documents.insert(clientId, bill)

		assertEquals(clientId, stored.clientId)
		assertEquals(bill.title, stored.title)
		assertEquals(bill.content, stored.content)
		assertNotNull(stored.createdAt)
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

	@Test
	fun `vector literal is pgvector's text form`() {
		assertEquals("[0.5,-1.0,0.0]", DocumentRepository.toVectorLiteral(floatArrayOf(0.5f, -1f, 0f)))
	}
}
