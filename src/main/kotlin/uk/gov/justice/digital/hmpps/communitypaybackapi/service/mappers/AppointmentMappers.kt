package uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentPickUp
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentPickUpData
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentWorkQuality
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCode
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreatedAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.formatForUser
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentBehaviourDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentWorkQualityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EnforcementDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.derivePenaltyMinutesDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.domainevent.AppointmentCreatedDomainEventDetailDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.domainevent.AppointmentDomainEventDetailDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.domainevent.AppointmentUpdatedDomainEventDetailDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.Behaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EnforcementActionEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.WorkQuality
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ValidatedAppointment
import java.time.Duration
import java.util.UUID

@Service
class AppointmentMappers(
  private val contactOutcomeEntityRepository: ContactOutcomeEntityRepository,
  private val enforcementActionEntityRepository: EnforcementActionEntityRepository,
) {

  private val logger = LoggerFactory.getLogger(javaClass)

  fun toDto(
    deliusAppointment: NDAppointment,
    appointmentEntity: AppointmentEntity?,
    projectType: ProjectTypeEntity,
    adjustments: List<NDAdjustment>,
  ): AppointmentDto {
    val contactOutcomeEntity = deliusAppointment.outcome?.code?.let {
      val result = contactOutcomeEntityRepository.findByCode(it)

      if (result == null) {
        logger.warn("Can't find outcome for code $it")
      }

      result ?: ContactOutcomeEntity.unknown(it)
    }

    return AppointmentDto(
      id = deliusAppointment.id,
      lastUpdatedBy = deliusAppointment.lastUpdatedBy,
      communityPaybackId = deliusAppointment.reference ?: appointmentEntity?.id,
      version = deliusAppointment.version,
      deliusEventNumber = deliusAppointment.event.number,
      projectName = deliusAppointment.project.name,
      projectCode = deliusAppointment.project.code,
      projectTypeName = deliusAppointment.projectType.name,
      projectTypeCode = deliusAppointment.projectType.code,
      projectType = projectType.toDto(),
      offender = deliusAppointment.case.toDto(),
      supervisingTeam = deliusAppointment.team.name,
      supervisingTeamCode = deliusAppointment.team.code,
      providerCode = deliusAppointment.provider.code,
      pickUpData = deliusAppointment.pickUpData?.toDto(),
      date = deliusAppointment.date,
      startTime = deliusAppointment.startTime,
      endTime = deliusAppointment.endTime,
      minutesCredited = deliusAppointment.minutesCredited,
      contactOutcomeCode = contactOutcomeEntity?.code,
      attendanceData = if (contactOutcomeEntity?.attended == true) {
        AttendanceDataDto(
          hiVisWorn = deliusAppointment.hiVisWorn,
          workedIntensively = deliusAppointment.workedIntensively,
          penaltyTime = deliusAppointment.penaltyHours,
          penaltyMinutes = deliusAppointment.penaltyHours?.duration?.toMinutes(),
          workQuality = deliusAppointment.workQuality!!.toDto(),
          behaviour = deliusAppointment.behaviour!!.toDto(),
        )
      } else {
        null
      },
      enforcementData = deliusAppointment.enforcementAction?.let {
        val enforcementAction = enforcementActionEntityRepository.findByCode(it.code) ?: error("Can't find enforcement action for code ${it.code}")

        EnforcementDto(
          enforcementActionName = enforcementAction.name,
          enforcementActionId = enforcementAction.id,
          respondBy = it.respondBy,
        )
      },
      supervisorOfficerName = deliusAppointment.supervisor.name.let { "${it.forename} ${it.surname}" },
      supervisorOfficerCode = deliusAppointment.supervisor.code,
      notes = deliusAppointment.notes,
      sensitive = deliusAppointment.sensitive,
      alertActive = deliusAppointment.alertActive,
      adjustments = adjustments.map { it.toDto() },
    )
  }

  fun toSummaryDto(
    appointmentSummary: NDAppointmentSummary,
    adjustments: List<NDAdjustment>,
  ) = AppointmentSummaryDto(
    id = appointmentSummary.id,
    lastUpdatedBy = appointmentSummary.lastUpdatedBy,
    contactOutcome = appointmentSummary.outcome?.code?.let {
      val result = contactOutcomeEntityRepository.findByCode(it)

      if (result == null) {
        logger.warn("Can't find outcome for code $it")
      }

      result ?: ContactOutcomeEntity.unknown(it)
    }?.toDto(),
    requirementMinutes = appointmentSummary.requirementProgress.requiredMinutes,
    adjustmentMinutes = appointmentSummary.requirementProgress.adjustments,
    completedMinutes = appointmentSummary.requirementProgress.completedMinutes,
    offender = appointmentSummary.case.toDto(),
    date = appointmentSummary.date,
    startTime = appointmentSummary.startTime,
    endTime = appointmentSummary.endTime,
    minutesCredited = appointmentSummary.minutesCredited,
    daysOverdue = appointmentSummary.daysOverdue,
    notes = appointmentSummary.notes,
    projectCode = appointmentSummary.project.code,
    projectName = appointmentSummary.project.name,
    projectTypeCode = appointmentSummary.project.projectType.code,
    projectTypeName = appointmentSummary.project.projectType.description,
    adjustments = adjustments.map { it.toDto() },
  )
}

