ALTER TABLE run_step DROP CONSTRAINT run_step_refusal_on_refused;
ALTER TABLE run_step ADD CONSTRAINT run_step_refusal_on_failure
    CHECK (refusal IS NULL OR reason IS NULL OR reason IN ('REFUSED', 'NOT_HEALTHY', 'TOOL_FAILED', 'INTERRUPTED'));
COMMENT ON COLUMN run_step.refusal IS 'The answer or diagnostic output a failed or refused step got, as Docker or the process gave it; null when it gave none.';
