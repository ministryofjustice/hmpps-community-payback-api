package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.objectMapper
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import java.time.LocalDate

/**
 * Case Admin - ETE Online Learning Journey
 *
 * Mirrors the UI E2E tests in `tests/ete/course_completion_*.spec.ts`:
 * search course completions, open one, work through the process form
 * (CRN -> person -> history -> project -> outcome -> confirm) and credit the time.
 *
 * Each resolution credits 1 minute, dated on the row's session date. An empty appointmentId in the
 * feeder data means 'create a new appointment' (as in course_completion_new_appointment.spec.ts).
 * ete-course-completions-data.csv is built by tools/scripts/generate_loadtest_data.sh.
 */
class CaseAdminOnlineLearningJourneySimulation : BaseSimulationBackEndApi() {

  // ~6 NDelius calls per journey, so 0.67 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.67))

  private val scn = CoreDsl.scenario("Case Admin - ETE Online Learning Journey")
    .exec(buildScenario())

  init {
    setUp(
      scn.injectOpen(
        CoreDsl.nothingFor(sc.nothingFor),
        CoreDsl.atOnceUsers(sc.atOnceUsers),
        CoreDsl.rampUsers(sc.rampUsers).during(sc.rampUsersDuring),
        CoreDsl.constantUsersPerSec(sc.constantUsersPerSec).during(sc.constantUsersPerSecDuring),
      ),
    ).protocols(httpProtocol)
      .maxDuration(sc.maxDuration())
  }

  companion object {
    private const val FORM_TYPE = "COURSE_COMPLETION_RESOLUTION"

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/ete-course-completions-data.csv").circular())
      .exec(JourneySupport.startJourney())
      .exec { session -> session.set("historyFromDate", LocalDate.now().minusDays(365).toString()) }
      // Search course completions page
      .exec(JourneySupport.getAdminProviders())
      .exec(
        HttpDsl.http("GET Community Campus PDUs")
          .get("/common/references/community-campus-pdus")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      .exec(
        HttpDsl.http("GET Course Completions")
          .get("/admin/providers/#{providerCode}/course-completions?pduId=#{pduId}&resolutionStatus=Unresolved&sort=completionDateTime,asc&page=0&size=10")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Course completion details page
      .exec(
        HttpDsl.http("GET Course Completion Details")
          .get("/admin/course-completions/#{courseCompletionId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Course Completion Recommended Selection")
          .get("/admin/course-completions/#{courseCompletionId}/recommended-selection")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Course Completion History")
          .get("/admin/course-completions/#{courseCompletionId}/history-block?blockSize=3")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // CRN page -> person page
      .exec(JourneySupport.putForm(FORM_TYPE, """{"crn":"#{crn}"}"""))
      .exec(JourneySupport.getOffenderSummaryWithEventNumber())
      .exec(JourneySupport.getForm(FORM_TYPE))
      .pause(shortPause)
      // History page
      .exec(
        HttpDsl.http("GET Previous ETE Appointments")
          .get("/admin/appointments?crn=#{crn}&projectTypeGroup=ETE&outcomeCodes=ATTC&fromDate=#{historyFromDate}&toDate=#{today}&sort=date,desc")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Project page (the team projects call needs a teamCode column in the feeder data)
      .exec(JourneySupport.getAdminTeams())
      .doIf("#{teamCode.exists()}").then(
        CoreDsl.exec(
          HttpDsl.http("GET Team Projects (ETE)")
            .get("/admin/providers/#{providerCode}/teams/#{teamCode}/projects?projectTypeGroup=ETE")
            .check(HttpDsl.status().`is`(200)),
        ),
      )
      .exec(JourneySupport.getProject())
      .exec(
        HttpDsl.http("GET ETE Appointments without an Outcome")
          .get("/admin/appointments?crn=#{crn}&projectTypeGroup=ETE&outcomeCodes=NO_OUTCOME&projectCodes=#{projectCode}&fromDate=#{today}")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Outcome page
      .exec { session ->
        val deliusEventNumber = session.getString("deliusEventNumber")?.toIntOrNull() ?: 1
        val courseCompletionResolution = CourseCompletionResolutionDto(
          crn = session.getString("crn"),
          type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
          creditTimeDetails = CourseCompletionCreditTimeDetailsDto(
            deliusEventNumber = deliusEventNumber,
            date = session.getString("sessionDate")?.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) } ?: LocalDate.now(),
            appointmentIdToUpdate = session.getString("appointmentId")?.toLongOrNull(),
            minutesToCredit = 1,
            contactOutcomeCode = "ATTC",
            projectCode = session.getString("projectCode")!!,
            notes = null,
            alertActive = false,
            sensitive = false,
          ),
          dontCreditTimeDetails = null,
        )
        session.set("courseCompletionResolution", objectMapper.writeValueAsString(courseCompletionResolution))
      }
      .exec(JourneySupport.putForm(FORM_TYPE, "#{courseCompletionResolution}"))
      .pause(shortPause)
      // Confirm page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getOffenderSummary())
      .exec(
        HttpDsl.http("POST Course Completion Resolution")
          .post("/admin/course-completions/#{courseCompletionId}/resolution")
          .asJson()
          .body(CoreDsl.StringBody("#{courseCompletionResolution}"))
          .check(HttpDsl.status().`in`(204, 409)),
      )
      .pause(shortPause)
      // Back to the search results
      .exec(
        HttpDsl.http("GET Course Completions")
          .get("/admin/providers/#{providerCode}/course-completions?pduId=#{pduId}&resolutionStatus=Unresolved&sort=completionDateTime,asc&page=0&size=10")
          .check(HttpDsl.status().`is`(200)),
      )
  }
}
