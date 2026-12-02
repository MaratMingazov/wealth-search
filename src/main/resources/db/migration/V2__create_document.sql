CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE document
(
    id         uuid PRIMARY KEY     DEFAULT gen_random_uuid(),
    -- No ON DELETE CASCADE: clients are never deleted.
    client_id  uuid        NOT NULL REFERENCES client (id),
    title      text        NOT NULL,
    content    text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    -- Indexing runs in the background (DocumentIndexer): a document is stored as 'pending' and becomes searchable
    -- once its chunks are embedded ('indexed'). The table is also the work queue: no broker, no dual write.
    status     text        NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'indexed', 'failed')),
    -- Failed attempts that were not an outage of the model; at the limit the document becomes 'failed'.
    attempts   int         NOT NULL DEFAULT 0,
    last_error text -- internal: for logs and operators, never returned by the API
);

-- Postgres does not index foreign keys by itself; this one serves "documents of a client" lookups.
CREATE INDEX document_client_id_idx ON document (client_id);

-- A client cannot have the same content twice: an upload retried after a timeout must not create a duplicate.
-- The same text for another client (a joint account statement) or under another title is still a duplicate only
-- within one client. Hashed: content is up to 10 000 characters, beyond a B-tree entry's limit (~2.7 kB).
-- Queries must use the same expression, md5(content), to use this index.
CREATE UNIQUE INDEX document_client_id_content_md5_key ON document (client_id, md5(content));

-- Semantic search runs over chunks: the model reads at most 512 tokens, and one vector per long text blurs its meaning.
-- The dimension is fixed by the embedding model (mxbai-embed-large: 1024); another model needs a new migration.
CREATE TABLE document_chunk
(
    document_id uuid         NOT NULL REFERENCES document (id) ON DELETE CASCADE,
    chunk_index int          NOT NULL,
    content     text         NOT NULL, -- the chunk as cut, without title or model prefix
    embedding   vector(1024) NOT NULL,
    -- No surrogate id: chunks are never addressed on their own. The key also serves the cascade from document.
    PRIMARY KEY (document_id, chunk_index)
);
