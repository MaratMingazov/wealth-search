package com.wealthsearch.api

import com.wealthsearch.domain.Document
import com.wealthsearch.domain.NewDocument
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

	// The limit bounds the synchronous upload: about 10 chunks, ~15 s of embedding on CPU.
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
) {
	companion object {
		fun from(document: Document) = DocumentResponse(
			id = document.id,
			clientId = document.clientId,
			title = document.title,
			content = document.content,
			createdAt = document.createdAt,
		)
	}
}
