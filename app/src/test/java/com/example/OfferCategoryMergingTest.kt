package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes unitários para classificação e mesclagem inteligente por categorias (Modo APK Direto).
 */
class OfferCategoryMergingTest {

    @Test
    fun testClassifierDetectsAllSixCategories() {
        assertEquals(
            RideDeliveryCategory.FAST_FOOD,
            OfferCategoryClassifier.classify(
                packageName = "com.ifood.entregador",
                appName = "iFood",
                restaurantOrTitle = "Burger King Paulista",
                pickupAddress = "Av. Paulista, 1578"
            )
        )
        assertEquals(
            RideDeliveryCategory.RESTAURANTE,
            OfferCategoryClassifier.classify(
                packageName = "com.rappi.entregador",
                appName = "Rappi",
                restaurantOrTitle = "Pizzaria Speranza",
                pickupAddress = "Rua Treze de Maio, 1004"
            )
        )
        assertEquals(
            RideDeliveryCategory.FARMACIA,
            OfferCategoryClassifier.classify(
                packageName = "com.ifood.entregador",
                appName = "iFood",
                restaurantOrTitle = "Drogaria Raia Express",
                pickupAddress = "Al. Santos, 1200"
            )
        )
        assertEquals(
            RideDeliveryCategory.MERCADO,
            OfferCategoryClassifier.classify(
                packageName = "com.rappi.entregador",
                appName = "Rappi",
                restaurantOrTitle = "Carrefour Bairro",
                pickupAddress = "Rua Pamplona, 400"
            )
        )
        assertEquals(
            RideDeliveryCategory.ENCOMENDA_FRETE,
            OfferCategoryClassifier.classify(
                packageName = "com.lalamove.driver",
                appName = "Lalamove",
                restaurantOrTitle = "Entrega Documentos",
                pickupAddress = "Av. Faria Lima, 2000"
            )
        )
        assertEquals(
            RideDeliveryCategory.PASSAGEIRO,
            OfferCategoryClassifier.classify(
                packageName = "com.ubercab.driver",
                appName = "Uber Driver",
                restaurantOrTitle = "UberX Viagem",
                pickupAddress = "Av. Rebouças, 1500"
            )
        )
    }

    @Test
    fun testCategorySetSerializationRoundtripAndFallbacks() {
        val subset = setOf(
            RideDeliveryCategory.FARMACIA,
            RideDeliveryCategory.ENCOMENDA_FRETE,
            RideDeliveryCategory.FAST_FOOD
        )
        val serialized = RideDeliveryCategory.serializeSet(subset)
        val deserialized = RideDeliveryCategory.deserializeSet(serialized)
        assertEquals(subset, deserialized)

        val allEntries = RideDeliveryCategory.entries.toSet()
        assertEquals(allEntries, RideDeliveryCategory.deserializeSet(null))
        assertEquals(allEntries, RideDeliveryCategory.deserializeSet("   "))
        assertEquals(allEntries, RideDeliveryCategory.deserializeSet("invalid_cat,unknown"))
    }

    @Test
    fun testCompatibilityRulesSmartSameAndCrossCategory() {
        // SMART_COMPATIBLE: veta comida quente/mercado com passageiro, mas libera Pacote/Farmácia via encadeamento híbrido
        val passengerPlusHotFood = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.PASSAGEIRO,
            secondary = RideDeliveryCategory.RESTAURANTE,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertFalse(passengerPlusHotFood.isCompatible)
        assertEquals(0f, passengerPlusHotFood.scoreMultiplier, 0.001f)

        val passengerPlusParcel = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.PASSAGEIRO,
            secondary = RideDeliveryCategory.ENCOMENDA_FRETE,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertTrue(passengerPlusParcel.isCompatible)
        assertTrue(passengerPlusParcel.isConditionalChain)
        assertEquals(1.12f, passengerPlusParcel.scoreMultiplier, 0.001f)

        val hotFoodPlusMarket = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.RESTAURANTE,
            secondary = RideDeliveryCategory.MERCADO,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertFalse(hotFoodPlusMarket.isCompatible)

        // Sinergias com multiplicador elevado
        val pharmacyPlusParcel = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.FARMACIA,
            secondary = RideDeliveryCategory.ENCOMENDA_FRETE,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertTrue(pharmacyPlusParcel.isCompatible)
        assertTrue(pharmacyPlusParcel.isCrossCategory)
        assertEquals(1.16f, pharmacyPlusParcel.scoreMultiplier, 0.001f)

        val dualParcel = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.ENCOMENDA_FRETE,
            secondary = RideDeliveryCategory.ENCOMENDA_FRETE,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertTrue(dualParcel.isCompatible)
        assertFalse(dualParcel.isCrossCategory)
        assertEquals(1.18f, dualParcel.scoreMultiplier, 0.001f)

        // SAME_CATEGORY_ONLY bloqueia categorias diferentes, permite iguais
        val sameCatBlocked = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.FAST_FOOD,
            secondary = RideDeliveryCategory.FARMACIA,
            policy = CategoryMergingPolicy.SAME_CATEGORY_ONLY
        )
        assertFalse(sameCatBlocked.isCompatible)

