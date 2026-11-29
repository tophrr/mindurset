package com.mindurset.app.ui.safety

import com.mindurset.app.domain.model.OutreachEntryPoint
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.TrustedContactRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class CrisisContactViewModelTest {
    private val stored = mutableListOf<TrustedContact>()
    private val safetyEvents = mutableListOf<SafetyEvent>()

    @Test
    fun anEmptyContactListStartsInTheForm() {
        val viewModel = viewModel()

        assertNull(viewModel.state.value.contact)
        assertFalse("nothing to change yet", viewModel.state.value.editing)
        assertEquals("", viewModel.state.value.name)
    }

    @Test
    fun anExistingContactLoadsIntoTheSheet() {
        val viewModel = viewModel(listOf(contact(name = "Rani", phone = "081234567890")))

        assertEquals("Rani", viewModel.state.value.contact?.name)
        assertEquals("Rani", viewModel.state.value.name)
    }

    @Test
    fun savingStoresTheContactUnderTheSignedInPerson() {
        val viewModel = viewModel()
        viewModel.onNameChange("  Rani  ")
        viewModel.onPhoneChange(" 0812-3456-7890 ")

        viewModel.save()

        val saved = stored.single()
        assertEquals("Rani", saved.name)
        assertEquals("0812-3456-7890", saved.phone)
        assertEquals("u1", saved.userId)
        assertFalse(viewModel.state.value.invalid)
    }

    @Test
    fun aContactWithoutADialableNumberIsRefused() {
        listOf("Rani" to "", "Rani" to "12", "" to "081234567890").forEach { (name, phone) ->
            stored.clear()
            val viewModel = viewModel()
            viewModel.onNameChange(name)
            viewModel.onPhoneChange(phone)

            viewModel.save()

            assertTrue("$name/$phone should be refused", viewModel.state.value.invalid)
            assertTrue("$name/$phone was stored", stored.isEmpty())
        }
    }

    @Test
    fun editingPrefillsFromTheSavedContactAndCancelKeepsIt() {
        val viewModel = viewModel(listOf(contact(name = "Rani", phone = "081234567890")))

        viewModel.startEditing()
        assertTrue(viewModel.state.value.editing)
        assertEquals("Rani", viewModel.state.value.name)
        viewModel.onNameChange("Rani P")
        viewModel.cancelEditing()

        assertFalse(viewModel.state.value.editing)
        assertEquals("Rani", viewModel.state.value.contact?.name)
        assertEquals("081234567890", viewModel.state.value.phone)
    }

    @Test
    fun outreachDraftIsFullyReplaceableAndShareCarriesEditedText() {
        val original = "Hey, just checking in and wanted to share how my day is going."
        val edited = "Free for a quick walk later?"
        val viewModel = viewModel(listOf(contact(name = "Rani", phone = "081234567890")))

        viewModel.openOutreach(OutreachEntryPoint.HOME, original)
        assertEquals(original, viewModel.sharePayload())

        viewModel.onDraftMessageChange("")
        assertEquals("", viewModel.state.value.draftMessage)
        assertNull(viewModel.sharePayload())
        assertFalse(viewModel.state.value.canSendOutreach)

        viewModel.onDraftMessageChange(edited)
        val payload = viewModel.sharePayload()
        assertEquals(edited, payload)
        assertNotEquals(original, payload)
        assertFalse(payload.orEmpty().contains("checking in"))
        assertTrue(viewModel.state.value.canSendOutreach)
    }

    @Test
    fun copyFallbackProducesExactSameTextAsSharePayload() {
        val original = "Hey, I just finished a short reflection and wanted to tell you how it went."
        val edited = "Finished writing for today — want to catch up?"
        val viewModel = viewModel(listOf(contact(name = "Rani", phone = "081234567890")))

        viewModel.openOutreach(OutreachEntryPoint.REFRAME, original)
        assertEquals(viewModel.sharePayload(), viewModel.copyPayload())

        viewModel.onDraftMessageChange(edited)
        assertEquals(edited, viewModel.sharePayload())
        assertEquals(viewModel.sharePayload(), viewModel.copyPayload())

        viewModel.onShareFailed()
        assertTrue(viewModel.state.value.shareUnavailable)
        viewModel.onCopied()
        assertTrue(viewModel.state.value.copied)
        assertFalse(viewModel.state.value.shareUnavailable)

        viewModel.onDraftMessageChange("$edited!")
        assertFalse(viewModel.state.value.copied)
    }

    @Test
    fun outreachRecordsOneSafetyEventPerInvocationWithEntryPointAndNoContent() {
        val homePrefill = "Hey, just checking in and wanted to share how my day is going."
        val reframePrefill = "Hey, I just finished a short reflection and wanted to tell you how it went."
        val secretEditedDraft = "SECRET_PRIVATE_OUTREACH_MESSAGE_FOR_RANI"
        val secretName = "Rani Secret"
        val secretPhone = "081298765432"
        val viewModel = viewModel(listOf(contact(name = secretName, phone = secretPhone)))

        viewModel.openOutreach(OutreachEntryPoint.HOME, homePrefill)
        // Re-invoking before dismissing must not record a duplicate event.
        viewModel.openOutreach(OutreachEntryPoint.HOME, homePrefill)
        viewModel.onDraftMessageChange(secretEditedDraft)
        assertEquals(1, safetyEvents.size)

        viewModel.dismissOutreach()
        viewModel.openOutreach(OutreachEntryPoint.REFRAME, reframePrefill)
        assertEquals(2, safetyEvents.size)

        val homeEvent = safetyEvents[0]
        assertEquals(RiskLevel.L0, homeEvent.level)
        assertEquals(SafetyEvent.TRIGGER_OUTREACH_HOME, homeEvent.trigger)
        assertNull(homeEvent.patternId)
        assertEquals(1_700_000_000_000L, homeEvent.createdAt)
        assertEquals(1_700_000_000_000L + SafetyEvent.DEFAULT_RETENTION_MILLIS, homeEvent.retentionUntil)

        val reframeEvent = safetyEvents[1]
        assertEquals(RiskLevel.L0, reframeEvent.level)
        assertEquals(SafetyEvent.TRIGGER_OUTREACH_REFRAME, reframeEvent.trigger)
        assertNull(reframeEvent.patternId)

        val forbidden = listOf(
            homePrefill,
            reframePrefill,
            secretEditedDraft,
            secretName,
            secretPhone,
            "Rani",
            "0812",
            "checking in",
            "reflection",
        )
        safetyEvents.forEach { event ->
            val fields = listOf(event.id, event.userId, event.level.name, event.trigger, event.patternId.orEmpty())
            fields.forEach { fieldValue ->
                forbidden.forEach { leaked ->
                    assertFalse("safety event leaked '$leaked' in '$fieldValue'", fieldValue.contains(leaked))
                }
            }
        }
    }

    @Test
    fun outreachWithNoTrustedContactReportsEmptyStateWithoutThrowing() {
        val prefill = "Hey, just checking in and wanted to share how my day is going."
        val viewModel = viewModel(emptyList())

        viewModel.openOutreach(OutreachEntryPoint.HOME, prefill)

        assertNull(viewModel.state.value.contact)
        assertFalse(viewModel.state.value.hasContact)
        assertFalse(viewModel.state.value.canSendOutreach)
        assertTrue(viewModel.state.value.outreachOpen)
        assertEquals(prefill, viewModel.sharePayload())
        assertEquals(prefill, viewModel.copyPayload())
        assertEquals(1, safetyEvents.size)

        // Saving a contact in-sheet unlocks outreach while keeping the user's draft intact.
        viewModel.onDraftMessageChange("Edited before saving contact")
        viewModel.onNameChange("Rani")
        viewModel.onPhoneChange("081234567890")
        viewModel.save()

        assertTrue(viewModel.state.value.hasContact)
        assertTrue(viewModel.state.value.canSendOutreach)
        assertEquals("Edited before saving contact", viewModel.sharePayload())
    }

    @Test
    fun outreachStringsExistAndAreTranslatedInBothLocales() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        listOf(
            "strings_outreach.xml" to null,
            "strings_dashboard.xml" to setOf(
                "dashboard_outreach_title",
                "dashboard_outreach_body",
                "dashboard_outreach_cta",
            ),
            "strings_reframe.xml" to setOf("reframe_saved_outreach"),
        ).forEach { (filename, subset) ->
            val en = parseStrings(File(resDir, "values/$filename"))
            val id = parseStrings(File(resDir, "values-in/$filename"))
            val keys = subset ?: en.keys
            assertTrue("expected non-empty keys for $filename", keys.isNotEmpty())
            if (subset == null) {
                assertEquals("locale key mismatch in $filename", en.keys, id.keys)
            }
            keys.forEach { key ->
                val enVal = en[key].orEmpty().trim()
                val idVal = id[key].orEmpty().trim()
                assertTrue("blank EN string $key in $filename", enVal.isNotEmpty())
                assertTrue("blank ID string $key in $filename", idVal.isNotEmpty())
                assertNotEquals("ID string $key must differ from EN in $filename", enVal, idVal)
            }
        }
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        return buildMap {
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as Element
                put(element.getAttribute("name"), element.textContent)
            }
        }
    }

    private fun contact(name: String, phone: String) = TrustedContact(
        id = "contact-1",
        userId = "u1",
        name = name,
        phone = phone,
        relationship = null,
        createdAt = 1_700_000_000_000,
    )

    private fun viewModel(initial: List<TrustedContact> = emptyList()): CrisisContactViewModel = CrisisContactViewModel(
        repository = RecordingContactRepository(initial, stored),
        sessionStore = FixedSessionStore(SessionInfo(userId = "u1", email = "guest@local")),
        safetyRepository = RecordingSafetyEventRepository(safetyEvents),
        now = { 1_700_000_000_000 },
        newId = { "contact-new" },
        externalScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )
}

private class RecordingSafetyEventRepository(private val events: MutableList<SafetyEvent>) : SafetyRepository {
    override suspend fun record(event: SafetyEvent) {
        events += event
    }

    override suspend fun countSince(userId: String, since: Long): Int = events.count { it.createdAt >= since }

    override suspend fun all(userId: String): List<SafetyEvent> = events.toList()
}

private class RecordingContactRepository(
    initial: List<TrustedContact>,
    private val saved: MutableList<TrustedContact>,
) : TrustedContactRepository {
    private val rows = MutableStateFlow(initial)

    override fun observe(userId: String): Flow<List<TrustedContact>> = rows

    override suspend fun upsert(contact: TrustedContact) {
        saved += contact
        rows.value = rows.value.filterNot { it.id == contact.id } + contact
    }

    override suspend fun delete(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
}

private class FixedSessionStore(initial: SessionInfo?) : SessionStore {
    private val state = MutableStateFlow(initial)
    override val session: StateFlow<SessionInfo?> = state.asStateFlow()

    override suspend fun current(): SessionInfo? = state.value

    override suspend fun signIn(session: SessionInfo) {
        state.value = session
    }

    override suspend fun signOut() {
        state.value = null
    }
}
