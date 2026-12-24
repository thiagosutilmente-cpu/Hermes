package com.example

import android.app.AppOpsManager
import org.junit.Assert.assertEquals
import org.junit.Test

class RestrictedSettingsGuideTest {
    private fun phase(sdk: Int, play: Boolean, acc: Boolean, op: Int?) =
        RestrictedSettingsGuide.decidePhase(sdk, play, acc, op)

    @Test fun acessibilidadeLigadaConclui() =
        assertEquals(RestrictedGuidePhase.DONE, phase(34, false, true, AppOpsManager.MODE_IGNORED))

    @Test fun android13ForaDaPlayBloqueadoMostraGuia() =
        assertEquals(RestrictedGuidePhase.NEED_ALLOW_RESTRICTED, phase(33, false, false, null))

    @Test fun appOpIgnoradoMostraGuiaMesmoDaPlay() =
        assertEquals(RestrictedGuidePhase.NEED_ALLOW_RESTRICTED, phase(34, true, false, AppOpsManager.MODE_IGNORED))

    @Test fun apos_liberarVaiParaLigarServico() =
        assertEquals(RestrictedGuidePhase.NEED_ENABLE_SERVICE, phase(34, false, false, AppOpsManager.MODE_ALLOWED))

    @Test fun androidAntigoNaoTemRestricao() =
        assertEquals(RestrictedGuidePhase.NEED_ENABLE_SERVICE, phase(32, false, false, null))

    @Test fun daPlaySemAppOpNaoBloqueia() =
        assertEquals(RestrictedGuidePhase.NEED_ENABLE_SERVICE, phase(34, true, false, null))
}
