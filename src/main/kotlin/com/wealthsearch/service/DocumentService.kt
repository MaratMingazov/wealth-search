package com.wealthsearch.service

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import java.util.UUID

class ClientNotFoundException(id: UUID) : RuntimeException("Client $id not found")

class DocumentNotFoundException(clientId: UUID, documentId: UUID) :
	RuntimeException("Document $documentId of client $clientId not found")

class DocumentAlreadyExistsException(clientId: UUID) :
	RuntimeException("Client $clientId already has a document with the same content")

@Service
class DocumentService(
	private val clients: ClientRepository,
	private val documents: DocumentRepository,
	private val embedder: Embedder,
	@Value("\${wealth-search.search.min-document-score}") private val minScore: Double,
) {

	/**
	 * Documents closest in meaning to [query], best first, at most [limit]; documents below the relevance
	 * threshold are left out, so a query unrelated to every document finds nothing. Only indexed documents
	 * can be found.
	 */
	fun search(query: String, limit: Int): List<DocumentHit> =
		documents.search(embedder.embedQuery(query), minScore, limit)

	/**
	 * Stores a document as pending; [DocumentIndexer] makes it searchable in the background, so this neither
	 * waits for nor depends on the embedding model. The unique index on the content rejects a duplicate, also
	 * when two equal uploads arrive at once.
	 */
	fun create(clientId: UUID, document: NewDocument): Document {
		if (!clients.exists(clientId)) throw ClientNotFoundException(clientId)
		return try {
			documents.insert(clientId, document)
		} catch (e: DuplicateKeyException) {
			throw DocumentAlreadyExistsException(clientId)
		}
	}

	fun find(clientId: UUID, documentId: UUID): Document =
		documents.find(clientId, documentId) ?: throw DocumentNotFoundException(clientId, documentId)
}
