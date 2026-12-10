package uk.gov.justice.digital.hmpps.communitypaybackapi.controller.admin

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.validation.Valid
import org.springdoc.core.converters.models.PageableAsQueryParam
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort.Direction
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ApiResponseEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ErrorResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.SupportsIdempotencyKey
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.notFound
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentFilterTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ContextService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.DeleteAdjustmentResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import java.util.UUID
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ApiResponse as ApiResponseBody

@AdminUiController
@RequestMapping(
  "/admin",
  produces = [MediaType.APPLICATION_JSON_VALUE],
)
class AdminUpwDetailsController(
  private val adjustmentsService: AdjustmentService,
  private val offenderService: OffenderService,
  private val contextService: ContextService,
) {

  @GetMapping(
    path = ["/offenders/{crn}/unpaid-work-details/{deliusEventNumber}"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Successful response with unpaid work details summary",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Offender and/or Unpaid Work Details not found for the given CRN and Event Number",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  fun getEvent(@PathVariable crn: String, @PathVariable deliusEventNumber: Int) = offenderService.getUnpaidWorkDetails(
    upwDetailsId = UnpaidWorkDetailsIdDto(crn, deliusEventNumber),
    userName = contextService.getUserName(),
  ) ?: notFound("Unpaid Work Details", "CRN $crn, Event Number $deliusEventNumber")

  @GetMapping(
    path = ["/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    description = "Returns adjustments for a given CRN and event number. Omit type for all adjustments, use OTHER to exclude travel time (TTX), or TRAVEL_TIME for travel time only.",
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Successful response with adjustment details",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Offender and/or unpaid work details not found for the given CRN and event number",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  @PageableAsQueryParam
  fun getAdjustments(
    @PathVariable crn: String,
    @PathVariable deliusEventNumber: Int,
    @PageableDefault(size = 10, sort = ["date"], direction = Direction.DESC) pageable: Pageable,
    @RequestParam(required = false) type: AdjustmentFilterTypeDto? = null,
  ): Page<AdjustmentDto> = adjustmentsService.getAdjustments(crn, deliusEventNumber, pageable, type)

  @PostMapping(
    path = ["/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Adjustment has been created",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Offender and/or Unpaid Work Details not found for the given CRN and Event Number",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  fun createAdjustment(
    @PathVariable crn: String,
    @PathVariable deliusEventNumber: Int,
    @Valid @RequestBody createAdjustment: CreateAdjustmentDto,
    @Parameter(required = true, description = "Unique per intended adjustment. Reuse the key and body for retries; use a new key for another identical adjustment.")
    @RequestHeader("Idempotency-Key", required = false) idempotencyKey: String?,
  ): ApiResponseEntity<AdjustmentDto> {
    val adjustment = adjustmentsService.createManualAdjustment(
      upwDetailsId = UnpaidWorkDetailsIdDto(
        crn = crn,
        deliusEventNumber = deliusEventNumber,
      ),
      createAdjustment = createAdjustment,
      username = contextService.getUserName(),
      idempotencyKey = idempotencyKey ?: throw BadRequestException("Idempotency-Key is required"),
    )

    return ApiResponseBody.fromValidated(adjustment, successStatus = HttpStatus.CREATED).toResponseEntity()
  }

  @PutMapping("/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments/{deliusAdjustmentId}")
  @Operation(
    summary = "Save and link a Delius adjustment and return its Community Payback UUID",
    responses = [
      ApiResponse(responseCode = "200", description = "The saved adjustment"),
      ApiResponse(
        responseCode = "404",
        description = "Adjustment not found for the given CRN and event number",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "409",
        description = "The Delius adjustment has a conflicting reference",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun importAdjustment(
    @PathVariable crn: String,
    @PathVariable deliusEventNumber: Int,
    @PathVariable deliusAdjustmentId: Long,
  ): AdjustmentDto = adjustmentsService.importAdjustment(UnpaidWorkDetailsIdDto(crn, deliusEventNumber), deliusAdjustmentId)
    ?: notFound("Adjustment", deliusAdjustmentId)

  @GetMapping(
    path = ["/adjustments/{communityPaybackId}"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Successful response with adjustment details",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Adjustment not found for the given community payback ID",
        content = [Content(schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun getAdjustment(@PathVariable communityPaybackId: UUID): AdjustmentDto = adjustmentsService.getAdjustment(communityPaybackId) ?: notFound("Adjustment", communityPaybackId)

  @DeleteMapping(
    path = ["/adjustments/{communityPaybackId}"],
    produces = [MediaType.APPLICATION_JSON_VALUE],
  )
  @Operation(
    responses = [
      ApiResponse(
        responseCode = "204",
        description = "Adjustment has been deleted",
      ),
      ApiResponse(
        responseCode = "404",
        description = "Adjustment not found for the given Community Payback ID",
        content = [
          Content(
            schema = Schema(implementation = ErrorResponse::class),
          ),
        ],
      ),
    ],
  )
  @SupportsIdempotencyKey
  fun deleteAdjustment(
    @PathVariable communityPaybackId: UUID,
  ): ResponseEntity<Unit> = when (val result = adjustmentsService.deleteAdjustment(communityPaybackId, contextService.getUserName())) {
    is DeleteAdjustmentResult.Success -> ResponseEntity.noContent().build()
    is DeleteAdjustmentResult.NotFound -> notFound("Adjustment", communityPaybackId)
    is DeleteAdjustmentResult.Failed -> throw result.exception
  }
}
