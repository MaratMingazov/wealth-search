package com.wealthsearch.domain

import java.time.OffsetDateTime
import java.util.UUID

/** A document to be stored; values are already validated and normalized by the API layer. */
data class NewDocument(
	val title: String,
	val content: String,
)

/**
 * Where a document is in background indexing. Only [INDEXED] documents have chunks, so only they are found by
 * search; [FAILED] ones are not retried.
 */
enum class DocumentStatus { PENDING, INDEXED, FAILED }

/**
 * Where a document's summary is: written by a chat model in the background, independently of indexing.
 * [FAILED] ones are not retried; [Document.summary] is set only when [DONE].
 */
enum class SummaryStatus { PENDING, DONE, FAILED }

data class Document(
	val id: UUID,
	val clientId: UUID,
	val title: String,
	val content: String,
	val createdAt: OffsetDateTime,
	val status: DocumentStatus,
	val summary: String? = null,
	val summaryStatus: SummaryStatus = SummaryStatus.PENDING,
)

/** Who a found document belongs to: enough to show it, without the client's full record. */
data class ClientSummary(
	val id: UUID,
	val firstName: String,
	val lastName: String,
)

/**
 * A document found by meaning. [score] is the cosine similarity between the query and the document's closest
 * chunk (higher is closer; comparable only between documents of one query); [snippet] is that chunk's text,
 * i.e. why the document was found.
 */
data class DocumentHit(
	val document: Document,
	val client: ClientSummary,
	val score: Double,
	val snippet: String,
) : SearchHit

/** A piece of a document's content and the embedding computed for it. */
class EmbeddedChunk(
	val content: String,
	val embedding: FloatArray,
)
