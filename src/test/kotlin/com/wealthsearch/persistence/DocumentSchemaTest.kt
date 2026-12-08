package com.wealthsearch.persistence

import com.wealthsearch.TestVectors.DIMENSIONS
import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration::class)
class DocumentSchemaTest {

	@Autowired
	lateinit var jdbc: JdbcClient

	private lateinit var clientId: UUID

	@BeforeEach
	fun createClient() {
		clientId = jdbc.sql("INSERT INTO client (first_name, last_name, email) VALUES ('John', 'Doe', 'john@example.com') RETURNING id")
			.query(UUID::class.java)
			.single()
	}

	private fun insertDocument(
		clientId: UUID = this.clientId,
		title: String = "Electricity bill",
		content: String = "Account holder: John Doe",
	): UUID =
		jdbc.sql("INSERT INTO document (client_id, title, content) VALUES (:clientId, :title, :content) RETURNING id")
			.param("clientId", clientId)
			.param("title", title)
			.param("content", content)
			.query(UUID::class.java)
			.single()

	/** A chunk whose embedding has [dimensions] components, all equal to [value]. */
	private fun insertChunk(documentId: UUID, index: Int, dimensions: Int = DIMENSIONS, value: Double = 0.1) =
		jdbc.sql(
			"""
			INSERT INTO document_chunk (document_id, chunk_index, content, embedding)
			VALUES (:documentId, :index, 'Account holder: John Doe', array_fill(:value::real, ARRAY[:dimensions])::vector)
			""",
		)
			.param("documentId", documentId)
			.param("index", index)
			.param("value", value)
			.param("dimensions", dimensions)
			.update()

	private fun chunkCount(documentId: UUID): Int =
		jdbc.sql("SELECT count(*) FROM document_chunk WHERE document_id = :documentId")
			.param("documentId", documentId)
			.query(Int::class.java)
			.single()

	@Test
	fun `document gets id and created_at`() {
		val row = jdbc.sql("SELECT id, created_at FROM document WHERE id = :id")
			.param("id", insertDocument())
			.query { rs, _ -> rs.getObject("id") to rs.getObject("created_at") }
			.single()

		assertNotNull(row.first)
		assertNotNull(row.second)
	}

	@Test
	fun `document of a missing client is rejected`() {
		assertFailsWith<DataIntegrityViolationException> { insertDocument(clientId = UUID.randomUUID()) }
	}

	@Test
	fun `chunks are stored with an embedding of the model dimension`() {
		val documentId = insertDocument()
		insertChunk(documentId, 0)
		insertChunk(documentId, 1)

		assertEquals(2, chunkCount(documentId))
	}

	@Test
	fun `embedding of another dimension is rejected`() {
		val documentId = insertDocument()

		assertFailsWith<DataIntegrityViolationException> { insertChunk(documentId, 0, dimensions = 768) }
	}

	@Test
	fun `a client cannot have the same content twice, even under another title`() {
		insertDocument(title = "Electricity bill")

		assertFailsWith<DuplicateKeyException> { insertDocument(title = "Utility bill") }
	}

	@Test
	fun `the same content is allowed for another client, and other content for the same client`() {
		val other = jdbc.sql("INSERT INTO client (first_name, last_name, email) VALUES ('Jane', 'Doe', 'jane@example.com') RETURNING id")
			.query(UUID::class.java)
			.single()
		insertDocument()

		insertDocument(clientId = other)
		insertDocument(content = "Account holder: John Doe. Total due £118.55")
	}

	@Test
	fun `long content fits the unique index`() {
		// Random, so Postgres cannot compress it into the index. Indexed as is, it fails: "index row requires 11112
		// bytes, maximum size is 8191" (checked on pgvector/pgvector:0.8.7-pg17).
		insertDocument(content = (1..300).joinToString(" ") { UUID.randomUUID().toString() })
	}

	@Test
	fun `a document starts pending, and only known statuses are accepted`() {
		val documentId = insertDocument()

		assertEquals("pending", jdbc.sql("SELECT status FROM document WHERE id = :id").param("id", documentId).query(String::class.java).single())
		assertFailsWith<DataIntegrityViolationException> {
			jdbc.sql("UPDATE document SET status = 'done' WHERE id = :id").param("id", documentId).update()
		}
	}

	@Test
	fun `a document starts without a summary, pending, and only known summary statuses are accepted`() {
		val documentId = insertDocument()

		val row = jdbc.sql("SELECT summary, summary_status, summary_attempts FROM document WHERE id = :id")
			.param("id", documentId)
			.query { rs, _ -> Triple(rs.getString("summary"), rs.getString("summary_status"), rs.getInt("summary_attempts")) }
			.single()
		assertEquals(Triple(null, "pending", 0), row)

		assertFailsWith<DataIntegrityViolationException> {
			jdbc.sql("UPDATE document SET summary_status = 'indexed' WHERE id = :id").param("id", documentId).update()
		}
	}

	@Test
	fun `chunk index is unique within a document`() {
		val documentId = insertDocument()
		insertChunk(documentId, 0)

		assertFailsWith<DuplicateKeyException> { insertChunk(documentId, 0) }
	}

	@Test
	fun `deleting a document deletes its chunks`() {
		val documentId = insertDocument()
		insertChunk(documentId, 0)

		jdbc.sql("DELETE FROM document WHERE id = :id").param("id", documentId).update()

		assertEquals(0, chunkCount(documentId))
	}

	@Test
	fun `cosine distance operator is available`() {
		val documentId = insertDocument()
		insertChunk(documentId, 0, value = 0.1)

		// Same direction as the stored vector (all components equal), so the cosine similarity is 1.
		val similarity = jdbc.sql(
			"SELECT 1 - (embedding <=> array_fill(0.5::real, ARRAY[:dimensions])::vector) FROM document_chunk",
		)
			.param("dimensions", DIMENSIONS)
			.query(Double::class.java)
			.single()

		assertEquals(1.0, similarity, 1e-6)
	}

	@Test
	fun `embedding column has the dimension the tests use`() {
		// For vector(N), pgvector keeps N as the column's type modifier.
		val dimensions = jdbc.sql(
			"SELECT atttypmod FROM pg_attribute WHERE attrelid = 'document_chunk'::regclass AND attname = 'embedding'",
		)
			.query(Int::class.java)
			.single()

		assertEquals(DIMENSIONS, dimensions)
	}
}
