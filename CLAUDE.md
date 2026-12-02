# Working on this project

Instructions for AI coding assistants (and a summary for people).

A Search API for wealth advisors across clients and their documents: lexical search for clients
(name / email / description), semantic search for documents (embeddings). Kotlin, Spring Boot 4, PostgreSQL 17 +
pgvector + pg_trgm, Flyway, Spring JDBC (`JdbcClient`), Spring AI as a thin adapter to the models, Ollama,
JUnit 5 + Testcontainers.

**Start every session by reading `NOTES.md`**: the task, the domain, what has been decided and why, the open
decisions and the plan. Keep it up to date: every decision goes there (what, why, alternatives considered).


## Commands

The application is **run by the developer**, not by the assistant. The assistant may run `./gradlew test`, builds,
and read-only queries against the local PostgreSQL / Ollama to analyse results.

## How we work

- **Design first.** Before writing code, discuss the approach and record the decision in `NOTES.md` together with
  any open questions. Do not start implementing an undecided design.
- **Facts over assumptions.** Search quality is measured, not guessed: relevance thresholds, chunk size, the
  embedding model and query prefixes are chosen from runs on the seed data, and the numbers are recorded with the
  conditions they were measured under.
- **Small steps, each verified.** One layer or concern at a time, with its tests, and all tests green before moving on.
  Explain what changed and why after each step.
- **Check APIs against the real libraries.** Spring Boot 4, Jackson 3 and Spring AI 2.x moved packages and renamed
  starters and properties. Verify dependency names, annotations and properties in the jars / configuration
  metadata, not from memory.
- **No scope creep.** Propose additions (summary, extra endpoints, async indexing, deployment, other stores) with
  their cost; implement only after the developer agrees.

## What to delegate, what the developer owns

| The assistant may | The developer decides or does |
|---|---|
| Draft code and tests for a step that was agreed beforehand | The design and every decision; reviewing each change |
| Write boilerplate: Gradle, Dockerfile, compose, OpenAPI annotations | Running the service, reading logs |
| Draft documentation and seed data | What goes into the README and what is in or out of scope |
| Run the search-quality checks and summarise the numbers | Whether the results are good enough and what to change |

## Code structure and conventions

- Packages: `api` (HTTP, DTOs, Problem Details) → `service` (transactions, orchestration) → `persistence` (SQL) /
  model adapters (embeddings).
- `api` rejects invalid input; the service receives only validated values.
- Repositories contain SQL only, no business logic. Explicit SQL via `JdbcClient`, no JPA, no Spring AI
  `VectorStore`. Values are always bound as parameters, never concatenated from client input.
- Schema changes go into a new Flyway migration; never edit one that may have been applied.

## Invariants (do not break)

- Every error response is RFC 9457 Problem Details; `500` never exposes internal details.
- No secrets in the repository; configuration that varies comes from environment variables.

Add new invariants here as design decisions are made.

## Tests

- Unit tests for parsing, chunking and ranking logic; `@WebMvcTest` for the HTTP contract; `@JdbcTest` +
  Testcontainers for SQL; `@SpringBootTest` + Testcontainers for scenarios.
- Semantic search cannot be verified with a mocked model. Search-quality tests run against the real embedding model
  with query → document pairs from `NOTES.md` (e.g. `address proof` → `utility bill`).

## Definition of done for a step

- `./gradlew test` is green, with no new compiler warnings.
- `NOTES.md` records the decisions made; the README is updated if behaviour or commands changed, and every claim in
  it is backed by a test or a measurement.
- The developer has reviewed the change.
