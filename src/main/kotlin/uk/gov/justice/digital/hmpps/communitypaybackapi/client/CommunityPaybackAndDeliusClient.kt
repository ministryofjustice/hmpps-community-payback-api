@file:Suppress("SpringCacheAnnotationsOnInterfaceInspection")

package uk.gov.justice.digital.hmpps.communitypaybackapi.client

import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.cache.annotation.Cacheable
import org.springframework.core.io.Resource
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpEntity
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.service.annotation.DeleteExchange
import org.springframework.web.service.annotation.GetExchange
import org.springframework.web.service.annotation.PostExchange
import org.springframework.web.service.annotation.PutExchange
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.HourMinuteDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.config.CacheConfig.Companion.CacheKey
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Some endpoint responses are cached for a limited time, configured by a corresponding entry in
 * [org.springframework.cache.annotation.CacheConfig].
 *
 * Spring raises a warning regarding use of the @Cacheable annotation on interfaces because this will
 * only work when using proxy mode (the default). If we ever switch to aspectj weaving, we'd need
 * to move these annotations elsewhere.
 */
@Suppress("SpringCacheAnnotationsOnInterfaceInspection", "detekt:TooManyFunctions")
interface CommunityPaybackAndDeliusClient {

  @Cacheable(CacheKey.Delius.GET_PROVIDERS)
  @GetExchange("/providers")
  fun getProviders(
    @RequestParam username: String,
  ): NDProviderSummaries

  @Cacheable(CacheKey.Delius.GET_PROVIDER_TEAMS)
  @GetExchange("/providers/{providerCode}/teams")
  fun getProviderTeams(@PathVariable providerCode: String): NDProviderTeamSummaries

  @GetExchange("/sessions")
  fun getSessions(
    @RequestParam teamCodes: List<String>,
    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate,
    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate,
    @RequestParam typeCode: List<String>?,
    @RequestParam params: Map<String, String>,
  ): PageResponse<NDSessionSummary>

  @Cacheable(CacheKey.Delius.GET_PROJECT)
  @GetExchange("/projects/{projectCode}")
  fun getProject(
    @PathVariable projectCode: String,
  ): NDProject

  @Cacheable(CacheKey.Delius.GET_SUPERVISORS)
  @GetExchange("/supervisors")
  fun getSupervisor(
    @RequestParam username: String,
  ): NDSupervisor

  @GetExchange("/projects/{projectCode}/appointments/{appointmentId}")
  fun getAppointment(
    @PathVariable projectCode: String,
    @PathVariable appointmentId: Long,
    @RequestParam username: String,
  ): NDAppointment

  @GetExchange("/appointments/{appointmentId}/documents")
  fun getAppointmentDocuments(
    @PathVariable appointmentId: Long,
  ): NDDocumentListResponse

  @PostExchange("/appointments/{appointmentId}/documents", contentType = MediaType.MULTIPART_FORM_DATA_VALUE)
  fun uploadAppointmentDocument(
    @PathVariable appointmentId: Long,
    @RequestPart("file") file: HttpEntity<Resource>,
  ): NDDocumentUploadResponse

  @DeleteExchange("/appointments/{appointmentId}/documents/{documentId}")
  fun deleteAppointmentDocument(
    @PathVariable appointmentId: Long,
    @PathVariable documentId: Long,
  )

  @GetExchange("/appointments/{appointmentId}/documents/{documentId}")
  fun downloadAppointmentDocument(
    @PathVariable appointmentId: Long,
    @PathVariable documentId: Long,
  ): Mono<ResponseEntity<Flux<DataBuffer>>>

  @PutExchange("/projects/{projectCode}/appointments")
  fun updateAppointments(
    @PathVariable projectCode: String,
    @RequestBody request: NDUpdateAppointments,
  )

  @PutExchange("/projects/{projectCode}/appointments/{appointmentId}")
  fun updateAppointment(
    @PathVariable projectCode: String,
    @PathVariable appointmentId: Long,
    @RequestBody updateAppointment: NDUpdateAppointment,
  )

  @PutExchange("/projects/{projectCode}/appointments/{appointmentId}/reference")
  fun setAppointmentReference(
    @PathVariable projectCode: String,
    @PathVariable appointmentId: Long,
    @RequestBody request: NDUpdateAppointmentExternalReferenceRequest,
  )

  @PostExchange("/projects/{projectCode}/appointments")
  fun createAppointments(
    @PathVariable projectCode: String,
    @RequestBody appointments: NDCreateAppointments,
  ): List<NDCreatedAppointment>

