package uk.sotsog.aglibrarian

import org.junit.Assert.assertEquals
import org.junit.Test
import uk.sotsog.aglibrarian.data.BookDetailsDto
import uk.sotsog.aglibrarian.data.MediaItemDto
import uk.sotsog.aglibrarian.ui.LibraryFilter

class LibraryFilterTest {
    private val sample = listOf(
        MediaItemDto(
            id = "1",
            title = "Der Schwarm",
            barcode = "9783596164530",
            ownerId = "u1",
            locationId = "loc1",
            tags = listOf("Thriller"),
            book = BookDetailsDto(authors = listOf("Frank Schätzing"), isbn13 = "9783596164530")
        ),
        MediaItemDto(
            id = "2",
            title = "Project Hail Mary",
            barcode = "9780593135204",
            ownerId = null,
            locationId = "loc2",
            tags = listOf("Sci-Fi"),
            book = BookDetailsDto(authors = listOf("Andy Weir"), isbn13 = "9780593135204")
        )
    )

    @Test
    fun findsDuplicatesRegardlessOfDashes() {
        val matches = LibraryFilter.findByBarcode(sample, "978-3-596-16453-0")
        assertEquals(1, matches.size)
        assertEquals("Der Schwarm", matches.first().title)
    }

    @Test
    fun filtersBySharedOwnerAndQuery() {
        val shared = LibraryFilter.filterItems(sample, query = "weir", ownerFilter = "shared", locationFilter = "")
        assertEquals(1, shared.size)
        assertEquals("Project Hail Mary", shared.first().title)
    }
}
