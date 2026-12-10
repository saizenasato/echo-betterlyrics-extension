package dev.brahmkshatriya.echo.extension.betterlyrics

import dev.brahmkshatriya.echo.common.models.Album
import dev.brahmkshatriya.echo.common.models.Artist
import dev.brahmkshatriya.echo.common.models.Track
import dev.brahmkshatriya.echo.extension.betterlyrics.match.TrackMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMatcherTest {

    private fun track(
        title: String,
        artists: List<String>,
        album: String? = null,
        duration: Long? = null
    ) = Track(
        id = "1",
        title = title,
        artists = artists.map { Artist(it, it) },
        album = album?.let { Album("1", it) },
        duration = duration
    )

    @Test
    fun `builds a query with all available metadata`() {
        val query = TrackMatcher.query(
            track(
                title = "Shape of You (feat. Guest)",
                artists = listOf("Ed Sheeran", "Guest"),
                album = "Divide",
                duration = 233_000
            )
        )

        assertEquals("Shape of You", query.song)
        assertEquals("Ed Sheeran", query.artist)
        assertEquals("Divide", query.album)
        assertEquals(233, query.durationSeconds)
        assertEquals(
            mapOf("s" to "Shape of You", "a" to "Ed Sheeran", "al" to "Divide", "d" to "233"),
            query.toParameters()
        )
    }

    @Test
    fun `keeps version tags so a different version does not match`() {
        val query = TrackMatcher.query(
            track("Yellow (Live at Glastonbury)", listOf("Coldplay"))
        )
        assertEquals("Yellow (Live at Glastonbury)", query.song)
    }

    @Test
    fun `omits unknown metadata`() {
        val query = TrackMatcher.query(track("Yellow", listOf("Coldplay")))
        assertNull(query.album)
        assertNull(query.durationSeconds)
        assertEquals(mapOf("s" to "Yellow", "a" to "Coldplay"), query.toParameters())
    }

    @Test
    fun `normalizes case accents and punctuation`() {
        assertEquals("beyonce halo", TrackMatcher.normalize("Beyoncé — Halo"))
        assertEquals("don't stop me now", TrackMatcher.normalize("Don’t Stop Me Now!"))
        assertEquals("yellow", TrackMatcher.normalize("  YELLOW "))
    }

    @Test
    fun `splits free text searches`() {
        assertEquals("Yellow" to "Coldplay", TrackMatcher.splitQuery("Coldplay - Yellow"))
        assertEquals("Title" to null, TrackMatcher.splitQuery("Title"))
    }

    @Test
    fun `only trusts a confident match`() {
        assertTrue(TrackMatcher.isConfident(null))
        assertTrue(TrackMatcher.isConfident(0.80))
        assertFalse(TrackMatcher.isConfident(0.05))
    }

    @Test
    fun `strips decorations only for the base title`() {
        assertEquals("Yellow", TrackMatcher.baseTitle("Yellow (Live)"))
        assertEquals("Yellow", TrackMatcher.baseTitle("Yellow"))
    }
}
