package com.wealthsearch.persistence

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewDocument
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.util.UUID

@Repository
class DocumentRepository(private val jdbc: JdbcClient) {

	/** Inserts a document; throws [org.springframework.dao.DataIntegrityViolationException] if the client does not exist. */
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