  @Cacheable(CacheKey.Delius.GET_TEAM_SUPERVISORS)
  @GetExchange("/providers/{providerCode}/teams/{teamCode}/supervisors")
  fun getTeamSupervisors(
    @PathVariable providerCode: String,
    @PathVariable teamCode: String,
  ): NDSupervisorSummaries

  @Cacheable(CacheKey.Delius.GET_TEAM_LOCATIONS)
  @GetExchange("/providers/team/{teamCode}/locations")
  fun getTeamLocations(@PathVariable teamCode: String): NDPickUpLocationsResponse

  @GetExchange("/case/{crn}/event/{eventNumber}/appointments/schedule")
  fun getUnpaidWorkRequirement(
    @PathVariable crn: String,
    @PathVariable eventNumber: Int,
  ): NDUnpaidWorkRequirement

  @Cacheable(CacheKey.Delius.GET_NON_WORKING_DAYS)
  @GetExchange("/reference-data/non-working-days")
  fun getNonWorkingDays(): List<LocalDate>

  @GetExchange("/providers/{providerCode}/teams/{teamCode}/projects")
  fun getProjects(
    @PathVariable providerCode: String,
    @PathVariable teamCode: String,
    @RequestParam typeCode: List<String>?,
    @RequestParam activeOnly: Boolean,
    @RequestParam params: Map<String, String>,
  ): PageResponse<NDProjectOutcomeStats>

  @GetExchange("/appointments")
  fun getAppointments(
    @RequestParam username: String,
    @RequestParam crn: String?,
    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) fromDate: LocalDate?,
    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) toDate: LocalDate?,
    @RequestParam outcomeCodes: List<String>?,
    @RequestParam projectCodes: List<String>?,
    @RequestParam projectTypeCodes: List<String>?,
    @RequestParam eventNumber: String?,
    @RequestParam appointmentIds: List<Long>?,
    @RequestParam params: MultiValueMap<String, String>,
  ): PageResponse<NDAppointmentSummary>

  @DeleteExchange("/appointments/{reference}")
  fun deleteAppointment(
    @PathVariable reference: UUID,
  )

  @GetExchange("/case/{crn}/summary")
  fun getUpwDetailsSummary(@PathVariable crn: String, @RequestParam username: String?): NDCaseDetailsSummary

  @GetExchange("/case/{crn}/personal-circumstances")
  fun getPersonalCircumstances(@PathVariable crn: String): List<NDPersonalCircumstances>

  @GetExchange("/case/{crn}/registrations")
  fun getRegistrations(@PathVariable crn: String): NDRegistrationResponse

  @GetExchange("/case/{crn}/disabilities")
  fun getDisabilities(@PathVariable crn: String): List<NDDisability>

  @GetExchange("/adjustments/{reference}")
  fun getAdjustment(@PathVariable reference: UUID): NDAdjustment

  @GetExchange("/adjustments")
  fun getAdjustments(@RequestParam crn: String, @RequestParam eventNumber: Int): NDAdjustmentResponse

  @PutExchange("/adjustment/{id}")
  fun setAdjustmentReference(
    @PathVariable id: Long,
    @RequestBody request: NDAdjustmentReferenceRequest,
  )

  @DeleteExchange("/adjustments/{reference}")
  fun deleteAdjustment(
    @PathVariable reference: UUID,
  )

  @PostExchange("/adjustments")
  fun postAdjustments(
    @RequestParam username: String,
    @RequestBody adjustmentRequests: List<NDAdjustmentRequest>,
  ): List<NDAdjustmentPostResponse>
}

data class NDProviderSummaries(
  val providers: List<NDProviderSummary>,
)

data class NDProviderSummary(
  val code: String,
  val description: String,
)

data class NDProviderTeamSummaries(
  val teams: List<NDProviderTeamSummary>,
)

data class NDProviderTeamSummary(
  val code: String,
  val description: String,
)

data class NDSessionSummary(
  val date: LocalDate,
  val project: NDProjectSummary,
  val allocatedCount: Int,
  val outcomeCount: Int,
  val enforcementActionCount: Int,
) {
  companion object
}

data class NDAppointmentSummary(
  val id: Long,
  val case: NDCaseSummary,
  val project: NDProjectAppointmentSummary,
  val outcome: NDContactOutcome?,
  val requirementProgress: NDRequirementProgress,
  val date: LocalDate,
  val startTime: LocalTime,
  val endTime: LocalTime,
  val minutesCredited: Long?,
  val daysOverdue: Int?,
  val notes: String?,
  val eventNumber: Int?,
  val lastUpdatedBy: String,
) {
  fun hasOutcome() = outcome != null

  companion object
}

