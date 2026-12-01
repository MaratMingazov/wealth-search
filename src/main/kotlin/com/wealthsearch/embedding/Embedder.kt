package com.wealthsearch.embedding

import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.retry.TransientAiException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException

/** The embedding model cannot be reached or failed on its side; the request may succeed later. */
class EmbeddingUnavailableException(cause: Throwable) : RuntimeException("Embedding model is unavailable", cause)

/**
 * Turns texts into embedding vectors. Knows what text the model gets; the model itself is behind Spring AI's
 * [EmbeddingModel] (Ollama in the application, a fake in most tests).
 *
 * A model that is down, too slow or failing on its side surfaces as [EmbeddingUnavailableException], so callers
 * do not depend on Spring AI's exceptions. A request the model rejects (4xx: input too long, unknown model) is
 * our bug or configuration, not a temporary outage, and is left as it is.
 */
@Component
class Embedder(
	private val model: EmbeddingModel,
	/** Model-specific instruction put before every document text; mxbai-embed-large needs none. */
	@Value("\${wealth-search.embedding.document-prefix:}") private val documentPrefix: String,
	/** Model-specific instruction put before every search query. */
	@Value("\${wealth-search.embedding.query-prefix:}") private val queryPrefix: String,
) {

	/** The vector of a search query, embedded as a whole. */
	fun embedQuery(query: String): FloatArray = callModel { model.embed(queryText(query)) }

	internal fun queryText(query: String) = "$queryPrefix$query"

	/**
	 * One vector per chunk, in the same order, all in one model call. The model gets the document title with
	 * each chunk: the title is a strong hint of meaning and gives context to a chunk from the middle of a text.
	 */
	fun embedChunks(title: String, chunks: List<String>): List<FloatArray> {
		require(chunks.isNotEmpty()) { "chunks must not be empty" }
		val vectors = callModel { model.embed(chunks.map { documentText(title, it) }) }
		check(vectors.size == chunks.size) { "Expected ${chunks.size} embeddings, got ${vectors.size}" }
		return vectors
	}

	internal fun documentText(title: String, chunk: String) = "$documentPrefix$title\n$chunk"

	private fun <T> callModel(call: () -> T): T =
		try {
			call()
		} catch (e: ResourceAccessException) { // connection refused, timeout
			throw EmbeddingUnavailableException(e)
		} catch (e: TransientAiException) { // 5xx from the model server
			throw EmbeddingUnavailableException(e)
		}
}
