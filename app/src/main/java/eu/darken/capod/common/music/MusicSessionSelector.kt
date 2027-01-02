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

    sealed interface Choice {
        /** The index into the candidates. */
        data class Session(val index: Int) : Choice
        /** The favorite app has no session and has to be started. */
        data class Start(val packageName: String) : Choice
    }

    /**
     * Returns null when none of the [candidates] looks like a music app and there is no favorite.
     *
     * The system's own choice follows whichever app started audio last, which is the game as soon as it plays a sound
     * while the music is paused. Games are never picked here. A session that is neither from a known music app nor
     * describes what it plays might be a game that isn't declared as one, so it comes last.
     *
     * @param candidates in the priority order of the system
     * @param lastPackage the app the previous press went to
     * @param favorite the app that gets the press unless something else plays
     * @param isLastRecent the previous press was just now, so it is likely that this one is for the same app
     */
    fun select(
        candidates: List<Candidate>,
        lastPackage: String?,
        favorite: String? = null,
        isLastRecent: Boolean = false,
    ): Choice? {
        fun Candidate.isKnown() =
            isMusicApp || hasMetadata || packageName == lastPackage || packageName == favorite

        fun Candidate.beatsFavorite() =
            isKnown() && (isPlaying || isLastRecent && packageName == lastPackage)

        val best = candidates
            .withIndex()
            .filter { (_, it) -> !it.isGame || it.packageName == favorite }
            .maxWithOrNull(
                compareBy<IndexedValue<Candidate>> { (_, it) -> it.isKnown() }
                    .thenBy { (_, it) -> it.isPlaying }
                    .thenBy { (_, it) -> favorite != null && it.beatsFavorite() }
                    .thenBy { (_, it) -> it.packageName == favorite }
                    .thenBy { (_, it) -> it.packageName == lastPackage }
                    .thenBy { (_, it) -> it.isMusicApp }
                    .thenByDescending { it.index }
            )
        return when {
            favorite != null && best?.value?.packageName != favorite && best?.value?.beatsFavorite() != true ->
                Choice.Start(favorite)

            best != null -> Choice.Session(best.index)
            else -> null
        }
    }
}
