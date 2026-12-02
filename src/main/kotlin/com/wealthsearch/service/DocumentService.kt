package com.wealthsearch.service

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

class ClientNotFoundException(id: UUID) : RuntimeException("Client $id not found")

class DocumentAlreadyExistsException(clientId: UUID) :
	RuntimeException("Client $clientId already has a document with the same content")

@Service
class DocumentService(
	private val clients: ClientRepository,
	private val documents: DocumentRepository,
	private val chunker: Chunker,
	private val embedder: Embedder,
	private val transaction: TransactionTemplate,
	@Value("\${wealth-search.search.min-document-score}") private val minScore: Double,
) {

	/**
	 * Documents closest in meaning to [query], best first, at most [limit]; documents below the relevance
	 * threshold are left out, so a query unrelated to every document finds nothing.
	 */
	fun search(query: String, limit: Int): List<DocumentHit> =
		documents.search(embedder.embedQuery(query), minScore, limit)

	/**
	 * Stores a document and makes it searchable: cuts the content into chunks, embeds them, and saves the document
	 * with its chunks in one transaction, so a document is either fully searchable or not stored at all.
	 *
	 * The model call (seconds) happens before the transaction, so it does not hold a database connection.
	 * The client and duplicates are checked first, so such requests do not wait for the model. The checks only
	 * save time: the foreign key and the unique index on the content still guard the insert, also when two equal
	 * uploads race past the checks together.
	 */
	fun create(clientId: UUID, document: NewDocument): Document {
		if (!clients.exists(clientId)) throw ClientNotFoundException(clientId)
		if (documents.existsWithContent(clientId, document.content)) throw DocumentAlreadyExistsException(clientId)

		val chunks = chunker.split(document.content)
		val vectors = embedder.embedChunks(document.title, chunks)

		return checkNotNull(
			transaction.execute {
				val stored = try {
					documents.insert(clientId, document)
				} catch (e: DuplicateKeyException) {
					throw DocumentAlreadyExistsException(clientId) // rolls the transaction back
				}
				documents.insertChunks(stored.id, chunks.zip(vectors, ::EmbeddedChunk))
				stored
			},
		)
	}
}
