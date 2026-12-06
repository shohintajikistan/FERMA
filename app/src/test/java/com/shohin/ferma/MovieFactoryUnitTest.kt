package com.shohin.ferma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieCommandParserTest {
    @Test fun detectsFilmRequest() {
        val command = MovieCommandParser.parse("Найди фильм про дружбу")
        assertEquals(ContentType.FILM, command.type)
    }

    @Test fun detectsSeriesRequest() {
        val command = MovieCommandParser.parse("Найди сериал про молодёжь")
        assertEquals(ContentType.SERIES, command.type)
    }

    @Test fun detectsScienceFictionGenre() {
        val command = MovieCommandParser.parse("Найди фильм фантастика 2020")
        assertEquals("фантастика", command.genre)
        assertEquals(2020, command.year)
    }

    @Test fun rejectsBlankCommand() {
        try {
            MovieCommandParser.parse("   ")
            throw AssertionError("Blank command must be rejected")
        } catch (_: IllegalArgumentException) {
            assertTrue(true)
        }
    }
}

class ReusableLicensePolicyTest {
    @Test fun acceptsPublicDomainAndAttributionLicenses() {
        assertTrue(LegalFilmCopySearch.isReusableLicense("https://creativecommons.org/publicdomain/zero/1.0/"))
        assertTrue(LegalFilmCopySearch.isReusableLicense("https://creativecommons.org/licenses/by/4.0/"))
        assertTrue(LegalFilmCopySearch.isReusableLicense("https://creativecommons.org/licenses/by-sa/4.0/"))
    }

    @Test fun rejectsNonCommercialNoDerivativesAndUnknownLicenses() {
        assertEquals(false, LegalFilmCopySearch.isReusableLicense("https://creativecommons.org/licenses/by-nc/4.0/"))
        assertEquals(false, LegalFilmCopySearch.isReusableLicense("https://creativecommons.org/licenses/by-nd/4.0/"))
        assertEquals(false, LegalFilmCopySearch.isReusableLicense(""))
        assertEquals(false, LegalFilmCopySearch.isReusableLicense("All rights reserved"))
    }
}
