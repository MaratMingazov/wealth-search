package com.wealthsearch.persistence

import com.wealthsearch.domain.ClientSummary
import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.domain.SummaryStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class DocumentRepository(private val jdbc: JdbcClient) {

	/**
	 * Inserts a document. Throws [org.springframework.dao.DuplicateKeyException] if the client already has this
	 * content, [org.springframework.dao.DataIntegrityViolationException] if the client does not exist.
	 */
	fun insert(clientId: UUID, document: NewDocument): Document =
		jdbc.sql(
			"""
			INSERT INTO document (client_id, title, content)
			VALUES (:clientId, :title, :content)
			RETURNING $COLUMNS
			""".trimIndent(),
		)
			.param("clientId", clientId)
			.param("title", document.title)
			.param("content", document.content)
			.query { rs, _ -> rs.toDocument() }
			.single()

	/** The client's document, or null if there is none with this id for this client. */
	fun find(clientId: UUID, documentId: UUID): Document? =
		jdbc.sql("SELECT $COLUMNS FROM document WHERE id = :documentId AND client_id = :clientId")
			.param("documentId", documentId)
			.param("clientId", clientId)
			.query { rs, _ -> rs.toDocument() }
			.optional()
			.orElse(null)

	/**
	 * Takes the oldest pending document and locks its row until the end of the current transaction, or returns
	 * null if there is none. `SKIP LOCKED` passes over rows another worker holds, so concurrent workers never take
	 * the same document; if a worker dies, its transaction rolls back and the document is pending again.
	 */
	fun lockNextPending(): Document? =
		jdbc.sql(
			"""
			SELECT $COLUMNS FROM document
			WHERE status = 'pending'
			ORDER BY created_at, id
			LIMIT 1
			FOR UPDATE SKIP LOCKED
			""".trimIndent(),
		)
			.query { rs, _ -> rs.toDocument() }
			.optional()
			.orElse(null)

	fun markIndexed(documentId: UUID) {
		jdbc.sql("UPDATE document SET status = 'indexed', last_error = NULL WHERE id = :id")
			.param("id", documentId)
			.update()
	}

	/** Counts a failed attempt; the document stays pending until [maxAttempts], then it is failed. */
	fun recordFailure(documentId: UUID, error: String, maxAttempts: Int) {
		jdbc.sql(
			"""
			UPDATE document
			SET attempts = attempts + 1,
			    last_error = :error,
			    status = CASE WHEN attempts + 1 >= :maxAttempts THEN 'failed' ELSE 'pending' END
			WHERE id = :id
			""".trimIndent(),
		)
			.param("id", documentId)
			.param("error", error)
			.param("maxAttempts", maxAttempts)
			.update()
	}

	/**
	 * Takes the oldest document waiting for a summary and locks its row until the end of the current transaction, or
	 * returns null if there is none; `SKIP LOCKED` as in [lockNextPending].
	 *
	 * Only documents whose indexing is over (indexed or failed) are taken. Both workers lock the same row, and the
	 * summary holds it for the LLM's tens of seconds: taking a just-uploaded document first would keep it out of
	 * search for that long. Indexing first, summary after.
	 */
	fun lockNextPendingSummary(): Document? =
		jdbc.sql(
			"""
			SELECT $COLUMNS FROM document
			WHERE summary_status = 'pending' AND status <> 'pending'
			ORDER BY created_at, id
			LIMIT 1
			FOR UPDATE SKIP LOCKED
			""".trimIndent(),
		)
			.query { rs, _ -> rs.toDocument() }
			.optional()
			.orElse(null)

	fun saveSummary(documentId: UUID, summary: String) {
		jdbc.sql("UPDATE document SET summary = :summary, summary_status = 'done', summary_error = NULL WHERE id = :id")
			.param("id", documentId)
			.param("summary", summary)
			.update()
	}

	/** Counts a failed summary attempt; the summary stays pending until [maxAttempts], then it is failed. */
	fun recordSummaryFailure(documentId: UUID, error: String, maxAttempts: Int) {
		jdbc.sql(
			"""
			UPDATE document
			SET summary_attempts = summary_attempts + 1,
			    summary_error = :error,
			    summary_status = CASE WHEN summary_attempts + 1 >= :maxAttempts THEN 'failed' ELSE 'pending' END
			WHERE id = :id
			""".trimIndent(),
		)
			.param("id", documentId)
			.param("error", error)
			.param("maxAttempts", maxAttempts)
			.update()
	}

	/** Inserts the chunks of a document, numbered in list order from 0. */
	fun insertChunks(documentId: UUID, chunks: List<EmbeddedChunk>) {
		chunks.forEachIndexed { index, chunk ->
			jdbc.sql(
				"""
				INSERT INTO document_chunk (document_id, chunk_index, content, embedding)
				VALUES (:documentId, :index, :content, CAST(:embedding AS vector))
				""".trimIndent(),
			)
				.param("documentId", documentId)
				.param("index", index)
				.param("content", chunk.content)
				.param("embedding", toVectorLiteral(chunk.embedding))
				.update()
		}
	}

	/**
	 * Documents closest in meaning to [embedding], best first, at most [limit]. A document's score is the cosine
	 * similarity of its closest chunk; documents scoring below [minScore] are left out. With [clientId], only that
	 * client's documents are searched.
	 *
	 * Only indexed documents have chunks, so pending and failed ones are never found.
	 *
	 * Compares the query with every chunk (no index): exact, and fast at this scale. With an HNSW index the query
	 * would first take the K nearest chunks, since that is the only question the index answers.
	 */
	fun search(embedding: FloatArray, minScore: Double, limit: Int, clientId: UUID? = null): List<DocumentHit> =
		jdbc.sql(
			"""
			WITH best AS (
			    -- <=> is cosine distance (1 - similarity): the first chunk per document is its closest one.
			    SELECT DISTINCT ON (document_id)
			           document_id, content, 1 - (embedding <=> CAST(:embedding AS vector)) AS score
			    FROM document_chunk
			    -- The client filter is applied here, before the distances are computed, not after: only the client's
			    -- chunks are compared. The CAST tells Postgres the type of :clientId, which it cannot infer from NULL.
			    WHERE CAST(:clientId AS uuid) IS NULL
			       OR document_id IN (SELECT id FROM document WHERE client_id = CAST(:clientId AS uuid))
			    ORDER BY document_id, embedding <=> CAST(:embedding AS vector), chunk_index
			)
			SELECT d.id, d.client_id, d.title, d.content, d.created_at, d.status, d.summary, d.summary_status,
			       c.first_name, c.last_name, b.score, b.content AS snippet
			FROM best b
			JOIN document d ON d.id = b.document_id
			JOIN client c ON c.id = d.client_id
			WHERE b.score >= :minScore
			ORDER BY b.score DESC, d.id
			LIMIT :limit
			""".trimIndent(),
		)
			.param("embedding", toVectorLiteral(embedding))
			.param("minScore", minScore)
			.param("limit", limit)
			.param("clientId", clientId)
			.query { rs, _ ->
				DocumentHit(
					document = rs.toDocument(),
					client = ClientSummary(
						id = rs.getObject("client_id", UUID::class.java),
						firstName = rs.getString("first_name"),
						lastName = rs.getString("last_name"),
					),
					score = rs.getDouble("score"),
					snippet = rs.getString("snippet"),
				)
			}
			.list()

	private fun ResultSet.toDocument() = Document(
		id = getObject("id", UUID::class.java),
		clientId = getObject("client_id", UUID::class.java),
		title = getString("title"),
		content = getString("content"),
		createdAt = getObject("created_at", OffsetDateTime::class.java),
		status = DocumentStatus.valueOf(getString("status").uppercase()),
		summary = getString("summary"),
		summaryStatus = SummaryStatus.valueOf(getString("summary_status").uppercase()),
	)

	companion object {
		private const val COLUMNS = "id, client_id, title, content, created_at, status, summary, summary_status"

		/** pgvector's text form, `[0.1,0.2,…]`; the JDBC driver has no vector type, so it is bound as text and cast. */
		fun toVectorLiteral(embedding: FloatArray): String = embedding.joinToString(",", "[", "]")
	}
}
