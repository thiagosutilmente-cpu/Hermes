package com.example

import android.content.ContextWrapper
import com.example.merge.AddressResolver
import com.example.merge.GeoPoint
import org.junit.Assert.*
import org.junit.Test

/**
 * Correção 25/12 — ofertas SEM coordenadas na tela Mesclagens.
 *
 * Antes: `DeepOrderPoolMergingEngine.ingestPoolOffers` exigia `hasValidCoordinates()` na
 * entrada e descartava TODA oferta lida de cartão/lista (que nunca traz coordenada),
 * mesmo quando a tela trazia os endereços completos de coleta e entrega (99/iFood).
 * A tela Mesclagens nunca era alimentada pela resolução de endereços da Fase 1.
 *
 * Depois: oferta sem coordenadas mas com os DOIS endereços completos é resolvida pela
 * mesma resolução da Fase 1 (cache + Geocoder) e entra no pool já com coordenadas.
 * Sem endereço completo ou sem resolução, segue descartada — coordenada nunca é inventada.
 */
class PoolOfferAddressIngestionTest {

    private val pickupAddress = "Rua das Flores, 123 - Centro"
    private val dropoffAddress = "Rua Augusta, 1500 - Consolação"
    private val pickupPoint = GeoPoint(-23.5550, -46.6450)
    private val dropoffPoint = GeoPoint(-23.5800, -46.6700)

    private fun addressOnlyOffer() = ScreenPoolOffer(
        appName = "iFood",
        packageName = "br.com.ifood.driver",
        restaurantName = "Restaurante Bom Sabor",
        pickupAddress = pickupAddress,
        dropoffAddress = dropoffAddress,
        value = 18.0,
        distanceKm = 3.2
    )

    private val fakeResolver = AddressResolver { address ->
        when (address) {
            pickupAddress -> pickupPoint
            dropoffAddress -> dropoffPoint
            else -> null
        }
    }

    // ---------- ANTES: o portão antigo descartava a oferta ----------

    @Test fun offerReadFromScreenHasNoCoordinatesAndFailsTheOldGate() {
        val offer = addressOnlyOffer()
        // É exatamente por isto que ela sumia: o filtro da ingestão exigia coordenadas.
        assertFalse(offer.hasValidCoordinates())
    }

    // ---------- DEPOIS: resolvida pelos endereços, passa no mesmo portão ----------

    @Test fun offerWithFullAddressesIsResolvedAndPassesThePoolGate() {
        val resolved = PoolOfferCoordinateResolver.resolve(addressOnlyOffer(), fakeResolver)
        assertNotNull(resolved)
        resolved!!
        assertTrue(resolved.hasValidCoordinates())
        assertEquals(pickupPoint.lat, resolved.pickupLat, 0.0)
        assertEquals(pickupPoint.lng, resolved.pickupLng, 0.0)
        assertEquals(dropoffPoint.lat, resolved.dropoffLat, 0.0)
        assertEquals(dropoffPoint.lng, resolved.dropoffLng, 0.0)
        // O resto da oferta não muda: valor, distância, endereços e restaurante intactos.
        assertEquals(18.0, resolved.value, 0.0)
        assertEquals(3.2, resolved.distanceKm, 0.0)
        assertEquals(pickupAddress, resolved.pickupAddress)
        assertEquals(dropoffAddress, resolved.dropoffAddress)
        assertEquals("Restaurante Bom Sabor", resolved.restaurantName)
    }

    @Test fun offerWithCoordinatesPassesUnchangedAndResolverIsNotConsulted() {
        var calls = 0
        val counting = AddressResolver { calls++; null }
        val offer = addressOnlyOffer().copy(
            pickupLat = pickupPoint.lat, pickupLng = pickupPoint.lng,
            dropoffLat = dropoffPoint.lat, dropoffLng = dropoffPoint.lng
        )
        val resolved = PoolOfferCoordinateResolver.resolve(offer, counting)
        assertEquals(offer, resolved)
        assertEquals(0, calls)
    }

    // ---------- Quem NÃO tem endereço completo continua fora (nada de inventar ponto) ----------

    @Test fun restaurantNameAsPickupIsNotAnAddressAndStaysDiscarded() {
        // É o que o leitor de cartões entrega hoje como "pickup": nome do restaurante.
        val offer = addressOnlyOffer().copy(pickupAddress = "Restaurante Bom Sabor")
        assertNull(PoolOfferCoordinateResolver.resolve(offer, fakeResolver))
    }

