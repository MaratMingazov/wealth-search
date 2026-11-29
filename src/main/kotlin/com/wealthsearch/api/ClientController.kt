package com.wealthsearch.api

import com.wealthsearch.service.ClientService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/clients")
@Tag(name = "Clients")
class ClientController(private val clients: ClientService) {

	@PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(
		summary = "Create a client",
		description = "Strings are trimmed and the email is lower-cased before validation and storage.",
		operationId = "createClient",
	)
	@ApiResponse(responseCode = "201", description = "Client created")
	@ApiResponse(
		responseCode = "400",
		description = "Invalid request; `errors` lists every invalid field",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "409",
		description = "A client with this email already exists (case-insensitive)",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun create(@Valid @RequestBody request: CreateClientRequest): ClientResponse =
		ClientResponse.from(clients.create(request.toNewClient()))
}
