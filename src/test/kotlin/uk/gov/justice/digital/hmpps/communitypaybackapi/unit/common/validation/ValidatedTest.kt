package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation

import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidatedException
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationContext
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validator
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.orThrow
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid

@ExtendWith(MockKExtension::class)
class ValidatedTest {
  @Nested
  inner class Map {
    @Test
    fun `a Failed variant returns a Failed variant of the new type with the same validation results`() {
      val validationResult = ValidationResult(
        listOf(),
        listOf(),
      )
      val validated = Validated.Failed<AdjustmentDto>(validationResult)

      val mapped = validated.map { it?.date }

      assertThat(mapped).isInstanceOf(Validated.Failed::class.java)
      assertThat(mapped.result).isSameAs(validationResult)
    }

    @Test
    fun `a Passed variant returns a Passed variant with the output of the given function with the same validation results`() {
      val validationResult = ValidationResult(
        listOf(),
        listOf(),
      )
      val adjustment = AdjustmentDto.valid()
      val validated = Validated.Passed(adjustment, validationResult)

      val mapped = validated.map { it?.date }

      assertThat(mapped).isInstanceOf(Validated.Passed::class.java)
      assertThat(mapped.value).isEqualTo(adjustment.date)
      assertThat(mapped.result).isSameAs(validationResult)
    }
  }

  @Nested
  inner class OrThrow {
    @Test
    fun `a Passed variant is returned unchanged and does not throw an exception`() {
      val validationResult = ValidationResult(
        listOf(),
        listOf(),
      )
      val adjustment = AdjustmentDto.valid()
      val validated = Validated.Passed(adjustment, validationResult)

      val actual = assertDoesNotThrow { validated.orThrow() }

      assertThat(actual).isSameAs(validated)
    }

    @Test
    fun `a Failed variant throws a ValidatedException containing the validation results by default`() {
      val validationResult = ValidationResult(
        listOf(),
        listOf(),
      )
      val validated = Validated.Failed<AdjustmentDto>(validationResult)

      val exception = assertThrows<ValidatedException> { validated.orThrow() }

      assertThat(exception.validated).isSameAs(validated)
    }

    @Test
    fun `a Failed variant throws the specified exception`() {
      val validationResult = ValidationResult(
        listOf(),
        listOf(),
      )
      val validated = Validated.Failed<AdjustmentDto>(validationResult)

      val exception = assertThrows<RuntimeException> { validated.orThrow { RuntimeException("bang") } }

      assertThat(exception.message).isEqualTo("bang")
    }
  }

  @Nested
  inner class Validate {
    @MockK
    lateinit var validator: Validator<AdjustmentDto>

    @ParameterizedTest
    @EnumSource(ValidationBehaviour.WarningTreatment::class)
    fun `validation that succeeds without warnings returns a Passed variant containing the object and the validation results`(warningTreatment: ValidationBehaviour.WarningTreatment) {
      val adjustmentDto = AdjustmentDto.valid()
      val expectedResult = ValidationResult.success()

      every { validator.validationBehaviour } returns ValidationBehaviour()
        .also { it.warningTreatment = warningTreatment }
      every { validator.validate(any(), any()) } returns expectedResult

      val actual = adjustmentDto.validate(validator, ValidationContext.EmptyContext)

      assertThat(actual).isInstanceOf(Validated.Passed::class.java)
      assertThat(actual.value).isSameAs(adjustmentDto)
      assertThat(actual.result).isSameAs(expectedResult)
    }

    @ParameterizedTest
    @EnumSource(ValidationBehaviour.WarningTreatment::class)
    fun `validation that returns errors returns a Failed variant containing the validation results`(warningTreatment: ValidationBehaviour.WarningTreatment) {
      val adjustmentDto = AdjustmentDto.valid()
      val expectedResult = ValidationResult(
        listOf(
          ValidationResultItem("$.reasonCode", "UNKNOWN_REASON_CODE", emptyMap()),
        ),
        emptyList(),
      )

      every { validator.validationBehaviour } returns ValidationBehaviour()
        .also { it.warningTreatment = warningTreatment }
      every { validator.validate(any(), any()) } returns expectedResult

      val actual = adjustmentDto.validate(validator, ValidationContext.EmptyContext)

      assertThat(actual).isInstanceOf(Validated.Failed::class.java)
      assertThat(actual.value).isNull()
      assertThat(actual.result).isSameAs(expectedResult)
    }

    @Test
    fun `validation that returns warnings returns a Passed variant containing the object and the validation results when the validator is configured to pass with warnings`() {
      val adjustmentDto = AdjustmentDto.valid()
      val expectedResult = ValidationResult(
        emptyList(),
        listOf(
          ValidationResultItem("$.reasonCode", "UNKNOWN_REASON_CODE", emptyMap()),
        ),
      )

      every { validator.validationBehaviour } returns ValidationBehaviour()
        .also { it.warningTreatment = ValidationBehaviour.WarningTreatment.TreatAsSuccess }
      every { validator.validate(any(), any()) } returns expectedResult

      val actual = adjustmentDto.validate(validator, ValidationContext.EmptyContext)

      assertThat(actual).isInstanceOf(Validated.Passed::class.java)
      assertThat(actual.value).isSameAs(adjustmentDto)
      assertThat(actual.result).isSameAs(expectedResult)
    }

    @Test
    fun `validation that returns warnings returns a Failed variant containing the validation results when the validator is configured to fail with warnings`() {
      val adjustmentDto = AdjustmentDto.valid()
      val expectedResult = ValidationResult(
        emptyList(),
        listOf(
          ValidationResultItem("$.reasonCode", "UNKNOWN_REASON_CODE", emptyMap()),
        ),
      )

      every { validator.validationBehaviour } returns ValidationBehaviour()
        .also { it.warningTreatment = ValidationBehaviour.WarningTreatment.TreatAsError }
      every { validator.validate(any(), any()) } returns expectedResult

      val actual = adjustmentDto.validate(validator, ValidationContext.EmptyContext)

      assertThat(actual).isInstanceOf(Validated.Failed::class.java)
      assertThat(actual.value).isNull()
      assertThat(actual.result).isSameAs(expectedResult)
    }
  }
}
