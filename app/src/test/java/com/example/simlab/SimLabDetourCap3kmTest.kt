package com.example.simlab

/** Laboratório com o teto de 3 km DENTRO do motor (tabela medida com o portão composto). */
class SimLabDetourCap3kmTest : SimLabExactRouteMatrixTest() {
    override val detourCapKm: Double? = 3.0
    override val expectedExactTotals: IntArray? = intArrayOf(8, 2, 0, 6)
    override val expectedExactDelayMin: Double? = 4.49
}
