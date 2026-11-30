package com.wealthsearch.service

import org.springframework.ai.document.Document
import org.springframework.ai.transformer.splitter.TokenTextSplitter
import org.springframework.stereotype.Component

/**
 * Cuts a document's content into chunks, each of which gets its own embedding. The embedding model reads at most
 * 512 tokens (mxbai-embed-large), and one vector for a long text blurs its meaning, so chunks are well below that.
 *
 * Splitting is done by Spring AI's [TokenTextSplitter]: about [CHUNK_SIZE] tokens per chunk, the end moved back
 * to the last sentence or line end, the next chunk repeating the last [CHUNK_OVERLAP] tokens. Its tokenizer
 * (CL100K) is not the model's, so sizes are approximate; the margin to the model window absorbs the difference.
 */
@Component
class Chunker {

	private val splitter = TokenTextSplitter.builder()
		.withChunkSize(CHUNK_SIZE)
		.withChunkOverlap(CHUNK_OVERLAP)
		// The default (5) drops shorter chunks: a very short document would get no chunk and not be searchable.
		.withMinChunkLengthToEmbed(1)
		.build()

	/** Chunks of [text] in document order; at least one for any non-blank text. */
	fun split(text: String): List<String> {
		require(text.isNotBlank()) { "Text to split must not be blank" }
		return splitter.split(Document(text))
			.mapNotNull { it.text }
			.ifEmpty { listOf(text.trim()) }
	}

	companion object {
		const val CHUNK_SIZE = 256
		const val CHUNK_OVERLAP = 25
	}
}
