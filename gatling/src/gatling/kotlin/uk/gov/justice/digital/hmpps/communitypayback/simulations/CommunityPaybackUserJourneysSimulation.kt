package uk.gov.justice.digital.hmpps.communitypayback.simulations

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl.atOnceUsers
import io.gatling.javaapi.core.CoreDsl.constantUsersPerSec
import io.gatling.javaapi.core.CoreDsl.global
import io.gatling.javaapi.core.CoreDsl.nothingFor
import io.gatling.javaapi.core.CoreDsl.rampUsers
import io.gatling.javaapi.core.CoreDsl.scenario
import io.gatling.javaapi.core.PopulationBuilder
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminAdjustHoursJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminAppointmentFilesJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminBulkUpdateGroupSessionJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminCreateAppointmentJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminGroupSessionsJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminIndividualPlacementJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminOnlineLearningJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.SupervisorGroupSessionJourneySimulation

/**
 * Runs every user journey at once, each with its own default load divided by the number of journeys, so the
 * total NDelius load stays about what one journey puts on it (about 4 requests a second).
 * LOAD_MULTIPLIER and the other ScenarioConfig environment variables apply to every journey, as they do to a
 * journey run alone (and the run stops after MAX_DURATION_SECONDS).
 *
 * The journeys that update group session appointments each take a different share of the sessions in the
 * feeders (see JourneySupport.sessionFeeder), so they never update the same appointments.
 */
class CommunityPaybackUserJourneysSimulation : BaseSimulationBackEndApi() {

  private val journeyCount = 8

  /** Each journey's default users a second when run alone, as in its own simulation */
  private fun config(usersPerSec: Double) = ScenarioConfig.fromEnv(ScenarioConfig.forRate(usersPerSec / journeyCount))

  private fun inject(name: String, chain: ChainBuilder, usersPerSec: Double): PopulationBuilder {
    val sc = config(usersPerSec)
    return scenario(name).exec(chain).injectOpen(
      nothingFor(sc.nothingFor),
      atOnceUsers(sc.atOnceUsers),
      rampUsers(sc.rampUsers).during(sc.rampUsersDuring),
      constantUsersPerSec(sc.constantUsersPerSec).during(sc.constantUsersPerSecDuring),
    )
  }

  private val sessionSlices = 5

  init {
    setUp(
      inject("Case Admin Group Sessions Journey", CaseAdminGroupSessionsJourneySimulation.buildScenario(0, sessionSlices), 0.5),
      inject("Case Admin Bulk Update Group Session Journey", CaseAdminBulkUpdateGroupSessionJourneySimulation.buildScenario(1, sessionSlices), 0.5),
      inject("Individual Placement Journey", CaseAdminIndividualPlacementJourneySimulation.buildScenario(), 0.67),
      inject("Create Appointment Journey", CaseAdminCreateAppointmentJourneySimulation.buildScenario(), 0.5),
      inject("Appointment Files Journey", CaseAdminAppointmentFilesJourneySimulation.buildScenario(2, sessionSlices), 0.25),
      inject("Adjust Hours Journey", CaseAdminAdjustHoursJourneySimulation.buildScenario(3, sessionSlices), 0.4),
      inject("ETE Online Learning Journey", CaseAdminOnlineLearningJourneySimulation.buildScenario(), 0.67),
      inject("Supervisor Group Session Journey", SupervisorGroupSessionJourneySimulation.buildScenario(4, sessionSlices), 0.33)
        .protocols(supervisorHttpProtocol),
    ).protocols(httpProtocol)
      .maxDuration(config(1.0).maxDuration())
      .assertions(
        global().responseTime().percentile(95.0).lt(5000),
        global().successfulRequests().percent().gt(99.0),
      )
  }
}
