CREATE TABLE IF NOT EXISTS workspaces (
  id uuid PRIMARY KEY, slug text NOT NULL UNIQUE, data jsonb NOT NULL
);
CREATE TABLE IF NOT EXISTS sessions (
  token_hash text PRIMARY KEY, subject text NOT NULL, name text NOT NULL, email text NOT NULL,
  demo boolean NOT NULL, expires timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS audit_events (
  sequence bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  id uuid NOT NULL, org_id uuid NOT NULL REFERENCES workspaces(id), data jsonb NOT NULL
);
CREATE INDEX IF NOT EXISTS audit_org_sequence ON audit_events (org_id, sequence DESC);
CREATE TABLE IF NOT EXISTS idempotency (
  org_id uuid NOT NULL REFERENCES workspaces(id), actor text NOT NULL, operation text NOT NULL,
  key text NOT NULL, request_hash text NOT NULL, response jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (org_id, actor, operation, key)
);
CREATE TABLE IF NOT EXISTS deployment_jobs (
  id uuid PRIMARY KEY, org_id uuid NOT NULL REFERENCES workspaces(id), release_id uuid NOT NULL,
  target_id uuid NOT NULL, state text NOT NULL, attempts integer NOT NULL DEFAULT 0,
  fence integer NOT NULL DEFAULT 0, next_run timestamptz NOT NULL DEFAULT now(), lease_until timestamptz,
  UNIQUE(org_id, release_id, target_id)
);
CREATE INDEX IF NOT EXISTS jobs_due ON deployment_jobs (state, next_run, lease_until);
CREATE TABLE IF NOT EXISTS uploads (
  id uuid PRIMARY KEY, org_id uuid NOT NULL REFERENCES workspaces(id), data jsonb NOT NULL, expires timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS secrets (
  org_id uuid NOT NULL REFERENCES workspaces(id), store text NOT NULL, ciphertext text NOT NULL,
  PRIMARY KEY (org_id, store)
);
CREATE TABLE IF NOT EXISTS rate_limits (
  key text PRIMARY KEY, count integer NOT NULL, reset timestamptz NOT NULL
);
