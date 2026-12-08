package com.wealthsearch.service

import com.wealthsearch.domain.Document
import com.wealthsearch.persistence.DocumentRepository
import com.wealthsearch.summary.Summarizer
import com.wealthsearch.summary.SummaryUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * Writes summaries of documents in the background, independently of indexing: a document whose summary fails is
 * still searchable. Works like [DocumentIndexer]: the `document` table is the queue
 * ([DocumentRepository.lockNextPendingSummary]), the row stays locked while the model works (tens of seconds), and
 * a crash rolls back to pending.
 *
 * Only documents whose indexing is over are taken, so a summary never delays search.
 *
 * Failures: the model being unavailable (down, or not downloaded yet) is an outage — the summary stays pending and
 * is retried on the next run, without counting. Any other failure counts as an attempt; after [maxAttempts] the
 * summary is failed and no longer tried.
 */
@Service
class DocumentSummarizer(
	private val documents: DocumentRepository,
	private val summarizer: Summarizer,
	private val transaction: TransactionTemplate,
	@Value("\${wealth-search.summary.max-attempts}") private val maxAttempts: Int,
) {

	private val log = LoggerFactory.getLogger(javaClass)

	/** Summarizes waiting documents, oldest first, until none is left or the model is unavailable. */
	fun summarizePending() {
		do {
			val more = summarizeNext()
		} while (more)
	}

	/** Summarizes the oldest waiting document; returns false if there was none or the model is unavailable. */
	fun summarizeNext(): Boolean {
		var taken: Document? = null
		try {
			return checkNotNull(
				transaction.execute {
					val document = documents.lockNextPendingSummary() ?: return@execute false
					taken = document
					documents.saveSummary(document.id, summarizer.summarize(document.title, document.content))
					log.info("Summarized document {}", document.id)
					true
				},
			)
		} catch (e: SummaryUnavailableException) {
			log.warn("Summaries paused, the chat model is unavailable: {}", e.cause?.toString())
			return false
		} catch (e: Exception) {
			val document = taken ?: throw e
			log.error("Summarizing document {} failed", document.id, e)
			// The transaction has rolled back; the failure is recorded in a new one.
			transaction.executeWithoutResult { documents.recordSummaryFailure(document.id, e.toString(), maxAttempts) }
			return true
		}
	}
}

/**
 * Runs [DocumentSummarizer] in the background. Switched off in tests, which call the summarizer directly and must
 * not reach a real model.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = ["wealth-search.summary.enabled"], havingValue = "true", matchIfMissing = true)
class DocumentSummarySchedule(private val summarizer: DocumentSummarizer) {

	@Scheduled(fixedDelayString = "\${wealth-search.summary.poll-interval}")
	fun run() = summarizer.summarizePending()
}
