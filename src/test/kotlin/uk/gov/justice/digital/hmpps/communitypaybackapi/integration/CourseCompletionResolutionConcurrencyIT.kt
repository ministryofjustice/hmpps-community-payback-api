package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import com.github.tomakehurst.wiremock.client.WireMock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProject
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAndLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummaries
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionResolution
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.unallocated
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.validNoOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DatabasePurgeUtils
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import java.sql.Connection
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

/**
 * A test-owned row lock holds both HTTP requests at the same completion until PostgreSQL
 * confirms they are waiting. No appointment may be created while that lock is held.
 * After release, either request may win, but only one may create an appointment.
 * This forces overlap without sleeps, application spies, or assumptions about request order.
 */
class CourseCompletionResolutionConcurrencyIT : IntegrationTestBase() {

  @Autowired
  lateinit var eteCourseCompletionEventEntityRepository: EteCourseCompletionEventEntityRepository

  @Autowired
  lateinit var eteCourseCompletionEventResolutionRepository: EteCourseCompletionEventResolutionRepository

  @Autowired
  lateinit var appointmentEntityRepository: AppointmentEntityRepository

  @Autowired
  lateinit var databasePurgeUtils: DatabasePurgeUtils

  @Autowired
  lateinit var dataSource: DataSource

  @Autowired
  lateinit var jdbcTemplate: JdbcTemplate

  private companion object {
    const val CRN = "X12345"

    const val DELIUS_EVENT_NUMBER = 5

    const val PROJECT_CODE = "PRJ001"

    const val APPOINTMENT_ID = 12345L

    /**
     * Lock the completion selected by its UUID until the embedded test database transaction ends.
     * Return the PostgreSQL connection PID so the monitoring query can identify its waiters.
     */
    const val LOCK_COMPLETION_SQL = "SELECT pg_backend_pid() FROM ete_course_completion_events WHERE id = ? FOR UPDATE"

    /**
     * Count sessions blocked by the embedded test database transaction, using its connection PID
     * as the bound parameter. pg_stat_activity lists sessions, and pg_blocking_pids identifies
     * their blockers. Recursion follows both direct waiters and requests queued behind another
     * waiter, so both HTTP requests are counted even when only one waits directly on our connection.
     * Limit the search to the current database and use UNION to count each session once.
     */
    val COUNT_BLOCKED_REQUESTS_SQL = """
      WITH RECURSIVE blocked_requests AS (
        SELECT pid FROM pg_stat_activity
        WHERE datname = current_database() AND ? = ANY(pg_blocking_pids(pid))
        UNION
        SELECT activity.pid FROM pg_stat_activity activity
        JOIN blocked_requests blocked ON blocked.pid = ANY(pg_blocking_pids(activity.pid))
        WHERE activity.datname = current_database()
      )
      SELECT count(*) FROM blocked_requests
    """.trimIndent()
  }

