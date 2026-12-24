package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreatedAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.FindResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentCreationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentIdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.CreateAppointmentValidationContextBuilder
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.CreateAppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProjectService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentCreatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.ToAppointmentEntity.toAppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.util.WebClientResponseExceptionFactory
import java.time.Duration
import java.util.UUID

@ExtendWith(MockKExtension::class)
class AppointmentCreationServiceTest {
  @RelaxedMockK
  lateinit var createAppointmentValidationService: CreateAppointmentValidationService

  @RelaxedMockK
  lateinit var offenderService: OffenderService

  @RelaxedMockK
  lateinit var projectService: ProjectService

  @RelaxedMockK
  lateinit var communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient

  @RelaxedMockK
  lateinit var appointmentEntityRepository: AppointmentEntityRepository

  @RelaxedMockK
  lateinit var springEventPublisher: SpringEventPublisher

  @RelaxedMockK
  lateinit var appointmentIdGenerator: AppointmentIdGenerator

  @MockK
  lateinit var validationContextBuilder: CreateAppointmentValidationContextBuilder

  @InjectMockKs
  private lateinit var service: AppointmentCreationService

  private companion object {
    const val CRN: String = "CRN567"
    const val DELIUS_EVENT_NUMBER: Int = 890
    const val PROJECT_CODE: String = "PROJ25"
    val TRIGGER: AppointmentEventTrigger = AppointmentEventTrigger.valid()
    const val ND_APPT1_ID: Long = 15
    const val ND_APPT2_ID: Long = 153
    const val PROVIDER_CODE: String = "PROV1"
    val PROJECT: ProjectDto = ProjectDto.valid().copy(providerCode = PROVIDER_CODE)
  }

  @Nested
  inner class CreateAppointments {

    @Test
    fun `ensure at least one appointment provided`() {
      assertThatThrownBy {
        service.createAppointmentsForProject(
          CreateAppointmentsDto(
            projectCode = PROJECT_CODE,
            appointments = emptyList(),
          ),
          trigger = TRIGGER,
        )
      }.hasMessage("At least one appointment must be provided")
    }

    @Test
    fun `ensure all appointments have the same project code`() {
      assertThatThrownBy {
        service.createAppointmentsForProject(
          CreateAppointmentsDto(
            projectCode = "code1",
            appointments = listOf(
              CreateAppointmentDto.valid().copy(projectCode = "code1"),
              CreateAppointmentDto.valid().copy(projectCode = "code2"),
            ),
          ),
          trigger = TRIGGER,
        )
      }.hasMessage("All appointments must be for the same project code")
    }

    @Test
    fun `create appointments persists data, sends to ND and raises a domain events`() {
      val appointment1Id = UUID.randomUUID()
      val appointment2Id = UUID.randomUUID()
      every { appointmentIdGenerator.generateId(any()) } returnsMany listOf(appointment1Id, appointment2Id)

      val createAppointment1Dto = CreateAppointmentDto.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER, projectCode = PROJECT_CODE)
      val createAppointment2Dto = CreateAppointmentDto.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER, projectCode = PROJECT_CODE)

      every { validationContextBuilder.createContext(any()) } returns AppointmentValidationService.AppointmentValidationContext.Create(
        project = PROJECT,
        contactOutcome = FindResult.Found(ContactOutcomeEntity.valid()),
        pickUpLocation = FindResult.Found(PickUpLocationDto.valid()),
        unpaidWorkDetails = UnpaidWorkDetailsDto.valid(),
        timeToCredit = Duration.ofMinutes(60),
      )
      every { createAppointmentValidationService.validate(createAppointment1Dto, any()) } returns ValidationResult.success()
      every { createAppointmentValidationService.validate(createAppointment2Dto, any()) } returns ValidationResult.success()

      val projectType = ProjectTypeEntity.valid()
      every { projectService.getProjectTypeForCode(PROJECT_CODE) } returns projectType

      val name1 = OffenderNameDto.valid()
      val name2 = OffenderNameDto.valid()
      every { offenderService.getNameIgnoringLimitedStatus(createAppointment1Dto.crn) } returns name1
      every { offenderService.getNameIgnoringLimitedStatus(createAppointment2Dto.crn) } returns name2

      val appointmentEntity1 = createAppointment1Dto.toAppointmentEntity(appointment1Id, ND_APPT1_ID, PROVIDER_CODE, firstName = name1.forename, lastName = name1.surname, projectType = projectType)
      val appointmentEntity2 = createAppointment2Dto.toAppointmentEntity(appointment2Id, ND_APPT2_ID, PROVIDER_CODE, firstName = name2.forename, lastName = name2.surname, projectType = projectType)
      every { appointmentEntityRepository.saveAll(listOf(appointmentEntity1, appointmentEntity2)) } returnsArgument 0

