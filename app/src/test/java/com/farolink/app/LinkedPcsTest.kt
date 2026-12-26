package com.farolink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkedPcsTest {
    private val home = "a".repeat(64)
    private val lab = "b".repeat(64)

    @Test fun linkingASecondPcKeepsTheFirst() {
        val pcs = LinkedPcs.link(LinkedPcs.link(emptyList(), home, "k1"), lab, "k2")
        assertEquals(listOf(LinkedPc(home, "PC 1", "k1"), LinkedPc(lab, "PC 2", "k2")), pcs)
    }

    @Test fun linkingAKnownPcAgainKeepsItsName() {
        val pcs = LinkedPcs.rename(LinkedPcs.link(emptyList(), home, "old"), home, "Casa")
        assertEquals(listOf(LinkedPc(home, "Casa", "new")), LinkedPcs.link(pcs, home, "new"))
    }

    @Test fun forgettingOnePcKeepsTheOthersAndReusesOnlyFreeNames() {
        val pcs = LinkedPcs.forget(LinkedPcs.link(LinkedPcs.link(emptyList(), home, ""), lab, ""), home)
        assertEquals(listOf(lab), pcs.map { it.pin })
        assertEquals(listOf("PC 2", "PC 1"), LinkedPcs.link(pcs, home, "").map { it.name })
    }

    @Test fun theListSurvivesStorageWithAnyName() {
        val pcs = listOf(LinkedPc(home, "Oficina | María\nPiso 2", "a2V5"), LinkedPc(lab, "PC 2", ""))
        assertEquals(pcs, LinkedPcs.load(LinkedPcs.encode(pcs), null, null))
        assertTrue(LinkedPcs.load(LinkedPcs.encode(emptyList()), null, null).isEmpty())
    }

    @Test fun thePcOfAnOlderVersionIsKept() {
        assertEquals(listOf(LinkedPc(home, "PC 1", "key")), LinkedPcs.load(null, home, "key"))
        assertTrue(LinkedPcs.load(null, null, null).isEmpty())
    }

    /** An emptied list must not bring back a PC that the user forgot. */
    @Test fun theStoredListWinsOverTheOlderVersion() {
        assertTrue(LinkedPcs.load("", home, "key").isEmpty())
    }

    @Test fun damagedEntriesAreNotUsed() {
        val good = LinkedPcs.encode(listOf(LinkedPc(home, "Casa")))
        assertEquals(listOf(home), LinkedPcs.decode("basura\nzz|k|UEM=\n$lab|k|%%%\n$good\n$good").map { it.pin })
        assertTrue(LinkedPcs.load(null, "no-es-una-huella", null).isEmpty())
    }

    @Test fun renamingTrimsAndRejectsEmptyNames() {
        val pcs = listOf(LinkedPc(home, "Casa"))
        assertEquals("Casa", LinkedPcs.rename(pcs, home, "   ").single().name)
        assertEquals("Oficina", LinkedPcs.rename(pcs, home, " Oficina ").single().name)
        assertEquals(LinkedPcs.MAX_NAME, LinkedPcs.rename(pcs, home, "x".repeat(99)).single().name.length)
    }
}