        val sameCatAllowed = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.FAST_FOOD,
            secondary = RideDeliveryCategory.FAST_FOOD,
            policy = CategoryMergingPolicy.SAME_CATEGORY_ONLY
        )
        assertTrue(sameCatAllowed.isCompatible)

        // ALL_CROSS_CATEGORY libera mistura até com passageiro/mercado
        val crossAllowed = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.PASSAGEIRO,
            secondary = RideDeliveryCategory.ENCOMENDA_FRETE,
            policy = CategoryMergingPolicy.ALL_CROSS_CATEGORY
        )
        assertTrue(crossAllowed.isCompatible)
        assertTrue(crossAllowed.scoreMultiplier > 0f)

        // Categoria desativada no filtro bloqueia sempre
        val disabledCat = CategoryMergingRules.evaluateCompatibility(
            primary = RideDeliveryCategory.FARMACIA,
            secondary = RideDeliveryCategory.FARMACIA,
            policy = CategoryMergingPolicy.ALL_CROSS_CATEGORY,
            allowedCategories = setOf(RideDeliveryCategory.FAST_FOOD)
        )
        assertFalse(disabledCat.isCompatible)
    }

    @Test
    fun testOptimizerEnforcesCategoryPolicyAndSkipsThermalVetoForDryCargo() {
        val pharmacyOffer = ScreenPoolOffer(
            appName = "iFood",
            packageName = "com.ifood.entregador",
            restaurantName = "Drogaria Raia Paulista",
            pickupAddress = "Av. Paulista, 1000",
            dropoffAddress = "Rua Augusta, 1500",
            value = 22.0,
            distanceKm = 3.0,
            pickupLat = -23.5650,
            pickupLng = -46.6520,
            dropoffLat = -23.5550,
            dropoffLng = -46.6600,
            category = RideDeliveryCategory.FARMACIA
        )
        val parcelOffer = ScreenPoolOffer(
            appName = "Lalamove",
            packageName = "com.lalamove.driver",
            restaurantName = "Encomenda Seca",
            pickupAddress = "Av. Paulista, 1100",
            dropoffAddress = "Rua Bela Cintra, 1450",
            value = 24.0,
            distanceKm = 3.1,
            pickupLat = -23.5645,
            pickupLng = -46.6525,
            dropoffLat = -23.5545,
            dropoffLng = -46.6605,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )

        val smartScore = AngularProximityKitchenMergingOptimizer.optimizeDeliveryMerge(
            o1 = pharmacyOffer,
            o2 = parcelOffer,
            costPerKm = 0.20,
            mergingPolicy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertNotNull(smartScore.categoryCompatibility)
        assertTrue(smartScore.categoryCompatibility!!.isCompatible)
        assertTrue(smartScore.kitchenResult.isKitchenAcceptable)
        assertTrue(smartScore.kitchenResult.thermalBagSafetyScore >= 85)
        assertTrue("Farmácia + Encomenda alinhadas devem ser aprovadas", smartScore.isApproved)

        val sameOnlyScore = AngularProximityKitchenMergingOptimizer.optimizeDeliveryMerge(
            o1 = pharmacyOffer,
            o2 = parcelOffer,
            costPerKm = 0.20,
            mergingPolicy = CategoryMergingPolicy.SAME_CATEGORY_ONLY
        )
        assertFalse(
            "Política SAME_CATEGORY_ONLY deve rejeitar Farmácia + Encomenda",
            sameOnlyScore.isApproved
        )
    }

    @Test
    fun testMergedDeliverySearchEngineRespectsAllowedCategoriesAndPolicy() {
        val fastFood = RadarOffer(
            id = "o_ff",
            appName = "iFood",
            restaurant = "Burger King Paulista",
            value = 16.0,
            distanceKm = 2.5,
            pickupAddress = "Av. Paulista, 1500",
            destinationAddress = "Jardins",
            category = RideDeliveryCategory.FAST_FOOD
        )
        val pharmacy = RadarOffer(
            id = "o_ph",
            appName = "Rappi",
            restaurant = "Drogaria Raia",
            value = 17.0,
            distanceKm = 2.6,
            pickupAddress = "Av. Paulista, 1550",
            destinationAddress = "Jardins",
            category = RideDeliveryCategory.FARMACIA
        )
        val market = RadarOffer(
            id = "o_mk",
            appName = "99 Food",
            restaurant = "Carrefour Bairro",
            value = 20.0,
            distanceKm = 2.7,
            pickupAddress = "Av. Paulista, 1600",
            destinationAddress = "Jardins",
            category = RideDeliveryCategory.MERCADO
        )

        val allOffers = listOf(fastFood, pharmacy, market)

        // No modo SMART_COMPATIBLE, Fast-Food + Mercado deve ser vetado (só sobra Fast-Food + Farmácia e Mercado + Farmácia)
        val smartPairs = MergedDeliverySearchEngine.findPairableSynergy(
            offers = allOffers,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertTrue(smartPairs.isNotEmpty())
        assertFalse(
            "SMART_COMPATIBLE não deve mesclar Fast-Food com Mercado",
            smartPairs.any { stack ->
                stack.subOrders.any { it.restaurant == fastFood.restaurant } &&
                    stack.subOrders.any { it.restaurant == market.restaurant }
            }
        )

        // No modo SAME_CATEGORY_ONLY com categorias distintas, nenhum par deve ser formado
        val sameCategoryPairs = MergedDeliverySearchEngine.findPairableSynergy(
            offers = allOffers,
            policy = CategoryMergingPolicy.SAME_CATEGORY_ONLY
        )
        assertTrue(sameCategoryPairs.isEmpty())

        // Filtrando apenas FARMACIA + FAST_FOOD exclui o mercado
        val restrictedPairs = MergedDeliverySearchEngine.findPairableSynergy(
            offers = allOffers,
            allowedCategories = setOf(RideDeliveryCategory.FAST_FOOD, RideDeliveryCategory.FARMACIA),
            policy = CategoryMergingPolicy.SMART_COMPATIBLE
        )
        assertEquals(1, restrictedPairs.size)
    }

    @Test
    fun testOfferFilterCriteriaFiltersByEnabledCategories() {
        val criteria = OfferFilterCriteria(
            isNotificationFilterEnabled = false,
            enabledCategories = setOf(RideDeliveryCategory.FARMACIA, RideDeliveryCategory.ENCOMENDA_FRETE)
        )

        val pharmacyOffer = RadarOffer(
            id = "cat_ph",
            appName = "iFood",
            restaurant = "Drogasil",
            value = 18.0,
            distanceKm = 2.0,
            category = RideDeliveryCategory.FARMACIA
        )
        val burgerOffer = RadarOffer(
            id = "cat_ff",
            appName = "Rappi",
            restaurant = "Burger King",
            value = 25.0,
            distanceKm = 2.0,
            category = RideDeliveryCategory.FAST_FOOD
        )

        assertTrue(criteria.matches(pharmacyOffer))
        assertTrue(criteria.matchesNotification(pharmacyOffer))
        assertFalse(criteria.matches(burgerOffer))
        assertFalse(criteria.matchesNotification(burgerOffer))
    }

    @Test
    fun testHybrid99EntregaPlusPassengerCoCarryInBauAndOptimizerApproval() {
        // Cenário real: piloto na Paulista recebe 99 Entrega (pacote seco) e Uber Passageiro alinhados
        val parcel99 = ScreenPoolOffer(
            appName = "99 Entrega",
            packageName = "com.didiglobal.driver",
            restaurantName = "Pacote Express Paulista",
            pickupAddress = "Av. Paulista, 920",
            dropoffAddress = "Al. Lorena, 1410",
            value = 21.50,
            distanceKm = 2.7,
            pickupLat = -23.5633,
            pickupLng = -46.6537,
            dropoffLat = -23.5596,
            dropoffLng = -46.6648,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )
        val passengerUber = ScreenPoolOffer(
            appName = "Uber Driver",
            packageName = "com.ubercab.driver",
            restaurantName = "Passageiro Consolação",
            pickupAddress = "Av. Paulista, 1080",
            dropoffAddress = "R. Bela Cintra, 1120",
            value = 19.80,
            distanceKm = 2.6,
            pickupLat = -23.5625,
            pickupLng = -46.6548,
            dropoffLat = -23.5588,
            dropoffLng = -46.6632,
            category = RideDeliveryCategory.PASSAGEIRO
        )

        val eval = HybridParcelPassengerEngine.evaluateHybridMerge(
            o1 = parcel99,
            o2 = passengerUber,
            vehicleProfile = VehicleCargoProfile.MOTO_COM_BAU,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE,
            costPerKm = 0.20,
            driverLat = -23.561684,
            driverLng = -46.655981
        )

        assertTrue("99 Entrega + Passageiro alinhados devem ser aprovados no baú", eval.isApproved)
        assertEquals(HybridChainStrategy.CO_CARRY_TRUNK_PASSENGER_FIRST, eval.strategy)
        assertEquals(0.0, eval.passengerDetourMinutes, 0.001)
        assertTrue("Atraso pré-embarque deve respeitar trava anti-cancelamento", eval.passengerPrePickupDelayMin <= 4.8)
        assertTrue("Deve economizar km vazio/sobreposição", eval.deadheadSavedKm > 0.5)
        assertEquals(4, eval.executionSteps.size)
        assertTrue(eval.executionSteps[0].contains("Coletar"))
        assertTrue(eval.executionSteps[1].contains("Buscar passageiro"))
        assertTrue(eval.executionSteps[2].contains("DIRETA"))
        assertTrue(eval.executionSteps[3].contains("Finalizar pacote"))

        val optScore = AngularProximityKitchenMergingOptimizer.optimizeDeliveryMerge(
            o1 = parcel99,
            o2 = passengerUber,
            costPerKm = 0.20,
            mergingPolicy = CategoryMergingPolicy.SMART_COMPATIBLE,
            vehicleProfile = VehicleCargoProfile.MOTO_COM_BAU
        )
        assertTrue(optScore.isApproved)
        assertNotNull(optScore.hybridChain)
        assertEquals(HybridChainStrategy.CO_CARRY_TRUNK_PASSENGER_FIRST, optScore.hybridChain!!.strategy)
    }

    @Test
    fun testHybridVehicleProfileMotoSemBauBlocksCoCarryAndAllowsZeroConflictChain() {
        // Pacote curto cuja entrega termina perto do embarque do passageiro
        val parcelShort = ScreenPoolOffer(
            appName = "99 Entrega",
            packageName = "com.didiglobal.driver",
            restaurantName = "Documento Express",
            pickupAddress = "Av. Paulista, 900",
            dropoffAddress = "Av. Paulista, 1200",
            value = 15.0,
            distanceKm = 0.6,
            pickupLat = -23.5635,
            pickupLng = -46.6535,
            dropoffLat = -23.5620,
            dropoffLng = -46.6555,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )
        val passengerNearDrop = ScreenPoolOffer(
            appName = "Uber Driver",
            packageName = "com.ubercab.driver",
            restaurantName = "UberX Paulista",
            pickupAddress = "Av. Paulista, 1250",
            dropoffAddress = "Rua Augusta, 1800",
            value = 18.0,
            distanceKm = 2.4,
            pickupLat = -23.5618,
            pickupLng = -46.6560,
            dropoffLat = -23.5535,
            dropoffLng = -46.6610,
            category = RideDeliveryCategory.PASSAGEIRO
        )

        val semBauEval = HybridParcelPassengerEngine.evaluateHybridMerge(
            o1 = parcelShort,
            o2 = passengerNearDrop,
            vehicleProfile = VehicleCargoProfile.MOTO_SEM_BAU,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE,
            driverLat = -23.5640,
            driverLng = -46.6530
        )

        assertTrue("Sem baú deve aprovar se entregar pacote antes de buscar passageiro", semBauEval.isApproved)
        assertTrue(
            "Sem baú nunca deve usar co-transporte",
            semBauEval.strategy != HybridChainStrategy.CO_CARRY_TRUNK_PASSENGER_FIRST
        )
        assertEquals(HybridChainStrategy.PARCEL_DROP_THEN_PASSENGER, semBauEval.strategy)
    }

    @Test
    fun testHybridAntiCancellationGuardRejectsExcessivePreBoardDelay() {
        // Pacote fica muito longe em direção oposta ao embarque do passageiro (> 4 km de distância)
        val farParcel = ScreenPoolOffer(
            appName = "99 Entrega",
            packageName = "com.didiglobal.driver",
            restaurantName = "Pacote Distante Tatuapé",
            pickupAddress = "Rua Tuiuti, 2000",
            dropoffAddress = "Rua Itapura, 500",
            value = 28.0,
            distanceKm = 3.5,
            pickupLat = -23.5400,
            pickupLng = -46.5750,
            dropoffLat = -23.5480,
            dropoffLng = -46.5620,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )
        val paulistaPassenger = ScreenPoolOffer(
            appName = "99Pop",
            packageName = "com.didiglobal.driver",
            restaurantName = "Passageiro Paulista",
            pickupAddress = "Av. Paulista, 1000",
            dropoffAddress = "Rua Augusta, 1500",
            value = 20.0,
            distanceKm = 2.5,
            pickupLat = -23.5630,
            pickupLng = -46.6540,
            dropoffLat = -23.5540,
            dropoffLng = -46.6610,
            category = RideDeliveryCategory.PASSAGEIRO
        )

        val rejected = HybridParcelPassengerEngine.evaluateHybridMerge(
            o1 = farParcel,
            o2 = paulistaPassenger,
            vehicleProfile = VehicleCargoProfile.MOTO_COM_BAU,
            policy = CategoryMergingPolicy.SMART_COMPATIBLE,
            driverLat = -23.561684,
            driverLng = -46.655981
        )
        assertFalse("Deve rejeitar quando coleta prévia causa atraso alto e risco de cancelamento", rejected.isApproved)
        assertEquals(HybridChainStrategy.REJECTED_UNSAFE, rejected.strategy)
    }

    @Test
    fun testMergedDeliverySearchEngineBuildsSequencedHybridWaypoints() {
        val parcel99 = RadarOffer(
            id = "r_parcel_99",
            appName = "99 Entrega",
            restaurant = "Pacote Lacrado Paulista",
            value = 21.0,
            distanceKm = 2.8,
            pickupAddress = "Av. Paulista, 900",
            destinationAddress = "Al. Lorena, 1380",
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )
        val passUber = RadarOffer(
            id = "r_pass_uber",
            appName = "Uber Driver",
            restaurant = "Passageiro Consolação",
            value = 19.0,
            distanceKm = 2.9,
            pickupAddress = "Av. Paulista, 1100",
            destinationAddress = "R. Bela Cintra, 1100",
            category = RideDeliveryCategory.PASSAGEIRO
        )

        val stacks = MergedDeliverySearchEngine.findPairableSynergy(
            offers = listOf(parcel99, passUber),
            policy = CategoryMergingPolicy.SMART_COMPATIBLE,
            vehicleProfile = VehicleCargoProfile.MOTO_COM_BAU
        )
        assertEquals(1, stacks.size)
        val hybridStack = stacks.first()
        assertTrue(hybridStack.appName.contains("Híbrido Baú"))
        assertEquals(4, hybridStack.waypointRoute.size)
        assertTrue(hybridStack.waypointRoute[0].contains("Coletar"))
        assertTrue(hybridStack.waypointRoute[1].contains("Buscar Passageiro"))
        assertTrue(hybridStack.waypointRoute[2].contains("DIRETA"))
    }
}
