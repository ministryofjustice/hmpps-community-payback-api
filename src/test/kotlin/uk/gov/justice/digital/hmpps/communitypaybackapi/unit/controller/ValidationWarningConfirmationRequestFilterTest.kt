package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.controller

import io.mockk.Runs
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.verify
import jakarta.servlet.DispatcherType
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullSource
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.ValidationWarningConfirmationRequestFilter

@ExtendWith(MockKExtension::class)
class ValidationWarningConfirmationRequestFilterTest {

  @MockK
  lateinit var request: HttpServletRequest

  @MockK
  lateinit var response: HttpServletResponse

  @MockK
  lateinit var filterChain: FilterChain

  @BeforeEach
  fun setup() {
    every { request.getAttribute(any()) } returns null
    every { request.dispatcherType } returns DispatcherType.REQUEST
    every { request.setAttribute(any(), any()) } just Runs
    every { request.removeAttribute(any()) } just Runs
    every { request.queryString } returns ""

    every { filterChain.doFilter(any(), any()) } just Runs
  }

  @ParameterizedTest
  @CsvSource(
    value = [
      "true,TreatAsError",
      "false,TreatAsSuccess",
    ],
  )
  fun `sets warning treatment on validation behaviour for request`(requireConfirmationOnWarnings: Boolean, expectedWarningTreatment: ValidationBehaviour.WarningTreatment) {
    val validationBehaviour = ValidationBehaviour()

    val filter = ValidationWarningConfirmationRequestFilter(requireConfirmationOnWarnings, validationBehaviour)
    filter.doFilter(request, response, filterChain)

    verify(exactly = 1) { filterChain.doFilter(request, response) }
    assertThat(validationBehaviour.warningTreatment).isEqualTo(expectedWarningTreatment)
  }

  @ParameterizedTest
  @CsvSource(
    value = [
      ",CheckAllRules",
      "'',CheckAllRules",
      "someOtherParam=5,CheckAllRules",
      "someOtherParam=5&confirmWarnings=false,CheckAllRules",
      "someOtherParam=5&confirmWarnings=FALSE,CheckAllRules",
      "someOtherParam=5&confirmWarnings=0,CheckAllRules",
      "someOtherParam=5&confirmWarnings=1,CheckAllRules",
      "someOtherParam=5&confirmWarnings,CheckAllRules",
      "confirmWarnings=true,CheckOnlyForErrors",
      "confirmWarnings=TRUE,CheckOnlyForErrors",
      "someOtherParam=5&confirmWarnings=true,CheckOnlyForErrors",
    ],
  )
  fun `sets rule checking on validation behaviour for request when confirmation is required for warnings`(queryString: String?, expectedRuleChecking: ValidationBehaviour.RuleChecking) {
    every { request.queryString } returns queryString

    val validationBehaviour = ValidationBehaviour()

    val filter = ValidationWarningConfirmationRequestFilter(true, validationBehaviour)
    filter.doFilter(request, response, filterChain)

    verify(exactly = 1) { filterChain.doFilter(request, response) }
    assertThat(validationBehaviour.ruleChecking).isEqualTo(expectedRuleChecking)
  }

  @ParameterizedTest
  @NullSource
  @CsvSource(
    value = [
      "''",
      "someOtherParam=5",
      "someOtherParam=5&confirmWarnings=false",
      "someOtherParam=5&confirmWarnings=FALSE",
      "someOtherParam=5&confirmWarnings=0",
      "someOtherParam=5&confirmWarnings=1",
      "someOtherParam=5&confirmWarnings",
      "confirmWarnings=true",
      "confirmWarnings=TRUE",
      "someOtherParam=5&confirmWarnings=true",
    ],
  )
  fun `always sets rule checking for all rules on validation behaviour for request when confirmation is not required for warnings`(queryString: String?) {
    every { request.queryString } returns queryString

    val validationBehaviour = ValidationBehaviour()

    val filter = ValidationWarningConfirmationRequestFilter(false, validationBehaviour)
    filter.doFilter(request, response, filterChain)

    verify(exactly = 1) { filterChain.doFilter(request, response) }
    assertThat(validationBehaviour.ruleChecking).isEqualTo(ValidationBehaviour.RuleChecking.CheckAllRules)
  }
}
