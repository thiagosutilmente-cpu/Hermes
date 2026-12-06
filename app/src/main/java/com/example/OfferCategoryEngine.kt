package com.example

import java.util.Locale

/**
 * Categorias operacionais de corridas e entregas para classificação e mesclagem inteligente multi-app.
 */
enum class RideDeliveryCategory(
    val id: String,
    val label: String,
    val shortLabel: String,
    val emoji: String,
    val badgeColorHex: Long,
    val defaultPrepMinutes: Int,
    val isThermalSensitive: Boolean,
    val isPassengerTransport: Boolean,
    val description: String
) {
    FAST_FOOD(
        id = "fast_food",
        label = "Fast-Food & Lanches",
        shortLabel = "Fast-Food",
        emoji = "🍔",
        badgeColorHex = 0xFFFFB800,
        defaultPrepMinutes = 3,
        isThermalSensitive = true,
        isPassengerTransport = false,
        description = "Balcão rápido (McDonald's, BK, Subway, Habib's) com alta compatibilidade de mesclagem."
    ),
    RESTAURANTE(
        id = "restaurante",
        label = "Restaurantes & Refeições",
        shortLabel = "Restaurante",
        emoji = "🍽️",
        badgeColorHex = 0xFFFF6B35,
        defaultPrepMinutes = 7,
        isThermalSensitive = true,
        isPassengerTransport = false,
        description = "Pratos quentes e restaurantes tradicionais; exige proteção térmica na bag."
    ),
    FARMACIA(
        id = "farmacia",
        label = "Farmácia & Conveniência",
        shortLabel = "Farmácia",
        emoji = "💊",
        badgeColorHex = 0xFF10B981,
        defaultPrepMinutes = 2,
        isThermalSensitive = false,
        isPassengerTransport = false,
        description = "Retirada expressa em balcão; pacote pequeno sem risco térmico."
    ),
    MERCADO(
        id = "mercado",
        label = "Mercado & Supermercado",
        shortLabel = "Mercado",
        emoji = "🛒",
        badgeColorHex = 0xFF38BDF8,
        defaultPrepMinutes = 11,
        isThermalSensitive = false,
        isPassengerTransport = false,
        description = "Pedidos volumosos de mercado; evita combinar com comida quente no modo inteligente."
    ),
    ENCOMENDA_FRETE(
        id = "encomenda_frete",
        label = "Encomendas & Moto-Frete",
        shortLabel = "Encomenda",
        emoji = "📦",
        badgeColorHex = 0xFFA855F7,
        defaultPrepMinutes = 2,
        isThermalSensitive = false,
        isPassengerTransport = false,
        description = "Pacotes secos, documentos, Uber Flash, 99 Entrega e Lalamove sem prazo térmico."
    ),
    PASSAGEIRO(
        id = "passageiro",
        label = "Corrida de Passageiro",
        shortLabel = "Passageiro",
        emoji = "🏍️",
        badgeColorHex = 0xFFEC4899,
        defaultPrepMinutes = 1,
        isThermalSensitive = false,
        isPassengerTransport = true,
        description = "Transporte de passageiro (Uber Moto/X, 99Pop/Moto)."
    );

    companion object {
        fun fromId(id: String?): RideDeliveryCategory? {
            if (id.isNullOrBlank()) return null
            return entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
        }

        fun serializeSet(categories: Set<RideDeliveryCategory>): String {
            return categories.joinToString(",") { it.id }
        }

        fun deserializeSet(raw: String?): Set<RideDeliveryCategory> {
            if (raw.isNullOrBlank()) return entries.toSet()
            val parsed = raw.split(",").mapNotNull { fromId(it) }.toSet()
            return parsed.ifEmpty { entries.toSet() }
        }
    }
}

/**
 * Política estratégica de combinação entre categorias diferentes.
 */
enum class CategoryMergingPolicy(
    val id: String,
    val label: String,
    val shortLabel: String,
    val subtitle: String
) {
    SMART_COMPATIBLE(
        id = "smart_compatible",
        label = "Mesclagem Inteligente",
        shortLabel = "Inteligente",
        subtitle = "Protege comida quente (veta Mercado/Passageiro misturados) e prioriza sinergias rápidas."
    ),
    SAME_CATEGORY_ONLY(
        id = "same_category",
        label = "Mesma Categoria",
        shortLabel = "Mesma Cat.",
        subtitle = "Agrupa somente corridas da mesma categoria (ex: Fast-Food + Fast-Food)."
    ),
    ALL_CROSS_CATEGORY(
        id = "all_cross",
        label = "Turbo Livre (Misto)",
        shortLabel = "Misto Livre",
        subtitle = "Combina todas as categorias ativas aplicando pesos de prioridade."
    );

    companion object {
        fun fromId(id: String?): CategoryMergingPolicy {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: SMART_COMPATIBLE
        }
    }
}

