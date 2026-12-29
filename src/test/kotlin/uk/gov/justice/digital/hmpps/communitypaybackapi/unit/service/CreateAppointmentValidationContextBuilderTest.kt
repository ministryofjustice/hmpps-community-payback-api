package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.FindResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentCalculationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.CreateAppointmentValidationContextBuilder
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProjectService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProviderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.getTeamId
import java.time.Duration

@ExtendWith(MockKExtension::class)
class CreateAppointmentValidationContextBuilderTest {

  @MockK
  lateinit var contactOutcomeEntityRepository: ContactOutcomeEntityRepository

  @MockK
  lateinit var offenderService: OffenderService

  @MockK
  lateinit var projectService: ProjectService

  @MockK
  lateinit var providerService: ProviderService

  @MockK
  lateinit var appointmentCalculationService: AppointmentCalculationService

  @InjectMockKs
  lateinit var builder: CreateAppointmentValidationContextBuilder

  @Test
  fun `context is populated and minutes to credit are correctly calculated`() {
    val outcome = ContactOutcomeEntity.valid()
    val project = ProjectDto.valid()
    val pickUpLocation = PickUpLocationDto.valid()
    val unpaidWorkDetails = UnpaidWorkDetailsDto.valid()
    val create = CreateAppointmentDto.valid().copy(
      contactOutcomeCode = outcome.code,
      attendanceData = AttendanceDataDto.valid().copy(penaltyMinutes = 55L),
    )

    every { contactOutcomeEntityRepository.findByCode(outcome.code) } returns outcome
    every { projectService.getProject(create.projectCode) } returns project
    every { providerService.getPickupLocation(project.getTeamId(), create.pickUpLocationCode!!) } returns pickUpLocation
    every {
      offenderService.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(create.crn, create.deliusEventNumber))
    } returns unpaidWorkDetails
    every {
      appointmentCalculationService.minutesToCredit(
        contactOutcome = outcome,
        startTime = create.startTime,
        endTime = create.endTime,
        penaltyMinutes = Duration.ofMinutes(55),
      )
    } returns Duration.ofMinutes(125)

    val ctx = builder.createContext(create)

    assertThat(ctx.project).isEqualTo(project)
    assertThat(ctx.pickUpLocation).isEqualTo(FindResult.Found(pickUpLocation))
    assertThat(ctx.contactOutcome).isEqualTo(FindResult.Found(outcome))
    assertThat(ctx.unpaidWorkDetails).isEqualTo(unpaidWorkDetails)
    assertThat(ctx.timeToCredit).isEqualTo(Duration.ofMinutes(125))
  }
}