data class NDRequirementProgress(
  /**
   * requirement minutes. does not include adjustments
   */
  val requiredMinutes: Int,
  /**
   * minutes credited from completed appointments
   */
  val completedMinutes: Int,
  /**
   * adjustments to the requirement, in minutes. A positive
   * number means 'add more time to the requirement'
   */
  val adjustments: Int,
) {
  companion object
}

data class NDAppointment(
  val id: Long,
  val reference: UUID?,
  val version: UUID,
  val project: NDProjectAndLocation,
  val projectType: NDProjectType,
  val case: NDCaseSummary,
  val event: NDEvent,
  val team: NDTeam,
  val provider: NDProvider,
  val pickUpData: NDAppointmentPickUp?,
  val date: LocalDate,
  val startTime: LocalTime,
  val endTime: LocalTime,
  val penaltyHours: HourMinuteDuration?,
  val minutesCredited: Long?,
  val supervisor: NDAppointmentSupervisor,
  val outcome: NDContactOutcome?,
  val enforcementAction: NDEnforcementAction?,
  val hiVisWorn: Boolean?,
  val workedIntensively: Boolean?,
  val workQuality: NDAppointmentWorkQuality?,
  val behaviour: NDAppointmentBehaviour?,
  val notes: String?,
  val sensitive: Boolean?,
  val alertActive: Boolean?,
  val lastUpdatedBy: String,
) {
  companion object
}

data class NDAppointmentSupervisor(val code: String, val name: NDName) {
  companion object
}
data class NDContactOutcome(val code: String, val description: String) {
  companion object
}
data class NDEnforcementAction(val code: String, val description: String, val respondBy: LocalDate?) {
  companion object
}

data class NDProject(
  val name: String,
  val code: String,
  val type: NDProjectType,
  val team: NDNameCode,
  val provider: NDNameCode,
  val location: NDAddress,
  val beneficiary: NDBeneficiaryDetails,
  val hiVisRequired: Boolean,
  val expectedEndDateExclusive: LocalDate?,
  val actualEndDateExclusive: LocalDate?,
  val availability: List<NDProjectAvailability>,
) {
  companion object
}

data class NDBeneficiaryDetails(
  val name: String?,
  val contactName: String?,
  val emailAddress: String?,
  val website: String?,
  val telephoneNumber: String?,
  val location: NDAddress?,
) {
  companion object
}

data class NDProjectAndLocation(val name: String, val code: String, val location: NDAddress) {
  companion object
}

data class NDProjectOutcomeStats(
  val project: NDProject,
  val overdueOutcomesCount: Int,
  val oldestOverdueInDays: Int,
) {
  companion object
}

data class NDProjectSummary(val description: String, val code: String) {
  companion object
}
data class NDProjectType(val name: String, val code: String) {
  companion object
}
data class NDProjectAppointmentSummary(val name: String, val code: String, val projectType: NDCodeDescription) {
  companion object
}
data class NDTeam(val name: String, val code: String) {
  companion object
}
data class NDProvider(val name: String, val code: String) {
  companion object
}

data class NDPickUpLocation(
  val code: String,
  val description: String,
  val streetName: String?,
  val buildingName: String?,
  val addressNumber: String?,
  val townCity: String?,
  val county: String?,
  val postCode: String?,
) {
  companion object
}

data class NDAppointmentPickUp(
  val location: NDPickUpLocation?,
  val time: LocalTime?,
) {
  companion object
}

data class NDAddress(
  val buildingName: String?,
  val addressNumber: String?,
  val streetName: String?,
  val townCity: String?,
  val county: String?,
  val postCode: String?,
) {
  companion object
}

enum class NDAppointmentWorkQuality {
  EXCELLENT,
  GOOD,
  NOT_APPLICABLE,
  POOR,
  SATISFACTORY,
  UNSATISFACTORY,
}

enum class NDAppointmentBehaviour {
  EXCELLENT,
  GOOD,
  NOT_APPLICABLE,
  POOR,
  SATISFACTORY,
  UNSATISFACTORY,
}

data class NDCaseSummary(
  val crn: String,
  val name: NDName,
  val dateOfBirth: LocalDate,
  val currentExclusion: Boolean,
  val exclusionMessage: String? = null,
  val currentRestriction: Boolean,
  val restrictionMessage: String? = null,
  val personManager: NDPersonManager? = null,
  val requirementManagers: List<NDRequirementManager> = emptyList(),
) {
  companion object
}

