CREATE TABLE console_accounts (
    subject text PRIMARY KEY,
    home uuid NOT NULL UNIQUE REFERENCES workspaces(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    last_sign_in timestamptz NOT NULL DEFAULT now()
);

-- Existing browser logins have no proof of a fresh second factor.
DELETE FROM sessions WHERE NOT demo;
DELETE FROM oidc_attempts;
ALTER TABLE sessions ADD COLUMN mfa_at timestamptz;
ALTER TABLE sessions ADD CONSTRAINT session_proof CHECK (demo OR mfa_at IS NOT NULL);
ALTER TABLE oidc_attempts ADD COLUMN started_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE oidc_attempts ADD COLUMN registration boolean NOT NULL DEFAULT false;
