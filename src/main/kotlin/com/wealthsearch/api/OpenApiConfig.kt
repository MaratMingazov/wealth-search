package com.wealthsearch.api

import io.swagger.v3.core.jackson.ModelResolver
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

/**
 * Documentation-only schema of an error response. At runtime errors are Spring's [org.springframework.http.ProblemDetail],
 * whose own schema would show a `properties` map instead of the top-level `errors` member actually serialized.
 */
@Schema(name = "Problem", description = "RFC 9457 Problem Details; a missing `type` means `about:blank`.")
data class ProblemSchema(
	val title: String,
	val status: Int,
	val detail: String?,
	@field:Schema(description = "Present on validation errors only: every invalid field.")
	val errors: List<FieldViolation>?,
)

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

	@Bean
	fun openApi(): OpenAPI = OpenAPI().info(
		Info()
			.title("Wealth Search API")
			.version("1.0.0")
			.description("Search across advisors' clients and their documents."),
	)

	/**
	 * swagger-core resolves schemas with its own static Jackson mapper, which ignores `spring.jackson.*`.
	 * Handing it the application's mapper makes the documented property names (snake_case) match the real JSON.
	 */
	@Bean
	fun modelResolver(mapper: JsonMapper): ModelResolver = ModelResolver(mapper)
}
