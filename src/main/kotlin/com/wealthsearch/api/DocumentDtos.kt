package com.wealthsearch.api

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.NewDocument
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Body of `POST /clients/{client_id}/documents`.
 *
 * Nullable fields and normalization in the initializers, as in [CreateClientRequest]. Only the ends of the content
 * are trimmed: line breaks inside it are kept, the chunker cuts at them.
 */
class CreateDocumentRequest(
	title: String?,
	content: String?,
) {
	@field:NotBlank
	@field:Size(max = 200)
	val title: String? = title?.trim()

	// The limit bounds indexing: about 10 chunks, ~6 s of embedding on CPU, during which the worker holds a row lock.
	@field:NotBlank
	@field:Size(max = 10_000)
	val content: String? = content?.trim()

	/** Call only after validation has passed. */
	fun toNewDocument() = NewDocument(title = title!!, content = content!!)
}

data class DocumentResponse(
	val id: UUID,
	val clientId: UUID,
	val title: String,
	val content: String,
	val createdAt: OffsetDateTime,
	@field:Schema(
		description = """`pending`: stored, being indexed in the background; `indexed`: found by search;
`failed`: could not be indexed and will not be retried.""",
		allowableValues = ["pending", "indexed", "failed"],
	)
	val status: String,
	@field:Schema(description = "A short summary of the content, written by a language model; null until `summary_status` is `done`.")
	val summary: String?,
	@field:Schema(
		description = """`pending`: being written in the background, after indexing; `done`: `summary` is set;
`failed`: could not be written and will not be retried. Independent of `status`: a document is searchable without a summary.""",
		allowableValues = ["pending", "done", "failed"],
	)
	val summaryStatus: String,
) {
	companion object {
		fun from(document: Document) = DocumentResponse(
			id = document.id,
			clientId = document.clientId,
			title = document.title,
			content = document.content,
			createdAt = document.createdAt,
			status = document.status.name.lowercase(),
			summary = document.summary,
			summaryStatus = document.summaryStatus.name.lowercase(),
		)
	}
}
