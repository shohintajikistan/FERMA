package com.shohin.ferma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieCommandParserTest {
    @Test fun detectsFilmRequest() {
        val command = MovieCommandParser.parse("Найди фильм про дружбу")
        assertEquals(ContentType.FILM, command.contentType)
    }

    @Test fun detectsSeriesRequest() {
        val command = MovieCommandParser.parse("Найди сериал про молодёжь")
        assertEquals(ContentType.SERIES, command.contentType)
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
        assertEquals(false, LegalFilmCopySearch.isReusableLicense("https://evil.example/creativecommons.org/publicdomain/zero/1.0/"))
    }
}

class SubtitleAndAdMatchingTest {
    @Test fun parsesTimedSrtSubtitles() {
        val cues = parseSrt("1\n00:00:01,000 --> 00:00:02,500\nПривет, мир!\n\n2\n00:00:03,000 --> 00:00:04,000\nДо встречи")
        assertEquals(2, cues.size)
        assertEquals(1_000L, cues[0].startMs)
        assertEquals(2_500L, cues[0].endMs)
        assertEquals("Привет, мир!", cues[0].text)
    }

    @Test fun matchesAdOnlyWhenSubtitleTextSharesMeaningfulTerms() {
        val cues = listOf(SubtitleCue(0L, 3_000L, "Попробуй горячий кофе сегодня"))
        assertTrue(SceneHighlightAnalyzer.isAdRelevant("кофе", cues, 0L, 2_000L))
        assertEquals(false, SceneHighlightAnalyzer.isAdRelevant("новый смартфон", cues, 0L, 2_000L))
    }
}
