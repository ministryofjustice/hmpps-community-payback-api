ALTER TABLE contact_outcomes
ADD COLUMN rank INT NOT NULL DEFAULT 0;

UPDATE contact_outcomes
SET
    display_name = 'Failed to comply with other instruction',
    hint_text = 'For example, additional session missed on the same day',
    rank = 1
WHERE code = 'ATFI';

INSERT INTO contact_outcomes_groups (contact_outcome_entity_id, contact_outcome_group)
SELECT
    id,
    'AVAILABLE_TO_ADMIN'
FROM contact_outcomes
WHERE code = 'ATFI';
