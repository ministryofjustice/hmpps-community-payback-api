package uk.gov.justice.digital.hmpps.communitypaybackapi.service.incentivesscheme

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Duration

data class IncentivesSchemeDetails(
  @param:Schema(example = "PT100H")
  val totalRequirement: Duration,
  @param:Schema(example = "PT25H")
  val qualifyingThreshold: Duration,
  @param:Schema(example = "PT25H")
  val maximumDiscount: Duration,
  @param:Schema(example = "PT36H")
  val qualifyingTimeWorked: Duration,
  @param:Schema(example = "PT36H")
  val totalTimeWorked: Duration,
  @param:Schema(example = "PT25H")
  val projectedDiscount: Duration,
  @param:Schema(example = "PT5H30M")
  val currentDiscount: Duration,
  @param:Schema(example = "QUALIFYING")
  val status: IncentivesSchemeStatus,
)
