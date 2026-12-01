package com.wealthsearch.embedding

import com.wealthsearch.FakeEmbeddingModel
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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

	@Test
	fun `a query goes to the model whole, after the query prefix`() {
		val vector = embedder(documentPrefix = "search_document: ", queryPrefix = "search_query: ").embedQuery("address proof")

		assertEquals(listOf("search_query: address proof"), model.received)
		assertContentEquals(FakeEmbeddingModel.vectorOf("search_query: address proof"), vector)
	}
}
