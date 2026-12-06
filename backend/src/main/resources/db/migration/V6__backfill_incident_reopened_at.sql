 UPDATE incidents i
SET reopened_at = (
    SELECT MAX(t.occurred_at)
    FROM incident_state_transitions t
    WHERE t.incident_id = i.id
      AND t.from_state IN ('FAILED', 'ESCALATED')
      AND t.to_state = 'ANALYZING'
      AND t.reason LIKE 'Auto re-opened:%'
)
WHERE i.epoch > 0
  AND i.reopened_at IS NULL
  AND EXISTS (
      SELECT 1
      FROM incident_state_transitions t
      WHERE t.incident_id = i.id
        AND t.from_state IN ('FAILED', 'ESCALATED')
        AND t.to_state = 'ANALYZING'
        AND t.reason LIKE 'Auto re-opened:%'
  );