/**
 * Resultado da análise de compatibilidade entre duas categorias.
 */
data class CategoryMergeCompatibility(
    val isCompatible: Boolean,
    val scoreMultiplier: Float,
    val isCrossCategory: Boolean,
    val badgeLabel: String,
    val reason: String,
    val isConditionalChain: Boolean = false
)

/**
 * Classificador determinístico de corridas/entregas por pacote do app, nome fantasia, endereço e payload.
 */
object OfferCategoryClassifier {

    private val PHARMACY_KEYWORDS = listOf(
        "drogasil", "droga raia", "raia", "pague menos", "drogaria", "farmacia", "farmácia",
        "panvel", "ultrafarma", "sao paulo drogaria", "bifarma", "farma", "oxxo",
        "conveniencia", "conveniência", "am/pm", "ampm", "select", "petz", "cobasi"
    )

    private val MARKET_KEYWORDS = listOf(
        "supermercado", "mercado", "hipermercado", "atacad", "carrefour", "assaí", "assai",
        "pão de açúcar", "pao de acucar", "extra ", "dia%", "hortifruti", "sacolão", "sacolao",
        "oba ", "sams club", "sam's", "tenda ", "mambo", "st marche", "emporio", "empório",
        "açougue", "acougue", "bebidas express", "ze delivery", "zé delivery"
    )

    private val PARCEL_KEYWORDS = listOf(
        "lalamove", "uber flash", "flash", "99 entrega", "99entrega", "encomenda", "pacote",
        "documento", "documentos", "moto-frete", "motofrete", "frete", "caixa", "bau", "baú",
        "objeto", "malote", "courier", "envio", "loggi", "correios"
    )

    private val PASSENGER_KEYWORDS = listOf(
        "passageiro", "uberx", "uber x", "uber comfort", "uber moto", "99pop", "99 pop",
        "99moto", "99 moto", "embarque", "embarcar", "viagem particular", "usuário aguardando",
        "usuario aguardando", "corrida de passageiro"
    )

    private val FAST_FOOD_KEYWORDS = listOf(
        "mcdonald", "mc donald", "burger king", "bk ", "subway", "habib", "bobs", "bob's",
        "popeyes", "kfc", "wendy", "bullguer", "madero", "burger", "hamburguer", "hambúrguer",
        "lanches", "lanche", "pastel", "hot dog", "cachorro quente", "taco bell", "giraffas",
        "esfiha", "fast food", "fast-food", "starbucks", "dunkin"
    )

    private val RESTAURANT_KEYWORDS = listOf(
        "restaurante", "pizzaria", "pizza", "churrascaria", "outback", "coco bambu", "fogo de chão",
        "fogo de chao", "cantina", "parrilla", "sushi", "temakeria", "temaki", "japonês", "japones",
        "marmita", "marmitex", "prato feito", "bistrô", "bistro", "spoleto", "ragazzo",
        "bacio", "sorveteria", "açaí", "acai", "padaria", "panificadora", "dark kitchen"
    )

    fun classify(
        packageName: String = "",
        appName: String = "",
        restaurantOrTitle: String = "",
        pickupAddress: String = "",
        extraContext: String = ""
    ): RideDeliveryCategory {
        val pkg = packageName.lowercase(Locale.ROOT)
        val combined = "$appName $restaurantOrTitle $pickupAddress $extraContext".lowercase(Locale.ROOT)

        // 1. Pacotes explicitamente de frete/encomenda (Lalamove) ou termos de pacote
        if (pkg.contains("lalamove") || PARCEL_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.ENCOMENDA_FRETE
        }

        // 2. Farmácia & Conveniência (alta prioridade por termos inequívocos)
        if (PHARMACY_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.FARMACIA
        }

        // 3. Supermercado & Compras volumosas
        if (MARKET_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.MERCADO
        }

        // 4. Passageiro (Uber / 99 sem indícios de comida/farmácia/mercado)
        if (PASSENGER_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.PASSAGEIRO
        }

        // 5. Fast-Food & Lanches rápidos
        if (FAST_FOOD_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.FAST_FOOD
        }

        // 6. Restaurantes tradicionais
        if (RESTAURANT_KEYWORDS.any { combined.contains(it) }) {
            return RideDeliveryCategory.RESTAURANTE
        }

        // 7. Heurística por pacote quando não há palavra-chave explícita no card
        return when {
            pkg.contains("ubercab") && !combined.contains("eats") && !combined.contains("direct") -> {
                if (combined.contains("coleta") || combined.contains("retirada") || combined.contains("entrega")) {
                    RideDeliveryCategory.ENCOMENDA_FRETE
                } else {
                    RideDeliveryCategory.PASSAGEIRO
                }
            }
            pkg.contains("taxis99") && !combined.contains("food") && !combined.contains("entrega") -> {
                RideDeliveryCategory.PASSAGEIRO
            }
            combined.contains("uber direct") -> RideDeliveryCategory.ENCOMENDA_FRETE
            else -> RideDeliveryCategory.RESTAURANTE
        }
    }
}

