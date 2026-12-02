package com.wealthsearch.api

import com.wealthsearch.embedding.EmbeddingUnavailableException
import com.wealthsearch.service.ClientNotFoundException
import com.wealthsearch.service.DocumentAlreadyExistsException
import com.wealthsearch.service.DocumentNotFoundException
import com.wealthsearch.service.EmailAlreadyExistsException
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler

/** One invalid field in a `400` response; [field] uses the JSON name, e.g. `first_name` or `social_links[0]`. */
data class FieldViolation(val field: String, val message: String)

/**
 * Maps exceptions to RFC 9457 Problem Details.
 *
 * Extends [ResponseEntityExceptionHandler], so Spring MVC's own exceptions (malformed JSON, type mismatch,
 * wrong method or media type, ...) keep their proper `4xx` statuses; [handleUnexpected] only catches whatever
 * is left and turns it into a `500` without exposing internal details.
 */
@RestControllerAdvice
class ApiExceptionHandler : ResponseEntityExceptionHandler() {

	private val log = LoggerFactory.getLogger(javaClass)

	// Bean Validation reports Kotlin property names (firstName, socialLinks[1]); the API speaks snake_case,
	// configured globally via spring.jackson.property-naming-strategy.
	private fun toJsonName(field: String) = field.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase()

	override fun handleMethodArgumentNotValid(
		ex: MethodArgumentNotValidException,
		headers: HttpHeaders,
		status: HttpStatusCode,
		request: WebRequest,
	): ResponseEntity<Any>? {
		val problem = ex.body
		problem.detail = "Request validation failed"
		problem.setProperty(
			"errors",
			ex.bindingResult.fieldErrors
				.map { FieldViolation(toJsonName(it.field), it.defaultMessage ?: "is invalid") }
				.sortedWith(compareBy({ it.field }, { it.message })),
		)
		return handleExceptionInternal(ex, problem, headers, status, request)
	}

	@ExceptionHandler(EmailAlreadyExistsException::class)
	fun handleEmailExists(e: EmailAlreadyExistsException): ProblemDetail =
		ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.message ?: "Email already exists")

	@ExceptionHandler(DocumentAlreadyExistsException::class)
	fun handleDocumentExists(e: DocumentAlreadyExistsException): ProblemDetail =
		ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.message ?: "Document already exists")

	@ExceptionHandler(DocumentNotFoundException::class)
	fun handleDocumentNotFound(e: DocumentNotFoundException): ProblemDetail =
		ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.message ?: "Document not found")

	@ExceptionHandler(ClientNotFoundException::class)
	fun handleClientNotFound(e: ClientNotFoundException): ProblemDetail =
		ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.message ?: "Client not found")

	@ExceptionHandler(EmbeddingUnavailableException::class)
	fun handleEmbeddingUnavailable(e: EmbeddingUnavailableException, request: HttpServletRequest): ProblemDetail {
		log.warn("Embedding model unavailable on {} {}: {}", request.method, request.requestURI, e.cause?.toString())
		return ProblemDetail.forStatusAndDetail(
			HttpStatus.SERVICE_UNAVAILABLE,
			"Document search is temporarily unavailable, try again later",
		)
	}

	@ExceptionHandler(InvalidSearchQueryException::class)
	fun handleInvalidQuery(e: InvalidSearchQueryException): ProblemDetail =
		ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.message ?: "Invalid query")

	@ExceptionHandler(Exception::class)
	fun handleUnexpected(e: Exception, request: HttpServletRequest): ProblemDetail {
		log.error("Unexpected error on {} {}", request.method, request.requestURI, e)
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error")
	}
}
