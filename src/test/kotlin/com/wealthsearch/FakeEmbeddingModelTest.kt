package com.wealthsearch

import org.junit.jupiter.api.Test
import kotlin.math.sqrt
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fake must behave predictably, or tests built on it prove nothing. */
class FakeEmbeddingModelTest {

	private fun cosine(a: FloatArray, b: FloatArray): Double {
		val dot = a.indices.sumOf { (a[it] * b[it]).toDouble() }
		val norm = { v: FloatArray -> sqrt(v.sumOf { (it * it).toDouble() }) }
		return dot / (norm(a) * norm(b))
	}

	private fun vector(text: String) = FakeEmbeddingModel.vectorOf(text)

	@Test
	fun `has the test dimension`() {
		assertEquals(TestVectors.DIMENSIONS, vector("electricity bill").size)
	}

	@Test
	fun `is deterministic and ignores case and punctuation`() {
		assertContentEquals(vector("Electricity bill"), vector("electricity, BILL!"))
	}

	@Test
	fun `texts sharing words are closer than texts without common words`() {
		val bill = vector("Electricity bill for John Doe")

		assertTrue(cosine(bill, vector("electricity bill")) > cosine(bill, vector("passport photo page")))
	}

	@Test
	fun `text without words still gets a non-zero vector`() {
		assertTrue(vector("?!").any { it != 0f })
	}

	@Test
	fun `call returns one embedding per text, in order, and records the texts`() {
		val model = FakeEmbeddingModel()

		val vectors = model.embed(listOf("electricity bill", "passport"))

		assertEquals(listOf("electricity bill", "passport"), model.received)
		assertContentEquals(vector("electricity bill"), vectors[0])
		assertContentEquals(vector("passport"), vectors[1])
	}
}
