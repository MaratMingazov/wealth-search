package com.wealthsearch.service

import com.wealthsearch.FakeChatConfiguration
import com.wealthsearch.FakeChatModel
import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import com.wealthsearch.summary.Summarizer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.retry.NonTransientAiException
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.ResourceAccessException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Background summaries on a real Postgres with real transactions. Starts from an empty table: the summarizer takes
 * any waiting document. The chat model is a fake; each test builds a summarizer with its own.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class, FakeChatConfiguration::class)
class DocumentSummarizerTest {

	@Autowired lateinit var service: DocumentService
	@Autowired lateinit var indexer: DocumentIndexer
	@Autowired lateinit var clients: ClientRepository
	@Autowired lateinit var documents: DocumentRepository
	@Autowired lateinit var transaction: TransactionTemplate
	@Autowired lateinit var jdbc: JdbcClient

	private lateinit var clientId: UUID

	private val bill = NewDocument("Electricity bill", "Account holder: John Doe. Supply address: 12 High Street, London.")

	@BeforeEach
	fun setUp() {
		jdbc.sql("DELETE FROM document").update()
		clientId = clients.insert(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
	}

	private class State(val summary: String?, val status: String, val attempts: Int, val error: String?, val indexing: String)

	private fun state(documentId: UUID) =
		jdbc.sql("SELECT summary, summary_status, summary_attempts, summary_error, status FROM document WHERE id = :id")
			.param("id", documentId)
			.query { rs, _ ->
				State(rs.getString("summary"), rs.getString("summary_status"), rs.getInt("summary_attempts"), rs.getString("summary_error"), rs.getString("status"))
			}
			.single()

	private fun summarizerWith(model: FakeChatModel) =
		DocumentSummarizer(documents, Summarizer(ChatClient.builder(model)), transaction, maxAttempts = 3)

	/** A stored document whose indexing is over, so it can be summarized. */
	private fun indexedDocument(document: NewDocument = bill): UUID {
		val stored = service.create(clientId, document)
		indexer.indexPending()
		return stored.id
	}

	@Test
	fun `an indexed document gets a summary`() {
		val id = indexedDocument()
		val model = FakeChatModel("An electricity bill for John Doe at 12 High Street, London.")

		assertTrue(summarizerWith(model).summarizeNext())

		val state = state(id)
		assertEquals("An electricity bill for John Doe at 12 High Street, London.", state.summary)
		assertEquals("done", state.status)
		// The model gets the document's title and content.
		val userText = model.prompts.single().userMessage.text.orEmpty()
		assertTrue("Electricity bill" in userText && bill.content in userText)
		assertFalse(summarizerWith(model).summarizeNext())
	}

	@Test
	fun `a document waiting for indexing is not summarized`() {
		val stored = service.create(clientId, bill)
		val model = FakeChatModel()

		assertFalse(summarizerWith(model).summarizeNext())

		assertEquals("pending", state(stored.id).status)
		assertEquals(emptyList(), model.prompts)
	}

	@Test
	fun `while the model is unavailable the summary stays pending, and the attempt is not counted`() {
		val id = indexedDocument()
		val notPulledYet = NonTransientAiException("404 NOT_FOUND - {\"error\":\"model 'qwen2.5:1.5b' not found\"}")

		for (failure in listOf(ResourceAccessException("Connection refused"), notPulledYet)) {
			assertFalse(summarizerWith(FakeChatModel(failure = failure)).summarizeNext())
		}

		val state = state(id)
		assertEquals("pending", state.status)
		assertEquals(0, state.attempts)
		assertNull(state.summary)
	}

	@Test
	fun `other failures are counted, at the limit the summary is failed, and the document stays searchable`() {
		val id = indexedDocument()
		val failing = summarizerWith(FakeChatModel(answer = "   ")) // an empty answer

		assertTrue(failing.summarizeNext())
		assertEquals("pending", state(id).status)
		assertEquals(1, state(id).attempts)

		failing.summarizePending()

		val state = state(id)
		assertEquals("failed", state.status)
		assertEquals(3, state.attempts)
		assertNotNull(state.error)
		assertNull(state.summary)
		assertEquals("indexed", state.indexing)
		assertFalse(summarizerWith(FakeChatModel()).summarizeNext())
	}

	@Test
	fun `waiting documents are summarized oldest first, all of them`() {
		val first = indexedDocument(bill)
		val second = indexedDocument(NewDocument("Payslip", "Net pay £3,412.75 for October 2026."))
		val model = FakeChatModel()

		summarizerWith(model).summarizePending()

		assertEquals("done", state(first).status)
		assertEquals("done", state(second).status)
		assertTrue("Electricity bill" in model.prompts.first().userMessage.text.orEmpty())
	}
}
