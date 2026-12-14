CREATE SCHEMA IF NOT EXISTS verify AUTHORIZATION DBA;

-- Pre-create vp_submission with the same constraint names as the PostgreSQL DDL
-- (db_scripts/inji_verify/ddl/verify-vp_submission.sql). The service does not depend on these names.
-- Hibernate leaves an existing table as is.
CREATE TABLE IF NOT EXISTS verify.vp_submission (
    request_id VARCHAR(40) NOT NULL,
    vp_token CLOB,
    presentation_submission LONGVARCHAR,
    error VARCHAR(100),
    error_description VARCHAR(200),
    response_code VARCHAR(200),
    response_code_expiry_at TIMESTAMP,
    response_code_used BOOLEAN DEFAULT FALSE NOT NULL,
    CONSTRAINT pk_vp_submission_request_id PRIMARY KEY (request_id),
    CONSTRAINT uq_vp_submission_response_code UNIQUE (response_code)
);
