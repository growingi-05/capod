package eu.darken.capod.common.music

/** Picks the media session a press on the AirPods is meant for. */
object MusicSessionSelector {

    data class Candidate(
        val packageName: String,
        val isPlaying: Boolean,
        val isGame: Boolean,
        /** Declares itself as an audio app or offers a media browser. */
        val isMusicApp: Boolean,
        val hasMetadata: Boolean,
    )

    /**
     * Returns the index into [candidates], or null when none of them looks like a music app.
     *
     * The system's own choice follows whichever app started audio last, which is the game as soon as it plays a sound
     * while the music is paused. Games are never picked here. A session that is neither from a known music app nor
     * describes what it plays might be a game that isn't declared as one, so it comes last.
     *
     * @param candidates in the priority order of the system
     * @param lastPackage the app the previous press went to
     */
    fun select(candidates: List<Candidate>, lastPackage: String?): Int? = candidates
        .withIndex()
        .filter { (_, it) -> !it.isGame }
        .maxWithOrNull(
            compareBy<IndexedValue<Candidate>> { (_, it) ->
                it.isMusicApp || it.hasMetadata || it.packageName == lastPackage
            }
                .thenBy { (_, it) -> it.isPlaying }
                .thenBy { (_, it) -> it.packageName == lastPackage }
                .thenBy { (_, it) -> it.isMusicApp }
                .thenByDescending { it.index }
        )
        ?.index
}
