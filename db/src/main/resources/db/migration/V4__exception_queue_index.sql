CREATE INDEX exception_queue_idx ON exceptions(state,created_at DESC,payment_id) LOCAL;
