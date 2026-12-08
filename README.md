# Wealth Search

A Kotlin / Spring Boot service that lets a wealth advisor search across their clients and the clients' documents, and
read a short summary of each document.

How work on this project is organised, including how AI coding assistants are used: [CLAUDE.md](CLAUDE.md).

## Quick start

**Prerequisites:** Docker with Compose v2 to run the service; `curl` and [`jq`](https://jqlang.org/download/) for the
demo data script.

**1. Start PostgreSQL, Ollama and the service**

```bash
docker compose up -d --build
docker compose ps        # wait until ollama is "healthy", then app is "running"
```

The first start downloads two models into a volume: the embedding model for search (`mxbai-embed-large`, ~670 MB),
then the chat model for summaries (`qwen2.5:1.5b`, ~1 GB). The service starts once the embedding model is there;
summaries are written once the chat model is there too. The first build takes 1–2 minutes (Gradle runs inside Docker);
later starts reuse the models and the build cache.
The service listens on **http://localhost:8080**.

**2. Load the demo data**

```bash
./seed/seed.sh
```

3 clients and 14 documents (KYC and financial-planning documents: a utility bill, a passport, payslips, a pension
statement, a grant of probate, …) from [`seed/dataset.json`](seed/dataset.json), sent through the API like any other
data.

**3. Search**

```bash
curl -s 'localhost:8080/search?q=NevisWealth'           # a client by part of the email domain
curl -s 'localhost:8080/search?q=Garcia'                # a client by name, and her documents
curl -s 'localhost:8080/search?q=address%20proof'       # by meaning: the utility bill, statement, licence (and more)
curl -s 'localhost:8080/search?q=retirement%20savings'  # the pension and 401(k) statements first
curl -s 'localhost:8080/search?q=pizza%20recipe'        # nothing relevant: []

# Within one client: Maria Garcia's documents only
CLIENT_ID=$(curl -s 'localhost:8080/search?q=Garcia' | jq -r '.[] | select(.type=="client") | .client.id')
curl -s "localhost:8080/clients/$CLIENT_ID/documents/search?q=address%20proof"
```

**4. Read a document's summary**

```bash
# The first document found, with its summary_status (pending → done) and summary
curl -s "localhost:8080/clients/$CLIENT_ID/documents/search?q=payslip" | jq '.[0].document | {title, summary_status, summary}'
```

API documentation (Swagger UI): http://localhost:8080/swagger-ui.html, OpenAPI: http://localhost:8080/v3/api-docs

**5. Stop**

```bash
docker compose down                                   # keep the data and the model
docker volume rm wealth-search_postgres-data          # then: delete the data, keep the downloaded model
docker compose down -v                                # delete everything, including the model
```

## API

Interactive documentation (Swagger UI): http://localhost:8080/swagger-ui.html — the OpenAPI document is generated from
the code (http://localhost:8080/v3/api-docs), and a test checks it against the specification from the task.

![Swagger UI](docs/swagger.jpg)

| Method | Path | Purpose | Success | Errors |
|---|---|---|---|---|
| `POST` | `/clients` | Create a client | `201` | `400`, `409` |
| `POST` | `/clients/{id}/documents` | Add a document to a client. It is stored as `pending`, indexed in the background (usually within seconds), then summarized. The same content twice for one client is `409` | `201` | `400`, `404`, `409` |
| `GET` | `/clients/{id}/documents/{documentId}` | A client's document with its indexing `status` (`pending`, `indexed` — found by search — or `failed`), its `summary` and `summary_status` (`pending`, `done` or `failed`) | `200` | `400`, `404` |
| `GET` | `/clients/{id}/documents/search?q=` | This client's documents matching `q` by meaning | `200` | `400`, `404`, `503` |
| `GET` | `/search?q=` | Clients and documents matching `q` | `200` | `400`, `503` |



### Examples

Create a client and a document (ids and values from the demo data):

```bash
curl -s -X POST localhost:8080/clients -H 'Content-Type: application/json' \
  -d '{"first_name": "Maria", "last_name": "Garcia", "email": "Maria.Garcia@example.com",
       "description": "Software engineer, saving for retirement"}'
```

```json
{ "id": "b33ac193-d3c4-4d10-81bd-11a0195aff8c", "first_name": "Maria", "last_name": "Garcia",
  "email": "maria.garcia@example.com", "description": "Software engineer, saving for retirement", "social_links": [] }
```

```bash
curl -s -X POST localhost:8080/clients/b33ac193-d3c4-4d10-81bd-11a0195aff8c/documents \
  -H 'Content-Type: application/json' -d '{"title": "Driving licence", "content": "Photocard driving licence. ..."}'
```

```json
{ "id": "40b89c4e-99c2-487a-bc52-a27c4f7259e0", "client_id": "b33ac193-d3c4-4d10-81bd-11a0195aff8c",
  "title": "Driving licence", "content": "Photocard driving licence. ...", "created_at": "2026-12-01T21:23:21.481752Z",
  "status": "pending", "summary": null, "summary_status": "pending" }
```

A few seconds later `GET /clients/b33ac193-…/documents/40b89c4e-…` returns the same document with
`"status": "indexed"`: from then on it is found by search. Then the chat model writes its summary:
`"summary_status": "done"` and `"summary": "…"`.

Search — `GET /search?q=Garcia` on the demo data (contents shortened):

```json
[
  { "type": "client", "match": "name_exact",
    "client": { "id": "b33ac193-…", "first_name": "Maria", "last_name": "Garcia", "email": "maria.garcia@example.com",
                "description": "Software engineer, saving for retirement", "social_links": [] } },
  { "type": "document", "score": 0.49243432373596985,
    "document": { "id": "c1278cac-…", "client_id": "b33ac193-…", "title": "Payslip October 2026",
                  "content": "Brightline Software Ltd. Employee: Maria Garcia, …", "created_at": "2026-12-01T21:23:21.759732Z",
                  "status": "indexed" },
    "client": { "id": "b33ac193-…", "first_name": "Maria", "last_name": "Garcia" },
    "snippet": "Brightline Software Ltd. Employee: Maria Garcia, …" },
  { "type": "document", "score": 0.46936807949304293,
    "document": { "id": "40b89c4e-…", "title": "Driving licence", … },
    "client": { "id": "b33ac193-…", "first_name": "Maria", "last_name": "Garcia" },
    "snippet": "Photocard driving licence. 1. GARCIA 2. MARIA ELENA …" }
]
```

- `type` tells which kind of result an element is: one array holds both.
- A client carries `match` — **why** it was found (see [How search works](#how-search-works)), not a score.
- A document carries `score` (cosine similarity of the query and the document's closest passage; comparable only
  between documents of one query), a summary of its client (whose document it is), and `snippet` — the passage that
  matched, i.e. why it was found.

Errors are [RFC 9457 Problem Details](https://www.rfc-editor.org/rfc/rfc9457) (`application/problem+json`); a missing
`type` means `about:blank`. A `500` never exposes internal details.

```json
{ "title": "Bad Request", "status": 400, "detail": "Request validation failed",
  "errors": [ { "field": "email", "message": "must be a well-formed email address" },
              { "field": "first_name", "message": "must not be blank" } ] }
```

```json
{ "title": "Conflict", "status": 409, "detail": "Client with email john.doe@neviswealth.com already exists" }
```

```json
{ "title": "Not Found", "status": 404, "detail": "Client 00000000-0000-0000-0000-000000000000 not found" }
```

## Architecture

One stateless service in front of PostgreSQL and two local models in Ollama: an embedding model (search) and a chat
model (summaries). All state, including the indexing and summary queues, lives in the database.

![Architecture](docs/architecture.jpg)

- **api** turns HTTP into calls and back: validates and normalizes input (the service gets only valid values),
  maps exceptions to RFC 9457 Problem Details.
- **service** holds the use cases. `DocumentService` stores a document as pending and searches documents (all, or
  one client's); `DocumentIndexer` makes pending documents searchable in the background; `DocumentSummarizer` then
  writes their summaries; `SearchService` only combines the client and document results.
- **persistence** is explicit SQL via `JdbcClient`, no business logic; **embedding** and **summary** are the only
  places that know what text goes to each model and how its failures look. Spring AI is used only as the client to
  the models.

Stack: Kotlin, Spring Boot 4, PostgreSQL 17 + pgvector, Flyway, Spring JDBC (`JdbcClient`), Spring AI (only as an
adapter to the models), Ollama, JUnit 5 + Testcontainers.

## How search works

![HowSearchWorks](docs/how-search-works.jpg)

**Clients — lexical.** The query is split into words; a client is found if **every** word occurs, case-insensitively,
as a substring of the first name, last name, email or description (`john doe`, `doe john` and `john neviswealth` all
find John Doe; `NevisWealth` finds `john.doe@neviswealth.com`). Clients are ordered by the level of their weakest word:

| `match` | The word… |
|---|---|
| `email_exact` | is the email |
| `name_exact` | is the first or last name |
| `email_prefix` | starts the email |
| `name_prefix` | starts the first or last name |
| `email_substring` | is inside the email |
| `name_substring` | is inside the first or last name |
| `description` | is only in the description |

**Documents — semantic.** An upload only stores the document; a background worker indexes it. A document is cut into
chunks. At search time the query is embedded and compared with every chunk; a document scores
as its closest chunk, and documents below a relevance threshold are left out — without one, semantic search returns
something for any query.


## Design decisions and trade-offs

| Decision | Why | Rejected |
|---|---|---|
| **pgvector** in the same PostgreSQL | One database: a document and its chunks in one transaction; lexical and vector search in plain SQL; the data volume fits easily | A separate vector store (Qdrant, Elasticsearch): a second system to run and keep consistent |
| **Spring AI only as the model adapter**; SQL via `JdbcClient` | Storage and search stay explicit SQL, runnable in `psql`; documents are tied to clients | Spring AI `VectorStore`: its own table with JSON metadata, hides the SQL, no join to clients. JPA: nearly every query is search SQL anyway |
| **Local model in Docker** (Ollama, `mxbai-embed-large`) | No API keys, reproducible for anyone; the model ties for the best of four compared (see [Which model](#which-model)) | A hosted embedding API: keys, network, cost. `nomic-embed-text`, `all-minilm`, `embeddinggemma`: no measurable gain |
| **Background indexing, the `document` table as the queue** (`status`, `SELECT … FOR UPDATE SKIP LOCKED`) | `POST` answers at once and accepts documents even while the model is down; the document and its place in the queue are one row, written in one transaction; nothing is lost on restart; concurrent workers never take the same document | Synchronous indexing: `POST` waits seconds and fails when the model is down. `@Async` / an in-memory queue: work is lost on restart. A broker (Kafka): a second system, and writing to the database and the broker is not atomic — it would need an outbox table anyway |
| **The worker keeps the document's row locked while the model works** | A crash needs no recovery: the transaction rolls back and the document is pending again. One worker holds one connection | Claiming (`status = processing`) and embedding outside the transaction: needs a timeout to reclaim documents of a crashed worker |
| **Every chunk compared, no vector index** | Exact and simple; the data volume is small | HNSW index + top-K: approximate, more settings; needed only at large volumes |
| **Absolute threshold** on the score | Cuts off-topic queries | A threshold relative to the best hit: for a nonsense query it still returns "the best of the noise" |
| **Duplicates rejected by unique indexes**: a client's email (case-insensitive), a client's document content (whatever its title) | A client retrying a request after a network error must not create a copy; the database decides, so two concurrent equal requests cannot both pass | A check in code alone (two requests pass it together); an `Idempotency-Key` header (stored keys and responses — more than the task needs) |
| **Summaries by a local chat model** in the same Ollama (`qwen2.5:1.5b`) | No keys; KYC documents (passports, payslips) stay on our side; no new service | A hosted LLM API: keys, cost, and clients' documents sent to a third party. An extractive summary from the existing embeddings: an excerpt, not a summary |
## Search quality

Semantic search cannot be checked with a mocked model, so it is measured on the real one with a labelled set: the demo
data (14 documents: KYC and planning documents, and distractors on neighbouring financial topics) and two sets of
queries, each with the documents it should find:

- **guarantees** — 8 queries (6 on a topic, 2 off-topic) that the tests assert;
- **evaluation** — 20 queries: the 8, plus paraphrases (`proof of residence`, `salary`, `HMRC filing`, …), queries for
  which the former distractors are the answer, and more off-topic ones. Not asserted: it is there to find weak spots.

```bash
./gradlew qualityTest       # the configured model: asserts the guarantees, prints every score; needs Ollama
./gradlew modelComparison   # compares embedding models on the evaluation set; needs each candidate in Ollama
```

Reports: `build/reports/quality/threshold-measurement.txt`, `build/reports/quality/model-comparison.md`.

### Which model

Four models compared on the evaluation set (16 on-topic, 4 off-topic queries), each with the text format its model
card recommends; one run, CPU in Docker on an Apple M4 Pro:

| Model | Size | s / chunk | recall@3 | recall@5 | MRR |
|---|---|---|---|---|---|
| **`mxbai-embed-large`** (chosen) | 670 MB | 0.30 | 0.85 | 0.94 | 0.86 |
| `nomic-embed-text:v1.5` | 274 MB | 0.14 | 0.83 | 0.86 | 0.82 |
| `all-minilm:22m` | 46 MB | 0.03 | 0.85 | 0.94 | 0.92 |
| `embeddinggemma:300m` | 622 MB | 1.21 | 0.82 | 0.91 | 0.86 |

recall@k — the share of a query's relevant documents in its top k; MRR — how high the first relevant document is
(1 = always first). **No model is clearly better**: recall differs by ≤ 0.03, and `all-minilm`'s better MRR comes from
1–2 of 16 queries. `mxbai-embed-large` stays: it ties for the best recall and is Spring AI's default; the alternatives
would be a schema change (another vector dimension) for no measurable gain. `all-minilm` is the candidate if size
matters (46 MB vs 670 MB on the first start), but its scores are compressed into a narrow range, which makes the
threshold harder to place.

The weak spot is the same for every model: **"proves an address"**. For `proof of residence` the relevant documents
rank between 2nd and 12th, and the passport is often first — the models see "personal documents". A different model
does not fix it.

### The threshold (0.46)

Chosen on the guarantees, where it separates cleanly: relevant documents score 0.478–0.710, off-topic queries at most
0.446. So:

- every guaranteed query finds **all** its relevant documents, the off-topic ones find none — what the tests assert,
  including the task's example (`address proof` → the utility bill);
- **it does not hold on the evaluation set**: `weather forecast` passes (0.474, the electricity bill), and the weakest
  relevant document scores 0.438 and is left out. No absolute threshold separates them on any of the four models —
  fitted on 8 queries, the value is tuned to them;
- **it does not separate relevant from irrelevant documents on a topic**: within the financial domain most documents
  pass — `tax` returns all 10, `NevisWealth` (a company name) returns 8 documents after the client;
- **the order is not reliable**: `address proof` ranks the utility bill 6th, after the passport (0.512 vs 0.478). So
  the tests check what is found, not the order.

Tried without effect on `mxbai-embed-large`: dropping the model's query instruction, dropping the title from the
chunks. The sets are small and labelled by the author: a signal, not statistics.

## Failure handling

- **Ollama unavailable** (connection refused, timeout or a 5xx):
  - uploads are still accepted; documents stay `pending` and the worker retries every second until the model is
    back. An outage is not the document's fault and does not count as a failed attempt;
  - `/search` returns `503`. It does not fall back to clients only: the response is an array with no place to say
    "documents were not searched", and an empty result would look like "nothing found".
- **A document that fails to index** for another reason (e.g. the model rejects it): the attempt is counted; after 3
  the document is `failed` and no longer retried. Its chunks and status are written in one transaction, so a document
  is either searchable with all its chunks or not at all — never partly.
- **A crash during indexing**: the transaction rolls back and releases the row; the document is pending again and is
  taken on the next run.
- **A retried upload** gets `409`, not a second copy: a document is a duplicate if its client already has exactly the
  same content, whatever the title.
- **Chat model unavailable or not downloaded yet** (connection refused, timeout, a 5xx, or Ollama's `404` for a model
  still being pulled): summaries stay `pending` and are retried every second, without counting as failed attempts.
  Search and uploads are not affected.
## Next steps

| Step | When |
|---|---|
| A larger labelled set from real advisors' queries; then the threshold chosen on one part and checked on another | Before tuning further: 8–20 queries are too few, and the threshold fitted on them does not generalise |
| An absolute floor plus a margin relative to the best hit | When results on a topic are too long: the absolute threshold cuts only off-topic queries |
| Hybrid search: full-text search on documents next to embeddings | When exact words (names, account numbers, company names) must be found; it would not fix "proof of address", which shares no words with a bill |
| More workers, or a broker (Kafka) fed through a transactional outbox | Many uploads: the database queue scales with workers on several instances (`SKIP LOCKED`); a broker when other services must react to uploads |
| HNSW index + top-K nearest chunks | Many chunks: the exact scan gets slow (not measured where) |
| `pg_trgm` GIN index for clients | ~100 000s of clients |
| Choose the chat model by measurement (2–3 candidates on the demo documents: time per document, quality) | Before relying on summaries: `qwen2.5:1.5b` was taken without one |
| Circuit breaker on the model client | Several instances under load |

## Accepted limitations

- **Relevance**: documents on neighbouring topics pass the threshold, the order is unreliable, and the threshold is
  fitted on few queries — on a wider set it lets an off-topic query through and misses a relevant document. Comparing
  four models showed the limit is not the model (see [Search quality](#search-quality)).
- **Indexing takes seconds per document**: embeddings run on CPU — Docker on macOS has no GPU access (~0.55 s per full
  chunk of ~260 tokens on an Apple M4 Pro, so up to ~6 s for the largest document), and one worker indexes one
  document at a time.
- **Summaries are not measured**: neither their quality nor the time per document.
- **No authentication**, and clients are not tied to an advisor — out of scope of the task.
- **No listing, editing or deleting** clients and documents — only a document can be read, to follow its indexing;
  a `failed` document is not retried by the API. **No pagination** (10 clients + 10 documents per search).
- **A mixed query** (`john address proof`) is not split into "client" and "topic": both searches get the whole query.
