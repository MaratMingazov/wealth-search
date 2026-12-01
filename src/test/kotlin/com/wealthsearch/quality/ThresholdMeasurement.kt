package com.wealthsearch.quality

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.EmbeddedChunk
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.DocumentRepository
import com.wealthsearch.service.Chunker
import com.wealthsearch.service.ClientService
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * Not a test but a measurement: scores of every [QualityDataset] document for every query on the real embedding
 * model, for each combination of
 * - what the model gets for a chunk: with the document title (what [Embedder] does) or the chunk alone;
 * - the configured query prefix or none.
 *
 * It asserts nothing; the relevance threshold and these choices are made from its output (NOTES.md, "Замеры").
 * Re-run it whenever the model, prefixes or chunking change.
 *
 * Output: the console and `build/reports/quality/threshold-measurement.txt`.
 */
@Tag("quality")
@SpringBootTest
@Import(TestcontainersConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ThresholdMeasurement {

	@Autowired lateinit var model: EmbeddingModel
	@Autowired lateinit var clients: ClientService
	@Autowired lateinit var repository: DocumentRepository
	@Autowired lateinit var chunker: Chunker
	@Autowired lateinit var jdbc: JdbcClient

	@Value("\${wealth-search.embedding.document-prefix:}") lateinit var documentPrefix: String
	@Value("\${wealth-search.embedding.query-prefix:}") lateinit var queryPrefix: String

	private lateinit var clientIds: Map<String, UUID>

	/** How a document's chunks are turned into vectors in one variant. */
	private class ChunkVariant(val name: String, val embed: (title: String, chunks: List<String>) -> List<FloatArray>)

	private class Summary(
		val name: String,
		val relevantMin: Double,
		val relevantMax: Double,
		val irrelevantMax: Double,
		val offTopicMax: Double,
		val separated: Int,
		val ranks: Map<String, List<Int>>,
	)

	@BeforeAll
	fun loadClients() {
		QualityDataset.reset(jdbc)
		clientIds = QualityDataset.loadClients(clients)
	}

	@Test
	fun `scores per chunk text and query prefix`() {
		val chunkVariants = listOf(
			ChunkVariant("title + chunk") { title, chunks -> Embedder(model, documentPrefix, "").embedChunks(title, chunks) },
			ChunkVariant("chunk only") { _, chunks -> model.embed(chunks.map { "$documentPrefix$it" }) },
		)
		val summaries = mutableListOf<Summary>()
		val report = buildString {
			for (chunkVariant in chunkVariants) {
				val ids = store(chunkVariant)
				for (prefix in listOf(queryPrefix, "")) {
					val name = "${chunkVariant.name}, query prefix ${if (prefix.isEmpty()) "off" else "on"}"
					appendLine("=== $name ===")
					summaries += measure(name, ids, Embedder(model, documentPrefix, prefix), this)
					appendLine()
				}
			}
			append(compare(summaries))
		}
		println(report)
		File("build/reports/quality").mkdirs()
		File("build/reports/quality/threshold-measurement.txt").writeText(report)
	}

	/** Replaces all documents with the dataset embedded the [variant]'s way; returns document ids by key. */
	private fun store(variant: ChunkVariant): Map<String, UUID> {
		jdbc.sql("DELETE FROM document").update() // keeps the clients; chunks go with their documents
		return QualityDataset.documents.associate { doc ->
			val chunks = chunker.split(doc.content)
			val vectors = variant.embed(doc.title, chunks)
			val stored = repository.insert(clientIds.getValue(doc.client), NewDocument(doc.title, doc.content))
			repository.insertChunks(stored.id, chunks.zip(vectors, ::EmbeddedChunk))
			doc.key to stored.id
		}
	}

	private fun measure(name: String, ids: Map<String, UUID>, embedder: Embedder, out: StringBuilder): Summary {
		val keyById = ids.entries.associate { (key, id) -> id to key }
		val relevantScores = mutableListOf<Double>()
		val irrelevantScores = mutableListOf<Double>()
		val offTopicScores = mutableListOf<Double>()
		val ranks = mutableMapOf<String, List<Int>>()
		var separated = 0

		for (query in QualityDataset.queries) {
			val hits = repository.search(embedder.embedQuery(query.text), minScore = -1.0, limit = ids.size)
			val keys = hits.map { keyById.getValue(it.document.id) }
			out.appendLine(query.text)
			hits.zip(keys).forEach { (hit, key) ->
				out.appendLine("  %.3f %s %s".format(hit.score, if (key in query.relevant) "✓" else " ", key))
			}

			val (relevant, irrelevant) = hits.zip(keys).partition { (_, key) -> key in query.relevant }
			if (query.relevant.isEmpty()) {
				offTopicScores += hits.map { it.score }
			} else {
				relevantScores += relevant.map { it.first.score }
				irrelevantScores += irrelevant.map { it.first.score }
				if (relevant.minOf { it.first.score } > irrelevant.maxOf { it.first.score }) separated++
				ranks[query.text] = keys.mapIndexedNotNull { i, key -> if (key in query.relevant) i + 1 else null }
			}
		}
		return Summary(
			name, relevantScores.min(), relevantScores.max(), irrelevantScores.max(), offTopicScores.max(), separated, ranks,
		)
	}

	private fun compare(summaries: List<Summary>): String = buildString {
		val onTopic = QualityDataset.queries.count { it.relevant.isNotEmpty() }
		appendLine("=== Summary ===")
		appendLine("%-38s %9s %9s %9s %9s %9s %10s".format("variant", "rel min", "rel max", "irr max", "off max", "gap", "separated"))
		for (s in summaries) {
			appendLine(
				"%-38s %9.3f %9.3f %9.3f %9.3f %9.3f %7d/%d".format(
					s.name, s.relevantMin, s.relevantMax, s.irrelevantMax, s.offTopicMax, s.relevantMin - s.irrelevantMax,
					s.separated, onTopic,
				),
			)
		}
		appendLine()
		appendLine("Ranks of the relevant documents (1 = first):")
		for (query in QualityDataset.queries.filter { it.relevant.isNotEmpty() }) {
			appendLine("  ${query.text}")
			for (s in summaries) appendLine("    %-36s %s".format(s.name, s.ranks.getValue(query.text)))
		}
	}
}
