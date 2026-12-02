package com.wealthsearch.quality

import com.wealthsearch.embedding.Embedder
import com.wealthsearch.service.Chunker
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.ollama.OllamaEmbeddingModel
import org.springframework.ai.ollama.api.OllamaApi
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions
import java.io.File
import kotlin.math.sqrt
import kotlin.time.measureTime

/**
 * Not a test but a measurement: compares embedding models on [QualityDataset.evaluationQueries]. It asserts nothing;
 * the numbers go to NOTES.md ("Замеры") and the choice of the model is made from them.
 *
 * Similarity is computed in memory — the same math as the search SQL (cosine, a document scores as its best chunk),
 * but independent of the `vector(1024)` column, since the models' dimensions differ. Chunking is the application's
 * [Chunker]; each model gets the text format its card recommends.
 *
 * Needs every candidate in Ollama: `docker compose exec ollama ollama pull <tag>`; run with `./gradlew modelComparison`.
 * Output: the console and `build/reports/quality/model-comparison.md`.
 */
@Tag("comparison")
class ModelComparison {

	private val baseUrl = System.getenv("OLLAMA_BASE_URL") ?: "http://localhost:11434"
	private val chunker = Chunker()

	/**
	 * A model and the text it gets. [documentTemplate] replaces the application's format (prefix + title + newline +
	 * chunk, see [Embedder]) for a model whose card asks for another one.
	 */
	private class Candidate(
		val tag: String,
		val sizeMb: Int,
		val queryPrefix: String,
		val documentPrefix: String = "",
		val documentTemplate: ((title: String, chunk: String) -> String)? = null,
	)

	// Tags, sizes and prompts from the Ollama library and the models' cards (NOTES.md, step 10).
	private val candidates = listOf(
		// The tag the application uses (= :335m, the only size).
		Candidate("mxbai-embed-large", 670, queryPrefix = "Represent this sentence for searching relevant passages: "),
		Candidate("nomic-embed-text:v1.5", 274, queryPrefix = "search_query: ", documentPrefix = "search_document: "),
		Candidate("all-minilm:22m", 46, queryPrefix = ""),
		Candidate(
			"embeddinggemma:300m", 622,
			queryPrefix = "task: search result | query: ",
			documentTemplate = { title, chunk -> "title: $title | text: $chunk" },
		),
	)

	private class Result(
		val candidate: Candidate,
		val dimensions: Int,
		val secondsPerChunk: Double,
		/** Document keys by score, best first, per query text. */
		val rankings: Map<String, List<Pair<String, Double>>>,
	)

	@Test
	fun `compare models on the evaluation queries`() {
		val results = candidates.map(::evaluate)
		val report = buildString {
			append(summary(results))
			appendLine()
			append(details(results))
		}
		println(report)
		File("build/reports/quality").mkdirs()
		File("build/reports/quality/model-comparison.md").writeText(report)
	}

	private fun modelFor(tag: String): EmbeddingModel =
		OllamaEmbeddingModel.builder()
			.ollamaApi(OllamaApi.builder().baseUrl(baseUrl).build())
			.options(OllamaEmbeddingOptions.builder().model(tag).truncate(false).build())
			.build()

	private fun evaluate(candidate: Candidate): Result {
		val model = modelFor(candidate.tag)
		val embedder = Embedder(model, candidate.documentPrefix, candidate.queryPrefix)
		// The first call loads the model into memory: not part of the timing.
		val dimensions = try {
			embedder.embedQuery("warm up").size
		} catch (e: Exception) {
			throw IllegalStateException("${candidate.tag} is not available; pull it: ollama pull ${candidate.tag}", e)
		}

		val chunksByDocument = QualityDataset.documents.associate { it.key to (it.title to chunker.split(it.content)) }
		val vectorsByDocument: Map<String, List<FloatArray>>
		val elapsed = measureTime {
			vectorsByDocument = chunksByDocument.mapValues { (_, doc) ->
				val (title, chunks) = doc
				val template = candidate.documentTemplate
				if (template == null) embedder.embedChunks(title, chunks) else model.embed(chunks.map { template(title, it) })
			}
		}
		val chunkCount = chunksByDocument.values.sumOf { it.second.size }

		val rankings = QualityDataset.evaluationQueries.associate { query ->
			val q = embedder.embedQuery(query.text)
			query.text to vectorsByDocument
				.map { (key, vectors) -> key to vectors.maxOf { cosine(q, it) } }
				.sortedByDescending { it.second }
		}
		return Result(candidate, dimensions, elapsed.inWholeMilliseconds / 1000.0 / chunkCount, rankings)
	}

