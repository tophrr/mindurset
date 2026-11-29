package com.mindurset.app.data.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CheckInRepositoryIntegrationTest {
    private lateinit var database: MindUrSetDatabase
    private lateinit var repository: CheckInRepositoryImpl

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                MindUrSetDatabase::class.java,
            ).allowMainThreadQueries().build()
        repository = CheckInRepositoryImpl(database.checkInDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun checkInWrittenThroughRepositoryReadsBackWithExactFieldsAndOnlyForThatUser() = runTest {
        val target =
            CheckIn(
                id = "ci-user-1",
                userId = "user-1",
                emotion = Emotion.ANXIOUS,
                intensity = 7,
                note = "Tight chest before presentation",
                createdAt = 1_700_000_123_456L,
            )
        val otherUser =
            CheckIn(
                id = "ci-user-2",
                userId = "user-2",
                emotion = Emotion.HAPPY,
                intensity = 9,
                note = "Another user's note",
                createdAt = 1_700_000_999_000L,
            )

        repository.insert(target)
        repository.insert(otherUser)

        val user1Entries = repository.observeAll("user-1").first()
        assertEquals(1, user1Entries.size)
        val stored = user1Entries.single()
        assertEquals("ci-user-1", stored.id)
        assertEquals("user-1", stored.userId)
        assertEquals(Emotion.ANXIOUS, stored.emotion)
        assertEquals(7, stored.intensity)
        assertEquals("Tight chest before presentation", stored.note)
        assertEquals(1_700_000_123_456L, stored.createdAt)

        val user2Entries = repository.observeAll("user-2").first()
        assertEquals(listOf("ci-user-2"), user2Entries.map { it.id })
    }
}
