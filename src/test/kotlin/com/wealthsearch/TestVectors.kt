package com.wealthsearch

/** Embedding vectors for tests that do not involve a model. */
object TestVectors {

	/**
	 * The one place tests take the embedding dimension from. It must equal the `vector(N)` column in the schema
	 * (checked by `DocumentSchemaTest`) and what the real model returns (checked by the quality tests).
	 */
	const val DIMENSIONS = 1024

	/** A vector with 1.0 at the given [positions] and 0.0 elsewhere. */
	fun vector(vararg positions: Int): FloatArray =
		FloatArray(DIMENSIONS).also { v -> positions.forEach { v[it] = 1f } }
}
