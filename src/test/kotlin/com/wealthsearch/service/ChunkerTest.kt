package com.wealthsearch.service

import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChunkerTest {

	private val chunker = Chunker()

	// The tokenizer TokenTextSplitter counts with, so the size check measures what the splitter promises.
	private val encoding = Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.CL100K_BASE)

	/** About 900 tokens of distinct sentences, so every sentence can be found again. */
	private val longText = (1..60).joinToString(" ") { "Clause $it sets out the obligations of the parties regarding item $it." }

	@Test
	fun `short text is one chunk`() {
		val text = "Electricity bill\nAccount holder: John Doe\nSupply address: 12 High Street, London"

		assertEquals(listOf(text), chunker.split(text))
	}

	@Test
	fun `very short text is still one chunk`() {
		assertEquals(listOf("N/A"), chunker.split("N/A"))
	}

	@Test
	fun `blank text is rejected`() {
		assertFailsWith<IllegalArgumentException> { chunker.split(" \n ") }
	}

	@Test
	fun `long text is split into chunks within the size limit`() {
		val chunks = chunker.split(longText)

		assertTrue(chunks.size > 1, "expected several chunks, got ${chunks.size}")
		chunks.forEach { assertTrue(encoding.countTokens(it) <= Chunker.CHUNK_SIZE, "chunk too long: $it") }
	}

	@Test
	fun `no text is lost`() {
		val chunks = chunker.split(longText)

		(1..60).forEach { n ->
			val sentence = "Clause $n sets out the obligations of the parties regarding item $n."
			assertTrue(chunks.any { sentence in it }, "sentence $n is in no chunk")
		}
	}

	@Test
	fun `chunks are in document order and each next one repeats the end of the previous`() {
		val chunks = chunker.split(longText)

		assertTrue(chunks.first().startsWith("Clause 1 "))
		chunks.zipWithNext().forEach { (previous, next) ->
			val start = next.take(15)
			assertTrue(previous.contains(start), "chunk starting with '$start' does not overlap the previous one")
		}
	}
}
