package com.example.simlab

/** Laboratório com o teto de 2 km DENTRO do motor (tabela medida com o portão composto). */
class SimLabDetourCap2kmTest : SimLabExactRouteMatrixTest() {
    override val detourCapKm: Double? = 2.0
    override val expectedExactTotals: IntArray? = intArrayOf(7, 2, 0, 5)
    override val expectedExactDelayMin: Double? = 4.49
}
