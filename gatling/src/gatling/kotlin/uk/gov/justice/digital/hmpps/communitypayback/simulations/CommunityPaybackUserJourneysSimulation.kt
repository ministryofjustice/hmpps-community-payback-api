package uk.gov.justice.digital.hmpps.communitypayback.simulations

import io.gatling.javaapi.core.ClosedInjectionStep
import io.gatling.javaapi.core.CoreDsl.constantConcurrentUsers
import io.gatling.javaapi.core.CoreDsl.global
import io.gatling.javaapi.core.CoreDsl.rampConcurrentUsers
import io.gatling.javaapi.core.CoreDsl.scenario
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminAdjustHoursJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminAppointmentFilesJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminBulkUpdateGroupSessionJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminCreateAppointmentJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminGroupSessionsJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminIndividualPlacementJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.CaseAdminOnlineLearningJourneySimulation
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.SupervisorGroupSessionJourneySimulation
import java.time.Duration

/**
 * Runs every user journey at once, weighted roughly by how often each is used.
 */
class CommunityPaybackUserJourneysSimulation : BaseSimulationBackEndApi() {

  private fun load(peakUsers: Int): Array<ClosedInjectionStep> = arrayOf(
    rampConcurrentUsers(0).to(peakUsers).during(Duration.ofMinutes(3)),
    constantConcurrentUsers(peakUsers).during(Duration.ofMinutes(5)),
  )

  private val caseAdminGroupSessionsScenario = scenario("Case Admin Group Sessions Journey")
    .exec(CaseAdminGroupSessionsJourneySimulation.buildScenario())

  private val caseAdminBulkUpdateScenario = scenario("Case Admin Bulk Update Group Session Journey")
    .exec(CaseAdminBulkUpdateGroupSessionJourneySimulation.buildScenario())

  private val individualPlacementScenario = scenario("Individual Placement Journey")
    .exec(CaseAdminIndividualPlacementJourneySimulation.buildScenario())

  private val createAppointmentScenario = scenario("Create Appointment Journey")
    .exec(CaseAdminCreateAppointmentJourneySimulation.buildScenario())

  private val appointmentFilesScenario = scenario("Appointment Files Journey")
    .exec(CaseAdminAppointmentFilesJourneySimulation.buildScenario())

  private val adjustHoursScenario = scenario("Adjust Hours Journey")
    .exec(CaseAdminAdjustHoursJourneySimulation.buildScenario())

  private val eteOnlineLearningScenario = scenario("ETE Online Learning Journey")
    .exec(CaseAdminOnlineLearningJourneySimulation.buildScenario())

  private val supervisorGroupSessionScenario = scenario("Supervisor Group Session Journey")
    .exec(SupervisorGroupSessionJourneySimulation.buildScenario())

  init {
    setUp(
      caseAdminGroupSessionsScenario.injectClosed(*load(20)),
      caseAdminBulkUpdateScenario.injectClosed(*load(3)),
      individualPlacementScenario.injectClosed(*load(5)),
      createAppointmentScenario.injectClosed(*load(3)),
      appointmentFilesScenario.injectClosed(*load(2)),
      adjustHoursScenario.injectClosed(*load(2)),
      eteOnlineLearningScenario.injectClosed(*load(5)),
      supervisorGroupSessionScenario.injectClosed(*load(25)).protocols(supervisorHttpProtocol),
    ).protocols(httpProtocol)
      .assertions(
        global().responseTime().percentile(95.0).lt(5000),
        global().successfulRequests().percent().gt(99.0),
      )
  }
}
