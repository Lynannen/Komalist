package com.example.data.ai

import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MangaAiServiceParsingTest {

    private val sampleRec = Recommendation(
        id = "slot_0",
        slotIndex = 0L,
        title = "Frieren",
        mediaType = MediaType.ANIME.name,
        pitch = "Un fantasy malinconico sul valore del tempo.",
        genres = listOf("Fantasy", "Avventura")
    )

    @Test
    fun `parseDetailsFromJson parses wrapped or partial json safely`() {
        val raw = """
            ```json
            {
              "synopsis": "Dopo la sconfitta del Re Demone, l'elfa Frieren intraprende un nuovo viaggio per comprendere gli esseri umani.",
              "toneAndMood": "Malinconico, poetico e avventuroso",
              "genreTags": ["Fantasy", "Avventura", "Drammatico"]
            }
            ```
        """.trimIndent()

        val details = MangaAiService.parseDetailsFromJson(raw, sampleRec)
        assertTrue(details.synopsis.contains("Frieren"))
        assertEquals("Malinconico, poetico e avventuroso", details.toneAndMood)
        assertEquals(listOf("Fantasy", "Avventura", "Drammatico"), details.genreTags)
        assertEquals(sampleRec.pitch, details.whyWatchIt)
        assertTrue(details.suggestedQuestions.isNotEmpty())
    }

    @Test
    fun `parseDetailsFromLabeledText parses plain-text fallback cleanly`() {
        val plain = """
            TRAMA: Dopo aver salvato il mondo con il suo gruppo di eroi, la maga elfa Frieren scopre quanto sia breve la vita umana. Decide quindi di ripercorrere i luoghi del passato insieme a nuovi compagni.
            ATMOSFERA: Fantasy contemplativo con momenti d'azione brillanti.
            GENERI: Fantasy, Avventura, Slice of Life
            PERCHE: Ha una regia cinematografica e una colonna sonora indimenticabile.
            TENSIONE: Tono rilassato con combattimenti intensi ma mai horror.
            DOMANDE: È molto triste? | Ci sono tanti combattimenti? | È un isekai?
        """.trimIndent()

        val details = MangaAiService.parseDetailsFromLabeledText(plain, sampleRec)
        assertTrue(details.synopsis.contains("maga elfa Frieren"))
        assertTrue(details.toneAndMood.contains("contemplativo"))
        assertEquals(listOf("Fantasy", "Avventura", "Slice of Life"), details.genreTags)
        assertEquals(3, details.suggestedQuestions.size)
        assertEquals("È molto triste?", details.suggestedQuestions.first())
    }
}
