package com.wealthsearch.api

import com.wealthsearch.service.DocumentService
import com.wealthsearch.service.SearchService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/clients/{id}/documents")
@Tag(name = "Documents")
class DocumentController(private val documents: DocumentService) {

	@PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(
		summary = "Add a document to a client",
		description = """Title and content are trimmed at the ends before validation and storage. The document is
stored as `pending` and indexed in the background, usually within seconds; it is found by search once its
`status` is `indexed` (see `GET /clients/{id}/documents/{documentId}`).""",
		operationId = "createDocument",
	)
	@ApiResponse(responseCode = "201", description = "Document stored; indexing has been queued")
	@ApiResponse(
		responseCode = "400",
		description = "Invalid request or client id; `errors` lists every invalid field",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "404",
		description = "Client not found",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "409",
		description = "The client already has a document with the same content (whatever its title)",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun create(@PathVariable id: UUID, @Valid @RequestBody request: CreateDocumentRequest): DocumentResponse =
		DocumentResponse.from(documents.create(id, request.toNewDocument()))

	@GetMapping("/{documentId}", produces = [MediaType.APPLICATION_JSON_VALUE])
	@Operation(
		summary = "Get a client's document",
		description = "Mainly to follow indexing: `status` tells whether the document is found by search yet.",
		operationId = "getDocument",
	)
	@ApiResponse(responseCode = "200", description = "The document")
	@ApiResponse(
		responseCode = "400",
		description = "An id is not a UUID",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "404",
		description = "No such document for this client",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun get(@PathVariable id: UUID, @PathVariable documentId: UUID): DocumentResponse =
		DocumentResponse.from(documents.find(id, documentId))

	// The literal "search" is more specific than {documentId}, so Spring routes it here, not to get().
	@GetMapping("/search", produces = [MediaType.APPLICATION_JSON_VALUE])
	@Operation(
		summary = "Search a client's documents",
		description = """Documents of this client matched by meaning, as in `/search`: `q` is compared with every
passage of each of the client's documents, a document scores as its closest passage, documents below a relevance
threshold are left out. Ordered by `score`, up to ${SearchService.DOCUMENT_LIMIT}. Nothing found is an empty array.""",
		operationId = "searchClientDocuments",
	)
	@ApiResponse(responseCode = "200", description = "Results, possibly empty")
	@ApiResponse(
		responseCode = "400",
		description = "The client id is not a UUID, or `q` is missing or shorter than 2 characters after trimming",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "404",
		description = "Client not found",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "503",
		description = "The embedding model is unavailable; the request can be retried",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun search(
		@PathVariable id: UUID,
		@Parameter(description = "Search text; at least 2 characters after trimming.", schema = Schema(minLength = MIN_QUERY_LENGTH))
		@RequestParam q: String,
	): List<DocumentSearchHit> =
		documents.searchForClient(id, searchQuery(q), SearchService.DOCUMENT_LIMIT).map { it.toResponse() }
}
