package eu.darken.capod.common.music

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import testhelpers.BaseTest

class MusicSessionSelectorTest : BaseTest() {

    private fun candidate(
        packageName: String,
        isPlaying: Boolean = false,
        isGame: Boolean = false,
        isMusicApp: Boolean = false,
        hasMetadata: Boolean = false,
    ) = MusicSessionSelector.Candidate(packageName, isPlaying, isGame, isMusicApp, hasMetadata)

    private val game = candidate("game", isPlaying = true, isGame = true, hasMetadata = true)
    private val pausedMusic = candidate("music", isMusicApp = true, hasMetadata = true)

    @Test
    fun `paused music wins over a playing game`() {
        MusicSessionSelector.select(listOf(game, pausedMusic), lastPackage = null) shouldBe 1
    }

    @Test
    fun `paused music wins over a playing app that might be an undeclared game`() {
        val unknown = candidate("unknown", isPlaying = true)
        MusicSessionSelector.select(listOf(unknown, pausedMusic), lastPackage = null) shouldBe 1
        MusicSessionSelector.select(listOf(unknown), lastPackage = null) shouldBe 0
    }

    @Test
    fun `playing media wins over the paused app of the previous press`() {
        val video = candidate("video", isPlaying = true, hasMetadata = true)
        MusicSessionSelector.select(listOf(pausedMusic, video), lastPackage = "music") shouldBe 1
    }

    @Test
    fun `among paused apps the previous one wins, then music apps, then the system order`() {
        val video = candidate("video", hasMetadata = true)
        val music2 = pausedMusic.copy(packageName = "music2")
        MusicSessionSelector.select(listOf(pausedMusic, music2), lastPackage = "music2") shouldBe 1
        MusicSessionSelector.select(listOf(video, pausedMusic), lastPackage = null) shouldBe 1
        MusicSessionSelector.select(listOf(pausedMusic, music2), lastPackage = null) shouldBe 0
    }

    @Test
    fun `nothing is selected without a music app`() {
        MusicSessionSelector.select(emptyList(), lastPackage = "music") shouldBe null
        MusicSessionSelector.select(listOf(game), lastPackage = "game") shouldBe null
    }
}
