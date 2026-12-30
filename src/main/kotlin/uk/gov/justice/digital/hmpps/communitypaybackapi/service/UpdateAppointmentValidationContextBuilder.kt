package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.FindResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.derivePenaltyMinutesDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService.AppointmentValidationContext.Update

@Service
class UpdateAppointmentValidationContextBuilder(
  private val contactOutcomeEntityRepository: ContactOutcomeEntityRepository,
  private val projectService: ProjectService,
  private val appointmentCalculationService: AppointmentCalculationService,
) {
  fun createContext(value: UpdateAppointmentDto, existingAppointment: AppointmentDto, unpaidWorkDetails: UnpaidWorkDetailsDto?): Update {
    val project = projectService.getProject(value.resolveProjectCode(existingAppointment))

    val contactOutcome = findContactOutcome(value.contactOutcomeCode)
    val timeToCredit = appointmentCalculationService.minutesToCredit(
      contactOutcome = contactOutcome.value,
      startTime = value.startTime,
      endTime = value.endTime,
      penaltyMinutes = value.attendanceData?.derivePenaltyMinutesDuration(),
    )

    return Update(
      project = project,
      contactOutcome = contactOutcome,
      unpaidWorkDetails = unpaidWorkDetails,
      timeToCredit = timeToCredit,
      existingAppointment = existingAppointment,
    )
  }

  private fun findContactOutcome(code: String?) = FindResult.find(code) { contactOutcomeEntityRepository.findByCode(it) }
}
