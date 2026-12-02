package uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto

import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.random
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomLocalDate
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomLocalTime
import java.util.UUID
import kotlin.Long
import kotlin.String

fun AppointmentDto.Companion.valid() = AppointmentDto(
  lastUpdatedBy = "test-user",
  id = Long.random(),
  communityPaybackId = UUID.randomUUID(),
  version = UUID.randomUUID(),
  deliusEventNumber = Int.random(0, 50),
  projectName = String.random(),
  projectCode = String.random(),
  projectTypeName = String.random(),
  projectTypeCode = String.random(),
  projectType = ProjectTypeDto.valid(),
  offender = OffenderDto.validFull(),
  supervisingTeam = String.random(),
  supervisingTeamCode = String.random(),
  providerCode = String.random(),
  pickUpData = PickUpDataDto.valid(),
  date = randomLocalDate(),
  startTime = randomLocalTime(),
  endTime = randomLocalTime(),
  minutesCredited = Long.random(0, 1439),
  contactOutcomeCode = "OUTCOME1",
  attendanceData = null,
  enforcementData = null,
  supervisorOfficerName = String.random(),
  supervisorOfficerCode = String.random(),
  notes = null,
  sensitive = null,
  alertActive = null,
  adjustments = emptyList(),
)
