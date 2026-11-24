package uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation

import org.springframework.stereotype.Component
import org.springframework.web.context.annotation.RequestScope

@Component
@RequestScope
class ValidationBehaviour {
  var warningTreatment: WarningTreatment = WarningTreatment.TreatAsSuccess
  var ruleChecking = RuleChecking.CheckAllRules

  enum class WarningTreatment {
    TreatAsError,
    TreatAsSuccess,
  }

  enum class RuleChecking {
    CheckAllRules,
    CheckOnlyForErrors,
  }
}
