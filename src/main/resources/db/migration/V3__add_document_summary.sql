-- A short summary of a document, written by a chat model (LLM) in the background (DocumentSummarizer). It has its own
-- state, separate from indexing: a failing or slow LLM must not keep a document out of search, and the two run in
-- separate transactions. The table is the queue for it too, as for indexing.
--
-- Existing documents get 'pending' and are summarized by the worker: no separate backfill. A constant default makes
-- ADD COLUMN a catalog change, without rewriting the table.
ALTER TABLE document
    ADD COLUMN summary          text,
    ADD COLUMN summary_status   text NOT NULL DEFAULT 'pending'
        CHECK (summary_status IN ('pending', 'done', 'failed')),
    -- Failed attempts that were not an outage of the model; at the limit the summary becomes 'failed'.
    ADD COLUMN summary_attempts int  NOT NULL DEFAULT 0,
    ADD COLUMN summary_error    text; -- internal: for logs and operators, never returned by the API
