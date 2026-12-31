package uk.gov.justice.digital.hmpps.communitypaybackapi.dto

import java.time.LocalDate

data class RegistrationDto(
  val code: String,
  val description: String,
)

data class DisabilityDto(
  val type: PersonalCircumstancesCodeDto?,
  val condition: PersonalCircumstancesCodeDto?,
  val diagnosed: PersonalCircumstancesCodeDto?,
  val startDate: LocalDate?,
  val endDate: LocalDate?,
  val notes: String?,
)
