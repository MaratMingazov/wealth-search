package com.wealthsearch.service

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import java.sql.SQLException
import java.util.UUID

class ClientNotFoundException(id: UUID) : RuntimeException("Client $id not found")

class DocumentNotFoundException(clientId: UUID, documentId: UUID) :
	RuntimeException("Document $documentId of client $clientId not found")

class DocumentAlreadyExistsException(clientId: UUID) :
	RuntimeException("Client $clientId already has a document with the same content")

@Service
class DocumentService(
	private val documents: DocumentRepository,
	private val clients: ClientRepository,
	private val embedder: Embedder,
	@Value("\${wealth-search.search.min-document-score}") private val minScore: Double,
) {

	/**
	 * Documents closest in meaning to [query], best first, at most [limit]; documents below the relevance
	 * threshold are left out, so a query unrelated to every document finds nothing. Only indexed documents
	 * can be found. With [clientId], only that client's documents.
	 */
	fun search(query: String, limit: Int, clientId: UUID? = null): List<DocumentHit> =
		documents.search(embedder.embedQuery(query), minScore, limit, clientId)

	/**
	 * [search] within one client's documents. The client is checked first, before the model is called: an unknown
	 * client is [ClientNotFoundException] even while the model is unavailable.
	 */
	fun searchForClient(clientId: UUID, query: String, limit: Int): List<DocumentHit> {
		if (!clients.exists(clientId)) throw ClientNotFoundException(clientId)
		return search(query, limit, clientId)
	}

	/**
	 * Stores a document as pending; [DocumentIndexer] makes it searchable in the background, so this neither
	 * waits for nor depends on the embedding model. The database decides, with no check-then-insert: the foreign key
	 * rejects a missing client, the unique index on the content a duplicate (also when two equal uploads arrive at once).
	 */
	fun create(clientId: UUID, document: NewDocument): Document =
		try {
			documents.insert(clientId, document)
		} catch (e: DuplicateKeyException) { // a subclass of DataIntegrityViolationException: caught first
			throw DocumentAlreadyExistsException(clientId)
		} catch (e: DataIntegrityViolationException) {
			// Only a foreign key violation means "no such client"; any other violation is a bug, not a 404.
			if ((e.mostSpecificCause as? SQLException)?.sqlState == FOREIGN_KEY_VIOLATION) throw ClientNotFoundException(clientId)
			throw e
		}

	fun find(clientId: UUID, documentId: UUID): Document =
		documents.find(clientId, documentId) ?: throw DocumentNotFoundException(clientId, documentId)

	private companion object {
		/** SQLSTATE of a foreign key violation (standard SQL, class 23 "integrity constraint violation"). */
		const val FOREIGN_KEY_VIOLATION = "23503"
	}
}
