-- A course completion resolution can credit time across more than one Delius appointment
CREATE TABLE ete_course_completion_event_resolution_appointments (
    ete_course_completion_event_resolution_id uuid NOT NULL REFERENCES ete_course_completion_event_resolutions(id) ON DELETE CASCADE,
    delius_appointment_id bigint NOT NULL,
    PRIMARY KEY (ete_course_completion_event_resolution_id, delius_appointment_id)
);

CREATE INDEX ete_course_completion_event_resolution_appointments_delius_appointment_id_idx
    ON ete_course_completion_event_resolution_appointments (delius_appointment_id);

INSERT INTO ete_course_completion_event_resolution_appointments (ete_course_completion_event_resolution_id, delius_appointment_id)
SELECT id, delius_appointment_id
FROM ete_course_completion_event_resolutions
WHERE delius_appointment_id IS NOT NULL;
