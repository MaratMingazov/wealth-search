package com.wealthsearch.domain

import java.time.OffsetDateTime
import java.util.UUID

/** A document to be stored; values are already validated and normalized by the API layer. */
data class NewDocument(
	val title: String,
	val content: String,
)

data class Document(
	val id: UUID,
	val clientId: UUID,
	val title: String,
	val content: String,
	val createdAt: OffsetDateTime,
)

/** A piece of a document's content and the embedding computed for it. */
class EmbeddedChunk(
	val content: String,
	val embedding: FloatArray,
)