/**
 * Regras avançadas de compatibilidade para mesclagem por categorias.
 */
object CategoryMergingRules {

    fun evaluateCompatibility(
        primary: RideDeliveryCategory,
        secondary: RideDeliveryCategory,
        policy: CategoryMergingPolicy,
        allowedCategories: Set<RideDeliveryCategory> = RideDeliveryCategory.entries.toSet()
    ): CategoryMergeCompatibility {
        if (!allowedCategories.contains(primary) || !allowedCategories.contains(secondary)) {
            val blockedCat = if (!allowedCategories.contains(primary)) primary.shortLabel else secondary.shortLabel
            return CategoryMergeCompatibility(
                isCompatible = false,
                scoreMultiplier = 0f,
                isCrossCategory = primary != secondary,
                badgeLabel = "Filtro Bloqueado",
                reason = "Categoria $blockedCat desativada nos filtros."
            )
        }

        val isCross = primary != secondary

        if (policy == CategoryMergingPolicy.SAME_CATEGORY_ONLY && isCross) {
            return CategoryMergeCompatibility(
                isCompatible = false,
                scoreMultiplier = 0f,
                isCrossCategory = true,
                badgeLabel = "Mesma Cat. Exigida",
                reason = "Modo Mesma Categoria ativo: ${primary.shortLabel} e ${secondary.shortLabel} não combinam."
            )
        }

        // Pares idênticos
        if (!isCross) {
            return when (primary) {
                RideDeliveryCategory.ENCOMENDA_FRETE -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.18f,
                    isCrossCategory = false,
                    badgeLabel = "📦 Dupla Carga Seca",
                    reason = "Duas encomendas secas no mesmo corredor sem risco térmico."
                )
                RideDeliveryCategory.FARMACIA -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.15f,
                    isCrossCategory = false,
                    badgeLabel = "💊 Balcão Expresso",
                    reason = "Duas retiradas leves em farmácia com espera mínima."
                )
                RideDeliveryCategory.FAST_FOOD -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.10f,
                    isCrossCategory = false,
                    badgeLabel = "🍔 Duplo Fast-Food",
                    reason = "Lanches de preparo rápido e alta rotatividade na bag."
                )
                RideDeliveryCategory.MERCADO -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 0.92f,
                    isCrossCategory = false,
                    badgeLabel = "🛒 Duplo Mercado",
                    reason = "Atenção ao volume na bag ao transportar dois mercados."
                )
                RideDeliveryCategory.PASSAGEIRO -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.05f,
                    isCrossCategory = false,
                    badgeLabel = "🏍️ Encadeamento",
                    reason = "Corridas de passageiro em sequência no mesmo eixo."
                )
                RideDeliveryCategory.RESTAURANTE -> CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.04f,
                    isCrossCategory = false,
                    badgeLabel = "🍽️ Dupla Refeição",
                    reason = "Mesma categoria gastronômica; validar espera de cozinha."
                )
            }
        }

        // Pares de categorias distintas (Cross-Category)
        val pair = setOf(primary, secondary)

        // Regra 1: Passageiro vs Entrega/Carga (Regra estudada de mercado: Pacote/Farmácia encadeado ou no baú!)
        if (primary.isPassengerTransport || secondary.isPassengerTransport) {
            val cargoCategory = if (primary.isPassengerTransport) secondary else primary
            val isDrySmallCargo = cargoCategory == RideDeliveryCategory.ENCOMENDA_FRETE ||
                cargoCategory == RideDeliveryCategory.FARMACIA

            return when {
                policy == CategoryMergingPolicy.SMART_COMPATIBLE && isDrySmallCargo ->
                    CategoryMergeCompatibility(
                        isCompatible = true,
                        scoreMultiplier = if (cargoCategory == RideDeliveryCategory.ENCOMENDA_FRETE) 1.12f else 1.07f,
                        isCrossCategory = true,
                        badgeLabel = "${cargoCategory.emoji}➔🏍️ Híbrido Inteligente",
                        reason = "Coleta ${cargoCategory.shortLabel.lowercase(Locale.ROOT)} no baú/porta-malas ou entrega antes do embarque sem parar com o passageiro.",
                        isConditionalChain = true
                    )
                policy == CategoryMergingPolicy.SMART_COMPATIBLE ->
                    CategoryMergeCompatibility(
                        isCompatible = false,
                        scoreMultiplier = 0f,
                        isCrossCategory = true,
                        badgeLabel = "Veto Passageiro",
                        reason = "Modo Inteligente evita misturar passageiro com ${cargoCategory.shortLabel.lowercase(Locale.ROOT)} (risco térmico, odor ou volume)."
                    )
                else ->
                    CategoryMergeCompatibility(
                        isCompatible = true,
                        scoreMultiplier = if (isDrySmallCargo) 1.05f else 0.72f,
                        isCrossCategory = true,
                        badgeLabel = if (isDrySmallCargo) "${cargoCategory.emoji}➔🏍️ Encadeamento Livre" else "⚠️ Misto Passageiro",
                        reason = if (isDrySmallCargo) {
                            "Pacote seco/farmácia encadeado com passageiro em Modo Livre."
                        } else {
                            "Combinação mista em Modo Livre; verifique espaço no baú/garupa."
                        },
                        isConditionalChain = true
                    )
            }
        }

        // Regra 2: Comida Quente + Mercado (risco de esmagamento e esfriamento por fila de caixa)
        if (pair.contains(RideDeliveryCategory.MERCADO) && (primary.isThermalSensitive || secondary.isThermalSensitive)) {
            return if (policy == CategoryMergingPolicy.SMART_COMPATIBLE) {
                CategoryMergeCompatibility(
                    isCompatible = false,
                    scoreMultiplier = 0f,
                    isCrossCategory = true,
                    badgeLabel = "Veto Térmico/Volume",
                    reason = "Mercado volumoso pode atrasar e esfriar comida quente."
                )
            } else {
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 0.78f,
                    isCrossCategory = true,
                    badgeLabel = "⚠️ Misto Mercado+Comida",
                    reason = "Priorize coletar o mercado antes ou entregar a comida primeiro."
                )
            }
        }

        // Regra 3: Sinergias Premium entre Categorias Compatíveis
        return when {
            pair == setOf(RideDeliveryCategory.FAST_FOOD, RideDeliveryCategory.RESTAURANTE) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.08f,
                    isCrossCategory = true,
                    badgeLabel = "🍔+🍽️ Combo Gastro",
                    reason = "Fast-Food agiliza o percurso junto ao restaurante no mesmo eixo."
                )
            pair == setOf(RideDeliveryCategory.FARMACIA, RideDeliveryCategory.ENCOMENDA_FRETE) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.16f,
                    isCrossCategory = true,
                    badgeLabel = "💊+📦 Express Zero-Risco",
                    reason = "Farmácia e encomenda seca: sem espera de cozinha e zero perda térmica."
                )
            pair == setOf(RideDeliveryCategory.FAST_FOOD, RideDeliveryCategory.FARMACIA) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.12f,
                    isCrossCategory = true,
                    badgeLabel = "🍔+💊 Sinergia Rápida",
                    reason = "Sacola leve de farmácia complementa fast-food sem atrasar."
                )
            pair == setOf(RideDeliveryCategory.RESTAURANTE, RideDeliveryCategory.FARMACIA) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.08f,
                    isCrossCategory = true,
                    badgeLabel = "🍽️+💊 Complemento Leve",
                    reason = "Farmácia rápida no caminho da entrega da refeição."
                )
            pair == setOf(RideDeliveryCategory.MERCADO, RideDeliveryCategory.ENCOMENDA_FRETE) ||
                pair == setOf(RideDeliveryCategory.MERCADO, RideDeliveryCategory.FARMACIA) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.05f,
                    isCrossCategory = true,
                    badgeLabel = "${primary.emoji}+${secondary.emoji} Carga Mista",
                    reason = "Itens não perecíveis compatíveis em transporte conjunto."
                )
            pair.contains(RideDeliveryCategory.ENCOMENDA_FRETE) ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.04f,
                    isCrossCategory = true,
                    badgeLabel = "${primary.emoji}+${secondary.emoji} Frete + Comida",
                    reason = "Encomenda seca encaixada na rota sem tempo de preparo."
                )
            else ->
                CategoryMergeCompatibility(
                    isCompatible = true,
                    scoreMultiplier = 1.0f,
                    isCrossCategory = true,
                    badgeLabel = "${primary.emoji}+${secondary.emoji} Multi-Cat.",
                    reason = "Categorias compatíveis no mesmo corredor geográfico."
                )
        }
    }
}
