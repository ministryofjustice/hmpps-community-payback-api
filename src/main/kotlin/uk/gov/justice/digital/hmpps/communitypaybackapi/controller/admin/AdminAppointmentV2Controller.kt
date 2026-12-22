package uk.gov.justice.digital.hmpps.communitypaybackapi.controller.admin

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ErrorResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.toResponseEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsOutcomesResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ContextService
import java.time.OffsetDateTime

@AdminUiController
@RequestMapping(
  "/admin/v2",
  produces = [MediaType.APPLICATION_JSON_VALUE],
)
class AdminAppointmentV2Controller(
  private val appointmentService: AppointmentService,
  private val contextService: ContextService,
) {

  @PutMapping(
    path = ["/projects/{projectCode}/appointments/bulk"],
    consumes = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = """Records one or more appointment outcomes. Behaves as v1, but all valid updates are sent to Delius in a single request.
    Note that if 200 is returned the response body must be checked to ensure all appointments have been updated""",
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
  ) = appointmentService.updateAppointmentsV2(
    projectCode = projectCode,
    request = request,
    trigger = AppointmentEventTrigger(
      triggeredAt = OffsetDateTime.now(),
      triggerType = AppointmentEventTriggerType.USER,
      triggeredBy = contextService.getUserName(),
    ),
  ).toResponseEntity()
}
