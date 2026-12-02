package com.wealthsearch.quality

import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.service.ClientService
import com.wealthsearch.service.DocumentIndexer
import com.wealthsearch.service.DocumentService
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.util.UUID

/**
 * Documents an advisor keeps for KYC and financial planning, and queries with the documents they should find.
 *
 * The clients and documents are the demo data in `seed/dataset.json`, loaded into a running service by
 * `seed/seed.sh`: one copy, so the measured scores hold for the demo too. The queries and which documents are
 * relevant to them are the tests' own.
 *
 * Every query is semantic: the relevant documents do not share its words (`address proof` → an electricity bill).
 * Distractors are financial documents on neighbouring topics, so the measured scores of irrelevant documents are
 * realistic, not those of random text. Some are deliberately close (a home insurance schedule names an address but
 * is not a proof of address).
 */
object QualityDataset {

	class Doc(val key: String, val client: String, val title: String, val content: String)

	/** [relevant] are [Doc.key]s; an empty set means the query is off-topic and should find nothing. */
	class Query(val text: String, val relevant: Set<String>)

	// Gradle runs tests from the project directory.
	private val data: JsonNode = JsonMapper().readTree(File("seed/dataset.json"))

	private fun JsonNode.elements(): List<JsonNode> = (0 until size()).map { get(it) }

	val clients: Map<String, NewClient> = data.get("clients").elements().associate {
		it.get("key").asString() to NewClient(
			firstName = it.get("first_name").asString(),
			lastName = it.get("last_name").asString(),
			email = it.get("email").asString(),
			description = it.get("description")?.asString(),
			socialLinks = it.get("social_links").elements().map { link -> link.asString() },
		)
	}

	val documents: List<Doc> = data.get("documents").elements().map {
		Doc(it.get("key").asString(), it.get("client").asString(), it.get("title").asString(), it.get("content").asString())
	}

	/**
	 * What the search guarantees, asserted by [SearchQualityTest]: every query finds all its relevant documents above
	 * the threshold, the off-topic ones find nothing.
	 */
	val queries = listOf(
		Query("address proof", setOf("electricity_bill", "bank_statement", "driving_licence")),
		Query("ID document", setOf("passport", "driving_licence")),
		Query("income", setOf("payslip", "employment_contract")),
		Query("tax", setOf("tax_return")),
		Query("retirement savings", setOf("pension_statement", "401k_statement")),
		Query("source of wealth", setOf("probate", "property_sale")),
		// Off-topic: nothing in the advisor's files is about these.
		Query("pizza recipe", emptySet()),
		Query("football match results", emptySet()),
	)

	/**
	 * A wider set to evaluate and compare models ([ModelComparison]), not asserted: paraphrases of the guaranteed
	 * queries, queries for which the former distractors are the relevant documents, and more off-topic ones.
	 * It is meant to find weak spots, not to pass.
	 */
	val evaluationQueries = queries + listOf(
		Query("proof of residence", setOf("electricity_bill", "bank_statement", "driving_licence")),
		Query("identity verification", setOf("passport", "driving_licence")),
		Query("salary", setOf("payslip", "employment_contract")),
		Query("HMRC filing", setOf("tax_return")), // an abbreviation: the return says "HM Revenue & Customs"
		Query("retirement fund balance", setOf("pension_statement", "401k_statement")),
		Query("inheritance", setOf("probate", "property_sale")), // the sale is by the executor of the estate
		Query("utility bill", setOf("electricity_bill")), // the task's wording, almost a word match: a control
		Query("investment risk appetite", setOf("risk_questionnaire")),
		Query("insurance cover", setOf("home_insurance")),
		Query("granddaughter university costs", setOf("meeting_notes")),
		Query("weather forecast", emptySet()),
		Query("learn to play guitar", emptySet()),
	)

	/**
	 * Empties the test database. The quality classes share one Spring context and database, and each loads the
	 * dataset itself (the same client emails), so each starts from scratch.
	 */
	fun reset(jdbc: JdbcClient) {
		jdbc.sql("DELETE FROM document").update() // chunks go with their documents (ON DELETE CASCADE)
		jdbc.sql("DELETE FROM client").update()
	}

	/** Stores the clients; returns their ids by key. */
	fun loadClients(clientService: ClientService): Map<String, UUID> =
		clients.mapValues { (_, client) -> clientService.create(client).id }

	/**
	 * Stores the clients and documents through the services, as the API does, and indexes the documents;
	 * returns document ids by [Doc.key]. Fails if a document did not become searchable.
	 */
	fun load(clientService: ClientService, documentService: DocumentService, indexer: DocumentIndexer): Map<String, UUID> {
		val clientIds = loadClients(clientService)
		val ids = documents.associate { doc ->
			doc.key to documentService.create(clientIds.getValue(doc.client), NewDocument(doc.title, doc.content)).id
		}
		indexer.indexPending()
		documents.forEach { doc ->
			val status = documentService.find(clientIds.getValue(doc.client), ids.getValue(doc.key)).status
			check(status == DocumentStatus.INDEXED) { "${doc.key} is $status after indexing; is Ollama running?" }
		}
		return ids
	}
}
