package com.wealthsearch.embedding

import com.wealthsearch.FakeEmbeddingModel
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EmbedderTest {

	private val model = FakeEmbeddingModel()

	@Test
	fun `each chunk goes to the model with the document title, in one call`() {
		val vectors = Embedder(model, documentPrefix = "").embedChunks("Electricity bill", listOf("Account holder: John Doe", "Total due: £92.99"))

		assertEquals(listOf("Electricity bill\nAccount holder: John Doe", "Electricity bill\nTotal due: £92.99"), model.received)
		assertEquals(2, vectors.size)
		assertContentEquals(FakeEmbeddingModel.vectorOf("Electricity bill\nTotal due: £92.99"), vectors[1])
	}

	@Test
	fun `document prefix goes before the title`() {
		Embedder(model, documentPrefix = "search_document: ").embedChunks("Passport", listOf("John Doe"))

		assertEquals(listOf("search_document: Passport\nJohn Doe"), model.received)
	}

	@Test
	fun `no chunks is rejected`() {
		assertFailsWith<IllegalArgumentException> { Embedder(model, documentPrefix = "").embedChunks("Passport", emptyList()) }
	}
}
