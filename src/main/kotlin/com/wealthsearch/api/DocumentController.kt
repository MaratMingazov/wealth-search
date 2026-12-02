package com.wealthsearch.api

import com.wealthsearch.service.DocumentService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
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
searchable as soon as `201` is returned: its content is embedded before the response, so a long document
takes seconds.""",
		operationId = "createDocument",
	)
	@ApiResponse(responseCode = "201", description = "Document stored and searchable")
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
	@ApiResponse(
		responseCode = "503",
		description = "The embedding model is unavailable; nothing is stored, the request can be retried",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun create(@PathVariable id: UUID, @Valid @RequestBody request: CreateDocumentRequest): DocumentResponse =
		DocumentResponse.from(documents.create(id, request.toNewDocument()))
}