  @BeforeEach
  fun setUp() {
    databasePurgeUtils.deleteAllEteData()
    val project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null)
    CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)
    CommunityPaybackAndDeliusMockServer.setupGetTeamSupervisorsResponse(
      forProject = project,
      supervisorSummaries = NDSupervisorSummaries(listOf(NDSupervisorSummary.unallocated())),
    )
    WireMock.stubFor(
      WireMock.delete(WireMock.urlPathMatching("/community-payback-and-delius/appointments/[0-9a-f-]{36}"))
        .willReturn(WireMock.aResponse().withStatus(404)),
    )
    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForCreateAppointment(
      crn = CRN,
      eventNumber = DELIUS_EVENT_NUMBER,
      project = project,
    )
    CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = 1)
  }

  @Test
  fun `rejects reuse by a different completion while allowing an identical retry`() {
    val project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null)
    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
      existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
        id = APPOINTMENT_ID,
        project = NDProjectAndLocation.valid().copy(code = PROJECT_CODE),
        date = LocalDate.now().minusDays(10),
        event = NDEvent.valid().copy(number = DELIUS_EVENT_NUMBER),
        case = NDCaseSummary.valid().copy(crn = CRN),
      ),
      username = "theusername",
      project = project,
    )
    CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(PROJECT_CODE, APPOINTMENT_ID)
    val completions = List(2) { eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx)) }
    val resolution = creditTimeResolution().let {
      it.copy(creditTimeDetails = it.creditTimeDetails!!.copy(appointmentIdToUpdate = APPOINTMENT_ID, date = LocalDate.now().minusDays(5)))
    }

    val responses = completions.map { completion -> postResolution(completion.id, resolution) }

    assertThat(responses.map { it.status }).containsExactly(204, 409)
    assertThat(responses.single { it.status == 409 }.body).contains("Appointment $APPOINTMENT_ID is already linked")
    assertThat(eteCourseCompletionEventResolutionRepository.count()).isEqualTo(1)
    assertThat(eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(APPOINTMENT_ID))).containsExactly(APPOINTMENT_ID)
    verifyAppointmentCreations(expectedCalls = 0)
    verifyAppointmentUpdates(expectedCalls = 1)

    // The same completion's identical retry must still be an idempotent success.
    val winningCompletion = completions[responses.indexOfFirst { it.status == 204 }]
    assertThat(postResolution(winningCompletion.id, resolution).status).isEqualTo(204)
    verifyAppointmentUpdates(expectedCalls = 1)
  }

  @Test
  fun `rejects an appointment linked as primary before any Delius writes`() {
    val existingCompletion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx))
    val linkedIds = listOf(APPOINTMENT_ID)
    eteCourseCompletionEventResolutionRepository.saveAndFlush(
      EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
        eteCourseCompletionEvent = existingCompletion,
        resolution = EteCourseCompletionResolution.CREDIT_TIME,
        deliusAppointmentId = linkedIds.first(),
        deliusAppointmentIds = linkedIds,
      ),
    )
    val completion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx))
    val resolution = creditTimeResolution().let {
      it.copy(creditTimeDetails = it.creditTimeDetails!!.copy(appointmentIdToUpdate = APPOINTMENT_ID, minutesToCredit = 1500))
    }

    val response = postResolution(completion.id, resolution)

    assertThat(response.status).isEqualTo(409)
    assertThat(response.body).contains("Appointment $APPOINTMENT_ID is already linked")
    verifyAppointmentCreations(expectedCalls = 0)
    verifyAppointmentUpdates(expectedCalls = 0)
    assertThat(eteCourseCompletionEventResolutionRepository.count()).isEqualTo(1)
  }

  @Test
  fun `rejects an appointment linked as secondary before any Delius writes`() {
    val existingCompletion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx))
    val linkedIds = listOf(111L, APPOINTMENT_ID)
    eteCourseCompletionEventResolutionRepository.saveAndFlush(
      EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
        eteCourseCompletionEvent = existingCompletion,
        resolution = EteCourseCompletionResolution.CREDIT_TIME,
        deliusAppointmentId = linkedIds.first(),
        deliusAppointmentIds = linkedIds,
      ),
    )
    val completion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx))
    val resolution = creditTimeResolution().let {
      it.copy(creditTimeDetails = it.creditTimeDetails!!.copy(appointmentIdToUpdate = APPOINTMENT_ID, minutesToCredit = 1500))
    }

    val response = postResolution(completion.id, resolution)

    assertThat(response.status).isEqualTo(409)
    assertThat(response.body).contains("Appointment $APPOINTMENT_ID is already linked")
    verifyAppointmentCreations(expectedCalls = 0)
    verifyAppointmentUpdates(expectedCalls = 0)
    assertThat(eteCourseCompletionEventResolutionRepository.count()).isEqualTo(1)
  }

  @Test
  fun `concurrent identical resolutions should both succeed and create only one Delius appointment`() {
    val responses = resolveConcurrently(competingMinutesToCredit = 90)

    assertThat(responses.map { it.status }).containsExactly(204, 204)
  }

  @Test
  fun `concurrent differing resolutions should reject the competing request without creating another Delius appointment`() {
    val responses = resolveConcurrently(competingMinutesToCredit = 91)

    assertThat(responses.map { it.status }).containsExactlyInAnyOrder(204, 400)
    val rejectedResponse = responses.single { it.status == 400 }
    assertThat(rejectedResponse.body).contains("A resolution has already been defined for this course completion record")
  }

  // Bridge JUnit to coroutines: block the test thread until this scope and all its child coroutines finish.
  private fun resolveConcurrently(competingMinutesToCredit: Long): List<ResolutionResponse> = runBlocking {
    val completion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.valid(ctx))
    val firstResolution = creditTimeResolution()
    val competingResolution = firstResolution.copy(
      creditTimeDetails = firstResolution.creditTimeDetails!!.copy(minutesToCredit = competingMinutesToCredit),
    )

    val responses = resolveWithCompletionLock(completion.id, listOf(firstResolution, competingResolution))

    verifyAppointmentCreations(expectedCalls = 1)
    val savedResolution = eteCourseCompletionEventEntityRepository.findByIdOrNull(completion.id)!!.resolution!!
    val winningMinutesToCredit = if (responses.first().status == 204) 90L else competingMinutesToCredit
    assertThat(savedResolution.minutesCredited).isEqualTo(winningMinutesToCredit)
    assertThat(eteCourseCompletionEventResolutionRepository.count()).isEqualTo(1)
    assertThat(appointmentEntityRepository.count()).isEqualTo(1)
    assertThat(appointmentEntityRepository.findByDeliusId(savedResolution.deliusAppointmentId!!)).isNotNull()
    responses
  }

  /**
   * Borrow an embedded test database connection and disable auto-commit so its completion row
   * lock stays held while both HTTP requests start on IO workers. Wait until PostgreSQL confirms
   * both requests are blocked and check that neither has created an appointment, then commit
   * to release this transaction's lock and await both responses. Either request may win the
   * production lock after release. Always roll back on exit to release any remaining test lock
   * before the coroutine scope waits for its child requests; use returns the connection to the
   * pool even if an assertion fails. The HTTP calls and response wait both have bounded timeouts.
   */
  private suspend fun resolveWithCompletionLock(
    completionId: UUID,
    resolutions: List<CourseCompletionResolutionDto>,
  ): List<ResolutionResponse> = coroutineScope {
    dataSource.connection.use { connection ->
      connection.autoCommit = false
      try {
        val lockHolderPid = lockCompletion(connection, completionId)
        val requests = resolutions.map { resolution ->
          async(Dispatchers.IO) { postResolution(completionId, resolution) }
        }

        awaitBothRequestsBlockedBy(lockHolderPid)
        verifyAppointmentCreations(expectedCalls = 0)

        connection.commit()
        withTimeout(10_000) { requests.awaitAll() }
      } finally {
        connection.rollback()
      }
    }
  }

  private fun creditTimeResolution() = CourseCompletionResolutionDto.valid(ctx).copy(
    type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
    crn = CRN,
    creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
      date = LocalDate.of(2021, 1, 30),
      deliusEventNumber = DELIUS_EVENT_NUMBER,
      appointmentIdToUpdate = null,
      projectCode = PROJECT_CODE,
      minutesToCredit = 90,
    ),
  )

  private fun postResolution(completionId: UUID, resolution: CourseCompletionResolutionDto): ResolutionResponse {
    val response = webTestClient.mutate().responseTimeout(Duration.ofSeconds(30)).build()
      .post()
      .uri("/admin/course-completions/$completionId/resolution")
      .addAdminUiAuthHeader("theusername")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(resolution)
      .exchange()
      .expectBody()
      .returnResult()
    return ResolutionResponse(response.status.value(), response.responseBody?.let { String(it) }.orEmpty())
  }

  /**
   * Bind the completion UUID to the query's first parameter and acquire a FOR UPDATE row lock
   * using the supplied embedded test database connection, whose auto-commit is disabled by the
   * caller. Return that connection's PostgreSQL backend PID, an integer distinct from the
   * completion UUID, so the test can identify requests blocked by this transaction. Fail if
   * the completion does not exist. The statement and result set are closed automatically,
   * but the row lock remains held until the caller commits or rolls back the transaction.
   */
  private fun lockCompletion(connection: Connection, completionId: UUID): Int = connection.prepareStatement(
    LOCK_COMPLETION_SQL,
  ).use { statement ->
    statement.setObject(1, completionId)
    statement.executeQuery().use { result ->
      check(result.next()) { "Course completion not found: $completionId" }
      result.getInt(1)
    }
  }

  /**
   * Poll the embedded test database for up to ten seconds until both HTTP requests are waiting
   * behind the transaction identified by lockHolderPid. This is the PostgreSQL connection PID,
   * not the completion UUID. The query follows direct and indirect blockers, so it includes a
   * request queued behind the other waiter and excludes unrelated locks. Only return when the
   * count is two, proving both requests have reached the lock before the test releases it;
   * fail on timeout rather than relying on a fixed sleep or assuming the requests have started.
   */
  private fun awaitBothRequestsBlockedBy(lockHolderPid: Int) {
    await("both resolution requests waiting behind the test's row lock")
      .atMost(Duration.ofSeconds(10))
      .untilAsserted {
        val blockedRequests = jdbcTemplate.queryForObject(
          COUNT_BLOCKED_REQUESTS_SQL,
          Long::class.java,
          lockHolderPid,
        )
        assertThat(blockedRequests).isEqualTo(2L)
      }
  }

  private fun verifyAppointmentCreations(expectedCalls: Int) = CommunityPaybackAndDeliusMockServer.verifyPostAppointmentsRequestSimple(
    projectCode = PROJECT_CODE,
    totalExpectedCalls = expectedCalls,
  )

  private fun verifyAppointmentUpdates(expectedCalls: Int) = WireMock.verify(
    expectedCalls,
    WireMock.putRequestedFor(WireMock.urlPathEqualTo("/community-payback-and-delius/projects/$PROJECT_CODE/appointments/$APPOINTMENT_ID")),
  )

  private data class ResolutionResponse(val status: Int, val body: String)
}
