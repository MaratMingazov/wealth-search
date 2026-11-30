package com.wealthsearch

import org.springframework.ai.document.Document
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * Deterministic stand-in for the embedding model: a "bag of words". Every word adds 1 at a position given by its
 * hash, so texts sharing words get similar vectors and texts without common words get orthogonal ones.
 *
 * Fast and offline, it lets ordinary tests check storage and nearest-neighbour SQL, but only lexically: it knows
 * nothing about meaning. Semantic search (`address proof` → `utility bill`) is checked by the quality tests
 * against the real model.
 */
class FakeEmbeddingModel : EmbeddingModel {

	/** Every text sent to the model, in order: lets tests check what the model gets. */
	val received = mutableListOf<String>()

	override fun call(request: EmbeddingRequest): EmbeddingResponse {
		received += request.instructions
		return EmbeddingResponse(request.instructions.mapIndexed { i, text -> Embedding(vectorOf(text), i) })
	}

	override fun embed(document: Document): FloatArray = vectorOf(document.text.orEmpty())

	override fun dimensions(): Int = TestVectors.DIMENSIONS

	companion object {
		fun vectorOf(text: String): FloatArray {
			val vector = FloatArray(TestVectors.DIMENSIONS)
			text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
				.forEach { vector[Math.floorMod(it.hashCode(), TestVectors.DIMENSIONS)] += 1f }
			// pgvector's cosine distance to an all-zero vector is NaN; a text without words still gets a direction.
			if (vector.all { it == 0f }) vector[0] = 1f
			return vector
		}
	}
}

/** Replaces the Ollama embedding model in `@SpringBootTest`s, so they run without Ollama. */
@TestConfiguration(proxyBeanMethods = false)
class FakeEmbeddingConfiguration {

	@Bean
	@Primary
	fun fakeEmbeddingModel() = FakeEmbeddingModel()
}
