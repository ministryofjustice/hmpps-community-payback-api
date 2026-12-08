package uk.gov.justice.digital.hmpps.communitypaybackapi.factory.event

import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentCreatedEvent

fun AppointmentCreatedEvent.Companion.valid() = AppointmentCreatedEvent(
  createDto = CreateAppointmentDto.valid(),
  project = ProjectDto.valid(),
  pickUpLocation = PickUpLocationDto.valid(),
  contactOutcome = ContactOutcomeEntity.valid(),
  minutesToCredit = randomDuration(),
  appointmentEntity = AppointmentEntity.valid(),
  trigger = AppointmentEventTrigger.valid(),
)
