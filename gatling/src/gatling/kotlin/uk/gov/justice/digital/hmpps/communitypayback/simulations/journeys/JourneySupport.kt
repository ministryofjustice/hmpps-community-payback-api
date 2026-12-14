package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentBehaviourDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentWorkQualityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Shared building blocks for the user journey simulations.
 *
 * Each chain mirrors the API calls a UI page makes, so journeys can be composed page by page
 * and request names stay consistent across journeys (Gatling aggregates stats by request name).
 */
object JourneySupport {

  val sc: ScenarioConfig = ScenarioConfig.fromEnv()

  val objectMapper: ObjectMapper = ObjectMapper()
    .registerKotlinModule()
    .registerModule(JavaTimeModule())
    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)

  val shortPause: Duration = Duration.ofSeconds(1)
  val longPause: Duration = Duration.ofSeconds(2)

  /** The number of days the case admin UI looks back for overdue individual placement appointments */
  private const val INDIVIDUAL_PLACEMENTS_OVERDUE_DAYS = 45L

  /** Starts a journey: fresh form id and the dates the UI would derive from 'today' */
  fun startJourney(): ChainBuilder = CoreDsl.exec { session ->
    val today = LocalDate.now()
    session
      .set("formId", UUID.randomUUID().toString())
      .set("today", today.toString())
      .set("overdueFromDate", today.minusDays(INDIVIDUAL_PLACEMENTS_OVERDUE_DAYS).toString())
  }

  /** 'Attended - complied' */
  private const val ATTENDED_COMPLIED_OUTCOME_CODE = "ATTC"

  /**
   * A circular feeder over the rows of [file] whose session (project code and session date) falls in
   * [slice] of [slices]. Journeys that run together use different slices, so they never update the same
   * appointments. With the defaults (one slice) every row is used.
   */
  fun sessionFeeder(file: String, slice: Int = 0, slices: Int = 1) = CoreDsl.listFeeder(
    CoreDsl.csv(file).readRecords().filter {
      Math.floorMod("${it["projectCode"]}|${it["sessionDate"]}".hashCode(), slices) == slice
    },
  ).circular()

  /**
   * Builds an update that records the appointment as 'attended - complied', keeping its start and end
   * times, and with notes that change on every save.
   *
   * The notes are different on every save. The API skips an update that is logically identical to the
   * last one it sent, so without this many saves would never reach NDelius.
   *
   * The API only allows an attended outcome once the appointment has started, so the feeder data must use
   * appointments from today (after their start time) or earlier.
   */
  fun toUpdateAppointmentDto(appointment: AppointmentDto, supervisorOfficerCode: String? = null) = UpdateAppointmentDto(
    deliusId = appointment.id,
    deliusVersionToUpdate = appointment.version,
    date = appointment.date,
    startTime = appointment.startTime,
    endTime = appointment.endTime,
    contactOutcomeCode = ATTENDED_COMPLIED_OUTCOME_CODE,
    attendanceData = AttendanceDataDto(
      hiVisWorn = true,
      workedIntensively = true,
      workQuality = AppointmentWorkQualityDto.entries.toTypedArray().random(),
      behaviour = AppointmentBehaviourDto.entries.toTypedArray().random(),
    ),
    supervisorOfficerCode = supervisorOfficerCode ?: appointment.supervisorOfficerCode,
    notes = "Load test update ${OffsetDateTime.now()} ${UUID.randomUUID()}",
    alertActive = appointment.alertActive,
    sensitive = appointment.sensitive,
  )

  fun updateAppointmentJson(appointmentJson: String, supervisorOfficerCode: String? = null): String {
    val appointment = objectMapper.readValue(appointmentJson, AppointmentDto::class.java)
    return objectMapper.writeValueAsString(toUpdateAppointmentDto(appointment, supervisorOfficerCode))
  }

  // ---------------------------------------------------------------------------------------------
  // Common endpoints (used by both UIs)
  // ---------------------------------------------------------------------------------------------

  /** Offender summary used by most pages that show a person */
  fun getOffenderSummary(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Offender Summary")
      .get("/common/offenders/#{crn}/summary")
      .check(HttpDsl.status().`is`(200)),
  )

  /** Offender summary, saving the person's first UPW event number as `deliusEventNumber` */
  fun getOffenderSummaryWithEventNumber(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Offender Summary")
      .get("/common/offenders/#{crn}/summary")
      .check(HttpDsl.status().`is`(200))
      .check(CoreDsl.jsonPath("$.unpaidWorkDetails[0].eventNumber").optional().saveAs("deliusEventNumber")),
  )

  fun putForm(formType: String, bodyEl: String, requestName: String = "PUT Form"): ChainBuilder = CoreDsl.exec(
    HttpDsl.http(requestName)
      .put("/common/forms/$formType/#{formId}")
      .asJson()
      .body(CoreDsl.StringBody(bodyEl))
      .check(HttpDsl.status().`is`(200)),
  )

  fun getForm(formType: String): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Form")
      .get("/common/forms/$formType/#{formId}")
      .check(HttpDsl.status().`is`(200)),
  )

  fun getAdminContactOutcomes(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Contact Outcomes")
      .get("/common/references/contact-outcomes?group=AVAILABLE_TO_ADMIN")
      .check(HttpDsl.status().`is`(200)),
  )

  // ---------------------------------------------------------------------------------------------
  // Case admin UI pages
  // ---------------------------------------------------------------------------------------------

  /** Dashboard / any search page that renders the region dropdown */
  fun getAdminProviders(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Providers")
      .get("/admin/providers?username=${sc.caseAdminUsername}")
      .check(HttpDsl.status().`is`(200)),
  )

  fun getAdminTeams(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Teams")
      .get("/admin/providers/#{providerCode}/teams")
      .check(HttpDsl.status().`is`(200)),
  )

  fun getTeamSupervisors(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Team Supervisors")
      .get("/admin/providers/#{providerCode}/teams/#{teamCode}/supervisors")
      .check(HttpDsl.status().`is`(200)),
  )

  /** 'Choose project' page: team dropdown plus the projects for the chosen team */
  fun chooseProject(projectTypeGroup: String): ChainBuilder = getAdminTeams()
    .exec(
      HttpDsl.http("GET Team Projects ($projectTypeGroup)")
        .get("/admin/providers/#{providerCode}/teams/#{teamCode}/projects?projectTypeGroup=$projectTypeGroup")
        .check(HttpDsl.status().`is`(200)),
    )

  fun getProject(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Project Details")
      .get("/admin/projects/#{projectCode}")
      .check(HttpDsl.status().`is`(200)),
  )

  /** Group session search page: project types for the filter, regions/teams and the session results */
  fun searchGroupSessions(): ChainBuilder = getAdminProviders()
    .exec(
      HttpDsl.http("GET Project Types")
        .get("/common/references/project-types?group=GROUP")
        .check(HttpDsl.status().`is`(200)),
    )
    .exec(getAdminTeams())
    .pause(shortPause)
    .exec(
      HttpDsl.http("GET Group Sessions")
        .get("/admin/providers/#{providerCode}/teams/#{teamCode}/sessions?startDate=#{sessionDate}&endDate=#{sessionDate}&page=0&size=10")
        .check(HttpDsl.status().`is`(200)),
    )

  /** Group session page: the project plus the appointments on that date */
  fun viewGroupSession(): ChainBuilder = getProject()
    .exec(
      HttpDsl.http("GET Session Appointments")
        .get("/admin/appointments?projectCodes=#{projectCode}&fromDate=#{sessionDate}&toDate=#{sessionDate}")
        .check(HttpDsl.status().`is`(200))
        .check(CoreDsl.jsonPath("$.content[*].id").findAll().optional().saveAs("sessionAppointmentIds")),
    )

  /**
   * Appointment details page: the appointment, its project, the person and any evidence files.
   * Saves the appointment JSON plus the fields later steps need.
   */
  fun viewAppointmentAsAdmin(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Appointment Details")
      .get("/admin/projects/#{projectCode}/appointments/#{appointmentId}")
      .check(HttpDsl.status().`is`(200))
      .check(CoreDsl.bodyString().saveAs("appointmentJson"))
      .check(CoreDsl.jsonPath("$.offender.crn").saveAs("crn"))
      .check(CoreDsl.jsonPath("$.deliusEventNumber").saveAs("deliusEventNumber"))
      .check(CoreDsl.jsonPath("$.date").saveAs("appointmentDate"))
      .check(CoreDsl.jsonPath("$.communityPaybackId").optional().saveAs("communityPaybackId")),
  )
    .exitHereIfFailed()
    .exec(getProject())
    .exec(getOffenderSummary())
    .exec(getAppointmentDocuments())

  fun getAppointmentDocuments(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Appointment Documents")
      .get("/admin/appointments/#{appointmentId}/documents")
      .check(HttpDsl.status().`is`(200)),
  )

  /** Person page (upcoming appointments tab) plus the 'missing outcomes' count shown on it */
  fun viewPersonAppointments(): ChainBuilder = CoreDsl.exec(
    HttpDsl.http("GET Person Upcoming Appointments")
      .get(
        "/admin/appointments?crn=#{crn}&eventNumber=#{deliusEventNumber}" +
          "&projectTypeGroup=GROUP&projectTypeGroup=INDIVIDUAL&projectTypeGroup=INDUCTION&projectTypeGroup=OTHER_ETE" +
          "&fromDate=#{today}&page=0&size=10&sort=date,asc",
      )
      .check(HttpDsl.status().`is`(200)),
  )
    .exec(
      HttpDsl.http("GET Person Missing Outcomes")
        .get(
          "/admin/appointments?crn=#{crn}&eventNumber=#{deliusEventNumber}" +
            "&projectTypeGroup=GROUP&projectTypeGroup=INDIVIDUAL&projectTypeGroup=INDUCTION&projectTypeGroup=OTHER_ETE" +
            "&toDate=#{today}&outcomeCodes=NO_OUTCOME&sort=date,asc",
        )
        .check(HttpDsl.status().`is`(200)),
    )
}
