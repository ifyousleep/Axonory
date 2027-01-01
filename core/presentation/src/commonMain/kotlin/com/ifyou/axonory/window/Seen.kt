package com.ifyou.axonory.window

import com.ifyou.axonory.views.BoardResult

/** What a step has learned. Only the reducer below turns it into a new state. */
internal sealed interface Seen {
    class Entered(val vault: Opened, val others: List<Place>, val atNotes: Set<String>) : Seen

    data object Left : Seen

    /** A step has succeeded. Origin is the row that the window comes back from. */
    class Shown(val screen: Screen, val origin: String? = null, val revealed: String? = null, val stays: Boolean = false) : Seen

    /** Read again, the window stays where it is. */
    class Took(val screen: Screen) : Seen

    class Placed(val place: Place) : Seen

    /** The files have changed while nobody was waiting. */
    class Settled(val open: Boolean) : Seen

    class Accepted(val result: BoardResult) : Seen

    /** Null when it could not be told, then nothing changes. */
    class Drafted(val drafts: Set<String>?) : Seen

    /** Files is null when no folder is open, only below. */
    class Listed(val files: Listing?, val folders: Map<String, Listing>) : Seen

    class Offered(val offer: FileOffer?) : Seen
    class Progress(val reading: Reading?) : Seen

    class Expanded(val folder: String, val open: Boolean) : Seen

    data object Hidden : Seen

    class Tagged(val tag: String?) : Seen

    class Wanted(val column: Column?) : Seen

    class Told(val moved: Relocated?) : Seen

    class Captured(val id: String) : Seen

    class Changed(val altered: Altered) : Seen

    data object Quiet : Seen

    class Blamed(val blame: Blame?) : Seen

    class Preferred(val project: String, val notes: Boolean) : Seen

    data object Returned : Seen

    /** A new row of the open list. */
    class Added(val row: String) : Seen

    class Landed(val landing: Landing?) : Seen

    /** Null: the open text is edited, or there is none. */
    class Paged(val page: Details?) : Seen
}
