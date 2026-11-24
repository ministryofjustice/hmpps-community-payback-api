package uk.gov.justice.digital.hmpps.communitypaybackapi.controller

import io.netty.handler.codec.http.QueryStringDecoder
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour

@Component
class ValidationWarningConfirmationRequestFilter(
  @param:Value("\${validation.require-confirmation-on-warnings:false}") private val requireConfirmationOnWarnings: Boolean,
  private val validationBehaviour: ValidationBehaviour,
) : OncePerRequestFilter() {
  override fun doFilterInternal(
    request: HttpServletRequest,
    response: HttpServletResponse,
    filterChain: FilterChain,
  ) {
    validationBehaviour.warningTreatment = when (requireConfirmationOnWarnings) {
      true -> ValidationBehaviour.WarningTreatment.TreatAsError
      false -> ValidationBehaviour.WarningTreatment.TreatAsSuccess
    }

    if (requireConfirmationOnWarnings) {
      val confirmWarningsForRequest = QueryStringDecoder(request.queryString ?: "", false).parameters()["confirmWarnings"]?.firstOrNull().toBoolean()
      validationBehaviour.ruleChecking = when (confirmWarningsForRequest) {
        true -> ValidationBehaviour.RuleChecking.CheckOnlyForErrors
        false -> ValidationBehaviour.RuleChecking.CheckAllRules
      }
    }

    filterChain.doFilter(request, response)
  }
}