data class NDPersonManager(
  val name: NDSupervisorName,
  val grade: NDGrade?,
)

data class NDRequirementManager(
  val requirementId: Long?,
  val name: NDSupervisorName,
  val grade: NDGrade?,
)

data class NDEvent(
  val number: Int,
) {
  companion object
}

data class NDName(
  val forename: String,
  val surname: String,
  val middleNames: List<String> = emptyList(),
) {
  companion object
}

data class NDSupervisor(
  val code: String,
  @get:JsonProperty("isUnpaidWorkTeamMember")
  val isUnpaidWorkTeamMember: Boolean,
  val unpaidWorkTeams: List<NDSupervisorTeam>,
) {
  companion object
}

data class NDSupervisorTeam(
  val code: String,
  val description: String,
  val provider: NDCodeDescription,
)

data class NDCodeDescription(
  val code: String,
  val description: String,
) {
  companion object
}

data class NDNameCode(
  val name: String,
  val code: String,
) {
  companion object
}

data class NDSupervisorSummaries(
  val supervisors: List<NDSupervisorSummary>,
)

data class NDSupervisorSummary(
  val name: NDSupervisorName,
  val code: String,
  val grade: NDGrade?,
  val unallocated: Boolean,
) {
  companion object
}

data class NDGrade(
  val code: String,
  val description: String,
)

data class NDSupervisorName(
  val forename: String,
  val surname: String,
  val middleName: String?,
) {
  companion object
}

data class NDCreateAppointments(
  val appointments: List<NDCreateAppointment>,
)

data class NDCreateAppointment(
  val reference: UUID,
  val crn: String,
  val eventNumber: Int,
  val date: LocalDate,
  val startTime: LocalTime,
  val endTime: LocalTime,
  val outcome: NDCode?,
  val supervisor: NDCode?,
  val notes: String?,
  val hiVisWorn: Boolean?,
  val workedIntensively: Boolean?,
  val penaltyMinutes: Long?,
  val minutesCredited: Long?,
  val workQuality: NDAppointmentWorkQuality?,
  val behaviour: NDAppointmentBehaviour?,
  val sensitive: Boolean?,
  val alertActive: Boolean?,
  val allocationId: Long?,
  val pickUp: NDAppointmentPickUpData?,
)

data class NDAppointmentPickUpData(val time: LocalTime?, val location: NDCode?)

data class NDCreatedAppointment(
  val id: Long,
  val reference: UUID,
) {
  companion object
}

data class NDUpdateAppointment(
  val version: UUID,
  val date: LocalDate,
  @param:Schema(example = "09:00", description = "The start local time of the appointment", pattern = "^([0-1][0-9]|2[0-3]):[0-5][0-9]$")
  val startTime: LocalTime,
  @param:Schema(example = "09:00", description = "The end local time of the appointment", pattern = "^([0-1][0-9]|2[0-3]):[0-5][0-9]$")
  val endTime: LocalTime,
  val outcome: NDCode?,
  val supervisor: NDCode,
  val supervisorTeam: NDCode,
  val project: NDCode,
  val notes: String?,
  val hiVisWorn: Boolean?,
  val workedIntensively: Boolean?,
  val penaltyMinutes: Long?,
  val minutesCredited: Long?,
  val workQuality: NDAppointmentWorkQuality?,
  val behaviour: NDAppointmentBehaviour?,
  val sensitive: Boolean?,
  val alertActive: Boolean?,
  val pickUp: NDAppointmentPickUpData?,
)

data class NDCode(
  val code: String,
) {
  companion object
}

data class NDUnpaidWorkRequirement(
  val requirementProgress: NDRequirementProgress,
  val allocations: List<NDSchedulingAllocation>,
  val appointments: List<NDSchedulingExistingAppointment>,
) {
  companion object
}

data class NDSchedulingAllocation(
  val id: Long,
  val project: NDSchedulingProject,
  val projectAvailability: NDProjectAvailability?,
  val frequency: NDSchedulingFrequency?,
  val dayOfWeek: NDSchedulingDayOfWeek,
  val startDateInclusive: LocalDate,
  val endDateInclusive: LocalDate?,
  val startTime: LocalTime,
  val endTime: LocalTime,
  val pickUp: NDPickUp?,
) {
  companion object
}

data class NDPickUp(val time: LocalTime?, val location: NDPickUpLocation?)