	private fun cosine(a: FloatArray, b: FloatArray): Double {
		var dot = 0.0
		var na = 0.0
		var nb = 0.0
		for (i in a.indices) {
			dot += a[i] * b[i]
			na += a[i] * a[i]
			nb += b[i] * b[i]
		}
		return dot / (sqrt(na) * sqrt(nb))
	}

	/** Recall@k: the share of a query's relevant documents in its top k, averaged over the on-topic queries. */
	private fun recallAt(k: Int, result: Result) = onTopic().map { query ->
		val top = result.rankings.getValue(query.text).take(k).map { it.first }
		query.relevant.count { it in top }.toDouble() / query.relevant.size
	}.average()

	/** Mean reciprocal rank of the first relevant document: 1 if it is first, 1/2 if second, … */
	private fun mrr(result: Result) = onTopic().map { query ->
		val rank = result.rankings.getValue(query.text).indexOfFirst { it.first in query.relevant } + 1
		1.0 / rank
	}.average()

	private fun onTopic() = QualityDataset.evaluationQueries.filter { it.relevant.isNotEmpty() }

	private fun summary(results: List<Result>): String = buildString {
		val offTopic = QualityDataset.evaluationQueries.filter { it.relevant.isEmpty() }
		appendLine("## Models on ${onTopic().size} on-topic and ${offTopic.size} off-topic queries, ${QualityDataset.documents.size} documents")
		appendLine()
		appendLine("| Model | Dim | Size, MB | s / chunk | recall@3 | recall@5 | MRR | relevant min | irrelevant max | off-topic max | relevant min − off-topic max | all relevant above all irrelevant |")
		appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|")
		for (r in results) {
			val relevant = onTopic().flatMap { q -> r.rankings.getValue(q.text).filter { it.first in q.relevant }.map { it.second } }
			val irrelevant = onTopic().flatMap { q -> r.rankings.getValue(q.text).filter { it.first !in q.relevant }.map { it.second } }
			val offTopicMax = offTopic.maxOf { q -> r.rankings.getValue(q.text).first().second }
			val separated = onTopic().count { q ->
				val scores = r.rankings.getValue(q.text)
				scores.filter { it.first in q.relevant }.minOf { it.second } > scores.filter { it.first !in q.relevant }.maxOf { it.second }
			}
			appendLine(
				"| ${r.candidate.tag} | ${r.dimensions} | ${r.candidate.sizeMb} | %.2f | %.2f | %.2f | %.2f | %.3f | %.3f | %.3f | %.3f | %d of %d |".format(
					r.secondsPerChunk, recallAt(3, r), recallAt(5, r), mrr(r),
					relevant.min(), irrelevant.max(), offTopicMax, relevant.min() - offTopicMax, separated, onTopic().size,
				),
			)
		}
	}

	private fun details(results: List<Result>): String = buildString {
		appendLine("## Per query: ranks of the relevant documents (1 = first) and the top hit")
		appendLine()
		for (query in QualityDataset.evaluationQueries) {
			appendLine("**${query.text}** — relevant: ${query.relevant.ifEmpty { setOf("none") }.joinToString()}")
			appendLine()
			for (r in results) {
				val ranking = r.rankings.getValue(query.text)
				val ranks = ranking.mapIndexedNotNull { i, (key, _) -> if (key in query.relevant) i + 1 else null }
				val top = ranking.first()
				appendLine("- ${r.candidate.tag}: ranks $ranks; top ${top.first} (%.3f)".format(top.second))
			}
			appendLine()
		}
	}
}
