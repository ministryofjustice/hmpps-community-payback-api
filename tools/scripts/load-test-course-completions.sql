-- =====================================================================================
-- Load test course completion events for the Community Payback API (dev only)
--
-- Inserts unresolved ETE course completion events straight into the API database, so the
-- Gatling CaseAdminOnlineLearningJourneySimulation has fresh course completions to resolve.
-- Each course completion can only be resolved once, so run part 1 again before each load test.
--
-- Every event has an external_reference starting with 'loadtest-' so it can be found and
-- cleaned up later. The names are made up, so the API's auto-resolution will never match them
-- to a real person: they stay 'Unresolved' until the load test resolves them.
--
-- Connect with tools/scripts/remote_db_tunnel, then run each part with psql.
-- =====================================================================================


-- -------------------------------------------------------------------------------------
-- Part 1: insert the course completion events
-- -------------------------------------------------------------------------------------
DO $$
<<load_test_course_completions>>
DECLARE
  how_many      int  := 600;                -- about one per journey in the April 600 run
  pdu_name      text := 'North Essex';      -- community campus PDU the events belong to
  provider_code text := 'N56';              -- the PDU's provider (East of England)
  pdu_id        uuid;
BEGIN
  SELECT p.id INTO pdu_id
  FROM community_campus_pdus p
  WHERE p.name = pdu_name AND p.provider_code = load_test_course_completions.provider_code;

  IF pdu_id IS NULL THEN
    RAISE EXCEPTION 'No community campus PDU named "%" for provider %', pdu_name, provider_code;
  END IF;

  INSERT INTO ete_course_completion_events (
    id,
    first_name,
    last_name,
    date_of_birth,
    region,
    community_campus_pdu_id,
    office,
    email,
    course_name,
    course_type,
    provider,
    status,
    attempts,
    total_time_minutes,
    expected_time_minutes,
    external_reference,
    completion_date_time,
    received_at
  )
  SELECT
    gen_random_uuid(),
    first_name,
    'Loadtest' || lpad(n::text, 4, '0'),
    DATE '1960-01-01' + (n * 37 % 14000), -- adults born 1960 to 1998
    'East of England',
    pdu_id,
    'Chelmsford',
    lower(first_name) || '.loadtest' || lpad(n::text, 4, '0') || '@example.com',
    (ARRAY['First Aid', 'Customer Service Excellence', 'Food Hygiene Level 2',
           'Business Communication Skills', 'Construction Skills', 'Health and Safety Basics'])[1 + n % 6],
    (ARRAY['Accredited', 'Certified'])[1 + n % 2],
    (ARRAY['Moodle', 'Alison'])[1 + n % 2],
    'PASSED',
    1,
    120,
    150,
    'loadtest-' || gen_random_uuid(),
    now() - make_interval(mins => how_many - n),
    now() - make_interval(mins => how_many - n)
  FROM generate_series(1, how_many) AS n
  CROSS JOIN LATERAL (
    SELECT (ARRAY['Alec', 'Becky', 'Charles', 'Dianne', 'Eric', 'Fiona', 'Gary', 'Hetty'])[1 + n % 8] AS first_name
  ) AS names;

  RAISE NOTICE 'Inserted % load test course completion events for PDU % (%)', how_many, pdu_name, pdu_id;
END load_test_course_completions $$;


-- -------------------------------------------------------------------------------------
-- Part 2: build gatling/src/gatling/resources/data/ete-course-completions-data.csv
--
-- Assigns the unresolved load test events round-robin to your load test people.
--   1. Replace the CRNs in the crns list with the ones from the seeder's offenders.csv
--   2. Replace PROJECT_CODE with the code of the ETE project to credit time to
--      (for example 'ETE Automated Test Bucket' in the CPB Automated Test Team)
--   3. Run the query and save the result as CSV with a header row.
--
-- appointmentId is left empty so each resolution creates a new ETE appointment, as in the
-- course_completion_new_appointment E2E test.
-- -------------------------------------------------------------------------------------
WITH crns (crn) AS (
  VALUES
    ('X000001'),
    ('X000002'),
    ('X000003')
),
numbered_crns AS (
  SELECT crn, row_number() OVER () - 1 AS i, count(*) OVER () AS total
  FROM crns
),
unresolved_events AS (
  SELECT e.id, e.community_campus_pdu_id, p.provider_code,
         row_number() OVER (ORDER BY e.completion_date_time, e.id) - 1 AS i
  FROM ete_course_completion_events e
  JOIN community_campus_pdus p ON p.id = e.community_campus_pdu_id
  LEFT JOIN ete_course_completion_event_resolutions r ON r.ete_course_completion_event_id = e.id
  WHERE e.external_reference LIKE 'loadtest-%'
    AND r.id IS NULL
)
SELECT
  e.id                      AS "courseCompletionId",
  e.community_campus_pdu_id AS "pduId",
  e.provider_code           AS "providerCode",
  'PROJECT_CODE'            AS "projectCode",
  ''                        AS "appointmentId",
  c.crn                     AS "crn"
FROM unresolved_events e
JOIN numbered_crns c ON c.i = e.i % c.total
ORDER BY e.i;


-- -------------------------------------------------------------------------------------
-- Part 3 (optional): check what's there
-- -------------------------------------------------------------------------------------
SELECT
  count(*) FILTER (WHERE r.id IS NULL)     AS unresolved,
  count(*) FILTER (WHERE r.id IS NOT NULL) AS resolved
FROM ete_course_completion_events e
LEFT JOIN ete_course_completion_event_resolutions r ON r.ete_course_completion_event_id = e.id
WHERE e.external_reference LIKE 'loadtest-%';


-- -------------------------------------------------------------------------------------
-- Part 4 (optional): clean up load test events that were never resolved
--
-- Resolved events are left alone: their resolutions are linked to real NDelius appointments.
-- -------------------------------------------------------------------------------------
-- DELETE FROM ete_course_completion_events e
-- WHERE e.external_reference LIKE 'loadtest-%'
--   AND NOT EXISTS (
--     SELECT 1 FROM ete_course_completion_event_resolutions r
--     WHERE r.ete_course_completion_event_id = e.id
--   );
