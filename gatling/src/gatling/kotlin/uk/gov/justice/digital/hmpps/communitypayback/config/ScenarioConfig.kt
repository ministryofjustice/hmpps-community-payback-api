package uk.gov.justice.digital.hmpps.communitypayback.config

/**
 * Defaults - 600 users over ~5 minutes
 * (1 at once, a 90s ramp to 2 users/sec, then 2 users/sec for 200s).
 * Delius in dev can only take a limited load, so raise these with care.
 */
data class ScenarioConfig(
  val nothingFor: Long = 5L,
  val atOnceUsers: Int = 1,
  val rampUsers: Int = 180,
  val rampUsersDuring: Long = 90L,
  val constantUsersPerSec: Double = 2.0,
  val constantUsersPerSecDuring: Long = 200,
  val caseAdminUsername: String = "CPBTestCaseAdmin1",
  val supervisorUsername: String = "CPBTestSupervisor1",
  val providerCode: String = "N56",
) {

  companion object {
    fun fromEnv(): ScenarioConfig = ScenarioConfig(
      nothingFor = System.getenv("NOTHING_FOR")?.toLongOrNull() ?: 5L,
      atOnceUsers = System.getenv("AT_ONCE_USERS")?.toIntOrNull() ?: 1,
      rampUsers = System.getenv("RAMP_USERS")?.toIntOrNull() ?: 180,
      rampUsersDuring = System.getenv("RAMP_USERS_DURING")?.toLongOrNull() ?: 90L,
      constantUsersPerSec = System.getenv("CONSTANT_USERS_PER_SEC")?.toDoubleOrNull() ?: 2.0,
      constantUsersPerSecDuring = System.getenv("CONSTANT_USERS_PER_SEC_DURING")?.toLongOrNull() ?: 200L,
      caseAdminUsername = System.getenv("CASE_ADMIN_USERNAME") ?: "CPBTestCaseAdmin1",
      supervisorUsername = System.getenv("SUPERVISOR_USERNAME") ?: "CPBTestSupervisor1",
      providerCode = System.getenv("PROVIDER_CODE") ?: "N56",
    )
  }
}
