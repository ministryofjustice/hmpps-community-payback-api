-- An appointment can credit only one course completion, including secondary appointments.
ALTER TABLE ete_course_completion_event_resolution_appointments
    ADD CONSTRAINT uq_ete_resolution_appointment UNIQUE (delius_appointment_id);
