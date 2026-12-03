package uk.gov.justice.digital.hmpps.communitypaybackapi.service.sar

import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity

fun EteCourseCompletionEventEntity.toSarEntry() = mapOf(
  "receivedAt" to receivedAt,
  "region" to region,
  "pdu" to pdu.name,
  "office" to office,
  "email" to email,
  "courseName" to courseName,
  "courseType" to courseType,
  "provider" to provider,
  "completionDateTime" to completionDateTime.toLocalDateTime(),
  "status" to status.name,
  "totalTimeMinutes" to totalTimeMinutes,
  "expectedTimeMinutes" to expectedTimeMinutes,
  "attempts" to attempts,
  "resolution" to resolution!!.run {
    mapOf(
      "decision" to resolution.name,
      "recordedAt" to createdAt,
      "recordedByUsername" to createdByUsername,
      // a split course completion can update the selected appointment and create others
      "appointmentCreated" to (deliusAppointmentCreated == true || deliusAppointmentIds.size > 1),
      "appointmentUpdated" to (deliusAppointmentCreated == false),
      "minutesCredited" to minutesCredited,
      "notes" to notes,
    )
  },
)
