ALTER TABLE oidc_attempts ADD COLUMN registration_profile jsonb;
ALTER TABLE console_accounts ADD COLUMN profile jsonb;

-- Only a verified registration callback may stage a profile for the subsequent MFA login.
CREATE TABLE pending_profiles (
    subject text PRIMARY KEY,
    profile jsonb NOT NULL,
    expires timestamptz NOT NULL
);
