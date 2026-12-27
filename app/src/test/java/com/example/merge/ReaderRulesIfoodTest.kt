package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regras remotas do iFood (build 3.2.6): a seed ifoodlist-v1 parseia para
 * EXATAMENTE a regra embutida; o codec rejeita documento do iFood com
 * carimbo de outro app (e vice-versa); a fachada do iFood nunca instala
 * regra da 99, e o kill switch devolve a embutida. Mesmo padrão do
 * ReaderRulesTest da 99.
 */
class ReaderRulesIfoodTest {

    @Test
    fun seedParsesToExactlyTheBuiltin() {
        val parsed = ReaderRulesCodec.parse(ReaderRules.SEED_JSON_IFOOD, expectedApp = "ifood")
        assertEquals(ReaderRules.builtinIfood(), parsed)
        assertEquals("ifood", parsed!!.app)
        assertEquals(ReaderRules.BUILTIN_VERSION_IFOOD, parsed.version)
        assertEquals("ifoodlist-v1", parsed.version)
        assertFalse(parsed.revoked)
    }

    @Test
    fun seedIsRejectedForTheOtherApp() {
        // Documento do iFood validado como se fosse da 99: rejeitado.
        assertNull(ReaderRulesCodec.parse(ReaderRules.SEED_JSON_IFOOD, expectedApp = "99"))
        // E a seed da 99 validada como iFood: rejeitada.
        assertNull(ReaderRulesCodec.parse(ReaderRules.SEED_JSON, expectedApp = "ifood"))
    }

    @Test
    fun wrongAppStampIsRejected() {
        val wrongApp = ReaderRules.SEED_JSON_IFOOD.replace(
            "\"app\": \"ifood\"", "\"app\": \"99\""
        )
        assertNull(ReaderRulesCodec.parse(wrongApp, expectedApp = "ifood"))
    }

    @Test
    fun versionFormatOfAnotherAppIsRejected() {
        // Versão no formato da 99 dentro do documento do iFood: rejeitada.
        val wrongVersion = ReaderRules.SEED_JSON_IFOOD.replace("ifoodlist-v1", "list99-v1")
        assertNull(ReaderRulesCodec.parse(wrongVersion, expectedApp = "ifood"))
        // E o contrário: formato do iFood no documento da 99.
        val wrongVersion99 = ReaderRules.SEED_JSON.replace("list99-v1", "ifoodlist-v1")
        assertNull(ReaderRulesCodec.parse(wrongVersion99, expectedApp = "99"))
    }

    @Test
    fun unknownFieldIsRejected() {
        val extra = ReaderRules.SEED_JSON_IFOOD.replace(
            "\"revoked\": false", "\"revoked\": false, \"extra\": 1"
        )
        assertNull(ReaderRulesCodec.parse(extra, expectedApp = "ifood"))
    }

    @Test
    fun brokenPatternIsRejected() {
        val broken = ReaderRules.SEED_JSON_IFOOD.replace("(?:km|quilometros)", "(?:km|quilometros")
        assertNull(ReaderRulesCodec.parse(broken, expectedApp = "ifood"))
    }

    @Test
    fun facadeRefusesOtherAppAndRevokedRules() {
        ListScreenReadIfood.useBuiltin()
        try {
            assertEquals("ifoodlist-v1", ListScreenReadIfood.activeRulesVersion())
            assertEquals(ListScreenFacade.Source.BUILTIN, ListScreenReadIfood.source)
            // Regra da 99 na fachada do iFood: recusa.
            assertFalse(ListScreenReadIfood.installRemote(ReaderRules.builtin99()))
            assertEquals("ifoodlist-v1", ListScreenReadIfood.activeRulesVersion())
            assertEquals(ListScreenFacade.Source.BUILTIN, ListScreenReadIfood.source)
            // Regra do iFood revogada: recusa (kill switch é do servidor, não da fachada).
            val revoked = ReaderRulesCodec.parse(
                ReaderRules.SEED_JSON_IFOOD.replace("\"revoked\": false", "\"revoked\": true"),
                expectedApp = "ifood"
            )!!
            assertTrue(revoked.revoked)
            assertFalse(ListScreenReadIfood.installRemote(revoked))
            assertEquals(ListScreenFacade.Source.BUILTIN, ListScreenReadIfood.source)
        } finally {
            ListScreenReadIfood.useBuiltin()
        }
    }

    @Test
    fun facadeInstallsRemoteAndKillSwitchReturnsToBuiltin() {
        ListScreenReadIfood.useBuiltin()
        try {
            val remote = ReaderRulesCodec.parse(
                ReaderRules.SEED_JSON_IFOOD.replace("ifoodlist-v1", "ifoodlist-v2")
                    .replace("escolher rota", "pegar rota"),
                expectedApp = "ifood"
            )!!
            assertTrue(ListScreenReadIfood.installRemote(remote))
            assertEquals("ifoodlist-v2", ListScreenReadIfood.activeRulesVersion())
            assertEquals(ListScreenFacade.Source.REMOTE, ListScreenReadIfood.source)
            ListScreenReadIfood.useBuiltin()
            assertEquals("ifoodlist-v1", ListScreenReadIfood.activeRulesVersion())
            assertEquals(ListScreenFacade.Source.BUILTIN, ListScreenReadIfood.source)
        } finally {
            ListScreenReadIfood.useBuiltin()
        }
    }

    @Test
    fun codecRejectsOversizedIfoodDoc() {
        val huge = ReaderRules.SEED_JSON_IFOOD.replace(
            "escolher rota", "escolher rota " + "x".repeat(ReaderRulesCodec.MAX_DOC_CHARS)
        )
        assertNull(ReaderRulesCodec.parse(huge, expectedApp = "ifood"))
    }
}
