package co.ke.pharmatrack.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WordsTest {
    @Test fun counts() {
        assertEquals("1 product", Words.count(1, "product"))
        assertEquals("1,321 products", Words.count(1321, "product"))
        assertEquals("0 sales", Words.count(0, "sale"))
        assertEquals("2 boxes", Words.count(2, "box"))
        assertEquals("3 batches", Words.count(3, "batch"))
        assertEquals("4 pieces", Words.count(4, "piece"))
        assertEquals("2 days", Words.count(2, "day"))
        assertEquals("5 pharmacies", Words.count(5, "pharmacy"))
        assertEquals("2 ml", Words.count(2, "ml", "ml"))
        assertEquals("1 tablet", Words.qty(1, "tablet"))
        assertEquals("18 pieces", Words.qty(18, "piece"))
        assertEquals("30 ml", Words.qty(30, "ml"))
    }

    @Test fun strengthIsNotRepeated() {
        assertEquals("Paracetamol 500mg", Words.withStrength("Paracetamol", "500mg"))
        assertEquals("Aamoxclav-Denk 500/6.5 mg 16s", Words.withStrength("Aamoxclav-Denk 500/6.5 mg 16s", "500/6.5mg"))
        assertEquals("ACECLOFENAC (LYSODOL 100MG ) 30'S", Words.withStrength("ACECLOFENAC (LYSODOL 100MG ) 30'S", "100mg"))
        assertEquals("Metformin 500mg", Words.withStrength("Metformin 500mg", "500mg"))
        assertEquals("ORS Sachet", Words.withStrength("ORS Sachet", null))
        assertEquals("ORS Sachet", Words.withStrength("ORS Sachet", " "))
    }

    @Test fun dates() {
        val today = LocalDate.of(2026, 12, 8)
        assertEquals("Tue, 8 Dec 2026", Words.day(LocalDate.of(2026, 12, 8)))
        assertEquals("Tue, 8 Dec", Words.day(LocalDate.of(2026, 12, 8), today))
        assertEquals("Fri, 1 Jan 2027", Words.day("2027-01-01", today))
        assertEquals("Mar 2027", Words.month("2027-03"))
        assertEquals("Mar 2027", Words.month("2027-03-31"))
        assertEquals("not a date", Words.day("not a date"))
    }

    @Test fun shortMoney() {
        assertEquals("KES 150", Money.formatKESShort(15000))
        assertEquals("KES 1,250", Money.formatKESShort(125000))
        assertEquals("KES 1.50", Money.formatKESShort(150))
        assertEquals("KES 166.67", Money.formatKESShort(16667))
    }
}
