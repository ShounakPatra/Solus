package com.shounak.localmeshai.ai.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class SpanishPhonemizerTest {

    @Test
    fun `phonemizes common words and phrases to es-419 style IPA`() {
        assertEquals("ˈola", SpanishPhonemizer.phonemize("hola"))
        assertEquals("ɡɾˈasjas", SpanishPhonemizer.phonemize("gracias"))
        assertEquals("bwˈenos ðˈias", SpanishPhonemizer.phonemize("buenos días"))
        assertEquals("pˈero", SpanishPhonemizer.phonemize("perro"))
        assertEquals("pˈeɾo", SpanishPhonemizer.phonemize("pero"))
        assertEquals("kˈaɾo", SpanishPhonemizer.phonemize("caro"))
        assertEquals("kˈaro", SpanishPhonemizer.phonemize("carro"))
        assertEquals("ʝamˈaɾ", SpanishPhonemizer.phonemize("llamar"))
        assertEquals("nˈiɲo", SpanishPhonemizer.phonemize("niño"))
        assertEquals("tʃˈiko", SpanishPhonemizer.phonemize("chico"))
        assertEquals("xamˈas", SpanishPhonemizer.phonemize("jamás"))
        assertEquals("xeneɾˈal", SpanishPhonemizer.phonemize("general"))
        assertEquals("ɡitˈara", SpanishPhonemizer.phonemize("guitarra"))
        assertEquals("piŋɡwˈino", SpanishPhonemizer.phonemize("pingüino"))
        assertEquals("sjuðˈad", SpanishPhonemizer.phonemize("ciudad"))
        assertEquals("sapˈato", SpanishPhonemizer.phonemize("zapato"))
        assertEquals("kˈeso", SpanishPhonemizer.phonemize("queso"))
        assertEquals("aβlˈaɾ", SpanishPhonemizer.phonemize("hablar"))
        assertEquals("mˈexiko", SpanishPhonemizer.phonemize("México"))
        assertEquals("kwˈando", SpanishPhonemizer.phonemize("cuando"))
        assertEquals("bjˈen", SpanishPhonemizer.phonemize("bien"))
        assertEquals("tˈeŋɡo", SpanishPhonemizer.phonemize("tengo"))
        assertEquals("um bˈaŋko", SpanishPhonemizer.phonemize("un banco"))
        assertEquals("bejntisˈiŋko", SpanishPhonemizer.phonemize("25"))
        assertEquals("dˈos mˈil βejntisˈejs", SpanishPhonemizer.phonemize("2026"))
        assertEquals("kˈomo estˈas?", SpanishPhonemizer.phonemize("¿cómo estás?"))
        assertEquals("ˈola, mˈundo.", SpanishPhonemizer.phonemize("hola, mundo."))
        assertEquals("sˈeɾo", SpanishPhonemizer.phonemize("0"))
        assertEquals("mˈil", SpanishPhonemizer.phonemize("1000"))
    }

    @Test
    fun `stress follows written accent, then penultimate or last syllable rules`() {
        assertEquals("kantˈo", SpanishPhonemizer.phonemize("cantó"))
        assertEquals("kˈanto", SpanishPhonemizer.phonemize("canto"))
        assertEquals("kˈantan", SpanishPhonemizer.phonemize("cantan"))
        assertEquals("sjuðˈad", SpanishPhonemizer.phonemize("ciudad"))
    }

    @Test
    fun `function words stay unstressed and punctuation is kept as its own token`() {
        assertEquals("el pˈero", SpanishPhonemizer.phonemize("el perro"))
        assertEquals("de la kˈasa", SpanishPhonemizer.phonemize("de la casa"))
        assertEquals("i ʝˈo", SpanishPhonemizer.phonemize("y yo"))
        assertEquals("ˈola, kˈe tˈal?", SpanishPhonemizer.phonemize("hola, ¿qué tal?"))
        assertEquals("sˈi, seɲˈoɾ!", SpanishPhonemizer.phonemize("sí, señor!"))
    }

    @Test
    fun `numbers are spelled out in Spanish`() {
        assertEquals("cero", SpanishPhonemizer.numberToWords(0))
        assertEquals("dieciséis", SpanishPhonemizer.numberToWords(16))
        assertEquals("veintiuno", SpanishPhonemizer.numberToWords(21))
        assertEquals("cien", SpanishPhonemizer.numberToWords(100))
        assertEquals("ciento uno", SpanishPhonemizer.numberToWords(101))
        assertEquals("mil", SpanishPhonemizer.numberToWords(1000))
        assertEquals("dos mil veintiséis", SpanishPhonemizer.numberToWords(2026))
        assertEquals("novecientos noventa y nueve mil novecientos noventa y nueve", SpanishPhonemizer.numberToWords(999999))
    }

    @Test
    fun `symbols and digits in running text are expanded before phonemizing`() {
        assertEquals("siŋkwˈenta poɾ sjˈento", SpanishPhonemizer.phonemize("50%"))
        assertEquals("sˈol i lˈuna", SpanishPhonemizer.phonemize("sol & luna"))
    }
}