data class NDSchedulingProject(
  val name: String,
  val code: String,
  val expectedEndDateExclusive: LocalDate?,
  val actualEndDateExclusive: LocalDate?,
  val type: NDNameCode,
  val provider: NDNameCode,
  val team: NDNameCode,
) {
  companion object
}

data class NDProjectAvailability(
  val frequency: NDSchedulingFrequency?,
  val dayOfWeek: NDSchedulingDayOfWeek,
  val startDateInclusive: LocalDate?,
  val endDateExclusive: LocalDate?,
  val startTime: LocalTime?,
  val endTime: LocalTime?,
) {
  companion object
}

enum class NDSchedulingFrequency {
  Once,
  Weekly,
  Fortnightly,
}

enum class NDSchedulingDayOfWeek {
  Monday,
  Tuesday,
  Wednesday,
  Thursday,
  Friday,
  Saturday,
  Sunday,
}

data class NDSchedulingExistingAppointment(
  val id: Long,
  val project: NDNameCode,
  val date: LocalDate,
  val startTime: LocalTime,
  val endTime: LocalTime,
  val outcome: NDCodeDescription?,
  val minutesCredited: Long?,
  val allocationId: Long?,
  val lastUpdatedBy: String,
) {
  companion object
}

data class PageResponse<T>(
  val content: List<T>,
  val page: PageMeta,
) {
  data class PageMeta(
    val size: Int,
    val number: Int,
    val totalElements: Long,
    val totalPages: Int,
  )
  companion object
}

data class NDCaseDetailsSummary(
  val case: NDCaseSummary,
  val unpaidWorkDetails: List<NDUpwDetails> = emptyList(),
) {
  companion object
}

data class NDUpwDetails(
  val eventNumber: Int,
  val sentenceDate: LocalDate,
  val requiredMinutes: Long,
  val completedMinutes: Long,
  val adjustments: Long,
  val completedEteMinutes: Long,
  val eventOutcome: String,
  val eventOutcomeCode: String,
  val upwStatus: String?,
  val referralDate: LocalDate,
  val convictionDate: LocalDate?,
  val court: NDCodeDescription?,
  val mainOffence: NDMainOffence,
  val unpaidWorkRequirements: List<NDRequirementSubType>,
  val notes: String? = null,
) {
  companion object
}

data class NDMainOffence(
  val date: LocalDate,
  val count: Int,
  val code: String,
  val description: String,
) {
  companion object
}

data class NDRequirementSubType(
  val subType: NDCodeDescription?,
  val requiredMinutes: Long? = null,
) {
  companion object
}

data class NDAdjustmentRequest(
  val crn: String,
  val eventNumber: Int,
  val type: NDAdjustmentType,
  val date: LocalDate,
  val reason: String,
  val minutes: Int,
  val reference: UUID,
)

enum class NDAdjustmentType(val code: String) {
  POSITIVE("POSITIVE"),
  NEGATIVE("NEGATIVE"),
}

data class NDAdjustmentResponse(
  val adjustments: List<NDAdjustment>,
)

data class NDAdjustment(
  val id: Long,
  val reference: UUID?,
  val type: NDAdjustmentType,
  val date: LocalDate,
  val reason: NDNameCode,
  val minutes: Int,
  val lastUpdatedBy: String,
) {
  companion object
}

data class NDAdjustmentReferenceRequest(val reference: UUID)

data class NDUpdateAppointmentExternalReferenceRequest(val reference: UUID)

data class NDAdjustmentPostResponse(
  val id: Long,
)

data class NDPickUpLocationsResponse(
  val locations: List<NDPickUpLocation> = emptyList(),
)

data class NDPersonalCircumstances(
  val type: NDCodeDescription,
  val subType: NDCodeDescription?,
  val startDate: OffsetDateTime?,
  val endDate: OffsetDateTime?,
  val verified: Boolean?,
  val notes: String?,
) {
  companion object
}

data class NDDocumentUploadResponse(
  val documentId: Long,
  val filename: String,
)

data class NDDocumentListResponse(
  val content: List<NDDocumentUploadResponse>,
)

data class NDUpdateAppointments(val appointments: List<NDUpdateAppointmentItem>)

data class NDUpdateAppointmentItem(val appointmentId: Long, val appointment: NDUpdateAppointment)

data class NDRegistrationResponse(val registrations: List<NDCodeDescription> = emptyList())

data class NDDisability(
  val type: NDCodeDescription?,
  val condition: NDCodeDescription?,
  val diagnosed: NDCodeDescription?,
  val startDate: LocalDate?,
  val endDate: LocalDate?,
  val notes: String?,
)
