package com.wealthsearch.persistence

import com.wealthsearch.domain.ClientSummary
import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewDocument
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class DocumentRepository(private val jdbc: JdbcClient) {

	/** Whether the client already has a document with exactly this content (served by the unique index on it). */
	fun existsWithContent(clientId: UUID, content: String): Boolean =
		jdbc.sql("SELECT EXISTS (SELECT 1 FROM document WHERE client_id = :clientId AND md5(content) = md5(:content))")
			.param("clientId", clientId)
			.param("content", content)
			.query(Boolean::class.java)
			.single()

	/**
	 * Inserts a document. Throws [org.springframework.dao.DuplicateKeyException] if the client already has this
	 * content, [org.springframework.dao.DataIntegrityViolationException] if the client does not exist.
	 */
	fun insert(clientId: UUID, document: NewDocument): Document =
		jdbc.sql(
			"""
			INSERT INTO document (client_id, title, content)
			VALUES (:clientId, :title, :content)
			RETURNING id, client_id, title, content, created_at
			""".trimIndent(),
		)
			.param("clientId", clientId)
			.param("title", document.title)
			.param("content", document.content)
			.query { rs, _ -> rs.toDocument() }
			.single()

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
	 * similarity of its closest chunk; documents scoring below [minScore] are left out.
	 *
	 * Compares the query with every chunk (no index): exact, and fast at this scale. With an HNSW index the query
	 * would first take the K nearest chunks, since that is the only question the index answers.
	 */
	fun search(embedding: FloatArray, minScore: Double, limit: Int): List<DocumentHit> =
		jdbc.sql(
			"""
			WITH best AS (
			    -- <=> is cosine distance (1 - similarity): the first chunk per document is its closest one.
			    SELECT DISTINCT ON (document_id)
			           document_id, content, 1 - (embedding <=> CAST(:embedding AS vector)) AS score
			    FROM document_chunk
			    ORDER BY document_id, embedding <=> CAST(:embedding AS vector), chunk_index
			)
			SELECT d.id, d.client_id, d.title, d.content, d.created_at,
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
	)

	companion object {
		/** pgvector's text form, `[0.1,0.2,…]`; the JDBC driver has no vector type, so it is bound as text and cast. */
		fun toVectorLiteral(embedding: FloatArray): String = embedding.joinToString(",", "[", "]")
	}
}
