package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.FindResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.derivePenaltyMinutesDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService.AppointmentValidationContext.Create

@Service
class CreateAppointmentValidationContextBuilder(
  private val contactOutcomeEntityRepository: ContactOutcomeEntityRepository,
  private val offenderService: OffenderService,
  private val projectService: ProjectService,
  private val providerService: ProviderService,
  private val appointmentCalculationService: AppointmentCalculationService,
) {
  fun createContext(value: CreateAppointmentDto): Create {
    val upwDetailsId = UnpaidWorkDetailsIdDto(value.crn, value.deliusEventNumber)
    val project = projectService.getProject(value.projectCode)

    val pickUpLocation = findPickUpLocation(project, value.pickUpLocationCode)

    val contactOutcome = findContactOutcome(value.contactOutcomeCode)
    val unpaidWorkDetails = offenderService.getUnpaidWorkDetails(upwDetailsId)
    val timeToCredit = appointmentCalculationService.minutesToCredit(
      contactOutcome = contactOutcome.value,
      startTime = value.startTime,
      endTime = value.endTime,
      penaltyMinutes = value.attendanceData?.derivePenaltyMinutesDuration(),
    )

    return Create(
      project = project,
      contactOutcome = contactOutcome,
      pickUpLocation = pickUpLocation,
      unpaidWorkDetails = unpaidWorkDetails,
      timeToCredit = timeToCredit,
    )
  }

  private fun findContactOutcome(code: String?) = FindResult.find(code) { contactOutcomeEntityRepository.findByCode(it) }
  private fun findPickUpLocation(project: ProjectDto?, locationCode: String?) = when (project) {
    null -> FindResult.None()
    else -> FindResult.find(locationCode) { providerService.getPickupLocation(project.getTeamId(), it) }
  }
}
