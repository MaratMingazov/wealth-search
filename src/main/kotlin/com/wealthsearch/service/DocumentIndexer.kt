package com.wealthsearch.service

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.embedding.EmbeddingUnavailableException
import com.wealthsearch.persistence.DocumentRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * Makes pending documents searchable: cuts a document into chunks, embeds them and stores them, marking the
 * document indexed — all in one transaction, so a document is either searchable with all its chunks or still
 * pending. The `document` table is the queue (see [DocumentRepository.lockNextPending]).
 *
 * The row stays locked while the model works (seconds): one worker holds one connection, and a crash needs no
 * recovery — the transaction rolls back and the document is pending again.
 *
 * Failures: the model being unavailable is an outage, not the document's fault — it stays pending and is retried
 * on the next run, without counting. Any other failure counts as an attempt; after [maxAttempts] the document is
 * failed and no longer taken.
 */
@Service
class DocumentIndexer(
	private val documents: DocumentRepository,
	private val chunker: Chunker,
	private val embedder: Embedder,
	private val transaction: TransactionTemplate,
	@Value("\${wealth-search.indexing.max-attempts}") private val maxAttempts: Int,
) {

	private val log = LoggerFactory.getLogger(javaClass)

	/** Indexes pending documents, oldest first, until none is left or the model is unavailable. */
	fun indexPending() {
		do {
			val more = indexNext()
		} while (more)
	}

	/** Indexes the oldest pending document; returns false if there was none or the model is unavailable. */
	fun indexNext(): Boolean {
		var taken: Document? = null
		try {
			return checkNotNull(
				transaction.execute {
					val document = documents.lockNextPending() ?: return@execute false
					taken = document
					index(document)
					true
				},
			)
		} catch (e: EmbeddingUnavailableException) {
			log.warn("Indexing paused, the embedding model is unavailable: {}", e.cause?.toString())
			return false
		} catch (e: Exception) {
			val document = taken ?: throw e
			log.error("Indexing document {} failed", document.id, e)
			// The indexing transaction has rolled back; the failure is recorded in a new one.
			transaction.executeWithoutResult { documents.recordFailure(document.id, e.toString(), maxAttempts) }
			return true
		}
	}

	private fun index(document: Document) {
		val chunks = chunker.split(document.content)
		val vectors = embedder.embedChunks(document.title, chunks)
		documents.insertChunks(document.id, chunks.zip(vectors, ::EmbeddedChunk))
		documents.markIndexed(document.id)
		log.info("Indexed document {}: {} chunks", document.id, chunks.size)
	}
}

/**
 * Runs [DocumentIndexer] in the background. Switched off in tests, which call the indexer directly to stay
 * deterministic.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = ["wealth-search.indexing.enabled"], havingValue = "true", matchIfMissing = true)
class DocumentIndexingSchedule(private val indexer: DocumentIndexer) {

	@Scheduled(fixedDelayString = "\${wealth-search.indexing.poll-interval}")
	fun run() = indexer.indexPending()
}
