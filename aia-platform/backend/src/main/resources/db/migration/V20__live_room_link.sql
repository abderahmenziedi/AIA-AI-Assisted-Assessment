-- Candidate room link for a live interview.
-- The raw link token is never stored: only its SHA-256 hash (same scheme as invitations),
-- which is valid until the room's expiry instant.
ALTER TABLE live_interviews ADD COLUMN room_link_hash VARCHAR(64) NULL;
ALTER TABLE live_interviews ADD COLUMN room_link_expires_at DATETIME NULL;

CREATE INDEX idx_live_interviews_room_link ON live_interviews (room_link_hash);