      every {
        communityPaybackAndDeliusClient.createAppointments(
          projectCode = PROJECT_CODE,
          match { it.appointments.size == 2 && it.appointments[0].reference == appointment1Id && it.appointments[1].reference == appointment2Id },
        )
      } returns listOf(
        NDCreatedAppointment(id = ND_APPT1_ID, reference = appointment1Id),
        NDCreatedAppointment(id = ND_APPT2_ID, reference = appointment2Id),
      )

      every { communityPaybackAndDeliusClient.deleteAppointment(any()) } throws WebClientResponseExceptionFactory.notFound()

      val result = service.createAppointmentsForProject(
        CreateAppointmentsDto(
          projectCode = PROJECT_CODE,
          appointments = listOf(createAppointment1Dto, createAppointment2Dto),
        ),
        trigger = TRIGGER,
      )

      assertThat(result).isInstanceOf(Validated.Passed::class.java)
      assertThat(result.value).containsExactlyInAnyOrder(
        CreatedAppointmentDto(appointment1Id, ND_APPT1_ID),
        CreatedAppointmentDto(appointment2Id, ND_APPT2_ID),
      )

      verify {
        appointmentEntityRepository.saveAll(
          listOf(
            createAppointment1Dto.toAppointmentEntity(appointment1Id, ND_APPT1_ID, PROVIDER_CODE, firstName = name1.forename, lastName = name1.surname, projectType = projectType),
            createAppointment2Dto.toAppointmentEntity(appointment2Id, ND_APPT2_ID, PROVIDER_CODE, firstName = name2.forename, lastName = name2.surname, projectType = projectType),
          ),
        )

        communityPaybackAndDeliusClient.deleteAppointment(appointment1Id)
        communityPaybackAndDeliusClient.deleteAppointment(appointment2Id)

        springEventPublisher.publishEvent(
          match { it is AppointmentCreatedEvent && it.appointmentEntity == appointmentEntity1 && it.trigger == TRIGGER },
        )

        springEventPublisher.publishEvent(
          match { it is AppointmentCreatedEvent && it.appointmentEntity == appointmentEntity2 && it.trigger == TRIGGER },
        )
      }
    }
  }

  @Nested
  inner class DeleteOrphanedAppointments {

    @Test
    fun `deletes any appointment with the ID generated for each request, ignoring those not found`() {
      val appointment1 = CreateAppointmentDto.valid()
      val appointment2 = CreateAppointmentDto.valid()
      val appointment1Id = UUID.randomUUID()
      val appointment2Id = UUID.randomUUID()
      every { appointmentIdGenerator.generateId(appointment1) } returns appointment1Id
      every { appointmentIdGenerator.generateId(appointment2) } returns appointment2Id
      every { communityPaybackAndDeliusClient.deleteAppointment(appointment1Id) } throws WebClientResponseExceptionFactory.notFound()

      service.deleteOrphanedAppointments(listOf(appointment1, appointment2))

      verify(exactly = 1) {
        communityPaybackAndDeliusClient.deleteAppointment(appointment1Id)
        communityPaybackAndDeliusClient.deleteAppointment(appointment2Id)
      }
    }

    @Test
    fun `fails if an appointment cannot be deleted`() {
      val appointment = CreateAppointmentDto.valid()
      every { communityPaybackAndDeliusClient.deleteAppointment(any()) } throws WebClientResponseExceptionFactory.conflict()

      assertThatThrownBy { service.deleteOrphanedAppointments(listOf(appointment)) }
        .isInstanceOf(WebClientResponseException::class.java)
    }
  }

  @Nested
  inner class DeleteCreatedAppointments {

    @Test
    fun `deletes each appointment from NDelius by its reference`() {
      val appointment1 = CreatedAppointmentDto(UUID.randomUUID(), ND_APPT1_ID)
      val appointment2 = CreatedAppointmentDto(UUID.randomUUID(), ND_APPT2_ID)

      service.deleteCreatedAppointments(listOf(appointment1, appointment2))

      verify(exactly = 1) {
        communityPaybackAndDeliusClient.deleteAppointment(appointment1.id)
        communityPaybackAndDeliusClient.deleteAppointment(appointment2.id)
      }
    }

    @Test
    fun `continues deleting and does not throw when a deletion fails`() {
      val appointment1 = CreatedAppointmentDto(UUID.randomUUID(), ND_APPT1_ID)
      val appointment2 = CreatedAppointmentDto(UUID.randomUUID(), ND_APPT2_ID)
      every { communityPaybackAndDeliusClient.deleteAppointment(appointment1.id) } throws WebClientResponseExceptionFactory.conflict()
      every { communityPaybackAndDeliusClient.deleteAppointment(appointment2.id) } throws IllegalStateException("connection reset")

      service.deleteCreatedAppointments(listOf(appointment1, appointment2))

      verify(exactly = 1) {
        communityPaybackAndDeliusClient.deleteAppointment(appointment1.id)
        communityPaybackAndDeliusClient.deleteAppointment(appointment2.id)
      }
    }
  }
}
