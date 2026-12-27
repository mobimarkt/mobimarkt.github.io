CREATE TABLE IF NOT EXISTS oidc_attempts (
 state_hash text PRIMARY KEY, nonce text NOT NULL, verifier text NOT NULL, destination text NOT NULL, expires timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS workspace_billing_checkout (
 org_id uuid PRIMARY KEY REFERENCES workspaces(id), attempt text NOT NULL, url text, expires timestamptz NOT NULL
);
