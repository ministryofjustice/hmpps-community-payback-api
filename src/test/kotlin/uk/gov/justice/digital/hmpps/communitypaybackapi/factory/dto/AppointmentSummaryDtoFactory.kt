package uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto

import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ContactOutcomeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.random
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomLocalDate
import java.time.LocalTime
import kotlin.Long

fun AppointmentSummaryDto.Companion.valid() = AppointmentSummaryDto(
  lastUpdatedBy = "test-user",
  id = Long.random(),
  contactOutcome = ContactOutcomeDto.valid(),
  requirementMinutes = Int.random(),
  adjustmentMinutes = Int.random(),
  completedMinutes = Int.random(),
  offender = OffenderDto.OffenderLimitedDto("CRN01"),
  date = randomLocalDate(),
  startTime = LocalTime.of(10, 0),
  endTime = LocalTime.of(16, 0),
  minutesCredited = Long.random(0, 6 * 4) * 15, // Some number of 15-minute increments
  daysOverdue = Int.random(),
  projectName = String.random(),
  projectCode = String.random(),
  projectTypeName = String.random(),
  projectTypeCode = String.random(),
  notes = String.random(),
  adjustments = emptyList(),
)
