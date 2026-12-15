package uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation

import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour.WarningTreatment

sealed class Validated<T>(val value: T?, val result: ValidationResult) {
  class Passed<T>(value: T?, result: ValidationResult) : Validated<T>(value, result)
  class Failed<T>(result: ValidationResult) : Validated<T>(null, result)
}

fun <T, R> Validated<T>.map(func: (T?) -> R) = when (this) {
  is Validated.Failed -> Validated.Failed(this.result)
  is Validated.Passed -> Validated.Passed(func(this.value), this.result)
}
fun <T> Validated<T>.orThrow() = this.orThrow { ValidatedException(this) }
fun <T, R : Throwable> Validated<T>.orThrow(errorFunc: (ValidationResult) -> R) = when (this) {
  is Validated.Failed -> throw errorFunc(this.result)
  is Validated.Passed -> this
}
fun <T> List<Validated<T>>.merge(): Validated<List<T>> {
  val results = this.fold(ValidationResult.success()) { allResults, validated -> allResults.merge(validated.result) }
  if (this.any { it is Validated.Failed }) {
    return Validated.Failed(results)
  } else {
    val values = this.mapNotNull { (it as Validated.Passed).value }
    return Validated.Passed(values, results)
  }
}

fun <T : Any, TContext : ValidationContext<T>> T.validate(validator: ValidatorWithContext<T, TContext>, ctx: TContext): Validated<T> {
  val result = validator.validate(this, ctx)

  val isSuccess = when (validator.validationBehaviour.warningTreatment) {
    WarningTreatment.TreatAsError -> result.isSuccess && !result.hasWarnings
    WarningTreatment.TreatAsSuccess -> result.isSuccess
  }

  return if (isSuccess) {
    Validated.Passed(this, result)
  } else {
    Validated.Failed(result)
  }
}

class ValidatedException(val validated: Validated<*>) : RuntimeException() {
  override val message: String
    get() = listOf(
      "Validation failed.",
      "Errors: ${validated.result.errors}",
      "Warnings: ${validated.result.warnings}",
    ).joinToString("\n\n")
}
