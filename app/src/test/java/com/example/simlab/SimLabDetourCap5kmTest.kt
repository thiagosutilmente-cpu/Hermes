package com.example.simlab

/** Laboratório com o teto de 5 km DENTRO do motor (tabela medida com o portão composto). */
class SimLabDetourCap5kmTest : SimLabExactRouteMatrixTest() {
    override val detourCapKm: Double? = 5.0
    override val expectedExactTotals: IntArray? = intArrayOf(20, 2, 0, 18)
    override val expectedExactDelayMin: Double? = 4.49
}
