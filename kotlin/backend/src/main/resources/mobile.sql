CREATE TABLE IF NOT EXISTS mobile_pairs (
  proof_hash text PRIMARY KEY,
  code_hash text UNIQUE NOT NULL,
  device_name text NOT NULL,
  expires timestamptz NOT NULL,
  next_poll timestamptz NOT NULL DEFAULT now(),
  subject text,
  org_id uuid REFERENCES workspaces(id),
  confirmed_at timestamptz
);
CREATE INDEX IF NOT EXISTS mobile_pairs_expires ON mobile_pairs(expires);
CREATE TABLE IF NOT EXISTS mobile_grants (
  id uuid PRIMARY KEY,
  token_hash text UNIQUE NOT NULL,
  org_id uuid NOT NULL REFERENCES workspaces(id),
  subject text NOT NULL,
  device_name text NOT NULL,
  expires timestamptz NOT NULL,
  revoked_at timestamptz
);
CREATE INDEX IF NOT EXISTS mobile_grants_org_subject ON mobile_grants(org_id, subject);
