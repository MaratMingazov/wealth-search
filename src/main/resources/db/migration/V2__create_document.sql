CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE document
(
    id         uuid PRIMARY KEY     DEFAULT gen_random_uuid(),
    -- No ON DELETE CASCADE: clients are never deleted.
    client_id  uuid        NOT NULL REFERENCES client (id),
    title      text        NOT NULL,
    content    text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Postgres does not index foreign keys by itself; this one serves "documents of a client" lookups.
CREATE INDEX document_client_id_idx ON document (client_id);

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
