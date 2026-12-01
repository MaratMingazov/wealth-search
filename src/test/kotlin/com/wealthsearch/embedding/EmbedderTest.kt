package com.wealthsearch.embedding

import com.wealthsearch.FakeEmbeddingModel
import org.junit.jupiter.api.Test
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.ai.retry.NonTransientAiException
import org.springframework.ai.retry.TransientAiException
import org.springframework.web.client.ResourceAccessException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class EmbedderTest {

	private val model = FakeEmbeddingModel()

	private fun embedder(documentPrefix: String = "", queryPrefix: String = "") = Embedder(model, documentPrefix, queryPrefix)

	@Test
	fun `each chunk goes to the model with the document title, in one call`() {
		val vectors = embedder().embedChunks("Electricity bill", listOf("Account holder: John Doe", "Total due: £92.99"))

		assertEquals(listOf("Electricity bill\nAccount holder: John Doe", "Electricity bill\nTotal due: £92.99"), model.received)
		assertEquals(2, vectors.size)
		assertContentEquals(FakeEmbeddingModel.vectorOf("Electricity bill\nTotal due: £92.99"), vectors[1])
	}

	@Test
	fun `document prefix goes before the title`() {
		embedder(documentPrefix = "search_document: ", queryPrefix = "search_query: ").embedChunks("Passport", listOf("John Doe"))

		assertEquals(listOf("search_document: Passport\nJohn Doe"), model.received)
	}

	@Test
	fun `no chunks is rejected`() {
		assertFailsWith<IllegalArgumentException> { embedder().embedChunks("Passport", emptyList()) }
	}

	/** A model that fails every call with [error]. */
	private fun failingWith(error: RuntimeException) = Embedder(
		object : EmbeddingModel {
			override fun call(request: EmbeddingRequest): EmbeddingResponse = throw error
			override fun embed(document: Document): FloatArray = throw error
		},
		documentPrefix = "",
		queryPrefix = "",
	)

	@Test
	fun `an unreachable or failing model is reported as unavailable`() {
		val outages = listOf(
			ResourceAccessException("I/O error: Connection refused"),
			TransientAiException("HTTP 500 - model runner has unexpectedly stopped"),
		)
		for (outage in outages) {
			val embedder = failingWith(outage)
			assertSame(outage, assertFailsWith<EmbeddingUnavailableException> { embedder.embedQuery("tax") }.cause)
			assertSame(outage, assertFailsWith<EmbeddingUnavailableException> { embedder.embedChunks("Bill", listOf("x")) }.cause)
		}
	}

	@Test
	fun `a request the model rejects is not an outage`() {
		val rejected = NonTransientAiException("HTTP 400 - the input length exceeds the context length")

		assertSame(rejected, assertFailsWith<NonTransientAiException> { failingWith(rejected).embedQuery("tax") })
	}

	@Test
	fun `a query goes to the model whole, after the query prefix`() {
		val vector = embedder(documentPrefix = "search_document: ", queryPrefix = "search_query: ").embedQuery("address proof")

		assertEquals(listOf("search_query: address proof"), model.received)
		assertContentEquals(FakeEmbeddingModel.vectorOf("search_query: address proof"), vector)
	}
}
