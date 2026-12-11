package uk.gov.justice.digital.hmpps.communitypaybackapi.factory.event

import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent

fun AppointmentUpdatedEvent.Companion.valid() = AppointmentUpdatedEvent(
  updateDto = UpdateAppointmentDto.valid(),
  project = ProjectDto.valid(),
  pickUpLocation = PickUpLocationDto.valid(),
  contactOutcome = ContactOutcomeEntity.valid(),
  minutesToCredit = randomDuration(),
  appointmentEntity = AppointmentEntity.valid(),
  existingAppointment = AppointmentDto.valid(),
  trigger = AppointmentEventTrigger.valid(),
)
