package uk.gov.justice.digital.hmpps.communitypayback.config

import java.time.Duration
import kotlin.math.roundToInt

/**
 * The load a simulation puts on the API: [atOnceUsers] users at once, then a ramp of [rampUsers] users
 * over [rampUsersDuring] seconds, then [constantUsersPerSec] new users a second for [constantUsersPerSecDuring] seconds.
 *
 * Each journey has its own default rate (see [forRate]), sized so it puts about the same load on NDelius as
 * the April 2026 '300' runs against dev: about 4 NDelius requests a second, the most dev handled with no slowdown.
 * The journeys make different numbers of NDelius calls, so their rates differ. Delius in dev can only take a
 * limited load: 2 users a second on the supervisor journey (~26 NDelius requests a second) took dev down.
 *
 * LOAD_MULTIPLIER scales the journey's default ramp and rate, e.g. 1.4 for 40% more users (and NDelius
 * requests) in the same time. Any value can also be set directly with its environment variable (NOTHING_FOR,
 * AT_ONCE_USERS, RAMP_USERS, RAMP_USERS_DURING, CONSTANT_USERS_PER_SEC, CONSTANT_USERS_PER_SEC_DURING,
 * MAX_DURATION_SECONDS), which wins over the multiplier. Blank values are ignored, so the journey's default is used.
 */
data class ScenarioConfig(
  val nothingFor: Long = 5L,
  val atOnceUsers: Int = 1,
  val rampUsers: Int = 30,
  val rampUsersDuring: Long = 90L,
  val constantUsersPerSec: Double = 0.33,
  val constantUsersPerSecDuring: Long = 200,
  /** Stops the run after this many seconds, so a slowdown can't keep users piling up. Default: the injection time plus 60s. */
  val maxDurationSeconds: Long? = null,
  val caseAdminUsername: String = "CPBTestCaseAdmin1",
  val supervisorUsername: String = "CPBTestSupervisor1",
  val providerCode: String = "N56",
) {

  fun maxDuration(): Duration = Duration.ofSeconds(maxDurationSeconds ?: (nothingFor + rampUsersDuring + constantUsersPerSecDuring + 60))

  companion object {
    /**
     * Starts [usersPerSec] new users a second for about 5 minutes: 1 at once, a 90 second ramp at that rate,
     * then that rate for 200 seconds (the same shape as the April 2026 runs).
     */
    fun forRate(usersPerSec: Double) = ScenarioConfig(
      atOnceUsers = 1,
      rampUsers = (usersPerSec * 90).roundToInt(),
      rampUsersDuring = 90L,
      constantUsersPerSec = usersPerSec,
      constantUsersPerSecDuring = 200L,
    )

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    fun fromEnv(defaults: ScenarioConfig = ScenarioConfig()): ScenarioConfig = withEnvOverrides(
      defaults = defaults,
      loadMultiplier = env("LOAD_MULTIPLIER")?.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0,
    )

    private fun withEnvOverrides(defaults: ScenarioConfig, loadMultiplier: Double): ScenarioConfig = ScenarioConfig(
      nothingFor = env("NOTHING_FOR")?.toLongOrNull() ?: defaults.nothingFor,
      atOnceUsers = env("AT_ONCE_USERS")?.toIntOrNull() ?: defaults.atOnceUsers,
      rampUsers = env("RAMP_USERS")?.toIntOrNull() ?: (defaults.rampUsers * loadMultiplier).roundToInt(),
      rampUsersDuring = env("RAMP_USERS_DURING")?.toLongOrNull() ?: defaults.rampUsersDuring,
      constantUsersPerSec = env("CONSTANT_USERS_PER_SEC")?.toDoubleOrNull() ?: (defaults.constantUsersPerSec * loadMultiplier),
      constantUsersPerSecDuring = env("CONSTANT_USERS_PER_SEC_DURING")?.toLongOrNull() ?: defaults.constantUsersPerSecDuring,
      maxDurationSeconds = env("MAX_DURATION_SECONDS")?.toLongOrNull() ?: defaults.maxDurationSeconds,
      caseAdminUsername = env("CASE_ADMIN_USERNAME") ?: defaults.caseAdminUsername,
      supervisorUsername = env("SUPERVISOR_USERNAME") ?: defaults.supervisorUsername,
      providerCode = env("PROVIDER_CODE") ?: defaults.providerCode,
    )
  }
}
