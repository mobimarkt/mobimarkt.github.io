CREATE TABLE IF NOT EXISTS ai_credentials (
    org_id uuid NOT NULL REFERENCES workspaces(id),
    subject_hash text NOT NULL,
    provider text NOT NULL,
    ciphertext text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (org_id,subject_hash,provider)
);
CREATE TABLE IF NOT EXISTS ai_screenshot_jobs (
    org_id uuid NOT NULL REFERENCES workspaces(id),
    subject_hash text NOT NULL,
    request_key text NOT NULL,
    digest text NOT NULL,
    state text NOT NULL,
    result jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (org_id,subject_hash,request_key)
);
CREATE INDEX IF NOT EXISTS ai_screenshot_jobs_date ON ai_screenshot_jobs(created_at);

CREATE TABLE IF NOT EXISTS billing_workspaces (
    org_id uuid PRIMARY KEY REFERENCES workspaces(id),
    customer_id text UNIQUE,
    subscription_id text UNIQUE,
    price_id text,
    plan text,
    currency text,
    cadence text,
    status text NOT NULL DEFAULT 'none',
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS billing_events (
    event_id text PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT now()
);
