CREATE TABLE client
(
    id           uuid PRIMARY KEY     DEFAULT gen_random_uuid(),
    first_name   text        NOT NULL,
    last_name    text        NOT NULL,
    email        text        NOT NULL,
    description  text,
    social_links text[]      NOT NULL DEFAULT '{}',
    created_at   timestamptz NOT NULL DEFAULT now()
);

-- Emails differing only in case are the same client; the email is stored as sent.
CREATE UNIQUE INDEX client_email_lower_uq ON client (lower(email));