fun AppointmentEventEntity.toAppointmentCreatedDomainEvent() = AppointmentCreatedDomainEventDetailDto(
  appointment = this.toAppointmentDomainEventDetail(),
)

fun AppointmentEventEntity.toAppointmentUpdatedDomainEvent() = AppointmentUpdatedDomainEventDetailDto(
  appointment = this.toAppointmentDomainEventDetail(),
)

private fun AppointmentEventEntity.toAppointmentDomainEventDetail() = AppointmentDomainEventDetailDto(
  id = this.id,
  appointmentDeliusId = this.appointment.deliusId,
  crn = this.appointment.crn,
  deliusEventNumber = this.appointment.deliusEventNumber,
  startTime = this.startTime,
  endTime = this.endTime,
  contactOutcomeCode = this.contactOutcome?.code,
  supervisorOfficerCode = this.supervisorOfficerCode,
  notes = this.notes,
  hiVisWorn = this.hiVisWorn,
  workedIntensively = workedIntensively,
  penaltyMinutes = this.penaltyMinutes,
  minutesCredited = this.minutesCredited,
  workQuality = this.workQuality?.dtoType,
  behaviour = this.behaviour?.dtoType,
)

fun ValidatedAppointment<UpdateAppointmentDto>.toNDUpdateAppointment(
  existingAppointment: AppointmentDto,
): NDUpdateAppointment {
  val updateDto = dto

  return NDUpdateAppointment(
    version = updateDto.deliusVersionToUpdate,
    date = updateDto.date,
    startTime = updateDto.startTime,
    endTime = updateDto.endTime,
    outcome = this.contactOutcome?.let { NDCode(it.code) },
    supervisor = NDCode(updateDto.supervisorOfficerCode),
    supervisorTeam = NDCode(updateDto.resolveSupervisorTeamCode(existingAppointment)),
    project = NDCode(updateDto.resolveProjectCode(existingAppointment)),
    notes = buildUpdateNote(existingAppointment),
    hiVisWorn = null,
    workedIntensively = null,
    penaltyMinutes = updateDto.attendanceData?.derivePenaltyMinutesDuration()?.toMinutes(),
    minutesCredited = minutesToCredit?.toMinutes(),
    workQuality = updateDto.attendanceData?.workQuality?.let { WorkQuality.fromDto(it).upstreamType },
    behaviour = updateDto.attendanceData?.behaviour?.let { Behaviour.fromDto(it).upstreamType },
    sensitive = updateDto.sensitive,
    alertActive = updateDto.alertActive,
    pickUp = existingAppointment.pickUpData?.let { pickUpData ->
      NDAppointmentPickUpData(
        time = pickUpData.time,
        location = pickUpData.locationCode?.let { NDCode(it) },
      )
    },
  )
}

private fun ValidatedAppointment<UpdateAppointmentDto>.buildUpdateNote(
  existingAppointment: AppointmentDto,
) = buildString {
  val updateDto = dto

  val existingDate = existingAppointment.date
  val updatedDate = updateDto.date
  if (updatedDate != existingDate) {
    appendLine("Appointment Date changed from ${existingDate.formatForUser()} to ${updatedDate.formatForUser()}")
  }

  val existingStartTime = existingAppointment.startTime
  val updatedStartTime = updateDto.startTime
  if (updatedStartTime != existingStartTime) {
    appendLine("Appointment Start Time changed from ${existingStartTime.formatForUser()} to ${updatedStartTime.formatForUser()}")
  }

  val existingEndTime = existingAppointment.endTime
  val updatedEndTime = updateDto.endTime
  if (updatedEndTime != existingEndTime) {
    appendLine("Appointment End Time changed from ${existingEndTime.formatForUser()} to ${updatedEndTime.formatForUser()}")
  }

  if (updateDto.notes?.isNotBlank() == true) {
    appendLine(updateDto.notes)
  }
}.trimEnd().ifBlank { null }

