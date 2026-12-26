-- Siteverify replication can lag across regions. Only one request may create an
-- OIDC attempt with a given proof, even across multiple console instances.
CREATE TABLE turnstile_redemptions (
    proof_hash text PRIMARY KEY,
    expires timestamptz NOT NULL DEFAULT now() + interval '6 minutes'
);
CREATE INDEX turnstile_expiry ON turnstile_redemptions(expires);
