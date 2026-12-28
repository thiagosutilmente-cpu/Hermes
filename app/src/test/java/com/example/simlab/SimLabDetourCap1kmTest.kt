package com.example.simlab

/** Laboratório com o teto de 1 km DENTRO do motor (tabela medida com o portão composto). */
class SimLabDetourCap1kmTest : SimLabExactRouteMatrixTest() {
    override val detourCapKm: Double? = 1.0
    override val expectedExactTotals: IntArray? = intArrayOf(5, 2, 0, 3)
    override val expectedExactDelayMin: Double? = 0.0
}
