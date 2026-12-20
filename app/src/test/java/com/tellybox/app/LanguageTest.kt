package com.tellybox.app

import com.tellybox.app.data.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageTest {
    @Test fun tagsThatCountAsEnglish() {
        listOf("EN - Inception", "|EN| Heat", "[EN] Gladiator", "EN: Up", "EN| Up", "Frozen 4K-EN", "(EN) Alien", "EN",
            "Heat ENG", "ENG - Alien", "|ENG| Up", "English Movies", "ENGLISH | Drama", "Films (english)")
            .forEach { assertTrue(it, Language.isEnglish(it)) }
    }

    @Test fun textThatIsNotEnglish() {
        listOf("THE END OF THE TOUR", "Amélie", "Le Samouraï", "FR - Les Misérables", "Golden Eye", "en - lowercase",
            "OPEN WATER", "ENGINE ROOM", "ENGLAND v WALES", "eng - lowercase", "Englishman in New York")
            .forEach { assertFalse(it, Language.isEnglish(it)) }
    }

    @Test fun categoryCanMakeAMovieEnglish() {
        assertTrue(Language.isEnglish("Die Hard", "EN | Action"))
        assertFalse(Language.isEnglish("Die Hard", "FR | Action"))
        assertFalse(Language.isEnglish("Die Hard", null))
    }

    @Test fun cleanTitleStripsLeadingTag() {
        assertEquals("Inception", Language.cleanTitle("EN - Inception"))
        assertEquals("Heat", Language.cleanTitle("|EN| Heat"))
        assertEquals("Gladiator", Language.cleanTitle("[EN] Gladiator"))
        assertEquals("THE END OF THE TOUR", Language.cleanTitle("THE END OF THE TOUR"))
        assertEquals("Frozen 4K-EN", Language.cleanTitle("Frozen 4K-EN"))
        assertEquals("Alien", Language.cleanTitle("ENG - Alien"))
        assertEquals("Up", Language.cleanTitle("|ENG| Up"))
    }
}
