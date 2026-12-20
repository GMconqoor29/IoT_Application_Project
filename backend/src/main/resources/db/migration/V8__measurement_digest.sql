ALTER TABLE measurements ADD CONSTRAINT measurement_digest_matches
CHECK (canonical_payload_hash = sha256(convert_to(canonical_payload, 'UTF8'))) NOT VALID;
