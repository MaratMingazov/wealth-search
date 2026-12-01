package com.wealthsearch.embedding

import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/**
 * Turns texts into embedding vectors. Knows what text the model gets; the model itself is behind Spring AI's
 * [EmbeddingModel] (Ollama in the application, a fake in most tests).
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
	fun embedQuery(query: String): FloatArray = model.embed(queryText(query))

	internal fun queryText(query: String) = "$queryPrefix$query"

	/**
	 * One vector per chunk, in the same order, all in one model call. The model gets the document title with
	 * each chunk: the title is a strong hint of meaning and gives context to a chunk from the middle of a text.
	 */
	fun embedChunks(title: String, chunks: List<String>): List<FloatArray> {
		require(chunks.isNotEmpty()) { "chunks must not be empty" }
		val vectors = model.embed(chunks.map { documentText(title, it) })
		check(vectors.size == chunks.size) { "Expected ${chunks.size} embeddings, got ${vectors.size}" }
		return vectors
	}

	internal fun documentText(title: String, chunk: String) = "$documentPrefix$title\n$chunk"
}
