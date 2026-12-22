package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreateAppointments
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreatedAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.IdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.merge
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.ToAppointmentEntity.toAppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toNDCreateAppointment
import java.util.UUID

@Service
class AppointmentCreationService(
  private val createAppointmentValidationService: CreateAppointmentValidationService,
  private val offenderService: OffenderService,
  private val projectService: ProjectService,
  private val communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient,
  private val appointmentEntityRepository: AppointmentEntityRepository,
  private val springEventPublisher: SpringEventPublisher,
  private val appointmentIdGenerator: AppointmentIdGenerator,
  private val validationContextBuilder: CreateAppointmentValidationContextBuilder,
) {

  private companion object {
    val log = LoggerFactory.getLogger(AppointmentCreationService::class.java)
  }

  @Transactional
  fun createAppointment(
    appointment: CreateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<CreatedAppointmentDto> = createAppointmentsForProject(
    CreateAppointmentsDto(
      projectCode = appointment.projectCode,
      appointments = listOf(appointment),
    ),
    trigger,
  ).map { it!!.single() }

  @Transactional
  fun createAppointmentsForProject(
    createAppointmentsDto: CreateAppointmentsDto,
    trigger: AppointmentEventTrigger,
  ): Validated<List<CreatedAppointmentDto>> {
    val projectCode = createAppointmentsDto.projectCode
    val appointments = createAppointmentsDto.appointments

    require(createAppointmentsDto.appointments.isNotEmpty()) { "At least one appointment must be provided" }
    require(createAppointmentsDto.appointments.count { it.projectCode != createAppointmentsDto.projectCode } == 0) { "All appointments must be for the same project code" }

    val appointmentIds = appointments.map { appointmentIdGenerator.generateId(it) }
    val appointmentsToCreate = appointments.zip(appointmentIds).map { (appointment, id) ->
      getValidatedCreate(id, appointment)
    }.merge().map { appointments ->
      val project = requireNotNull(projectService.getProject(createAppointmentsDto.projectCode)) { "A valid project must be used" }
      val projectType = requireNotNull(projectService.getProjectTypeForCode(project.projectType.code)) { "A valid project type must be used" }

      appointmentIds.forEach { appointmentId -> deleteOrphanedAppointmentIfExists(appointmentId) }

      val creationResponse = communityPaybackAndDeliusClient.createAppointments(
        projectCode = projectCode,
        appointments = NDCreateAppointments(appointments!!.map { it.appointment.toNDCreateAppointment(it.id, it.ctx.contactOutcome.value?.code, it.ctx.timeToCredit) }),
      )

      val appointmentEntities = appointmentEntityRepository.saveAll(
        appointments.map {
          val name = offenderService.getNameIgnoringLimitedStatus(it.appointment.crn)

          it.appointment.toAppointmentEntity(
            id = it.id,
            deliusAppointmentId = creationResponse.findDeliusId(communityPaybackId = it.id),
            providerCode = it.ctx.project!!.providerCode,
            firstName = name?.forename,
            lastName = name?.surname,
            projectType = projectType,
          )
        },
      )

      appointments.forEach { appointmentToCreate ->
        springEventPublisher.publishEvent(
          CommunityPaybackSpringEvent.AppointmentCreatedEvent(
            createDto = appointmentToCreate.appointment,
            project = appointmentToCreate.ctx.project!!,
            pickUpLocation = appointmentToCreate.ctx.pickUpLocation.value,
            contactOutcome = appointmentToCreate.ctx.contactOutcome.value,
            minutesToCredit = appointmentToCreate.ctx.timeToCredit,
            appointmentEntity = appointmentEntities.first { it.id == appointmentToCreate.id },
            trigger = trigger,
          ),
        )
      }

      creationResponse.map { it.toDto() }
    }

    return appointmentsToCreate
  }

  /**
   * Best-effort removal from NDelius of appointments created earlier in a request that then failed.
   * Our own records are removed by the transaction rollback; NDelius' are not.
   * Failures are logged rather than thrown so the original error is the one reported.
   */
  @Suppress("TooGenericExceptionCaught")
  fun deleteCreatedAppointments(appointments: List<CreatedAppointmentDto>) {
    appointments.forEach {
      try {
        deleteOrphanedAppointmentIfExists(it.id)
      } catch (e: Exception) {
        log.error("Failed to delete appointment {} (NDelius ID {}) from NDelius after a failed request", it.id, it.deliusId, e)
      }
    }
  }

  /**
   * Deletes appointments left in NDelius by an earlier, failed attempt at creating these appointments (see ADR 0005).
   * Appointment IDs are derived from the create request, so only appointments from an identical request can match.
   * [createAppointmentsForProject] does this too, but it validates each appointment first.
   */
  fun deleteOrphanedAppointments(appointments: List<CreateAppointmentDto>) {
    appointments.forEach { deleteOrphanedAppointmentIfExists(appointmentIdGenerator.generateId(it)) }
  }

  private fun deleteOrphanedAppointmentIfExists(reference: UUID) {
    try {
      communityPaybackAndDeliusClient.deleteAppointment(reference)
    } catch (e: WebClientResponseException) {
      if (e.statusCode != HttpStatus.NOT_FOUND) {
        throw e
      }
    }
  }

  private fun getValidatedCreate(id: UUID, createAppointment: CreateAppointmentDto): Validated<AppointmentToCreate> {
    val ctx = validationContextBuilder.createContext(createAppointment)

    return createAppointment.validate(createAppointmentValidationService, ctx).map { AppointmentToCreate(id, it!!, ctx) }
  }

  data class AppointmentToCreate(
    val id: UUID,
    val appointment: CreateAppointmentDto,
    val ctx: AppointmentValidationService.AppointmentValidationContext.Create,
  )

  private fun List<NDCreatedAppointment>.findDeliusId(communityPaybackId: UUID) = first { it.reference == communityPaybackId }.id
}

interface AppointmentIdGenerator {
  fun generateId(dto: CreateAppointmentDto): UUID
}

@Service
class DefaultAppointmentIdGenerator : AppointmentIdGenerator {
  override fun generateId(dto: CreateAppointmentDto) = IdGenerator(CreateAppointmentDto::class).generateId(dto)
}
