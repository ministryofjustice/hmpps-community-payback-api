package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.CapturingSlot
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tools.jackson.core.exc.UnexpectedEndOfInputException
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.FormKeyDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.FormCacheEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.FormCacheEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.FormCacheId
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.FormService
import java.util.Optional

@ExtendWith(MockKExtension::class)
class FormServiceTest {

  @RelaxedMockK
  lateinit var repository: FormCacheEntityRepository

  lateinit var service: FormService

  @BeforeEach
  fun setup() {
    service = FormService(repository, JsonMapper())
  }

  private val formType = "assessment"
  private val id = "12345"

  @Nested
  inner class FormGet {
    @Test
    fun `returns stored json when found`() {
      val json = """{"key":"value"}"""
      val entry = FormCacheEntity(
        formId = id,
        formType = formType,
        formData = json,
      )
      every { repository.findById(FormCacheId(id, formType)) } returns Optional.of(entry)

      val result = service.get(FormKeyDto(formType, id))

      assertThat(result).isEqualTo(json)
    }

    @Test
    fun `returns null when missing`() {
      every { repository.findById(FormCacheId(id, formType)) } returns Optional.empty()

      val result = service.get(FormKeyDto(formType, id))

      assertThat(result).isNull()
    }
  }

  @Nested
  inner class FormPut {

    @Test
    fun `create entry if it doesn't exist`() {
      every { repository.findById(FormCacheId(id, formType)) } returns Optional.empty()

      val slotEntity: CapturingSlot<FormCacheEntity> = slot()
      every { repository.save(capture(slotEntity)) } returnsArgument 0

      val json = """{"a":1}"""
      service.put(FormKeyDto(formType, id), json)

      val saved = slotEntity.captured
      assertThat(saved.formId).isEqualTo(id)
      assertThat(saved.formType).isEqualTo(formType)
      assertThat(saved.formData).isEqualTo(json)
    }

    @Test
    fun `update entry if it does exist`() {
      val existingEntry = FormCacheEntity(
        formId = id,
        formType = formType,
        formData = "{ }",
      )

      every { repository.findById(FormCacheId(id, formType)) } returns Optional.of(existingEntry)
      every { repository.save(existingEntry) } returnsArgument 0

      val updatedJson = """{"a":1}"""
      service.put(FormKeyDto(formType, id), updatedJson)

      verify { repository.save(existingEntry) }

      assertThat(existingEntry.formData).isEqualTo(updatedJson)
    }

    @Test
    fun `invalid json throws exception and doesnt save`() {
      val badJson = "{"

      assertThatThrownBy {
        service.put(FormKeyDto(formType, id), badJson)
      }.isInstanceOf(UnexpectedEndOfInputException::class.java)

      verify(exactly = 0) { repository.save(any()) }
    }
  }
}
