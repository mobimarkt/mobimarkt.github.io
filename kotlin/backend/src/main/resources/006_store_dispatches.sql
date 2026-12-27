-- Preserve an at-most-once boundary even if the worker exits after sending a store request.
CREATE TABLE store_dispatches (
    job_id uuid PRIMARY KEY REFERENCES deployment_jobs(id),
    store text NOT NULL,
    app_id text NOT NULL,
    destination text NOT NULL,
    sha256 text NOT NULL,
    phase text NOT NULL,
    provider_reference text NOT NULL DEFAULT '',
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (store, app_id, destination, sha256)
);
CREATE UNIQUE INDEX store_dispatch_active ON store_dispatches(store, app_id)
    WHERE phase NOT IN ('SUBMITTED', 'ASSIGNED', 'RECONCILED');
