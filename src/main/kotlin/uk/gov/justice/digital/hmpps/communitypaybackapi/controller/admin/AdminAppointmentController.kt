package uk.gov.justice.digital.hmpps.communitypaybackapi.controller.admin

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springdoc.core.converters.models.PageableAsQueryParam
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.util.UriComponentsBuilder
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ApiResponseEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ErrorResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.badRequest
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.notFound
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.toResponseEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsOutcomesResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ContextService
import java.time.LocalDate
import java.time.OffsetDateTime
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ApiResponse as ApiResponseBody

@AdminUiController
@RequestMapping(
  "/admin",
  produces = [MediaType.APPLICATION_JSON_VALUE],
)
class AdminAppointmentController(
  private val appointmentService: AppointmentService,
  private val contextService: ContextService,
) {

  @GetMapping(
    path = ["/projects/{projectCode}/appointments/{deliusAppointmentId}"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = "Get appointment given its ID",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Successful appointment response",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Invalid appointment ID",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  fun getAppointment(
    @PathVariable projectCode: String,
    @PathVariable deliusAppointmentId: Long,
  ): AppointmentDto {
    val id = DeliusAppointmentIdDto(
      projectCode = projectCode,
      deliusAppointmentId = deliusAppointmentId,
    )
    return appointmentService.getAppointment(id) ?: notFound("Appointment", id)
  }

  @PutMapping(
    path = ["/projects/{projectCode}/appointments/{deliusAppointmentId}"],
    consumes = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = "Record an appointment's outcome",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Appointment recorded. Warnings indicate if automated travel time could not be applied.",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Invalid appointment ID provided",
        content = [
          Content(
            mediaType = "application/json",
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
      ApiResponse(
        responseCode = "409",
        description = "A newer version of the appointment exists in Delius",
        content = [
          Content(
            mediaType = "application/json",
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  fun updateAppointment(
    @PathVariable projectCode: String,
    @PathVariable deliusAppointmentId: Long,
    @RequestBody update: UpdateAppointmentDto,
  ): ApiResponseEntity<Unit> {
    if (update.deliusId != deliusAppointmentId) {
      badRequest("ID in URL should match ID in payload")
    }

    val id = DeliusAppointmentIdDto(projectCode, update.deliusId)
    val existingAppointment = appointmentService.getAppointment(id) ?: notFound("Appointment", id)

    val updatedAppointment = appointmentService.updateAppointment(
      existingAppointment = existingAppointment,
      update = update,
      trigger = AppointmentEventTrigger(
        triggeredAt = OffsetDateTime.now(),
        triggerType = AppointmentEventTriggerType.USER,
        triggeredBy = contextService.getUserName(),
      ),
    )

    // The appointment update is kept, but the user is told if travel time could not be applied
    return ApiResponseBody.fromValidated(updatedAppointment).toResponseEntity()
  }

  @PostMapping(
    path = ["/appointments"],
    consumes = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = "Create a new appointment",
    responses = [
      ApiResponse(
        responseCode = "201",
        description = "Appointment was successfully created",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Validation error. If this occurs then the appointment was not created",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  fun createAppointment(
    @RequestBody createAppointment: CreateAppointmentDto,
  ): ApiResponseEntity<CreatedAppointmentDto> {
    val createdAppointment = appointmentService.createAppointment(
      createAppointment,
      AppointmentEventTrigger(
        triggeredAt = OffsetDateTime.now(),
        triggerType = AppointmentEventTriggerType.USER,
        triggeredBy = contextService.getUserName(),
      ),
    )

    return ApiResponseBody.fromValidated(createdAppointment, HttpStatus.CREATED).toResponseEntity { response, headers ->
      response.content?.let {
        val location = UriComponentsBuilder
          .fromPath("/admin/projects/{projectCode}/appointments/{appointmentId}")
          .buildAndExpand(createAppointment.projectCode, it.deliusId)
          .encode()
          .toUri()

        headers.location = location
      }
    }
  }

  @PutMapping(
    path = ["/projects/{projectCode}/appointments/{deliusAppointmentId}/reference"],
  )
  @Operation(
    description = "Links an NDelius appointment to a community payback appointment by saving an appointment record " +
      "and setting its ID as the external reference in NDelius. Safe to call if already linked",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Appointment is linked. Returns the community payback appointment ID",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Invalid appointment ID",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun linkDeliusAppointment(
    @PathVariable projectCode: String,
    @PathVariable deliusAppointmentId: Long,
  ): CreatedAppointmentDto {
    val id = DeliusAppointmentIdDto(projectCode, deliusAppointmentId)
    return appointmentService.linkDeliusAppointment(id) ?: notFound("Appointment", id)
  }

  @GetMapping(
    path = ["/appointments"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = "Get filtered appointments. At least one filter parameter must be provided.",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Successful appointment response",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Bad Request - No filter parameters provided",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  @PageableAsQueryParam
  fun getAppointments(
    @Parameter(
      hidden = true,
      description = "Pagination and sorting parameters. Supported sort fields: crn, name, date, startTime, endTime, daysOverdue. Default sort: crn DESC, size: 50",
      schema = Schema(
        implementation = Pageable::class,
        description = "Only crn, name, date, startTime, endTime and daysOverdue fields are supported for sorting",
      ),
    )
    @PageableDefault(size = 50, sort = ["name"], direction = Sort.Direction.ASC) pageable: Pageable,
    @RequestParam(required = false) crn: String?,
    @RequestParam(required = false) eventNumber: String?,
    @Parameter(
      description = "Filter by one or more project codes",
      array = ArraySchema(schema = Schema(type = "string")),
      example = """["N56Vfhsef","N56LBMimO"]""",
    )
    @RequestParam(required = false) projectCodes: List<String>?,
    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) fromDate: LocalDate?,
    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) toDate: LocalDate?,
    @Parameter(
      description = "Filter by one or more outcome codes",
      array = ArraySchema(schema = Schema(type = "string")),
      example = """["WITH_OUTCOME","NO_OUTCOME"]""",
    )
    @RequestParam(required = false) outcomeCodes: List<String>?,
    @Parameter(
      description = "Filter by one or more project type groups",
      array = ArraySchema(schema = Schema(implementation = ProjectTypeGroupDto::class)),
    )
    @RequestParam projectTypeGroup: List<ProjectTypeGroupDto>?,
  ): Page<AppointmentSummaryDto> {
    val hasFilter = !crn.isNullOrBlank() ||
      !eventNumber.isNullOrBlank() ||
      !projectCodes.isNullOrEmpty() ||
      fromDate != null ||
      toDate != null ||
      !outcomeCodes.isNullOrEmpty() ||
      !projectTypeGroup.isNullOrEmpty()

    if (!hasFilter) {
      badRequest("At least one filter parameter must be provided")
    }

    val needsTiebreakerSort = listOf("name", "forename", "surname").all { pageable.sort.getOrderFor(it) == null }

    val pageable = if (needsTiebreakerSort) {
      val sort = pageable.sort.and(Sort.by(Sort.Direction.ASC, "name"))
      PageRequest.of(pageable.pageNumber, pageable.pageSize, sort)
    } else {
      pageable
    }

    return appointmentService.getAppointments(
      crn = crn,
      projectCodes = projectCodes,
      fromDate = fromDate,
      toDate = toDate,
      outcomeCodes = outcomeCodes,
      projectTypeGroup = projectTypeGroup,
      eventNumber = eventNumber,
      deliusAppointmentIds = null,
      pageable = pageable,
    )
  }

  @PutMapping(
    path = ["/projects/{projectCode}/appointments/bulk"],
    consumes = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = """Records one or more appointment outcomes. Note that if 200 is returned the response body must be checked to ensure all appointments have been updated""",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Check the result JSON to check the outcome for each appointment update",
        content = [Content(schema = Schema(implementation = UpdateAppointmentsOutcomesResultDto::class))],
      ),
      ApiResponse(
        responseCode = "400",
        description = "Every appointment update failed validation",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "500",
        description = "Every appointment update failed with a server error",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun updateAppointments(
    @PathVariable projectCode: String,
    @RequestBody request: UpdateAppointmentsDto,
  ) = appointmentService.updateAppointments(
    projectCode = projectCode,
    request = request,
    trigger = AppointmentEventTrigger(
      triggeredAt = OffsetDateTime.now(),
      triggerType = AppointmentEventTriggerType.USER,
      triggeredBy = contextService.getUserName(),
    ),
  ).toResponseEntity()
}