    @Test fun notificationPlaceholderDropoffStaysDiscarded() {
        // Oferta de notificação: destino é o placeholder "Destino Push", não endereço.
        val offer = addressOnlyOffer().copy(dropoffAddress = "Destino Push")
        assertNull(PoolOfferCoordinateResolver.resolve(offer, fakeResolver))
    }

    @Test fun addressWithoutNumberStaysDiscarded() {
        val offer = addressOnlyOffer().copy(dropoffAddress = "Rua Augusta - Consolação")
        assertNull(PoolOfferCoordinateResolver.resolve(offer, fakeResolver))
    }

    @Test fun unresolvedAddressStaysDiscarded() {
        val nothingResolves = AddressResolver { null }
        assertNull(PoolOfferCoordinateResolver.resolve(addressOnlyOffer(), nothingResolves))
        val onlyPickupResolves = AddressResolver { a -> if (a == pickupAddress) pickupPoint else null }
        assertNull(PoolOfferCoordinateResolver.resolve(addressOnlyOffer(), onlyPickupResolves))
    }

    @Test fun zeroZeroPointFromResolverStaysDiscarded() {
        val zero = AddressResolver { GeoPoint(0.0, 0.0) }
        assertNull(PoolOfferCoordinateResolver.resolve(addressOnlyOffer(), zero))
    }

    // ---------- Integração: ingestão de verdade alimenta o pool da tela Mesclagens ----------

    /** Contexto mínimo de JVM: devolve a si mesmo como applicationContext (o motor só o guarda). */
    private val fakeContext = object : ContextWrapper(null) {
        override fun getApplicationContext(): android.content.Context = this
    }

    private fun waitForPool(
        engine: DeepOrderPoolMergingEngine,
        timeoutMs: Long,
        cond: (List<ScreenPoolOffer>) -> Boolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond(engine.scannedPoolOffers.value)) return true
            Thread.sleep(50)
        }
        return cond(engine.scannedPoolOffers.value)
    }

    @Test fun addressOnlyOfferReachesThePoolAndUnresolvedOneDoesNot() {
        val engine = DeepOrderPoolMergingEngine.getInstance(fakeContext)
        try {
            engine.clearPool()

            // Sem resolução (geocodificador sem resposta): a oferta NÃO entra — como antes.
            engine.addressResolverOverride = AddressResolver { null }
            engine.ingestPoolOffers("iFood", listOf(addressOnlyOffer()))
            assertFalse(
                "oferta sem resolução não pode entrar no pool",
                waitForPool(engine, 900) { it.isNotEmpty() }
            )

            // Com a resolução da Fase 1 respondendo: a MESMA oferta aparece no pool
            // (é a lista que a tela Mesclagens exibe), já com coordenadas.
            engine.addressResolverOverride = fakeResolver
            engine.ingestPoolOffers("iFood", listOf(addressOnlyOffer()))
            assertTrue(
                "oferta resolvida pelos endereços deve aparecer no pool",
                waitForPool(engine, 5_000) { it.size == 1 }
            )
            val pooled = engine.scannedPoolOffers.value.single()
            assertTrue(pooled.hasValidCoordinates())
            assertEquals(pickupPoint.lat, pooled.pickupLat, 0.0)
            assertEquals(dropoffPoint.lng, pooled.dropoffLng, 0.0)
        } finally {
            engine.addressResolverOverride = null
            engine.clearPool()
        }
    }

    @Test fun offerWithCoordinatesStillEntersImmediately() {
        val engine = DeepOrderPoolMergingEngine.getInstance(fakeContext)
        try {
            engine.clearPool()
            engine.addressResolverOverride = AddressResolver { null }
            val offer = addressOnlyOffer().copy(
                pickupLat = pickupPoint.lat, pickupLng = pickupPoint.lng,
                dropoffLat = dropoffPoint.lat, dropoffLng = dropoffPoint.lng
            )
            engine.ingestPoolOffers("iFood", listOf(offer))
            // Caminho de sempre é síncrono: já está no pool ao voltar da chamada.
            assertEquals(1, engine.scannedPoolOffers.value.size)
            assertEquals(offer, engine.scannedPoolOffers.value.single())
        } finally {
            engine.addressResolverOverride = null
            engine.clearPool()
        }
    }
}
