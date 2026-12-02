ALTER TABLE journal_booking ADD COLUMN operator_note text;

COMMENT ON COLUMN journal_booking.operator_note IS 'The reason supplied by the operator who recorded a manual payment.';