fun CreateAppointmentDto.toNDCreateAppointment(
  id: UUID,
  contactOutcomeCode: String?,
  timeToCredit: Duration?,
) = NDCreateAppointment(
  reference = id,
  crn = this.crn,
  eventNumber = this.deliusEventNumber,
  date = this.date,
  startTime = this.startTime,
  endTime = this.endTime,
  outcome = contactOutcomeCode?.let { NDCode(it) },
  supervisor = this.supervisorOfficerCode?.let { NDCode(it) },
  notes = this.notes,
  hiVisWorn = null,
  workedIntensively = null,
  penaltyMinutes = this.attendanceData?.derivePenaltyMinutesDuration()?.toMinutes(),
  minutesCredited = timeToCredit?.toMinutes(),
  workQuality = this.attendanceData?.workQuality?.let { WorkQuality.fromDto(it).upstreamType },
  behaviour = this.attendanceData?.behaviour?.let { Behaviour.fromDto(it).upstreamType },
  sensitive = this.sensitive,
  alertActive = this.alertActive,
  allocationId = null,
  pickUp = NDAppointmentPickUpData(
    location = this.pickUpLocationCode?.let { NDCode(it) },
    time = this.pickUpTime,
  ),
)

fun ValidatedAppointment<CreateAppointmentDto>.toNDCreateAppointment(id: UUID) = this.dto.toNDCreateAppointment(id, this.contactOutcome?.code, this.minutesToCredit)

object ToAppointmentEntity {

  fun CreateAppointmentDto.toAppointmentEntity(
    id: UUID,
    deliusAppointmentId: Long,
    providerCode: String,
    firstName: String?,
    lastName: String?,
    projectType: ProjectTypeEntity?,
  ): AppointmentEntity = AppointmentEntity(
    id = id,
    deliusId = deliusAppointmentId,
    crn = this.crn,
    deliusEventNumber = this.deliusEventNumber,
    createdByCommunityPayback = true,
    date = this.date,
    projectCode = this.projectCode,
    providerCode = providerCode,
    firstName = firstName,
    lastName = lastName,
    projectType = projectType,
  )

  fun AppointmentDto.toAppointmentEntity(
    firstName: String?,
    lastName: String?,
    projectType: ProjectTypeEntity?,
  ): AppointmentEntity = AppointmentEntity(
    id = this.communityPaybackId ?: AppointmentEntity.generateId(),
    deliusId = this.id,
    crn = this.offender.crn,
    deliusEventNumber = this.deliusEventNumber,
    createdByCommunityPayback = this.communityPaybackId != null,
    date = this.date,
    projectCode = this.projectCode,
    providerCode = this.providerCode,
    firstName = firstName,
    lastName = lastName,
    projectType = projectType,
  )
}

fun WorkQuality.Companion.fromDto(dto: AppointmentWorkQualityDto) = WorkQuality.entries.first { it.dtoType == dto }
fun Behaviour.Companion.fromDto(dto: AppointmentBehaviourDto) = Behaviour.entries.first { it.dtoType == dto }

fun NDAppointmentPickUp.toDto() = PickUpDataDto(
  location = location?.toLocationDto(),
  locationCode = location?.code,
  locationDescription = location?.description,
  pickupLocation = location?.toDto(),
  time = time,
)

fun NDAppointmentWorkQuality.toDto() = when (this) {
  NDAppointmentWorkQuality.EXCELLENT -> AppointmentWorkQualityDto.EXCELLENT
  NDAppointmentWorkQuality.GOOD -> AppointmentWorkQualityDto.GOOD
  NDAppointmentWorkQuality.NOT_APPLICABLE -> AppointmentWorkQualityDto.NOT_APPLICABLE
  NDAppointmentWorkQuality.POOR -> AppointmentWorkQualityDto.POOR
  NDAppointmentWorkQuality.SATISFACTORY -> AppointmentWorkQualityDto.SATISFACTORY
  NDAppointmentWorkQuality.UNSATISFACTORY -> AppointmentWorkQualityDto.UNSATISFACTORY
}

fun NDAppointmentBehaviour.toDto() = when (this) {
  NDAppointmentBehaviour.EXCELLENT -> AppointmentBehaviourDto.EXCELLENT
  NDAppointmentBehaviour.GOOD -> AppointmentBehaviourDto.GOOD
  NDAppointmentBehaviour.NOT_APPLICABLE -> AppointmentBehaviourDto.NOT_APPLICABLE
  NDAppointmentBehaviour.POOR -> AppointmentBehaviourDto.POOR
  NDAppointmentBehaviour.SATISFACTORY -> AppointmentBehaviourDto.SATISFACTORY
  NDAppointmentBehaviour.UNSATISFACTORY -> AppointmentBehaviourDto.UNSATISFACTORY
}

fun NDCreatedAppointment.toDto() = CreatedAppointmentDto(
  id = this.reference,
  deliusId = this.id,
)
