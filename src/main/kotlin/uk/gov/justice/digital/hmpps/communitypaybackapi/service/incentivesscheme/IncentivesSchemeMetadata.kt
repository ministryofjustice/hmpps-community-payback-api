package uk.gov.justice.digital.hmpps.communitypaybackapi.service.incentivesscheme

import io.swagger.v3.oas.annotations.media.Schema

data class IncentivesSchemeMetadata(
  @param:Schema(example = "25%")
  val qualifyingThresholdPercentage: String,
  @param:Schema(example = "50%")
  val discountPercentage: String,
  @param:Schema(example = "25%")
  val maximumDiscountPercentage: String,
)
