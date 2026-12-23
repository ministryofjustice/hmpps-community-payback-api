package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Component
import org.springframework.web.context.annotation.RequestScope
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem

/**
 * Lets automated travel time report an error for the current request without throwing.
 * Throwing would roll back our records but not an appointment update already sent to NDelius.
 */
@Component
@RequestScope
class TravelTimeIssues {
  private val errors = mutableListOf<ValidationResultItem>()

  private var collectingErrors = false

  val collecting: Boolean
    get() = collectingErrors

  fun startCollecting() {
    collectingErrors = true
  }

  fun add(newErrors: List<ValidationResultItem>) {
    errors += newErrors
  }

  fun <T> applyTo(validated: Validated<T>): Validated<T> = if (errors.isEmpty()) {
    validated
  } else {
    Validated.Failed(ValidationResult(validated.result.errors + errors, validated.result.warnings))
  }
}
