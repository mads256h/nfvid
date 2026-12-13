package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.NaturalOrder

/** One card of a library grid: a movie or series, or a movie collection. */
sealed interface LibraryEntry {
    /** Unique within a grid; also the focus key. */
    val key: String

    /** Sorts the grid. */
    val sortName: String

    data class Single(val folder: LibraryFolder) : LibraryEntry {
        override val key: String get() = folder.url.toString()
        override val sortName: String get() = folder.title
    }

    /** Two or more movies of [collection], in release order. */
    data class Group(val collection: MovieCollection, val folders: List<LibraryFolder>) : LibraryEntry {
        override val key: String get() = "collection:${collection.tmdbId ?: collection.name}"
        override val sortName: String get() = collection.name
    }

    companion object {
        /** Every folder as its own entry, in the given order. */
        fun singles(folders: List<LibraryFolder>): List<LibraryEntry> = folders.map(::Single)

        /**
         * [folders] with the movies of each collection that has at least two
         * of them collapsed into one [Group], sorted by name. [collectionOf]
         * and [yearOf] come from the loaded metadata.
         */
        fun grouped(
            folders: List<LibraryFolder>,
            collectionOf: (LibraryFolder) -> MovieCollection?,
            yearOf: (LibraryFolder) -> Int?,
        ): List<LibraryEntry> {
            // Same collection: by TMDB id when known, else by name.
            val byCollection = folders.groupBy { folder -> collectionOf(folder)?.let { it.tmdbId ?: it.name } }
            val entries = ArrayList<LibraryEntry>()
            for ((id, members) in byCollection) {
                if (id == null || members.size < 2) {
                    members.mapTo(entries, ::Single)
                } else {
                    val ordered = members.sortedWith(
                        compareBy<LibraryFolder> { yearOf(it) ?: Int.MAX_VALUE }.thenComparing({ it.title }, NaturalOrder),
                    )
                    entries += Group(collectionOf(members.first())!!, ordered)
                }
            }
            return entries.sortedWith(compareBy(NaturalOrder) { it.sortName })
        }
    }
}
